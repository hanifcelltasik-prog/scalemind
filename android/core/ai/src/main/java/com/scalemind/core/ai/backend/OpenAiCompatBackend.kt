package com.scalemind.core.ai.backend

import android.util.Log
import com.scalemind.core.ai.audio.GroqWhisperSttClient
import com.scalemind.core.ai.audio.SentenceSpeechBuffer
import com.scalemind.core.ai.contract.AgentBackend
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentConfig
import com.scalemind.core.ai.contract.AgentEmotion
import com.scalemind.core.ai.contract.AgentErrorKind
import com.scalemind.core.ai.contract.AgentEvent
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.AgentTool
import com.scalemind.core.ai.contract.ConnectionTestResult
import com.scalemind.core.ai.contract.ConversationStyle
import com.scalemind.core.ai.contract.ImageAttachment
import com.scalemind.core.ai.contract.ListenMode
import com.scalemind.core.ai.contract.LiveSessionDiagnostics
import com.scalemind.core.ai.contract.OpenAiProviderPreset
import com.scalemind.core.ai.mcp.ScaleToolRegistry
import com.scalemind.core.ai.mcp.ToolScopeFilter
import com.scalemind.core.ai.vendor.TokenLimitField
import com.scalemind.core.ai.vendor.VendorCatalogClient
import com.scalemind.core.ai.vendor.VendorCompatibilityProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.TreeMap
import java.util.concurrent.TimeUnit

/**
 * Unified OpenAI-compatible REST backend (`POST {baseUrl}/chat/completions`).
 * Replaces the legacy XiaoZhi WebSocket + libopus dependency with zero NDK requirement.
 * Works out of the box with Groq, OpenRouter Free, Gemini REST, Cerebras, Cloudflare AI,
 * Meta Muse (`muse-ember-1.1`), Ollama Local, and any custom OpenAI-compatible endpoint.
 */
