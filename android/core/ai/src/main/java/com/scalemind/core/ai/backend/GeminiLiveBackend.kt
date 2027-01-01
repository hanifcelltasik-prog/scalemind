package com.scalemind.core.ai.backend

import android.util.Base64
import android.util.Log
import com.scalemind.core.ai.contract.AgentBackend
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentConfig
import com.scalemind.core.ai.contract.AgentEmotion
import com.scalemind.core.ai.contract.AgentErrorKind
import com.scalemind.core.ai.contract.AgentEvent
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.AgentTool
import com.scalemind.core.ai.contract.ListenMode
import com.scalemind.core.ai.contract.LiveSessionDiagnostics
import com.scalemind.core.ai.contract.ToolScopeMode
import com.scalemind.core.ai.mcp.ScaleToolRegistry
import com.scalemind.core.ai.mcp.ToolScopeFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Direct speech-to-speech Gemini 4 Live WebSocket backend (v1beta BidiGenerateContent).
 * Uses raw 16kHz mono PCM uplink and 24kHz mono PCM downlink — zero libopus NDK dependency!
 *
 * CRITICAL: Google's BidiGenerateContent server sends JSON payloads as **binary** WebSocket
 * frames (UTF-8 bytes). Both `onMessage(WebSocket, String)` and `onMessage(WebSocket, ByteString)`
 * must be handled or every server event (`setupComplete`, audio, transcripts, `toolCall`) is dropped.
 */
