package com.scalemind.core.ai.session

import android.content.Context
import android.speech.tts.TextToSpeech
import com.scalemind.core.ai.audio.AudioPipelineManager
import com.scalemind.core.ai.backend.GeminiLiveBackend
import com.scalemind.core.ai.backend.OfflineCommandBackend
import com.scalemind.core.ai.backend.XiaozhiWebSocketBackend
import com.scalemind.core.ai.contract.AgentBackend
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentConfig
import com.scalemind.core.ai.contract.AgentEmotion
import com.scalemind.core.ai.contract.AgentEvent
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.ListenMode
import com.scalemind.core.ai.contract.PendingToolConfirmation
import com.scalemind.core.ai.contract.TranscriptEntry
import com.scalemind.core.ai.mcp.ScaleToolRegistry
import com.scalemind.core.ai.mcp.ToolExecutionOutcome
import com.scalemind.core.ui.i18n.DynamicLocaleManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

class AgentSessionController(
    context: Context,
    val toolRegistry: ScaleToolRegistry = ScaleToolRegistry(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val onPersistMessage: (suspend (TranscriptEntry) -> Unit)? = null,
) {
    private val appContext = context.applicationContext
    val audioPipeline = AudioPipelineManager(scope)

    private var activeBackend: AgentBackend? = null
    private var eventJob: Job? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val msgIdGen = AtomicLong(1L)
    private var lastThermalAlertMs = 0L

    private val _state = MutableStateFlow(AgentState.DISCONNECTED)
    val state: StateFlow<AgentState> = _state.asStateFlow()

    private val _emotion = MutableStateFlow(AgentEmotion.NEUTRAL)
    val emotion: StateFlow<AgentEmotion> = _emotion.asStateFlow()

    private val _backendType = MutableStateFlow(AgentBackendType.OFFLINE_LOCAL)
    val backendType: StateFlow<AgentBackendType> = _backendType.asStateFlow()

    private val _transcript = MutableStateFlow<List<TranscriptEntry>>(emptyList())
    val transcript: StateFlow<List<TranscriptEntry>> = _transcript.asStateFlow()

    private val _pendingConfirmation = MutableStateFlow<PendingToolConfirmation?>(null)
    val pendingConfirmation: StateFlow<PendingToolConfirmation?> = _pendingConfirmation.asStateFlow()

    private val _isMicCapturing = MutableStateFlow(false)
    val isMicCapturing: StateFlow<Boolean> = _isMicCapturing.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    var ttsReadoutEnabled: Boolean = true
    var bargeInEnabled: Boolean = true

    init {
        runCatching {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    DynamicLocaleManager.syncTextToSpeechLocale(tts)
                }
            }
        }
    }

    fun syncLanguage() {
        if (ttsReady) {
            DynamicLocaleManager.syncTextToSpeechLocale(tts)
        }
    }

    fun connect(config: AgentConfig) {
        scope.launch {
            disconnect()
            _lastError.value = null
            _backendType.value = config.backendType
            val backend: AgentBackend = when (config.backendType) {
                AgentBackendType.OFFLINE_LOCAL -> OfflineCommandBackend()
                AgentBackendType.XIAOZHI_WS -> XiaozhiWebSocketBackend()
                AgentBackendType.GEMINI_LIVE -> GeminiLiveBackend()
            }
            activeBackend = backend
            eventJob = scope.launch {
                backend.events.collect { event -> handleEvent(event) }
            }
            backend.connect(
                config.copy(hasHardwareAec = audioPipeline.isHardwareAecAvailable),
                toolRegistry.allTools(),
            )
        }
    }

    fun sendText(text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        scope.launch {
            if (activeBackend == null) {
                connect(AgentConfig(backendType = AgentBackendType.OFFLINE_LOCAL, languageTag = DynamicLocaleManager.activeLanguageTag()))
            }
            activeBackend?.sendTextMessage(cleaned)
        }
    }

    fun startVoiceCapture(mode: ListenMode = ListenMode.AUTO) {
        if (_isMicCapturing.value) return
        val backend = activeBackend ?: return
        if (bargeInEnabled && _state.value == AgentState.SPEAKING) {
            abort("barge_in")
        }
        val res = audioPipeline.startCapture(
            onPcmChunk = { chunk ->
                scope.launch(Dispatchers.IO) {
                    backend.sendAudioPcm16(chunk)
                }
            },
            onSpeechStarted = {
                if (bargeInEnabled && _state.value == AgentState.SPEAKING) {
                    abort("wake_word_detected")
                }
            },
            onSpeechEnded = {
                if (mode == ListenMode.AUTO) {
                    scope.launch { backend.stopListening() }
                }
            },
        )
        if (res.isSuccess) {
            _isMicCapturing.value = true
            scope.launch { backend.startListening(mode) }
        } else {
            _lastError.value = res.exceptionOrNull()?.message ?: "Microphone capture unavailable"
        }
    }

    fun stopVoiceCapture() {
        audioPipeline.stopCapture()
        _isMicCapturing.value = false
        scope.launch { activeBackend?.stopListening() }
    }

    fun abort(reason: String = "user_interrupt") {
        audioPipeline.stopPlaybackImmediately()
        runCatching { tts?.stop() }
        scope.launch { activeBackend?.abort(reason) }
    }

    fun resolveConfirmation(approved: Boolean) {
        val pending = _pendingConfirmation.value ?: return
        _pendingConfirmation.value = null
        scope.launch {
            when (val outcome = toolRegistry.confirmAndExecute(pending.callId, approved)) {
                is ToolExecutionOutcome.Completed -> {
                    activeBackend?.sendToolResult(pending.callId, pending.toolName, outcome.resultJson)
                }
                is ToolExecutionOutcome.Denied -> {
                    activeBackend?.sendToolResult(pending.callId, pending.toolName, outcome.errorJson)
                }
                is ToolExecutionOutcome.AwaitingConfirmation -> Unit
            }
        }
    }

    /**
     * Throttled proactive alert (never spams 20 Hz telemetry to the LLM).
     */
    fun notifyThermalAlertIfNeeded(tempCelsius: Float, thresholdC: Float) {
        val now = System.currentTimeMillis()
        if (tempCelsius < thresholdC || now - lastThermalAlertMs < 15_000L) return
        lastThermalAlertMs = now
        val msg = if (DynamicLocaleManager.isIndonesian()) {
            "Peringatan termal! Suhu probe mencapai %.1f °C (ambang %.0f °C).".format(tempCelsius, thresholdC)
        } else {
            "Thermal alert! Probe reached %.1f °C (limit %.0f °C).".format(tempCelsius, thresholdC)
        }
        _emotion.value = AgentEmotion.ALERT
        _state.value = AgentState.ALERT
        scope.launch {
            activeBackend?.injectSystemContext(msg) ?: run {
                appendEntry(TranscriptEntry.Role.SYSTEM, msg, AgentEmotion.ALERT)
                speakLocally(msg)
            }
        }
    }

    fun clearTranscript() {
        _transcript.value = emptyList()
    }

    fun clearError() {
        _lastError.value = null
    }

    fun disconnect() {
        audioPipeline.stopCapture()
        audioPipeline.stopPlaybackImmediately()
        runCatching { tts?.stop() }
        _isMicCapturing.value = false
        eventJob?.cancel()
        eventJob = null
        val old = activeBackend
        activeBackend = null
        scope.launch { old?.disconnect() }
        _state.value = AgentState.DISCONNECTED
    }

    fun release() {
        disconnect()
        audioPipeline.release()
        runCatching { tts?.shutdown() }
        tts = null
    }

    private fun handleEvent(event: AgentEvent) {
        when (event) {
            is AgentEvent.StateChanged -> _state.value = event.state
            is AgentEvent.EmotionChanged -> _emotion.value = event.emotion
            is AgentEvent.UserTranscript -> appendEntry(TranscriptEntry.Role.USER, event.text, AgentEmotion.NEUTRAL)
            is AgentEvent.AssistantTranscript -> {
                if (event.append) appendOrExtendAssistant(event.text)
                else appendEntry(TranscriptEntry.Role.ASSISTANT, event.text, _emotion.value)
            }
            is AgentEvent.SpeakTextLocally -> speakLocally(event.text)
            is AgentEvent.AudioPcmOut -> audioPipeline.writePlaybackPcm24k(event.pcm24kMonoLe)
            AgentEvent.AudioOutputStarted -> Unit
            AgentEvent.AudioOutputStopped -> audioPipeline.stopPlaybackImmediately()
            is AgentEvent.ToolCallRequested -> executeTool(event)
            is AgentEvent.McpRawOutbound -> {
                scope.launch { activeBackend?.sendRawMcpPayload(event.payloadJson) }
            }
            is AgentEvent.Error -> _lastError.value = event.message
        }
    }

    private fun executeTool(req: AgentEvent.ToolCallRequested) {
        scope.launch {
            when (val outcome = toolRegistry.invoke(req.callId, req.toolName, req.argsJson)) {
                is ToolExecutionOutcome.Completed -> {
                    appendEntry(TranscriptEntry.Role.TOOL, "${req.toolName} -> ok", AgentEmotion.THINKING)
                    activeBackend?.sendToolResult(req.callId, req.toolName, outcome.resultJson)
                }
                is ToolExecutionOutcome.Denied -> {
                    appendEntry(TranscriptEntry.Role.TOOL, "${req.toolName} -> denied", AgentEmotion.ALERT)
                    activeBackend?.sendToolResult(req.callId, req.toolName, outcome.errorJson)
                }
                is ToolExecutionOutcome.AwaitingConfirmation -> {
                    _pendingConfirmation.value = outcome.request
                    _emotion.value = AgentEmotion.SURPRISED
                }
            }
        }
    }

    private fun speakLocally(text: String) {
        if (!ttsReadoutEnabled || !ttsReady) return
        DynamicLocaleManager.syncTextToSpeechLocale(tts)
        runCatching { tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "sm_${System.currentTimeMillis()}") }
    }

    private fun appendEntry(role: TranscriptEntry.Role, text: String, emotion: AgentEmotion) {
        val entry = TranscriptEntry(
            id = msgIdGen.getAndIncrement(),
            role = role,
            text = text,
            emotion = emotion,
        )
        _transcript.update { list -> (list + entry).takeLast(80) }
        onPersistMessage?.let { saver ->
            scope.launch(Dispatchers.IO) { runCatching { saver(entry) } }
        }
    }

    private fun appendOrExtendAssistant(chunk: String) {
        _transcript.update { list ->
            val last = list.lastOrNull()
            if (last != null && last.role == TranscriptEntry.Role.ASSISTANT &&
                System.currentTimeMillis() - last.timestampMs < 3_500L
            ) {
                list.dropLast(1) + last.copy(text = last.text + chunk)
            } else {
                (list + TranscriptEntry(msgIdGen.getAndIncrement(), TranscriptEntry.Role.ASSISTANT, chunk, _emotion.value))
                    .takeLast(80)
            }
        }
    }
}