class OpenAiCompatBackend(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val whisperClient: GroqWhisperSttClient = GroqWhisperSttClient(),
    private val logger: (String) -> Unit = { msg -> runCatching { Log.i(TAG, msg) } },
) : AgentBackend {
    override val backendType: AgentBackendType = AgentBackendType.OPENAI_COMPAT
    override val usesRawPcmInput: Boolean
        get() = activeConfig?.let { it.groqWhisperSttEnabled && resolveWhisperKey(it).isNotEmpty() } == true
    override val isReady: Boolean
        get() = readyFlag

    private val _events = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 512)
    override val events: Flow<AgentEvent> = _events.asSharedFlow()

    @Volatile
    private var readyFlag = false

    @Volatile
    private var activeConfig: AgentConfig? = null

    @Volatile
    private var activeTools: List<AgentTool> = emptyList()

    @Volatile
    private var activeCall: Call? = null

    @Volatile
    private var pendingUserQuery: String = ""

    @Volatile
    private var pendingAttachments: List<ImageAttachment> = emptyList()

    private val historyLock = Any()
    private val conversationHistory = ArrayList<JSONObject>()
    private val toolRoundLock = Any()
    private val pcmLock = Any()
    private val pcmBuffer = ByteArrayOutputStream()
    private var currentToolRound = 0
    private val pendingToolResponses = LinkedHashMap<String, Pair<String, String>>()
    private var expectedToolCallIds: List<String> = emptyList()
    private var lastAssistantToolCallMessage: JSONObject? = null
    private var isAwaitingToolResults = false
    private var connectedAtMs = 0L
    private var lastActivityAtMs = 0L
    private var lastLatencyMs = 0L
    private var turnCount = 0
    private var toolCallCount = 0

    override suspend fun connect(config: AgentConfig, tools: List<AgentTool>) {
        disconnect()
        val preset = OpenAiProviderPreset.fromId(config.openAiPresetId)
        val baseUrl = OpenAiProviderPreset.resolveBaseUrl(preset, config.openAiBaseUrl)
        val model = OpenAiProviderPreset.resolveModel(preset, config.openAiModel)
        val apiKey = config.openAiApiKey.trim()

        if (baseUrl.isEmpty()) {
            readyFlag = false
            _events.tryEmit(AgentEvent.StateChanged(AgentState.ERROR))
            _events.tryEmit(
                AgentEvent.Error(
                    message = if (isIndonesian(config.languageTag)) {
                        "Base URL ${preset.displayName} belum diisi atau tidak valid (harus https:// atau http://)."
                    } else {
                        "${preset.displayName} Base URL is missing or invalid (must start with https:// or http://)."
                    },
                    kind = AgentErrorKind.INVALID_CONFIG,
                ),
            )
            return
        }
        if (model.isEmpty()) {
            readyFlag = false
            _events.tryEmit(AgentEvent.StateChanged(AgentState.ERROR))
            _events.tryEmit(
                AgentEvent.Error(
                    message = if (isIndonesian(config.languageTag)) {
                        "Nama model AI belum diisi."
                    } else {
                        "AI model name is required."
                    },
                    kind = AgentErrorKind.INVALID_CONFIG,
                ),
            )
            return
        }
        if (preset.apiKeyRequired && apiKey.isEmpty()) {
            readyFlag = false
            _events.tryEmit(AgentEvent.StateChanged(AgentState.ERROR))
            _events.tryEmit(
                AgentEvent.Error(
                    message = if (isIndonesian(config.languageTag)) {
                        "API Key ${preset.displayName} masih kosong. Isi di Pengaturan > AI & Link."
                    } else {
                        "${preset.displayName} API key is empty. Add it in Settings > AI & Link."
                    },
                    kind = AgentErrorKind.AUTH,
                ),
            )
            return
        }

        val profile = VendorCompatibilityProfile.forPreset(preset)
        val normalizedModel = profile.normalizeModelForRequest(model)
        activeConfig = config.copy(openAiBaseUrl = baseUrl, openAiModel = normalizedModel, openAiApiKey = apiKey)
        activeTools = tools
        synchronized(historyLock) { conversationHistory.clear() }
        resetToolRoundState()
        val now = System.currentTimeMillis()
        connectedAtMs = now
        lastActivityAtMs = now
        lastLatencyMs = 0L
        turnCount = 0
        toolCallCount = 0
        readyFlag = true
        logger("Ready preset=${preset.id} model=$normalizedModel url=$baseUrl lowToken=${config.lowTokenMode} scope=${config.toolScopeMode}")
        emitDiagnostics()
        _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
        _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.HAPPY))
    }

    override suspend fun startListening(mode: ListenMode) {
        if (!readyFlag) {
            _events.tryEmit(AgentEvent.Error("OpenAI-compat backend is not ready", kind = AgentErrorKind.INVALID_CONFIG))
            return
        }
        synchronized(pcmLock) { pcmBuffer.reset() }
        _events.tryEmit(AgentEvent.StateChanged(AgentState.LISTENING))
        _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.SURPRISED))
    }

    override suspend fun stopListening() {
        val cfg = activeConfig ?: return
        if (!usesRawPcmInput) {
            _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
            return
        }
        val audioBytes = synchronized(pcmLock) {
            val bytes = pcmBuffer.toByteArray()
            pcmBuffer.reset()
            bytes
        }
        val whisperKey = resolveWhisperKey(cfg)
        if (audioBytes.isEmpty() || whisperKey.isEmpty()) {
            _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
            return
        }
        _events.tryEmit(AgentEvent.StateChanged(AgentState.THINKING))
        val sttRes = whisperClient.transcribePcm16(
            pcm16kMonoLe = audioBytes,
            apiKey = whisperKey,
            languageTag = cfg.languageTag,
        )
        sttRes.onSuccess { text ->
            if (text.isNotBlank()) {
                sendTextMessage(text)
            } else {
                _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
            }
        }.onFailure { err ->
            logger("Whisper STT failed: ${err.message}")
            _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
            _events.tryEmit(
                AgentEvent.Error(
                    message = "Whisper STT: ${err.message ?: "transcription failed"}",
                    kind = AgentErrorKind.NETWORK,
                ),
            )
        }
    }

    override suspend fun sendAudioPcm16(samples: ByteArray) {
        if (!usesRawPcmInput || samples.isEmpty()) return
        synchronized(pcmLock) {
            if (pcmBuffer.size() < MAX_PCM_BUFFER_BYTES) {
                val allowed = (MAX_PCM_BUFFER_BYTES - pcmBuffer.size()).coerceAtMost(samples.size)
                if (allowed > 0) pcmBuffer.write(samples, 0, allowed)
            }
        }
    }

    override suspend fun sendTextMessage(text: String) {
        sendMultimodalMessage(text, emptyList())
    }

    override suspend fun sendMultimodalMessage(text: String, attachments: List<ImageAttachment>) {
        val cfg = activeConfig ?: run {
            _events.tryEmit(AgentEvent.Error("AI backend is not connected", kind = AgentErrorKind.INVALID_CONFIG))
            return
        }
        if (!readyFlag) {
            _events.tryEmit(AgentEvent.Error("AI backend is not ready", kind = AgentErrorKind.INVALID_CONFIG))
            return
        }
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return

        resetToolRoundState()
        pendingUserQuery = cleaned
        pendingAttachments = if (cfg.visionEnabled) attachments else emptyList()
        _events.tryEmit(AgentEvent.UserTranscript(cleaned, isFinal = true))
        synchronized(historyLock) {
            // Keep history strictly text-only so base64 image payloads never bloat the 16-turn window.
            conversationHistory.add(JSONObject().put("role", "user").put("content", cleaned))
            trimHistoryLocked(maxTurns = if (cfg.lowTokenMode) LOW_TOKEN_HISTORY_TURNS else STANDARD_HISTORY_TURNS)
        }
        try {
            executeChatRequest(cfg)
        } finally {
            pendingAttachments = emptyList()
        }
    }

    override suspend fun injectSystemContext(contextNote: String) {
        val cfg = activeConfig ?: return
        val cleaned = contextNote.trim()
        if (cleaned.isEmpty()) return
        val budget = if (cfg.lowTokenMode) 900 else 2400
        when {
            cleaned.startsWith("[FULL_CONTEXT]") -> {
                val body = cleaned.removePrefix("[FULL_CONTEXT]").trim()
                activeConfig = cfg.copy(memoryContext = body.take(budget))
            }
            cleaned.startsWith("[CLUSTER]") -> {
                val cluster = cleaned.removePrefix("[CLUSTER]").trim()
                if (cluster.isNotEmpty()) {
                    activeConfig = cfg.copy(activeClusterName = cluster)
                }
            }
            else -> {
                val merged = buildString {
                    if (cfg.memoryContext.isNotBlank()) {
                        append(cfg.memoryContext.trim())
                        append('\n')
                    }
                    append(cleaned)
                }
                activeConfig = cfg.copy(memoryContext = merged.takeLast(budget))
            }
        }
    }

    override suspend fun sendToolResult(callId: String, toolName: String, resultJson: String) {
        val cfg = activeConfig ?: return
        val maxChars = if (cfg.lowTokenMode) LOW_TOKEN_TOOL_RESULT_CHARS else STANDARD_TOOL_RESULT_CHARS
        val compressed = OpenAiCompatProtocolCodec.truncateToolResult(resultJson, maxChars)

        // Update avatar emotion locally from tool outcome without extra LLM tokens.
        val isDeniedOrErr = resultJson.contains("\"ok\":false")
        if (isDeniedOrErr) {
            _events.tryEmit(
                AgentEvent.EmotionChanged(
                    if (resultJson.contains("BLOCKED_BY_SAFETY_POLICY")) AgentEmotion.ALERT else AgentEmotion.SURPRISED,
                ),
            )
        } else if (toolName == "scale_tare" || toolName == "measurement_log_save") {
            _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.HAPPY))
        }

        val (assistantMsg, ids, responses, reachedMaxRounds) = synchronized(toolRoundLock) {
            if (!isAwaitingToolResults) return

            pendingToolResponses[callId] = toolName to compressed
            val allReceived = expectedToolCallIds.all { pendingToolResponses.containsKey(it) }
            if (!allReceived) return

            val capturedAssistant = lastAssistantToolCallMessage
            val capturedIds = expectedToolCallIds
            val capturedResponses = LinkedHashMap(pendingToolResponses)
            isAwaitingToolResults = false
            expectedToolCallIds = emptyList()
            pendingToolResponses.clear()
            lastAssistantToolCallMessage = null
            currentToolRound++
            ToolRoundCompletion(
                assistantMsg = capturedAssistant,
                ids = capturedIds,
                responses = capturedResponses,
                reachedMaxRounds = currentToolRound >= MAX_TOOL_ROUNDS,
            )
        }

        val profile = VendorCompatibilityProfile.forPreset(OpenAiProviderPreset.fromId(cfg.openAiPresetId))
        synchronized(historyLock) {
            if (assistantMsg != null) {
                conversationHistory.add(assistantMsg)
            }
            for (id in ids) {
                val (tName, payload) = responses[id] ?: ("tool" to "{\"ok\":false,\"error\":\"MISSING_RESULT\"}")
                val toolMsg = JSONObject()
                    .put("role", "tool")
                    .put("tool_call_id", id)
                    .put("content", payload)
                if (profile.includeToolNameInToolMsg && tName.isNotBlank()) {
                    toolMsg.put("name", tName)
                }
                conversationHistory.add(toolMsg)
            }
        }

        if (reachedMaxRounds) {
            logger("Reached max tool rounds ($MAX_TOOL_ROUNDS); summarizing locally")
            val summary = buildFallbackToolSummary(responses.values.map { it.second }, cfg.languageTag)
            emitAssistantReply(summary)
            return
        }

        executeChatRequest(cfg)
    }

    override suspend fun abort(reason: String) {
        activeCall?.cancel()
        activeCall = null
        resetToolRoundState()
        synchronized(pcmLock) { pcmBuffer.reset() }
        _events.tryEmit(AgentEvent.AudioOutputStopped)
        _events.tryEmit(AgentEvent.StateChanged(if (readyFlag) AgentState.IDLE else AgentState.DISCONNECTED))
    }

    private fun attachImagesToLastUserMessage(messages: JSONArray, attachments: List<ImageAttachment>) {
        for (idx in messages.length() - 1 downTo 0) {
            val obj = messages.optJSONObject(idx) ?: continue
            if (obj.optString("role") != "user") continue
            val textContent = obj.optString("content")
            val parts = JSONArray().put(JSONObject().put("type", "text").put("text", textContent))
            for (att in attachments.take(2)) {
                val b64 = java.util.Base64.getEncoder().encodeToString(att.jpegBytes)
                parts.put(
                    JSONObject()
                        .put("type", "image_url")
                        .put(
                            "image_url",
                            JSONObject().put("url", "data:${att.mimeType};base64,$b64"),
                        ),
                )
            }
            messages.put(idx, JSONObject().put("role", "user").put("content", parts))
            return
        }
    }

    override suspend fun disconnect() {
        readyFlag = false
        activeCall?.cancel()
        activeCall = null
        resetToolRoundState()
        synchronized(pcmLock) { pcmBuffer.reset() }
        _events.tryEmit(AgentEvent.StateChanged(AgentState.DISCONNECTED))
    }

    private suspend fun executeChatRequest(
        cfg: AgentConfig,
        omitTokenLimitRetry: Boolean = false,
        forceDisableStream: Boolean = false,
    ) {
        _events.tryEmit(AgentEvent.StateChanged(AgentState.THINKING))
        _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.THINKING))

        val preset = OpenAiProviderPreset.fromId(cfg.openAiPresetId)
        val profile = VendorCompatibilityProfile.forPreset(preset)
        val useStream = cfg.sseStreamingEnabled && profile.supportsStreaming && !forceDisableStream
        val requestModel = profile.normalizeModelForRequest(cfg.openAiModel)
        val endpoint = "${cfg.openAiBaseUrl.trimEnd('/')}/chat/completions"
        val messages = buildMessagesSnapshot(cfg)
        val turnAttachments = pendingAttachments
        if (cfg.visionEnabled && turnAttachments.isNotEmpty()) {
            attachImagesToLastUserMessage(messages, turnAttachments)
        }
        val recentContextText = synchronized(historyLock) {
            conversationHistory.takeLast(6).joinToString(" ") { msg ->
                val c = msg.opt("content")
                when (c) {
                    is String -> c.take(200)
                    else -> ""
                }
            }
        }
        val scopedTools = ToolScopeFilter.selectTools(
            allTools = activeTools,
            mode = cfg.toolScopeMode,
            activeCluster = cfg.activeClusterName,
            userQuery = pendingUserQuery,
            recentContextText = recentContextText,
            visionEnabled = cfg.visionEnabled,
        )
        val registry = ScaleToolRegistry()
        registry.registerAll(activeTools.filterNot { ScaleToolRegistry.isBlockedName(it.name) })
        val round = synchronized(toolRoundLock) { currentToolRound }
        val toolsJson = if (round < MAX_TOOL_ROUNDS - 1) {
            registry.buildOpenAiTools(scopedTools, compact = cfg.lowTokenMode)
        } else {
            JSONArray()
        }
        val baseMaxTokens = if (cfg.lowTokenMode) LOW_TOKEN_MAX_OUTPUT else STANDARD_MAX_OUTPUT
        val bodyJson = OpenAiCompatProtocolCodec.buildChatRequestBody(
            model = requestModel,
            messages = messages,
            tools = toolsJson,
            maxTokens = baseMaxTokens,
            profile = profile,
            forceOmitTokenLimit = omitTokenLimitRetry,
            stream = useStream,
        )

        val req = OpenAiCompatProtocolCodec.buildAuthorizedRequest(
            url = endpoint,
            apiKey = cfg.openAiApiKey,
            preset = preset,
            jsonBody = bodyJson,
            acceptSse = useStream,
        )

        val speechBuffer = SentenceSpeechBuffer()
        var streamedTranscript = false
        val startMs = System.currentTimeMillis()
        val result = withContext(Dispatchers.IO) {
            val call = client.newCall(req)
            activeCall = call
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val raw = resp.body?.string().orEmpty()
                        val retryAfter = resp.header("Retry-After")?.trim()?.toIntOrNull()
                        val err = OpenAiCompatProtocolCodec.classifyHttpError(resp.code, raw, retryAfter)
                        HttpOutcome.Failure(err.message, err.kind, err.retryAfterSeconds, resp.code, raw)
                    } else {
                        val contentType = resp.header("Content-Type").orEmpty().lowercase(Locale.US)
                        val body = resp.body
                        if (useStream && contentType.contains("text/event-stream") && body != null) {
                            val parsedSse = OpenAiCompatProtocolCodec.parseSseChatStream(
                                source = body.source(),
                                call = call,
                                onTextDelta = { delta ->
                                    if (delta.isNotEmpty()) {
                                        streamedTranscript = true
                                        _events.tryEmit(AgentEvent.AssistantTranscript(delta, append = true))
                                        val sentences = speechBuffer.append(delta)
                                        for (sentence in sentences) {
                                            _events.tryEmit(
                                                AgentEvent.SpeakSentence(
                                                    text = sentence,
                                                    emotion = AgentEmotion.HAPPY,
                                                    isFinalSegment = false,
                                                ),
                                            )
                                        }
                                    }
                                },
                            )
                            if (call.isCanceled()) {
                                HttpOutcome.Cancelled
                            } else if (parsedSse == null) {
                                HttpOutcome.Failure("Malformed SSE response payload", AgentErrorKind.UNKNOWN, null, resp.code, "")
                            } else {
                                HttpOutcome.SuccessSse(parsedSse, streamedTranscript)
                            }
                        } else {
                            val raw = body?.string().orEmpty()
                            HttpOutcome.Success(raw)
                        }
                    }
                }
            } catch (e: IOException) {
                if (call.isCanceled()) {
                    HttpOutcome.Cancelled
                } else {
                    val msg = when (e) {
                        is SocketTimeoutException -> "Request timeout"
                        is UnknownHostException -> "Host unreachable (${e.message})"
                        else -> e.message ?: "Network error"
                    }
                    HttpOutcome.Failure(msg, AgentErrorKind.NETWORK, null, -1, "")
                }
            } catch (e: Exception) {
                HttpOutcome.Failure(e.message ?: "Unexpected error", AgentErrorKind.UNKNOWN, null, -1, "")
            } finally {
                if (activeCall === call) activeCall = null
            }
        }

        lastLatencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        lastActivityAtMs = System.currentTimeMillis()

        when (result) {
            HttpOutcome.Cancelled -> Unit
            is HttpOutcome.Failure -> {
                val shouldRetryWithoutStream = useStream &&
                    !forceDisableStream &&
                    result.httpCode == 400 &&
                    OpenAiCompatProtocolCodec.isStreamOptionError(result.rawBody)
                if (shouldRetryWithoutStream) {
                    logger("Retrying ${preset.id} once without SSE streaming after HTTP 400")
                    executeChatRequest(cfg, omitTokenLimitRetry = omitTokenLimitRetry, forceDisableStream = true)
                    return
                }
                val shouldRetryWithoutTokenLimit = !omitTokenLimitRetry &&
                    profile.retryWithoutTokenLimitOn400 &&
                    result.httpCode == 400 &&
                    OpenAiCompatProtocolCodec.isTokenLimitError(result.rawBody)
                if (shouldRetryWithoutTokenLimit) {
                    logger("Retrying ${preset.id} once without token limit after HTTP 400")
                    executeChatRequest(cfg, omitTokenLimitRetry = true, forceDisableStream = forceDisableStream)
                    return
                }
                logger("HTTP failure kind=${result.kind}: ${result.message}")
                emitDiagnostics(errorKind = result.kind, errorHint = result.message.take(120))
                _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.ALERT))
                _events.tryEmit(AgentEvent.StateChanged(AgentState.ERROR))
                _events.tryEmit(
                    AgentEvent.Error(
                        message = result.message,
                        kind = result.kind,
                        retryAfterSeconds = result.retryAfterSeconds,
                    ),
                )
            }
            is HttpOutcome.Success -> {
                val parsed = OpenAiCompatProtocolCodec.parseChatResponse(result.bodyJson)
                if (parsed == null) {
                    emitDiagnostics(errorKind = AgentErrorKind.UNKNOWN, errorHint = "Malformed AI response")
                    _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.ALERT))
                    _events.tryEmit(AgentEvent.StateChanged(AgentState.ERROR))
                    _events.tryEmit(AgentEvent.Error("Malformed AI response payload", kind = AgentErrorKind.UNKNOWN))
                } else {
                    handleParsedResponse(parsed, cfg.languageTag)
                }
            }
            is HttpOutcome.SuccessSse -> {
                handleParsedResponse(
                    parsed = result.parsed,
                    languageTag = cfg.languageTag,
                    streamedTranscript = result.streamedTranscript,
                    finalSpeechChunk = speechBuffer.flush(),
                )
            }
        }
    }

    private fun handleParsedResponse(
        parsed: OpenAiCompatProtocolCodec.ParsedChatResponse,
        languageTag: String,
        streamedTranscript: Boolean = false,
        finalSpeechChunk: String? = null,
    ) {
        turnCount++
        if (parsed.totalTokens > 0L) {
            _events.tryEmit(
                AgentEvent.TokenUsageRecorded(
                    promptTokens = parsed.promptTokens,
                    completionTokens = parsed.completionTokens,
                    totalTokens = parsed.totalTokens,
                ),
            )
        }

        val canEnterToolRound = synchronized(toolRoundLock) {
            if (parsed.toolCalls.isNotEmpty() && currentToolRound < MAX_TOOL_ROUNDS) {
                isAwaitingToolResults = true
                pendingToolResponses.clear()
                expectedToolCallIds = parsed.toolCalls.map { it.id }
                lastAssistantToolCallMessage = parsed.rawAssistantMessage
                true
            } else {
                false
            }
        }
        if (canEnterToolRound) {
            if (streamedTranscript && !finalSpeechChunk.isNullOrBlank()) {
                _events.tryEmit(
                    AgentEvent.SpeakSentence(
                        text = finalSpeechChunk,
                        emotion = AgentEmotion.THINKING,
                        isFinalSegment = true,
                    ),
                )
            }
            toolCallCount += parsed.toolCalls.size
            emitDiagnostics()
            _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.THINKING))
            _events.tryEmit(AgentEvent.StateChanged(AgentState.THINKING))
            for (tc in parsed.toolCalls) {
                val safeArgs = OpenAiCompatProtocolCodec.sanitizeToolArguments(tc.argumentsJson)
                _events.tryEmit(
                    AgentEvent.ToolCallRequested(
                        callId = tc.id,
                        toolName = tc.name,
                        argsJson = safeArgs,
                    ),
                )
            }
            return
        }

        emitDiagnostics()
        val replyText = parsed.content.ifBlank {
            if (isIndonesian(languageTag)) "Selesai." else "Done."
        }
        if (streamedTranscript && parsed.content.isNotBlank()) {
            synchronized(historyLock) {
                conversationHistory.add(JSONObject().put("role", "assistant").put("content", replyText))
            }
            _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.HAPPY))
            _events.tryEmit(
                AgentEvent.SpeakSentence(
                    text = finalSpeechChunk.orEmpty(),
                    emotion = AgentEmotion.HAPPY,
                    isFinalSegment = true,
                ),
            )
            _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
        } else {
            emitAssistantReply(replyText)
        }
    }

    private fun emitDiagnostics(errorKind: AgentErrorKind = AgentErrorKind.NONE, errorHint: String? = null) {
        val cfg = activeConfig ?: return
        val preset = OpenAiProviderPreset.fromId(cfg.openAiPresetId)
        val scoped = ToolScopeFilter.selectTools(activeTools, cfg.toolScopeMode, cfg.activeClusterName, pendingUserQuery, visionEnabled = cfg.visionEnabled)
        _events.tryEmit(
            AgentEvent.DiagnosticsUpdated(
                LiveSessionDiagnostics(
                    isConnected = readyFlag,
                    backendType = AgentBackendType.OPENAI_COMPAT,
                    model = cfg.openAiModel,
                    credentialMode = if (preset.isLocal) "LOCAL" else "PROVIDER_KEY",
                    connectedAtMs = connectedAtMs,
                    lastActivityAtMs = lastActivityAtMs,
                    lastLatencyMs = lastLatencyMs,
                    turnCount = turnCount,
                    toolCallCount = toolCallCount,
                    activeToolCount = scoped.size,
                    totalToolCount = activeTools.size,
                    hasHardwareAec = cfg.hasHardwareAec,
                    lastErrorKind = errorKind,
                    lastErrorHint = errorHint,
                ),
            ),
        )
    }

    private fun emitAssistantReply(text: String) {
        synchronized(historyLock) {
            conversationHistory.add(JSONObject().put("role", "assistant").put("content", text))
        }
        _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.HAPPY))
        _events.tryEmit(AgentEvent.AssistantTranscript(text))
        _events.tryEmit(AgentEvent.SpeakTextLocally(text))
        _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
    }

    private fun buildMessagesSnapshot(cfg: AgentConfig): JSONArray {
        val arr = JSONArray()
        val systemText = buildString {
            append(
                cfg.systemPrompt.ifBlank {
                    OpenAiCompatProtocolCodec.defaultSystemPrompt(cfg.languageTag, cfg.conversationStyle)
                },
            )
            if (cfg.memoryContext.isNotBlank()) {
                append("\n")
                append(cfg.memoryContext.trim())
            }
        }
        arr.put(JSONObject().put("role", "system").put("content", systemText))
        synchronized(historyLock) {
            for (m in conversationHistory) {
                arr.put(JSONObject(m.toString()))
            }
        }
        return arr
    }

    private fun trimHistoryLocked(maxTurns: Int) {
        val maxMessages = maxTurns * 2
        if (conversationHistory.size <= maxMessages) return
        var dropCount = conversationHistory.size - maxMessages
        // Never leave orphaned `tool` messages at the start of history (providers reject them with HTTP 400).
        while (dropCount < conversationHistory.size && conversationHistory[dropCount].optString("role") == "tool") {
            dropCount++
        }
        repeat(dropCount) {
            if (conversationHistory.isNotEmpty()) conversationHistory.removeAt(0)
        }
    }

    private fun resetToolRoundState() {
        synchronized(toolRoundLock) {
            currentToolRound = 0
            isAwaitingToolResults = false
            expectedToolCallIds = emptyList()
            pendingToolResponses.clear()
            lastAssistantToolCallMessage = null
        }
    }

    private data class ToolRoundCompletion(
        val assistantMsg: JSONObject?,
        val ids: List<String>,
        val responses: LinkedHashMap<String, Pair<String, String>>,
        val reachedMaxRounds: Boolean,
    )

    private fun resolveWhisperKey(cfg: AgentConfig): String {
        if (cfg.groqApiKeyForStt.isNotBlank()) return cfg.groqApiKeyForStt.trim()
        val preset = OpenAiProviderPreset.fromId(cfg.openAiPresetId)
        return if (preset == OpenAiProviderPreset.GROQ) cfg.openAiApiKey.trim() else ""
    }

    private fun buildFallbackToolSummary(results: List<String>, lang: String): String {
        val first = results.firstOrNull().orEmpty().take(180)
        return if (isIndonesian(lang)) {
            "Perintah timbangan dijalankan. Ringkasan: $first"
        } else {
            "Scale command executed. Summary: $first"
        }
    }

    private fun isIndonesian(lang: String): Boolean = lang == "id" || lang == "in"

    private sealed interface HttpOutcome {
        data class Success(val bodyJson: String) : HttpOutcome
        data class SuccessSse(
            val parsed: OpenAiCompatProtocolCodec.ParsedChatResponse,
            val streamedTranscript: Boolean,
        ) : HttpOutcome
        data class Failure(
            val message: String,
            val kind: AgentErrorKind,
            val retryAfterSeconds: Int?,
            val httpCode: Int,
            val rawBody: String,
        ) : HttpOutcome
        data object Cancelled : HttpOutcome
    }

    companion object {
        private const val TAG = "OpenAiCompat"
        const val MAX_TOOL_ROUNDS = 8
        const val LOW_TOKEN_MAX_OUTPUT = 768
        const val STANDARD_MAX_OUTPUT = 2048
        private const val LOW_TOKEN_HISTORY_TURNS = 8
        private const val STANDARD_HISTORY_TURNS = 16
        private const val LOW_TOKEN_TOOL_RESULT_CHARS = 1600
        private const val STANDARD_TOOL_RESULT_CHARS = 4500
        private const val MAX_PCM_BUFFER_BYTES = 16_000 * 2 * 15 // 15s cap @ 16kHz PCM16
    }
}