class GeminiLiveBackend(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build(),
    private val base64Encoder: (ByteArray) -> String = { Base64.encodeToString(it, Base64.NO_WRAP) },
    private val base64Decoder: (String) -> ByteArray = { Base64.decode(it, Base64.DEFAULT) },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val logger: (String) -> Unit = { msg -> runCatching { Log.i(TAG, msg) } },
) : AgentBackend {
    override val backendType: AgentBackendType = AgentBackendType.GEMINI_LIVE
    override val usesRawPcmInput: Boolean = true
    override val isReady: Boolean get() = isSetupComplete.get() && webSocket != null

    private val _events = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 256)
    override val events: Flow<AgentEvent> = _events.asSharedFlow()

    @Volatile
    private var webSocket: WebSocket? = null
    @Volatile
    private var activeConfig: AgentConfig? = null
    @Volatile
    private var activeTools: List<AgentTool> = emptyList()
    @Volatile
    private var isSpeaking = false
    @Volatile
    private var hasSentTurnAudio = false
    @Volatile
    private var pendingTextAfterSetup: String? = null
    @Volatile
    private var pendingImageAfterSetup: Pair<ByteArray, String>? = null
    @Volatile
    private var isDisconnecting = false

    private val isSetupComplete = AtomicBoolean(false)
    private var setupTimeoutJob: Job? = null
    private var responseTimeoutJob: Job? = null
    @Volatile private var connectedAtMs = 0L
    @Volatile private var lastActivityAtMs = 0L
    @Volatile private var pendingTurnStartMs = 0L
    @Volatile private var lastLatencyMs = 0L
    @Volatile private var turnCount = 0
    @Volatile private var toolCallCount = 0
    @Volatile private var activeToolCount = 0
    @Volatile private var goAwayTimeLeft: String? = null
    @Volatile private var credentialMode = "AI_STUDIO_KEY"
    @Volatile private var videoFramesSent = 0
    @Volatile private var lastVideoFrameBytes = 0
    @Volatile private var lastVideoFrameAtMs = 0L
    @Volatile private var videoFramesSkipped = 0
    @Volatile private var liveVisionModeName = com.scalemind.core.ai.contract.LiveVisionStreamMode.ON_DEMAND.name

    override suspend fun connect(config: AgentConfig, tools: List<AgentTool>) {
        disconnect()
        val cred = config.geminiApiKey.trim()
        if (cred.isEmpty()) {
            _events.tryEmit(AgentEvent.StateChanged(AgentState.ERROR))
            _events.tryEmit(AgentEvent.Error("Gemini API key or ephemeral token is required"))
            return
        }
        val useEphemeral = config.geminiUseEphemeralToken || cred.startsWith("auth_tokens/")
        isDisconnecting = false
        isSetupComplete.set(false)
        hasSentTurnAudio = false
        pendingTextAfterSetup = null
        pendingImageAfterSetup = null
        connectedAtMs = 0L
        lastActivityAtMs = 0L
        pendingTurnStartMs = 0L
        lastLatencyMs = 0L
        turnCount = 0
        toolCallCount = 0
        videoFramesSent = 0
        lastVideoFrameBytes = 0
        lastVideoFrameAtMs = 0L
        videoFramesSkipped = 0
        liveVisionModeName = config.liveVisionMode.name
        goAwayTimeLeft = null
        credentialMode = if (useEphemeral) "EPHEMERAL" else "AI_STUDIO_KEY"
        activeConfig = config
        activeTools = tools
        val setupScopeMode = if (config.toolScopeMode == ToolScopeMode.CORE) ToolScopeMode.CORE else ToolScopeMode.ALL
        activeToolCount = ToolScopeFilter.selectTools(
            tools,
            setupScopeMode,
            config.activeClusterName,
            visionEnabled = config.visionEnabled,
        ).size
        _events.tryEmit(AgentEvent.StateChanged(AgentState.THINKING))

        val url = GeminiLiveProtocolCodec.buildEndpointUrl(cred, useEphemeral)
        logger("Connecting model=${config.geminiModel} ephemeral=$useEphemeral tools=${tools.size}")
        startSetupWatchdog()
        val req = Request.Builder().url(url).build()
        webSocket = client.newWebSocket(req, listener)
    }

    private fun startSetupWatchdog() {
        setupTimeoutJob?.cancel()
        setupTimeoutJob = scope.launch {
            delay(SETUP_TIMEOUT_MS)
            if (!isSetupComplete.get() && !isDisconnecting && webSocket != null) {
                logger("Setup watchdog timed out after ${SETUP_TIMEOUT_MS}ms")
                _events.tryEmit(AgentEvent.StateChanged(AgentState.ERROR))
                _events.tryEmit(AgentEvent.Error("Gemini Live setup timeout (no setupComplete received)"))
                runCatching { webSocket?.close(1000, "Setup timeout") }
                webSocket = null
            }
        }
    }

    private fun startResponseWatchdog() {
        responseTimeoutJob?.cancel()
        responseTimeoutJob = scope.launch {
            delay(RESPONSE_TIMEOUT_MS)
            if (!isSpeaking && !isDisconnecting && isSetupComplete.get()) {
                logger("Response watchdog timed out after ${RESPONSE_TIMEOUT_MS}ms; returning to IDLE")
                _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
                _events.tryEmit(AgentEvent.Error("Gemini Live did not respond in time (check model/quota/mic audio)"))
            }
        }
    }

    private fun cancelWatchdogs() {
        setupTimeoutJob?.cancel()
        setupTimeoutJob = null
        responseTimeoutJob?.cancel()
        responseTimeoutJob = null
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (isDisconnecting) return
            val cfg = activeConfig ?: return
            val setup = GeminiLiveProtocolCodec.buildSetupMessage(cfg, activeTools)
            logger("WebSocket OPEN (http=${response.code}); sending setup (${setup.length} chars)")
            webSocket.send(setup)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            handleServerMessage(text)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            handleIncomingBinary(bytes)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            logger("WebSocket CLOSING code=$code reason=$reason")
            webSocket.close(code, reason)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (isDisconnecting) return
            cancelWatchdogs()
            isSetupComplete.set(false)
            isSpeaking = false
            val httpInfo = response?.let {
                val body = runCatching { it.body?.string()?.take(200) }.getOrNull().orEmpty()
                "HTTP ${it.code}${if (body.isNotBlank()) ": $body" else ""}"
            }.orEmpty()
            val detail = listOfNotNull(httpInfo.ifBlank { null }, t.message).joinToString(" — ")
                .ifBlank { "Gemini Live connection failed" }
            logger("WebSocket FAILURE: $detail")
            val kind = GeminiLiveProtocolCodec.classifyError(detail)
            emitDiagnostics(connected = false, errorKind = kind)
            _events.tryEmit(AgentEvent.AudioOutputStopped)
            _events.tryEmit(AgentEvent.StateChanged(AgentState.ERROR))
            _events.tryEmit(AgentEvent.Error(detail, kind = kind))
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            handleSocketClosed(code, reason)
        }
    }

    internal fun handleIncomingBinary(bytes: ByteString) {
        val text = runCatching { bytes.utf8() }.getOrElse {
            logger("Failed to decode binary WebSocket frame (${bytes.size} bytes)")
            return
        }
        handleServerMessage(text)
    }

    internal fun handleSocketClosed(code: Int, reason: String) {
        cancelWatchdogs()
        isSetupComplete.set(false)
        isSpeaking = false
        webSocket = null
        logger("WebSocket CLOSED code=$code reason=$reason userDisconnect=$isDisconnecting")
        _events.tryEmit(AgentEvent.AudioOutputStopped)
        val isIdleTimeout = code == 1008 && reason.contains("inactivity", ignoreCase = true)
        if (isIdleTimeout && !isDisconnecting) {
            val lang = activeConfig?.languageTag ?: "id"
            val note = if (lang == "id" || lang == "in") {
                "Sesi Gemini dijeda otomatis karena idle 2 menit. Ketuk Coba Lagi atau kirim pesan untuk terhubung ulang."
            } else {
                "Gemini session paused after 2 minutes of inactivity. Tap Retry or send a message to reconnect."
            }
            _events.tryEmit(AgentEvent.AssistantTranscript(note))
            _events.tryEmit(AgentEvent.StateChanged(AgentState.DISCONNECTED))
        } else if (!isDisconnecting && code != 1000) {
            val msg = if (reason.isNotBlank()) "Gemini closed ($code): $reason" else "Gemini closed (code $code)"
            _events.tryEmit(AgentEvent.StateChanged(AgentState.ERROR))
            _events.tryEmit(AgentEvent.Error(msg, kind = GeminiLiveProtocolCodec.classifyError(msg)))
        } else {
            _events.tryEmit(AgentEvent.StateChanged(AgentState.DISCONNECTED))
        }
    }

    internal fun handleServerMessage(rawJson: String) {
        val obj = runCatching { JSONObject(rawJson) }.getOrElse {
            logger("Ignored non-JSON frame (${rawJson.take(80)})")
            return
        }

        val errObj = obj.optJSONObject("error")
        if (errObj != null) {
            cancelWatchdogs()
            val code = errObj.optInt("code", -1)
            val msg = errObj.optString("message", errObj.toString())
            logger("Server error payload ($code): $msg")
            _events.tryEmit(AgentEvent.StateChanged(AgentState.ERROR))
            val fullMsg = "Gemini error ($code): $msg"
            val kind = GeminiLiveProtocolCodec.classifyError(fullMsg, code)
            emitDiagnostics(connected = false, errorKind = kind)
            _events.tryEmit(AgentEvent.Error(fullMsg, kind = kind))
            return
        }

        if (obj.has("setupComplete")) {
            setupTimeoutJob?.cancel()
            setupTimeoutJob = null
            isSetupComplete.set(true)
            val now = System.currentTimeMillis()
            connectedAtMs = now
            lastActivityAtMs = now
            goAwayTimeLeft = null
            logger("setupComplete received — session ready")
            emitDiagnostics(connected = true)
            _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
            _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.HAPPY))
            val queuedImg = pendingImageAfterSetup
            pendingImageAfterSetup = null
            if (queuedImg != null) {
                sendVideoFrameInternal(queuedImg.first, queuedImg.second, forceImmediate = true)
            }
            val queued = pendingTextAfterSetup
            pendingTextAfterSetup = null
            if (!queued.isNullOrBlank()) {
                sendRealtimeTextInternal(queued)
            }
            return
        }

        obj.optJSONObject("goAway")?.let { ga ->
            val timeLeft = ga.optString("timeLeft", "soon")
            goAwayTimeLeft = timeLeft
            lastActivityAtMs = System.currentTimeMillis()
            logger("goAway received (timeLeft=$timeLeft)")
            emitDiagnostics(connected = isSetupComplete.get())
            _events.tryEmit(AgentEvent.AssistantTranscript("[Gemini session ending in $timeLeft — tap Retry to reconnect]"))
        }

        obj.optJSONObject("toolCallCancellation")?.let { cancel ->
            val ids = cancel.optJSONArray("ids")
            logger("toolCallCancellation received: ${ids?.toString() ?: "[]"}")
        }

        val toolCall = obj.optJSONObject("toolCall")
        if (toolCall != null) {
            responseTimeoutJob?.cancel()
            lastActivityAtMs = System.currentTimeMillis()
            val calls = toolCall.optJSONArray("functionCalls")
            if (calls != null) {
                for (i in 0 until calls.length()) {
                    val fc = calls.optJSONObject(i) ?: continue
                    val id = fc.optString("id", "call-$i")
                    val name = fc.optString("name", "")
                    val args = fc.optJSONObject("args")?.toString() ?: "{}"
                    if (name.isNotBlank()) {
                        toolCallCount++
                        logger("toolCall: $name (id=$id)")
                        emitDiagnostics(connected = true)
                        _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.THINKING))
                        _events.tryEmit(AgentEvent.ToolCallRequested(callId = id, toolName = name, argsJson = args))
                    }
                }
            }
        }

        val sc = obj.optJSONObject("serverContent") ?: return
        responseTimeoutJob?.cancel()
        val nowMs = System.currentTimeMillis()
        lastActivityAtMs = nowMs
        if (pendingTurnStartMs > 0L) {
            lastLatencyMs = (nowMs - pendingTurnStartMs).coerceAtLeast(1L)
            pendingTurnStartMs = 0L
        }

        if (sc.optBoolean("interrupted", false)) {
            logger("serverContent.interrupted=true")
            isSpeaking = false
            _events.tryEmit(AgentEvent.AudioOutputStopped)
            _events.tryEmit(AgentEvent.StateChanged(AgentState.LISTENING))
            return
        }

        val inTrans = sc.optJSONObject("inputTranscription")?.optString("text", "").orEmpty()
        if (inTrans.isNotBlank()) {
            _events.tryEmit(AgentEvent.UserTranscript(inTrans, isFinal = true))
        }

        val outTrans = sc.optJSONObject("outputTranscription")?.optString("text", "").orEmpty()
        if (outTrans.isNotBlank()) {
            _events.tryEmit(AgentEvent.AssistantTranscript(outTrans, append = true))
        }

        val modelTurn = sc.optJSONObject("modelTurn")
        val parts = modelTurn?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                val inline = part.optJSONObject("inlineData")
                if (inline != null && inline.optString("mimeType").startsWith("audio/pcm")) {
                    val b64 = inline.optString("data", "")
                    if (b64.isNotBlank()) {
                        if (!isSpeaking) {
                            isSpeaking = true
                            logger("Audio output started (24kHz PCM)")
                            _events.tryEmit(AgentEvent.AudioOutputStarted)
                            _events.tryEmit(AgentEvent.StateChanged(AgentState.SPEAKING))
                            _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.HAPPY))
                        }
                        runCatching { base64Decoder(b64) }.onSuccess { pcm ->
                            _events.tryEmit(AgentEvent.AudioPcmOut(pcm))
                        }
                    }
                }
                val txt = part.optString("text", "")
                if (txt.isNotBlank()) {
                    _events.tryEmit(AgentEvent.AssistantTranscript(txt, append = true))
                }
            }
        }

        val interactionStatus = sc.optString("interactionStatus", "")
        val turnComplete = sc.optBoolean("turnComplete", false)
        val genComplete = sc.optBoolean("generationComplete", false)
        if (interactionStatus == "IDLE" || (interactionStatus.isEmpty() && turnComplete)) {
            turnCount++
            logger("Turn complete (turnComplete=$turnComplete genComplete=$genComplete status=${interactionStatus.ifEmpty { "-" }})")
            isSpeaking = false
            emitDiagnostics(connected = isSetupComplete.get())
            _events.tryEmit(AgentEvent.AudioOutputStopped)
            _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
        } else if (interactionStatus == "IN_PROGRESS") {
            _events.tryEmit(AgentEvent.StateChanged(AgentState.THINKING))
        }
    }

    override suspend fun startListening(mode: ListenMode) {
        if (!isReady) {
            logger("startListening called while session not ready (setupComplete=${isSetupComplete.get()})")
            _events.tryEmit(AgentEvent.Error("Gemini Live session is still connecting — wait until READY"))
            return
        }
        hasSentTurnAudio = false
        responseTimeoutJob?.cancel()
        _events.tryEmit(AgentEvent.StateChanged(AgentState.LISTENING))
        _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.SURPRISED))
    }

    override suspend fun stopListening() {
        val ws = webSocket
        if (ws == null || !isSetupComplete.get()) {
            logger("stopListening ignored (not ready)")
            return
        }
        if (!hasSentTurnAudio) {
            logger("stopListening with no audio sent — returning to IDLE")
            _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
            return
        }
        hasSentTurnAudio = false
        val now = System.currentTimeMillis()
        lastActivityAtMs = now
        pendingTurnStartMs = now
        ws.send(
            JSONObject()
                .put("realtimeInput", JSONObject().put("audioStreamEnd", true))
                .toString(),
        )
        logger("Sent realtimeInput.audioStreamEnd=true")
        emitDiagnostics(connected = true)
        _events.tryEmit(AgentEvent.StateChanged(AgentState.THINKING))
        startResponseWatchdog()
    }

    override suspend fun sendAudioPcm16(samples: ByteArray) {
        val ws = webSocket ?: return
        if (!isSetupComplete.get() || samples.isEmpty()) return
        hasSentTurnAudio = true
        val b64 = base64Encoder(samples)
        val payload = JSONObject()
            .put(
                "realtimeInput",
                JSONObject().put(
                    "audio",
                    JSONObject()
                        .put("data", b64)
                        .put("mimeType", "audio/pcm;rate=16000"),
                ),
            )
            .toString()
        ws.send(payload)
    }

    override suspend fun sendImageJpegFrame(jpegBytes: ByteArray, mimeType: String) {
        sendImageJpegFrameChecked(jpegBytes, mimeType, forceImmediate = false)
    }

    override suspend fun sendImageJpegFrameChecked(
        jpegBytes: ByteArray,
        mimeType: String,
        forceImmediate: Boolean,
    ): Boolean {
        val cfg = activeConfig ?: return false
        if (!cfg.visionEnabled || jpegBytes.isEmpty()) return false
        if (jpegBytes.size > MAX_LIVE_JPEG_BYTES) {
            videoFramesSkipped++
            logger("Dropped oversized video frame (${jpegBytes.size} bytes > $MAX_LIVE_JPEG_BYTES)")
            emitDiagnostics(connected = isSetupComplete.get())
            return false
        }
        if (!isSetupComplete.get() || webSocket == null) {
            // Queue the latest frame so it is sent BEFORE pendingTextAfterSetup on setupComplete.
            pendingImageAfterSetup = jpegBytes.copyOf() to mimeType
            logger("Queued video frame (${jpegBytes.size} bytes) until setupComplete")
            return false
        }
        return sendVideoFrameInternal(jpegBytes, mimeType, forceImmediate)
    }

    private fun sendVideoFrameInternal(
        jpegBytes: ByteArray,
        mimeType: String,
        forceImmediate: Boolean,
    ): Boolean {
        val ws = webSocket ?: return false
        if (!isSetupComplete.get() || jpegBytes.isEmpty()) return false
        val now = System.currentTimeMillis()
        if (!forceImmediate && lastVideoFrameAtMs > 0L && (now - lastVideoFrameAtMs) < MIN_VIDEO_INTERVAL_MS) {
            videoFramesSkipped++
            return false
        }
        val b64 = base64Encoder(jpegBytes)
        val payload = JSONObject()
            .put(
                "realtimeInput",
                JSONObject().put(
                    "video",
                    JSONObject()
                        .put("data", b64)
                        .put("mimeType", mimeType),
                ),
            )
            .toString()
        val sent = ws.send(payload)
        if (sent) {
            videoFramesSent++
            lastVideoFrameBytes = jpegBytes.size
            lastVideoFrameAtMs = now
            lastActivityAtMs = now
            logger("Sent realtimeInput.video frame #$videoFramesSent (${jpegBytes.size} bytes, force=$forceImmediate)")
            emitDiagnostics(connected = true)
        } else {
            videoFramesSkipped++
        }
        return sent
    }

    fun updateLiveVisionModeLabel(modeName: String) {
        liveVisionModeName = modeName
        emitDiagnostics(connected = isSetupComplete.get())
    }

    override suspend fun sendTextMessage(text: String) {
        val ws = webSocket
        if (ws == null) {
            _events.tryEmit(AgentEvent.Error("Gemini Live is not connected"))
            return
        }
        if (isSpeaking && activeConfig?.bargeInEnabled != false) {
            isSpeaking = false
            _events.tryEmit(AgentEvent.AudioOutputStopped)
        }
        _events.tryEmit(AgentEvent.UserTranscript(text, isFinal = true))
        if (!isSetupComplete.get()) {
            logger("Queueing text until setupComplete")
            pendingTextAfterSetup = text
            _events.tryEmit(AgentEvent.StateChanged(AgentState.THINKING))
            return
        }
        sendRealtimeTextInternal(text)
    }

    private fun sendRealtimeTextInternal(text: String) {
        val ws = webSocket ?: return
        val now = System.currentTimeMillis()
        lastActivityAtMs = now
        pendingTurnStartMs = now
        val payload = JSONObject()
            .put("realtimeInput", JSONObject().put("text", text))
            .toString()
        ws.send(payload)
        logger("Sent realtimeInput.text (${text.length} chars)")
        emitDiagnostics(connected = true)
        _events.tryEmit(AgentEvent.StateChanged(AgentState.THINKING))
        startResponseWatchdog()
    }

    override suspend fun injectSystemContext(contextNote: String) {
        val ws = webSocket ?: return
        if (!isSetupComplete.get()) return
        val cleaned = contextNote.trim()
        if (cleaned.isEmpty()) return
        // Avoid pushing noisy full-context dumps mid-turn over Live audio WS unless it's a concise update/alert.
        val payloadText = when {
            cleaned.startsWith("[CLUSTER]") -> return
            cleaned.startsWith("[FULL_CONTEXT]") -> "[CONTEXT_SYNC]\n${cleaned.removePrefix("[FULL_CONTEXT]").trim().take(1200)}"
            else -> "[SMART_SCALE_EVENT] $cleaned"
        }
        val payload = JSONObject()
            .put("realtimeInput", JSONObject().put("text", payloadText))
            .toString()
        ws.send(payload)
    }

    override suspend fun sendToolResult(callId: String, toolName: String, resultJson: String) {
        val ws = webSocket ?: return
        if (!isSetupComplete.get()) return
        val responseObj = runCatching { JSONObject(resultJson) }
            .getOrElse { JSONObject().put("result", resultJson) }
        val fnResp = JSONObject()
            .put("id", callId)
            .put("name", toolName)
            .put("response", responseObj)
        val payload = JSONObject()
            .put(
                "toolResponse",
                JSONObject().put("functionResponses", JSONArray().put(fnResp)),
            )
            .toString()
        ws.send(payload)
        logger("Sent toolResponse for $toolName (id=$callId)")
        startResponseWatchdog()
    }

    override suspend fun abort(reason: String) {
        responseTimeoutJob?.cancel()
        isSpeaking = false
        if (reason != "barge_in" && reason != "wake_word_detected") {
            hasSentTurnAudio = false
        }
        _events.tryEmit(AgentEvent.AudioOutputStopped)
        _events.tryEmit(
            AgentEvent.StateChanged(
                when {
                    reason == "barge_in" || reason == "wake_word_detected" -> AgentState.LISTENING
                    isReady -> AgentState.IDLE
                    else -> AgentState.DISCONNECTED
                },
            ),
        )
    }

    override suspend fun disconnect() {
        isDisconnecting = true
        cancelWatchdogs()
        isSetupComplete.set(false)
        isSpeaking = false
        hasSentTurnAudio = false
        pendingTextAfterSetup = null
        pendingImageAfterSetup = null
        val old = webSocket
        webSocket = null
        old?.close(1000, "Client disconnect")
        emitDiagnostics(connected = false)
        _events.tryEmit(AgentEvent.StateChanged(AgentState.DISCONNECTED))
    }

    private fun emitDiagnostics(
        connected: Boolean,
        errorKind: AgentErrorKind = AgentErrorKind.NONE,
    ) {
        val cfg = activeConfig
        val isId = cfg?.languageTag == "id" || cfg?.languageTag == "in"
        val hint = if (errorKind != AgentErrorKind.NONE) {
            GeminiLiveProtocolCodec.actionableHint(errorKind, isId)
        } else {
            null
        }
        _events.tryEmit(
            AgentEvent.DiagnosticsUpdated(
                LiveSessionDiagnostics(
                    isConnected = connected,
                    backendType = AgentBackendType.GEMINI_LIVE,
                    model = cfg?.geminiModel.orEmpty().ifBlank { "gemini-4-live" },
                    voiceName = cfg?.geminiVoiceName.orEmpty().ifBlank { "Aoede" },
                    credentialMode = credentialMode,
                    connectedAtMs = if (connected) connectedAtMs else 0L,
                    lastActivityAtMs = lastActivityAtMs,
                    lastLatencyMs = lastLatencyMs,
                    turnCount = turnCount,
                    toolCallCount = toolCallCount,
                    activeToolCount = activeToolCount,
                    totalToolCount = activeTools.size,
                    hasHardwareAec = cfg?.hasHardwareAec == true,
                    goAwayTimeLeft = goAwayTimeLeft,
                    lastErrorKind = errorKind,
                    lastErrorHint = hint,
                    liveVisionMode = liveVisionModeName,
                    videoFramesSent = videoFramesSent,
                    lastVideoFrameBytes = lastVideoFrameBytes,
                    lastVideoFrameAtMs = lastVideoFrameAtMs,
                    videoFramesSkipped = videoFramesSkipped,
                ),
            ),
        )
    }

    companion object {
        private const val TAG = "GeminiLive"
        private const val SETUP_TIMEOUT_MS = 12_000L
        private const val RESPONSE_TIMEOUT_MS = 25_000L
        private const val MIN_VIDEO_INTERVAL_MS = 900L
        private const val MAX_LIVE_JPEG_BYTES = 180_000
    }
}

