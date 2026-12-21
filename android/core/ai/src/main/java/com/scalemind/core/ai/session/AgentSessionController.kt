package com.scalemind.core.ai.session

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Log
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
import com.scalemind.core.ai.proactive.ContainerProfileInfo
import com.scalemind.core.ai.proactive.ProactiveCard
import com.scalemind.core.ai.proactive.ProactiveTtsMode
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
    private val contextProvider: (suspend () -> String)? = null,
) {
    private val appContext = context.applicationContext
    val audioPipeline = AudioPipelineManager(scope)

    private var activeBackend: AgentBackend? = null
    private var lastConfig: AgentConfig? = null
    private var eventJob: Job? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var usingSpeechRecognizer = false
    private val msgIdGen = AtomicLong(1L)
    private var lastThermalAlertMs = 0L
    private var pendingAssistantPersistId: Long? = null
    private var lastPersistedAssistantText: String = ""
    private var lastContextPushMs = 0L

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

    private val _proactiveCard = MutableStateFlow<ProactiveCard?>(null)
    val proactiveCard: StateFlow<ProactiveCard?> = _proactiveCard.asStateFlow()

    private val _activeContainer = MutableStateFlow<ContainerProfileInfo?>(null)
    val activeContainer: StateFlow<ContainerProfileInfo?> = _activeContainer.asStateFlow()

    var ttsReadoutEnabled: Boolean = true
    var bargeInEnabled: Boolean = true
    var proactiveTtsMode: ProactiveTtsMode = ProactiveTtsMode.MANUAL
    var quietModeEnabled: Boolean = false
    var offlineFallbackMatcher: ((input: String, lang: String) -> OfflineCommandBackend.ParsedIntent?)? = null
    var offlineDisambiguateHandler: ((input: String, lang: String) -> Boolean)? = null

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

    fun hydrateTranscript(entries: List<TranscriptEntry>) {
        if (entries.isEmpty() || _transcript.value.isNotEmpty()) return
        val maxId = entries.maxOfOrNull { it.id } ?: 0L
        if (maxId >= msgIdGen.get()) msgIdGen.set(maxId + 1L)
        _transcript.value = entries.takeLast(80)
    }

    fun notifyMemoryContextUpdated(summary: String) {
        val cleaned = summary.trim()
        if (cleaned.isEmpty()) return
        val now = System.currentTimeMillis()
        if (now - lastContextPushMs < 3_000L) return
        lastContextPushMs = now
        val backend = activeBackend ?: return
        if (!backend.isReady) return
        scope.launch {
            backend.injectSystemContext("[MEMORY_UPDATED]\n$cleaned")
        }
    }

    fun connect(config: AgentConfig) {
        lastConfig = config
        scope.launch {
            disconnect()
            _lastError.value = null
            _backendType.value = config.backendType
            val backend: AgentBackend = when (config.backendType) {
                AgentBackendType.OFFLINE_LOCAL -> OfflineCommandBackend().apply {
                    fallbackIntentMatcher = offlineFallbackMatcher
                    onLowConfidenceDisambiguate = offlineDisambiguateHandler
                }
                AgentBackendType.XIAOZHI_WS -> XiaozhiWebSocketBackend()
                AgentBackendType.GEMINI_LIVE -> GeminiLiveBackend()
            }
            activeBackend = backend
            eventJob = scope.launch {
                backend.events.collect { event -> handleEvent(event) }
            }
            val memoryCtx = runCatching { contextProvider?.invoke().orEmpty() }.getOrDefault("")
            runCatching { Log.i(TAG, "Connecting backend=${config.backendType} lang=${config.languageTag} ctxChars=${memoryCtx.length}") }
            backend.connect(
                config.copy(
                    hasHardwareAec = audioPipeline.isHardwareAecAvailable,
                    memoryContext = memoryCtx,
                ),
                toolRegistry.allTools(),
            )
        }
    }

    fun sendText(text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        _lastError.value = null
        scope.launch {
            val current = activeBackend
            if (current == null || _state.value == AgentState.DISCONNECTED) {
                val cfg = lastConfig ?: AgentConfig(
                    backendType = AgentBackendType.OFFLINE_LOCAL,
                    languageTag = DynamicLocaleManager.activeLanguageTag(),
                )
                disconnect()
                _backendType.value = cfg.backendType
                val backend: AgentBackend = when (cfg.backendType) {
                    AgentBackendType.OFFLINE_LOCAL -> OfflineCommandBackend().apply {
                        fallbackIntentMatcher = offlineFallbackMatcher
                        onLowConfidenceDisambiguate = offlineDisambiguateHandler
                    }
                    AgentBackendType.XIAOZHI_WS -> XiaozhiWebSocketBackend()
                    AgentBackendType.GEMINI_LIVE -> GeminiLiveBackend()
                }
                activeBackend = backend
                eventJob = scope.launch {
                    backend.events.collect { event -> handleEvent(event) }
                }
                val memoryCtx = runCatching { contextProvider?.invoke().orEmpty() }.getOrDefault("")
                backend.connect(
                    cfg.copy(
                        languageTag = DynamicLocaleManager.activeLanguageTag(),
                        hasHardwareAec = audioPipeline.isHardwareAecAvailable,
                        memoryContext = memoryCtx,
                    ),
                    toolRegistry.allTools(),
                )
                backend.sendTextMessage(cleaned)
                return@launch
            }
            current.sendTextMessage(cleaned)
        }
    }

    fun startVoiceCapture(mode: ListenMode = ListenMode.AUTO) {
        if (_isMicCapturing.value) return
        val backend = activeBackend ?: run {
            _lastError.value = "Agent backend is not connected"
            return
        }
        if (!backend.isReady) {
            _lastError.value = if (DynamicLocaleManager.isIndonesian()) {
                "Sesi ${backend.backendType.name} belum siap. Tunggu status SIAGA atau tekan Ulang."
            } else {
                "${backend.backendType.name} session is not ready yet. Wait for READY or tap Retry."
            }
            return
        }
        _lastError.value = null
        if (bargeInEnabled && _state.value == AgentState.SPEAKING) {
            abort("barge_in")
        } else {
            runCatching { tts?.stop() }
        }

        if (backend.usesRawPcmInput) {
            startRawPcmCapture(backend, mode)
        } else {
            startSpeechRecognizerCapture(backend)
        }
    }

    private fun startRawPcmCapture(backend: AgentBackend, mode: ListenMode) {
        usingSpeechRecognizer = false
        val res = audioPipeline.startCapture(
            onPcmChunk = { chunk ->
                // Executes sequentially inside AudioPipelineManager's IO coroutine (strict FIFO, zero churn).
                backend.sendAudioPcm16(chunk)
            },
            onSpeechStarted = {
                if (bargeInEnabled && _state.value == AgentState.SPEAKING) {
                    abort("wake_word_detected")
                }
            },
            onSpeechEnded = {
                if (mode == ListenMode.AUTO) {
                    scope.launch {
                        // Stop AudioRecord immediately so we never stream silence after audioStreamEnd=true.
                        audioPipeline.stopCapture()
                        _isMicCapturing.value = false
                        backend.stopListening()
                    }
                }
            },
            onCaptureError = { msg ->
                scope.launch {
                    audioPipeline.stopCapture()
                    _isMicCapturing.value = false
                    _lastError.value = msg
                    _state.value = AgentState.ERROR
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

    private fun startSpeechRecognizerCapture(backend: AgentBackend) {
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            _lastError.value = if (DynamicLocaleManager.isIndonesian()) {
                "Layanan SpeechRecognizer Android tidak tersedia di perangkat ini. Gunakan input teks atau backend Gemini Live."
            } else {
                "Android SpeechRecognizer is unavailable on this device. Use text input or Gemini Live backend."
            }
            return
        }
        stopSpeechRecognizer()
        usingSpeechRecognizer = true
        val localeTag = if (DynamicLocaleManager.isIndonesian()) "id-ID" else "en-US"
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching {
            val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
            speechRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _isMicCapturing.value = true
                    _state.value = AgentState.LISTENING
                    _emotion.value = AgentEmotion.SURPRISED
                    runCatching { Log.i(TAG, "SpeechRecognizer ready ($localeTag)") }
                }

                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() {
                    _isMicCapturing.value = false
                    _state.value = AgentState.THINKING
                }

                override fun onError(error: Int) {
                    _isMicCapturing.value = false
                    usingSpeechRecognizer = false
                    val msg = describeSpeechError(error)
                    runCatching { Log.w(TAG, "SpeechRecognizer error=$error ($msg)") }
                    if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        _lastError.value = msg
                    } else {
                        appendEntry(TranscriptEntry.Role.SYSTEM, msg, AgentEmotion.NEUTRAL)
                    }
                    _state.value = AgentState.IDLE
                    stopSpeechRecognizer()
                }

                override fun onResults(results: Bundle?) {
                    _isMicCapturing.value = false
                    usingSpeechRecognizer = false
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                    stopSpeechRecognizer()
                    if (!spoken.isNullOrEmpty()) {
                        runCatching { Log.i(TAG, "SpeechRecognizer result (${spoken.length} chars)") }
                        scope.launch { backend.sendTextMessage(spoken) }
                    } else {
                        _state.value = AgentState.IDLE
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            recognizer.startListening(intent)
        }.onFailure { err ->
            usingSpeechRecognizer = false
            _isMicCapturing.value = false
            _lastError.value = err.message ?: "SpeechRecognizer failed to start"
            stopSpeechRecognizer()
        }
    }

    private fun stopSpeechRecognizer() {
        val sr = speechRecognizer
        speechRecognizer = null
        if (sr != null) {
            runCatching { sr.stopListening() }
            runCatching { sr.cancel() }
            runCatching { sr.destroy() }
        }
    }

    private fun describeSpeechError(code: Int): String {
        val isId = DynamicLocaleManager.isIndonesian()
        return when (code) {
            SpeechRecognizer.ERROR_NO_MATCH -> if (isId) "Suara tidak dikenali, coba ulangi lebih jelas." else "No speech match. Please try again."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> if (isId) "Tidak ada suara terdeteksi." else "No speech detected."
            SpeechRecognizer.ERROR_AUDIO -> if (isId) "Gangguan input audio mikrofon." else "Microphone audio error."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> if (isId) "Izin mikrofon diperlukan." else "Microphone permission required."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                if (isId) "SpeechRecognizer butuh jaringan (coba teks atau cek koneksi)." else "SpeechRecognizer needs network access (try text or check connection)."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> if (isId) "Pengenal suara sedang sibuk." else "Speech recognizer is busy."
            else -> if (isId) "SpeechRecognizer gagal (kode $code)." else "SpeechRecognizer failed (code $code)."
        }
    }

    fun stopVoiceCapture() {
        if (usingSpeechRecognizer) {
            usingSpeechRecognizer = false
            _isMicCapturing.value = false
            stopSpeechRecognizer()
            _state.value = if (activeBackend?.isReady == true) AgentState.IDLE else AgentState.DISCONNECTED
            return
        }
        audioPipeline.stopCapture()
        _isMicCapturing.value = false
        scope.launch { activeBackend?.stopListening() }
    }

    fun abort(reason: String = "user_interrupt") {
        stopSpeechRecognizer()
        usingSpeechRecognizer = false
        audioPipeline.stopCapture()
        audioPipeline.stopPlaybackImmediately()
        _isMicCapturing.value = false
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
        pendingAssistantPersistId = null
        lastPersistedAssistantText = ""
        _transcript.value = emptyList()
    }

    fun clearError() {
        _lastError.value = null
    }

    fun setActiveContainer(container: ContainerProfileInfo?) {
        _activeContainer.value = container
    }

    fun dismissProactiveCard() {
        _proactiveCard.value = null
        if (_state.value == AgentState.ALERT) {
            _state.value = AgentState.IDLE
            _emotion.value = AgentEmotion.NEUTRAL
        }
    }

    fun recordSystemEvent(text: String, emotion: AgentEmotion = AgentEmotion.NEUTRAL) {
        appendEntry(TranscriptEntry.Role.SYSTEM, text, emotion)
    }

    /**
     * Presents a proactive action card without interrupting active listening/speaking
     * (unless the card is marked critical, such as a thermal runaway warning).
     */
    fun presentProactiveCard(card: ProactiveCard, logToTranscript: Boolean = false) {
        val currentState = _state.value
        val busy = currentState == AgentState.LISTENING || currentState == AgentState.SPEAKING
        if (busy && !card.isCritical) return
        if (quietModeEnabled && !card.isCritical) return

        _proactiveCard.value = card
        if (card.isCritical) {
            _emotion.value = AgentEmotion.ALERT
            _state.value = AgentState.ALERT
        } else {
            _emotion.value = AgentEmotion.SURPRISED
        }
        if (logToTranscript) {
            appendEntry(TranscriptEntry.Role.ASSISTANT, "${card.title}: ${card.body}", _emotion.value)
        }
        val speech = card.speakText
        if (!speech.isNullOrBlank() && (card.isCritical || proactiveTtsMode == ProactiveTtsMode.AUTO)) {
            speakLocally(speech)
        }
    }

    fun disconnect() {
        flushPendingAssistantPersist()
        stopSpeechRecognizer()
        usingSpeechRecognizer = false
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
            // Non-blocking enqueue to IO playback queue (safe on Main thread).
            is AgentEvent.AudioPcmOut -> audioPipeline.writePlaybackPcm24k(event.pcm24kMonoLe)
            AgentEvent.AudioOutputStarted -> Unit
            AgentEvent.AudioOutputStopped -> {
                audioPipeline.stopPlaybackImmediately()
                flushPendingAssistantPersist()
            }
            is AgentEvent.ToolCallRequested -> executeTool(event)
            is AgentEvent.McpRawOutbound -> {
                scope.launch { activeBackend?.sendRawMcpPayload(event.payloadJson) }
            }
            is AgentEvent.Error -> {
                runCatching { Log.w(TAG, "Agent error: ${event.message}") }
                _lastError.value = event.message
            }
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
        val now = System.currentTimeMillis()
        var targetEntry: TranscriptEntry? = null
        _transcript.update { list ->
            val last = list.lastOrNull()
            if (last != null && last.role == TranscriptEntry.Role.ASSISTANT &&
                pendingAssistantPersistId == last.id &&
                now - last.timestampMs < 15_000L
            ) {
                val updated = last.copy(text = last.text + chunk)
                targetEntry = updated
                list.dropLast(1) + updated
            } else {
                flushPendingAssistantPersist()
                val created = TranscriptEntry(msgIdGen.getAndIncrement(), TranscriptEntry.Role.ASSISTANT, chunk, _emotion.value, now)
                pendingAssistantPersistId = created.id
                lastPersistedAssistantText = ""
                targetEntry = created
                (list + created).takeLast(80)
            }
        }
        // Persist is deferred until AudioOutputStopped / disconnect so Room receives one complete reply row.
        if (targetEntry == null) return
    }

    private fun flushPendingAssistantPersist() {
        val id = pendingAssistantPersistId ?: return
        val entry = _transcript.value.lastOrNull { it.id == id } ?: run {
            pendingAssistantPersistId = null
            return
        }
        val text = entry.text.trim()
        if (text.isNotEmpty() && text != lastPersistedAssistantText) {
            lastPersistedAssistantText = text
            onPersistMessage?.let { saver ->
                scope.launch(Dispatchers.IO) { runCatching { saver(entry.copy(text = text)) } }
            }
        }
        pendingAssistantPersistId = null
    }

    companion object {
        private const val TAG = "ScaleAgent"
    }
}