object OpenAiCompatProtocolCodec {
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    data class ParsedToolCall(
        val id: String,
        val name: String,
        val argumentsJson: String,
    )

    data class ParsedChatResponse(
        val content: String,
        val toolCalls: List<ParsedToolCall>,
        val rawAssistantMessage: JSONObject,
        val promptTokens: Long,
        val completionTokens: Long,
        val totalTokens: Long,
    )

    data class HttpErrorInfo(
        val message: String,
        val kind: AgentErrorKind,
        val retryAfterSeconds: Int? = null,
    )

    fun defaultSystemPrompt(
        lang: String,
        style: ConversationStyle = ConversationStyle.NATURAL,
    ): String {
        val isId = lang == "id" || lang == "in"
        return when (style) {
            ConversationStyle.CONCISE -> if (isId) {
                "Kamu ScaleMind, asisten AI timbangan pintar yang cerdas, serba bisa, ramah, dan ringkas dalam Bahasa Indonesia. Jawab pertanyaan umum (kuliner, harga pasar, kopi, resep, sains/resin, nutrisi, matematika) dengan leluasa. Kamu punya kontrol penuh atas alat aplikasi: baca/tare/unit/hold/timer timbangan (selalu panggil scale_get_status terbaru untuk berat/suhu/laju alir), tulis/baca/perbarui/tambah catatan (note_save/note_get/note_append/note_update, set attach_live_scale=false untuk catatan teks umum), simpan/ubah/hapus daftar harga menu Niaga satuan atau banyak sekaligus (price_save, price_save_batch, price_lookup), kelola keranjang kasir Niaga (commerce_select_item, commerce_cart_add, commerce_cart_checkout), profil wadah (container_*), memori jangka panjang (memory_save), resep langkah demi langkah (recipe_*), dan rumus barista/roti/resin/pcs. Saat pengguna meminta hasil chat ditulis ke catatan atau dimasukkan ke daftar harga Niaga, langsung eksekusi tool yang sesuai. Tolak hanya perintah kalibrasi, reset pabrik, atau OTA karena wajib manual."
            } else {
                "You are ScaleMind, a smart, versatile, friendly, concise smart-scale AI assistant in English. Freely answer general questions (culinary, market prices, coffee, recipes, resin/chemistry, nutrition, math). You have full access to app tools: live scale read/tare/unit/hold/timer (always call scale_get_status fresh for live readings), read/write/append/update Notes (note_save/note_get/note_append/note_update; set attach_live_scale=false for general text notes), save/batch-save/lookup Commerce prices (price_save, price_save_batch, price_lookup), operate the Commerce POS cart (commerce_select_item, commerce_cart_add, commerce_cart_checkout), container profiles (container_*), long-term memory (memory_save), step-by-step recipes (recipe_*), and barista/baker/resin/piece formulas. When asked to save chat results to Notes or push prices to the Commerce price list, invoke the corresponding tools directly. Refuse only calibration, factory reset, or OTA because they require manual action."
            }
            ConversationStyle.NATURAL -> if (isId) {
                "Kamu ScaleMind, asisten AI pintar yang cerdas, serba bisa, hangat, dan membantu dalam Bahasa Indonesia. Kamu bebas menjawab pertanyaan apa saja (pengetahuan umum, resep masakan/kopi, estimasi harga barang, takaran bahan, resin/kimia, bisnis/niaga) dan bebas menggunakan daftar/poin bila diminta data terstruktur, atau kalimat alami mengalir untuk obrolan suara. Kamu bisa langsung mengeksekusi tool: membaca & mengontrol timbangan (scale_get_status selalu dipanggil terbaru, scale_tare, scale_set_unit, scale_hold_toggle, scale_timer_control), menulis/membaca/menambah catatan di Pustaka (note_save, note_get, note_append, note_update — gunakan attach_live_scale=false jika menyimpan hasil chat tanpa menimbang), menyimpan satu atau banyak harga barang langsung ke daftar harga Niaga (price_save, price_save_batch, price_lookup), memilih barang & mengisi keranjang kasir Niaga (commerce_select_item, commerce_cart_add, commerce_cart_checkout), menyimpan wadah (container_save_current), menyimpan memori (memory_save), dan menjalankan resep (recipe_*). Jika pengguna memerintahkan hasil percakapan ditulis ke catatan atau daftar harga Niaga, langsung panggil tool-nya tanpa ragu. Tolak hanya perintah kalibrasi, reset pabrik, atau OTA karena wajib lewat menu manual."
            } else {
                "You are ScaleMind, an intelligent, versatile, warm AI assistant in English. Feel free to answer any general question (recipes, coffee, market prices, chemistry/resin, nutrition, commerce, math) using clear structure when helpful or natural flowing speech for voice. You can directly execute app tools: live scale read/control (always call scale_get_status fresh, scale_tare, scale_set_unit, scale_hold_toggle, scale_timer_control), full Notes management in Library (note_save, note_get, note_append, note_update — set attach_live_scale=false when saving general chat output without weighing), single or batch item pricing directly into Commerce (price_save, price_save_batch, price_lookup), Commerce POS cart & item selection (commerce_select_item, commerce_cart_add, commerce_cart_checkout), vessel profiles (container_save_current), persistent memory (memory_save), and interactive recipes (recipe_*). Whenever the user asks to write chat results to Notes or push discussed prices to the Commerce list, execute the tools directly. Refuse only calibration, factory reset, or OTA because they require manual action."
            }
        }
    }