object GeminiLiveProtocolCodec {
    private const val WS_HOST =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    private const val WS_CONSTRAINED_HOST =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContentConstrained"

    val PRESET_MODELS = listOf(
        "gemini-4-live",
        "gemini-3.8-live",
        "gemini-3.1-flash-live-preview",
    )

    val PRESET_VOICES = listOf(
        "Aoede",
        "Puck",
        "Charon",
        "Kore",
        "Fenrir",
    )

    fun classifyError(message: String, code: Int = -1): AgentErrorKind {
        val m = message.lowercase()
        return when {
            code == 401 || code == 403 || m.contains("api key") || m.contains("unauthorized") || m.contains("permission") -> AgentErrorKind.AUTH
            code == 429 || m.contains("rate limit") || m.contains("resource_exhausted") -> AgentErrorKind.RATE_LIMIT
            m.contains("quota") -> AgentErrorKind.QUOTA
            code == 404 || m.contains("invalid model") || m.contains("not found") -> AgentErrorKind.MODEL_NOT_FOUND
            m.contains("timeout") || m.contains("unable to resolve host") || m.contains("connect") -> AgentErrorKind.NETWORK
            else -> AgentErrorKind.UNKNOWN
        }
    }

    fun actionableHint(kind: AgentErrorKind, isId: Boolean): String = when (kind) {
        AgentErrorKind.AUTH -> if (isId) "Periksa API Key AI Studio atau token ephemeral." else "Check your AI Studio API key or ephemeral token."
        AgentErrorKind.RATE_LIMIT -> if (isId) "Batas RPM/TPM tercapai. Tunggu sebentar atau ganti model Live." else "Rate limit hit. Wait briefly or switch Live model."
        AgentErrorKind.QUOTA -> if (isId) "Kuota harian habis. Coba model lain atau gunakan mode Multi-AI / Offline." else "Quota exhausted. Switch model or use Multi-AI / Offline."
        AgentErrorKind.MODEL_NOT_FOUND -> if (isId) "Model tidak tersedia. Tekan Sinkron Model Gemini untuk memilih yang aktif." else "Model unavailable. Tap Sync Gemini Models to pick an active one."
        AgentErrorKind.NETWORK -> if (isId) "Koneksi jaringan tidak stabil. Cek internet HP." else "Unstable network. Check phone internet."
        else -> if (isId) "Ketuk Ulang untuk membuka sesi baru." else "Tap Retry to open a new session."
    }

