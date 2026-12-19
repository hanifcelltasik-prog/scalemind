package com.scalemind.core.ai.backend

import android.util.Base64
import com.scalemind.core.ai.contract.AgentBackend
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentConfig
import com.scalemind.core.ai.contract.AgentEmotion
import com.scalemind.core.ai.contract.AgentEvent
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.AgentTool
import com.scalemind.core.ai.contract.ListenMode
import com.scalemind.core.ai.mcp.ScaleToolRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Direct speech-to-speech Gemini 4 Live WebSocket backend (v1beta BidiGenerateContent).
 * Uses raw 16kHz mono PCM uplink and 24kHz mono PCM downlink — zero libopus NDK dependency!
 * Supports asynchronous NON_BLOCKING function calling mapped from ScaleToolRegistry.
 */
class GeminiLiveBackend(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build(),
    private val base64Encoder: (ByteArray) -> String = { Base64.encodeToString(it, Base64.NO_WRAP) },
    private val base64Decoder: (String) -> ByteArray = { Base64.decode(it, Base64.DEFAULT) },
) : AgentBackend {
    override val backendType: AgentBackendType = AgentBackendType.GEMINI_LIVE

    private val _events = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 128)
    override val events: Flow<AgentEvent> = _events.asSharedFlow()

    private var webSocket: WebSocket? = null
    private var activeConfig: AgentConfig? = null
    private var activeTools: List<AgentTool> = emptyList()
    private var isSpeaking = false

    override suspend fun connect(config: AgentConfig, tools: List<AgentTool>) {
        disconnect()
        val cred = config.geminiApiKey.trim()
        if (cred.isEmpty()) {
            _events.tryEmit(AgentEvent.StateChanged(AgentState.ERROR))
            _events.tryEmit(AgentEvent.Error("Gemini API key or ephemeral token is required"))
            return
        }
        activeConfig = config
        activeTools = tools
        _events.tryEmit(AgentEvent.StateChanged(AgentState.THINKING))

        val url = GeminiLiveProtocolCodec.buildEndpointUrl(cred, config.geminiUseEphemeralToken)
        val req = Request.Builder().url(url).build()
        webSocket = client.newWebSocket(req, listener)
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            val cfg = activeConfig ?: return
            val setup = GeminiLiveProtocolCodec.buildSetupMessage(cfg, activeTools)
            webSocket.send(setup)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            handleServerMessage(text)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            _events.tryEmit(AgentEvent.StateChanged(AgentState.ERROR))
            _events.tryEmit(AgentEvent.Error(t.message ?: "Gemini Live connection failed"))
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            isSpeaking = false
            _events.tryEmit(AgentEvent.StateChanged(AgentState.DISCONNECTED))
        }
    }

    internal fun handleServerMessage(rawJson: String) {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return

        if (obj.has("setupComplete")) {
            _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
            _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.HAPPY))
            return
        }

        val toolCall = obj.optJSONObject("toolCall")
        if (toolCall != null) {
            val calls = toolCall.optJSONArray("functionCalls")
            if (calls != null) {
                for (i in 0 until calls.length()) {
                    val fc = calls.optJSONObject(i) ?: continue
                    val id = fc.optString("id", "call-$i")
                    val name = fc.optString("name", "")
                    val args = fc.optJSONObject("args")?.toString() ?: "{}"
                    if (name.isNotBlank()) {
                        _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.THINKING))
                        _events.tryEmit(AgentEvent.ToolCallRequested(callId = id, toolName = name, argsJson = args))
                    }
                }
            }
            return
        }

        val sc = obj.optJSONObject("serverContent") ?: return
        if (sc.optBoolean("interrupted", false)) {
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

        if (sc.optBoolean("turnComplete", false)) {
            isSpeaking = false
            _events.tryEmit(AgentEvent.AudioOutputStopped)
            _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
        }
    }

    override suspend fun startListening(mode: ListenMode) {
        _events.tryEmit(AgentEvent.StateChanged(AgentState.LISTENING))
        _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.SURPRISED))
    }

    override suspend fun stopListening() {
        webSocket?.send(
            JSONObject()
                .put("realtimeInput", JSONObject().put("audioStreamEnd", true))
                .toString(),
        )
        _events.tryEmit(AgentEvent.StateChanged(AgentState.THINKING))
    }

    override suspend fun sendAudioPcm16(samples: ByteArray) {
        val ws = webSocket ?: return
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

    override suspend fun sendTextMessage(text: String) {
        val ws = webSocket ?: return
        _events.tryEmit(AgentEvent.UserTranscript(text, isFinal = true))
        val payload = JSONObject()
            .put("realtimeInput", JSONObject().put("text", text))
            .toString()
        ws.send(payload)
        _events.tryEmit(AgentEvent.StateChanged(AgentState.THINKING))
    }

    override suspend fun injectSystemContext(contextNote: String) {
        val ws = webSocket ?: return
        val payload = JSONObject()
            .put("realtimeInput", JSONObject().put("text", "[SMART_SCALE_EVENT] $contextNote"))
            .toString()
        ws.send(payload)
    }

    override suspend fun sendToolResult(callId: String, toolName: String, resultJson: String) {
        val ws = webSocket ?: return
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
    }

    override suspend fun abort(reason: String) {
        isSpeaking = false
        _events.tryEmit(AgentEvent.AudioOutputStopped)
        _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
    }

    override suspend fun disconnect() {
        isSpeaking = false
        webSocket?.close(1000, "Client disconnect")
        webSocket = null
        _events.tryEmit(AgentEvent.StateChanged(AgentState.DISCONNECTED))
    }
}

object GeminiLiveProtocolCodec {
    private const val WS_HOST =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    fun buildEndpointUrl(credential: String, isEphemeralToken: Boolean): String =
        if (isEphemeralToken) "$WS_HOST?access_token=$credential" else "$WS_HOST?key=$credential"

    fun buildSetupMessage(config: AgentConfig, tools: List<AgentTool>): String {
        val modelPath = if (config.geminiModel.startsWith("models/")) {
            config.geminiModel
        } else {
            "models/${config.geminiModel}"
        }
        val registry = ScaleToolRegistry()
        registry.registerAll(tools)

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
                                JSONObject().put("voiceName", config.geminiVoiceName),
                            ),
                        ),
                    ),
            )
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
            .put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(
                        JSONObject().put(
                            "text",
                            config.systemPrompt.ifBlank { defaultPrompt(config.languageTag) },
                        ),
                    ),
                ),
            )

        val fnDecls = registry.buildGeminiFunctionDeclarations()
        if (fnDecls.length() > 0) {
            setup.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", fnDecls)))
        }
        return JSONObject().put("setup", setup).toString()
    }

    private fun defaultPrompt(lang: String): String =
        if (lang == "id" || lang == "in") {
            "Kamu adalah ScaleMind, asisten suara timbangan pintar bergaya ramah, ringkas, dan akurat. Gunakan Bahasa Indonesia. Selalu panggil tool untuk membaca berat, suhu, laju alir, atau melakukan tare. Tolak permintaan kalibrasi, reset pabrik, atau OTA karena harus lewat tombol manual."
        } else {
            "You are ScaleMind, a friendly, concise, accurate smart-scale voice agent. Reply in English. Always call tools to read weight, temperature, flow rate, or tare the scale. Refuse calibration, factory reset, or OTA requests because they require manual button confirmation."
        }
}