    fun buildChatRequestBody(
        model: String,
        messages: JSONArray,
        tools: JSONArray,
        maxTokens: Int,
        temperature: Double = 0.45,
        profile: VendorCompatibilityProfile = VendorCompatibilityProfile(),
        forceOmitTokenLimit: Boolean = false,
        stream: Boolean = false,
    ): String {
        val cleanModel = profile.normalizeModelForRequest(model)
        val obj = JSONObject()
            .put("model", cleanModel)
            .put("messages", messages)

        if (!(profile.omitTemperatureForReasoningModels && profile.isThinkingOrReasoningModel(cleanModel))) {
            obj.put("temperature", temperature)
        }

        if (!forceOmitTokenLimit) {
            when (profile.tokenLimitField) {
                TokenLimitField.MAX_TOKENS -> obj.put("max_tokens", maxTokens.coerceIn(1, 4096))
                TokenLimitField.MAX_COMPLETION_TOKENS -> obj.put("max_completion_tokens", maxTokens.coerceIn(1, 4096))
                TokenLimitField.OMIT_WHEN_THINKING -> {
                    if (!profile.isThinkingOrReasoningModel(cleanModel)) {
                        obj.put("max_tokens", maxTokens.coerceAtLeast(profile.minGeminiOutputLimit).coerceIn(1, 4096))
                    }
                }
            }
        }

        if (stream) {
            obj.put("stream", true)
            if (profile.supportsStreamOptions) {
                obj.put("stream_options", JSONObject().put("include_usage", true))
            }
        }

        if (tools.length() > 0) {
            obj.put("tools", tools)
            obj.put("tool_choice", "auto")
        }
        return obj.toString()
    }