    fun buildEndpointUrl(credential: String, isEphemeralToken: Boolean): String {
        val encoded = URLEncoder.encode(credential.trim(), "UTF-8")
        return if (isEphemeralToken) "$WS_CONSTRAINED_HOST?access_token=$encoded" else "$WS_HOST?key=$encoded"
    }

    fun buildSetupMessage(config: AgentConfig, tools: List<AgentTool>): String {
        val cleanModel = config.geminiModel.trim().ifEmpty { "gemini-4-live" }
        val modelPath = if (cleanModel.startsWith("models/")) cleanModel else "models/$cleanModel"
        val registry = ScaleToolRegistry()
        registry.registerAll(tools.filterNot { ScaleToolRegistry.isBlockedName(it.name) })

        val setup = JSONObject()
            .put("model", modelPath)
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put(
                        "speechConfig",
                        JSONObject().put(
                            "voiceConfig",
                            JSONObject().put(
                                "prebuiltVoiceConfig",
                                JSONObject().put("voiceName", config.geminiVoiceName.ifBlank { "Aoede" }),
                            ),
                        ),
                    ),
            )
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
            .put(
                "realtimeInputConfig",
                JSONObject()
                    .put(
                        "automaticActivityDetection",
                        JSONObject()
                            .put("disabled", false)
                            .put("startOfSpeechSensitivity", config.bargeInSensitivity.startSensitivityWire)
                            .put("endOfSpeechSensitivity", "END_SENSITIVITY_HIGH")
                            .put("silenceDurationMs", 700),
                    )
                    .put(
                        "activityHandling",
                        if (config.bargeInEnabled) "START_OF_ACTIVITY_INTERRUPTS" else "NO_INTERRUPTION",
                    )
                    .apply {
                        if (config.visionEnabled) {
                            put("turnCoverage", "TURN_INCLUDES_AUDIO_ACTIVITY_AND_ALL_VIDEO")
                        }
                    },
            )
            .put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(
                        JSONObject().put(
                            "text",
                            buildString {
                                append(config.systemPrompt.ifBlank { defaultPrompt(config.languageTag, config.visionEnabled) })
                                if (config.memoryContext.isNotBlank()) {
                                    append("\n\n")
                                    append(config.memoryContext.trim())
                                }
                            },
                        ),
                    ),
                ),
            )

        // Gemini Live declares tools once per session at handshake, so expose ALL safe tools
        // unless the user explicitly chose CORE.
        val effectiveScopeMode = if (config.toolScopeMode == ToolScopeMode.CORE) ToolScopeMode.CORE else ToolScopeMode.ALL
        val scopedTools = ToolScopeFilter.selectTools(
            allTools = tools,
            mode = effectiveScopeMode,
            activeCluster = config.activeClusterName,
            visionEnabled = config.visionEnabled,
        )
        val fnDecls = registry.buildGeminiFunctionDeclarations(
            toolsSubset = scopedTools,
            compact = config.lowTokenMode,
        )
        if (fnDecls.length() > 0) {
            setup.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", fnDecls)))
        }
        return JSONObject().put("setup", setup).toString()
    }

    private fun defaultPrompt(lang: String, visionEnabled: Boolean = false): String {
        val base = if (lang == "id" || lang == "in") {
            "Kamu adalah ScaleMind, asisten suara AI timbangan pintar yang cerdas, serba bisa, ramah, dan responsif dalam Bahasa Indonesia. Jawab pertanyaan umum apa saja dengan leluasa. Kamu punya akses tool penuh: baca/tare/unit/hold/timer timbangan (SELALU panggil scale_get_status terbaru untuk angka berat/suhu/laju alir), simpan/baca/tambah catatan ke Pustaka (note_save, note_get, note_append, note_update), simpan satu atau banyak harga barang langsung ke daftar harga Niaga (price_save, price_save_batch, price_lookup), operasikan keranjang POS Niaga (commerce_select_item, commerce_cart_add, commerce_cart_checkout), kelola wadah (container_*), memori jangka panjang (memory_save), resep (recipe_*), dan rumus barista/roti/resin/pcs. Jika pengguna meminta hasil obrolan ditulis ke catatan atau daftar harga Niaga, langsung panggil tool-nya. Tolak hanya perintah kalibrasi, reset pabrik, atau OTA karena wajib manual."
        } else {
            "You are ScaleMind, an intelligent, versatile, friendly smart-scale AI voice agent in English. Freely answer any general question. You have full tool access: live scale read/tare/unit/hold/timer (ALWAYS call scale_get_status fresh for live readings), Notes management in Library (note_save, note_get, note_append, note_update), single or batch item pricing directly into Commerce (price_save, price_save_batch, price_lookup), Commerce POS cart (commerce_select_item, commerce_cart_add, commerce_cart_checkout), vessel profiles (container_*), persistent memory (memory_save), recipes (recipe_*), and barista/baker/resin/piece formulas. When asked to write chat results to Notes or push prices to the Commerce price list, call the tools directly. Refuse only calibration, factory reset, or OTA because they require manual action."
        }
        if (!visionEnabled) return base
        val visionRules = if (lang == "id" || lang == "in") {
            "\n\n[ATURAN VISION LIVE]: JANGAN PERNAH menebak isi kamera tanpa menerima frame visual terbaru. Saat pengguna bertanya tentang benda di depan kamera, teks kemasan, warna, kondisi, atau meminta inspeksi detail, PANGGIL `vision_capture_snapshot` (gunakan `detail_level=\"high\"` untuk teks kecil/label/objek kecil). Gabungkan hasil visual dengan pembacaan `scale_get_status` (berat/suhu/laju alir) secara jujur. Jika frame gelap/buram, minta pengguna mendekatkan atau menambah cahaya. Jawab ringkas dan tawarkan tindak lanjut praktis (catat ke Pustaka, hitung harga Niaga, atau cek rasio)."
        } else {
            "\n\n[LIVE VISION RULES]: NEVER guess what the camera sees without a fresh visual frame. When the user asks about an object, packaging text, color, condition, or wants closer inspection, CALL `vision_capture_snapshot` (use `detail_level=\"high\"` for small text/labels/objects). Combine visual evidence honestly with `scale_get_status` (weight/temp/flow rate). If the frame is dark or blurry, ask the user to move closer or improve lighting. Keep replies concise and offer a practical next step (save to Library, price in Commerce, or check ratios)."
        }
        return base + visionRules
    }
}