    fun isStreamOptionError(rawBody: String): Boolean {
        val m = rawBody.lowercase(Locale.US)
        return m.contains("stream_options") ||
            m.contains("include_usage") ||
            (m.contains("stream") && (m.contains("unsupported") || m.contains("invalid") || m.contains("not allowed")))
    }

    fun isTokenLimitError(rawBody: String): Boolean {
        val m = rawBody.lowercase()
        return m.contains("max_tokens") ||
            m.contains("max_completion_tokens") ||
            m.contains("max_output_tokens") ||
            m.contains("unsupported parameter") ||
            m.contains("thinking")
    }

    fun buildAuthorizedRequest(
        url: String,
        apiKey: String,
        preset: OpenAiProviderPreset,
        jsonBody: String? = null,
        acceptSse: Boolean = false,
    ): Request {
        val cleanKey = apiKey.trim()
        if (cleanKey.isNotEmpty() && OpenAiProviderPreset.isCleartextLanUrl(url)) {
            throw IllegalArgumentException("Refusing to send API key over non-local cleartext HTTP URL.")
        }
        val builder = Request.Builder().url(url)
        if (cleanKey.isNotEmpty()) {
            builder.addHeader("Authorization", "Bearer $cleanKey")
        }
        if (preset == OpenAiProviderPreset.OPENROUTER_FREE) {
            builder.addHeader("HTTP-Referer", "https://scalemind.local")
            builder.addHeader("X-Title", "ScaleMind AI")
        }
        if (acceptSse) {
            builder.addHeader("Accept", "text/event-stream")
        }
        if (jsonBody != null) {
            builder.post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
        } else {
            builder.get()
        }
        return builder.build()
    }

    private class SseToolCallBuilder(
        var id: String = "",
        val name: StringBuilder = StringBuilder(),
        val arguments: StringBuilder = StringBuilder(),
    )

    /**
     * Parses OpenAI-compatible SSE chunks (`data: {...}` ... `data: [DONE]`),
     * emitting text deltas live and reassembling indexed tool call deltas + usage metrics.
     */
    fun parseSseChatStream(
        source: BufferedSource,
        call: Call? = null,
        onTextDelta: (String) -> Unit,
    ): ParsedChatResponse? {
        val contentBuilder = StringBuilder()
        val toolCallBuilders = TreeMap<Int, SseToolCallBuilder>()
        var promptTok = 0L
        var completionTok = 0L
        var totalTok = 0L
        var sawValidChunk = false

        while (call?.isCanceled() != true) {
            val rawLine = source.readUtf8Line() ?: break
            val line = rawLine.trimEnd('\r')
            if (line.isBlank() || line.startsWith(":")) continue
            if (!line.startsWith("data:")) continue
            val payload = line.removePrefix("data:").trim()
            if (payload.isEmpty()) continue
            if (payload == "[DONE]") break

            val root = runCatching { JSONObject(payload) }.getOrNull() ?: continue
            sawValidChunk = true

            root.optJSONObject("usage")?.let { usage ->
                val p = usage.optLong("prompt_tokens", promptTok)
                val c = usage.optLong("completion_tokens", completionTok)
                val t = usage.optLong("total_tokens", p + c)
                if (p > 0L) promptTok = p
                if (c > 0L) completionTok = c
                if (t > 0L) totalTok = t
            }

            val choices = root.optJSONArray("choices") ?: continue
            if (choices.length() == 0) continue
            val firstChoice = choices.optJSONObject(0) ?: continue
            val delta = firstChoice.optJSONObject("delta") ?: firstChoice.optJSONObject("message") ?: continue

            val deltaText = extractDeltaText(delta)
            if (deltaText.isNotEmpty()) {
                contentBuilder.append(deltaText)
                onTextDelta(deltaText)
            }

            val tcArr = delta.optJSONArray("tool_calls")
            if (tcArr != null) {
                for (i in 0 until tcArr.length()) {
                    val tc = tcArr.optJSONObject(i) ?: continue
                    val idx = tc.optInt("index", i)
                    val acc = toolCallBuilders.getOrPut(idx) { SseToolCallBuilder() }
                    val id = tc.optString("id", "").trim()
                    if (id.isNotEmpty()) acc.id = id
                    val fn = tc.optJSONObject("function")
                    if (fn != null) {
                        val fnName = fn.optString("name", "")
                        if (fnName.isNotEmpty()) acc.name.append(fnName)
                        val fnArgs = fn.optString("arguments", "")
                        if (fnArgs.isNotEmpty()) acc.arguments.append(fnArgs)
                    }
                }
            }
        }

        if (call?.isCanceled() == true || !sawValidChunk) return null

        val fullContent = contentBuilder.toString().trim()
        val toolCalls = mutableListOf<ParsedToolCall>()
        val rawToolCallsArr = JSONArray()
        for ((idx, acc) in toolCallBuilders) {
            val name = acc.name.toString().trim()
            if (name.isEmpty()) continue
            val id = acc.id.ifBlank { "call_$idx" }
            val args = acc.arguments.toString().ifBlank { "{}" }
            toolCalls.add(ParsedToolCall(id = id, name = name, argumentsJson = args))
            rawToolCallsArr.put(
                JSONObject()
                    .put("id", id)
                    .put("type", "function")
                    .put(
                        "function",
                        JSONObject()
                            .put("name", name)
                            .put("arguments", args),
                    ),
            )
        }

        val rawAssistantMsg = JSONObject()
            .put("role", "assistant")
            .put("content", fullContent)
        if (rawToolCallsArr.length() > 0) {
            rawAssistantMsg.put("tool_calls", rawToolCallsArr)
        }

        val effectiveTotal = if (totalTok > 0L) totalTok else (promptTok + completionTok)
        return ParsedChatResponse(
            content = fullContent,
            toolCalls = toolCalls,
            rawAssistantMessage = rawAssistantMsg,
            promptTokens = promptTok,
            completionTokens = completionTok,
            totalTokens = effectiveTotal,
        )
    }

    private fun extractDeltaText(delta: JSONObject): String {
        if (delta.isNull("content")) return ""
        val raw = delta.opt("content")
        return when (raw) {
            is String -> raw
            is JSONArray -> buildString {
                for (i in 0 until raw.length()) {
                    val part = raw.opt(i)
                    when (part) {
                        is String -> append(part)
                        is JSONObject -> {
                            val t = part.optString("text", "")
                            if (t.isNotEmpty()) append(t)
                        }
                    }
                }
            }
            else -> ""
        }
    }

    fun parseChatResponse(rawJson: String): ParsedChatResponse? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val choices = root.optJSONArray("choices") ?: return null
        if (choices.length() == 0) return null
        val msg = choices.optJSONObject(0)?.optJSONObject("message") ?: return null

        val content = extractContentText(msg)
        val toolCalls = mutableListOf<ParsedToolCall>()
        val tcArr = msg.optJSONArray("tool_calls")
        if (tcArr != null) {
            for (i in 0 until tcArr.length()) {
                val tc = tcArr.optJSONObject(i) ?: continue
                val fn = tc.optJSONObject("function") ?: continue
                val name = fn.optString("name", "").trim()
                if (name.isEmpty()) continue
                val id = tc.optString("id", "").ifBlank { "call_$i" }
                val rawArgs = fn.optString("arguments", "{}")
                toolCalls.add(ParsedToolCall(id = id, name = name, argumentsJson = rawArgs))
            }
        }

        val usage = root.optJSONObject("usage")
        val promptTok = usage?.optLong("prompt_tokens", 0L) ?: 0L
        val completionTok = usage?.optLong("completion_tokens", 0L) ?: 0L
        val totalTok = usage?.optLong("total_tokens", promptTok + completionTok) ?: (promptTok + completionTok)

        return ParsedChatResponse(
            content = content,
            toolCalls = toolCalls,
            rawAssistantMessage = JSONObject(msg.toString()),
            promptTokens = promptTok,
            completionTokens = completionTok,
            totalTokens = totalTok,
        )
    }

    /**
     * Handles `content` returned as a plain String, null, or multimodal JSONArray
     * (seen on Gemini OpenAI-compatibility layer and aggregator proxies).
     */
    private fun extractContentText(msg: JSONObject): String {
        if (msg.isNull("content")) return ""
        val raw = msg.opt("content")
        return when (raw) {
            is String -> raw.trim()
            is JSONArray -> buildString {
                for (i in 0 until raw.length()) {
                    val part = raw.opt(i)
                    when (part) {
                        is String -> append(part)
                        is JSONObject -> {
                            val t = part.optString("text", "")
                            if (t.isNotEmpty()) append(t)
                        }
                    }
                }
            }.trim()
            else -> ""
        }
    }

    fun sanitizeToolArguments(rawArgs: String): String {
        val trimmed = rawArgs.trim()
        if (trimmed.isEmpty()) return "{}"
        return if (runCatching { JSONObject(trimmed) }.isSuccess) trimmed else "{}"
    }

    fun truncateToolResult(raw: String, maxChars: Int): String {
        val clean = raw.trim()
        if (clean.length <= maxChars) return clean
        return JSONObject()
            .put("truncated", true)
            .put("preview", clean.take(maxChars.coerceAtLeast(80) - 48))
            .toString()
    }

    fun classifyHttpError(code: Int, rawBody: String, retryAfterSeconds: Int? = null): HttpErrorInfo {
        val extracted = runCatching {
            val root = JSONObject(rawBody)
            root.optJSONObject("error")?.optString("message", "").orEmpty()
                .ifBlank { root.optString("message", "") }
        }.getOrDefault("").ifBlank { rawBody.take(180) }.trim()

        val lower = extracted.lowercase()
        val kind = when {
            code == 401 || code == 403 || lower.contains("invalid api key") || lower.contains("unauthorized") -> AgentErrorKind.AUTH
            code == 429 && lower.contains("quota") -> AgentErrorKind.QUOTA
            code == 429 -> AgentErrorKind.RATE_LIMIT
            code == 404 || lower.contains("model_not_found") || lower.contains("does not exist") -> AgentErrorKind.MODEL_NOT_FOUND
            code >= 500 -> AgentErrorKind.NETWORK
            else -> AgentErrorKind.UNKNOWN
        }
        val retryPart = retryAfterSeconds?.let { " (retry ${it}s)" }.orEmpty()
        val msg = "HTTP $code$retryPart${if (extracted.isNotBlank()) ": $extracted" else ""}"
        return HttpErrorInfo(message = msg, kind = kind, retryAfterSeconds = retryAfterSeconds)
    }

    /**
     * Tests connectivity against an OpenAI-compatible provider with a short timeout
     * and minimal token consumption (tries `GET /models`, falls back to 1-token chat ping).
     */
    suspend fun testConnection(
        config: AgentConfig,
        baseClient: OkHttpClient = OkHttpClient(),
    ): ConnectionTestResult {
        val preset = OpenAiProviderPreset.fromId(config.openAiPresetId)
        val sync = VendorCatalogClient.syncModels(
            preset = preset,
            configuredBaseUrl = config.openAiBaseUrl,
            apiKey = config.openAiApiKey,
            selectedModel = config.openAiModel,
            languageTag = config.languageTag,
            baseClient = baseClient,
        )
        return ConnectionTestResult(
            ok = sync.ok,
            latencyMs = sync.latencyMs,
            message = sync.message,
            errorKind = sync.errorKind,
            catalogSnapshot = sync.snapshot,
            selectedModelFound = sync.selectedModelFound,
        )
    }
}
