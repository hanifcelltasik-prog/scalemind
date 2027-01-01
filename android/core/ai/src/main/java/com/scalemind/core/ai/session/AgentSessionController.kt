package com.scalemind.core.ai.session

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.scalemind.core.ai.audio.AudioPipelineManager
import com.scalemind.core.ai.audio.GeminiNeuralTtsClient
import com.scalemind.core.ai.audio.OfflineSpeechNormalizer
import com.scalemind.core.ai.audio.OfflineTtsVoiceSelector
import com.scalemind.core.ai.audio.OfflineVoiceOption
import com.scalemind.core.ai.audio.SpeechArbiter
import com.scalemind.core.ai.audio.SpeechOwner
import com.scalemind.core.ai.audio.TtsAvailabilityStatus
import com.scalemind.core.ai.backend.GeminiLiveBackend
import com.scalemind.core.ai.backend.OfflineCommandBackend
import com.scalemind.core.ai.backend.OpenAiCompatBackend
import com.scalemind.core.ai.backend.OpenAiCompatProtocolCodec
import com.scalemind.core.ai.contract.AgentBackend
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentConfig
import com.scalemind.core.ai.contract.AgentEmotion
import com.scalemind.core.ai.contract.AgentErrorKind
import com.scalemind.core.ai.contract.AgentEvent
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.BargeInSensitivity
import com.scalemind.core.ai.contract.ConnectionTestResult
import com.scalemind.core.ai.contract.ListenMode
import com.scalemind.core.ai.contract.LiveSessionDiagnostics
import com.scalemind.core.ai.contract.OpenAiProviderPreset
import com.scalemind.core.ai.contract.PendingToolConfirmation
import com.scalemind.core.ai.contract.TokenUsageStats
import com.scalemind.core.ai.contract.TranscriptEntry
import com.scalemind.core.ai.contract.TtsEngineMode
import com.scalemind.core.ai.contract.VoiceInteractionMode
import com.scalemind.core.ai.vendor.GeminiDualSyncResult
import com.scalemind.core.ai.vendor.ModelCatalogCache
import com.scalemind.core.ai.vendor.VendorCatalogClient
import com.scalemind.core.ai.vendor.VendorCatalogSnapshot
import com.scalemind.core.ai.vendor.VendorModelInfo
import com.scalemind.core.ai.vendor.VendorSyncResult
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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

class AgentSessionController(
    context: Context,
    val toolRegistry: ScaleToolRegistry = ScaleToolRegistry(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val onPersistMessage: (suspend (TranscriptEntry) -> Unit)? = null,
    private val contextProvider: (suspend () -> String)? = null,
) {
    private val appContext = context.applicationContext
    private val audioManager by lazy { appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val audioPipeline = AudioPipelineManager(scope, audioManager = audioManager)
    val modelCatalogCache = ModelCatalogCache(appContext)

    private val geminiTtsClient = GeminiNeuralTtsClient()
    private val speechArbiter = SpeechArbiter()
    private val localUtteranceSeq = AtomicLong(1L)
    private var audioFocusRequest: Any? = null
    @Volatile
    private var hasAudioFocus = false
    private data class TtsUtterance(
        val generation: Long,
        val text: String,
        val emotion: AgentEmotion,
        val isFinalSegment: Boolean,
    )
    @Volatile
    private var playbackEndEstimatedMs: Long = 0L
    private var localQueueStartedForTurn = false
    private val ttsQueue = Channel<TtsUtterance>(Channel.UNLIMITED)
    private var ttsWorkerJob: Job? = null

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
    private var lastUserTextSent: String = ""
    private var lastFallbackHandledForText: String = ""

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

    private val _isDuplexSessionActive = MutableStateFlow(false)
    val isDuplexSessionActive: StateFlow<Boolean> = _isDuplexSessionActive.asStateFlow()

    private var duplexResumeJob: Job? = null

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _tokenUsage = MutableStateFlow(TokenUsageStats())
    val tokenUsage: StateFlow<TokenUsageStats> = _tokenUsage.asStateFlow()

    private val _diagnostics = MutableStateFlow(LiveSessionDiagnostics())
    val diagnostics: StateFlow<LiveSessionDiagnostics> = _diagnostics.asStateFlow()

    private val _proactiveCard = MutableStateFlow<ProactiveCard?>(null)
    val proactiveCard: StateFlow<ProactiveCard?> = _proactiveCard.asStateFlow()

    private val _activeContainer = MutableStateFlow<ContainerProfileInfo?>(null)
    val activeContainer: StateFlow<ContainerProfileInfo?> = _activeContainer.asStateFlow()

    private val _offlineTtsStatus = MutableStateFlow(TtsAvailabilityStatus())
    val offlineTtsStatus: StateFlow<TtsAvailabilityStatus> = _offlineTtsStatus.asStateFlow()

    private val _offlineVoices = MutableStateFlow<List<OfflineVoiceOption>>(emptyList())
    val offlineVoices: StateFlow<List<OfflineVoiceOption>> = _offlineVoices.asStateFlow()

    var ttsReadoutEnabled: Boolean = true
    var bargeInEnabled: Boolean = true
    var voiceInteractionMode: VoiceInteractionMode = VoiceInteractionMode.LIVE_DUPLEX
    var bargeInSensitivity: BargeInSensitivity = BargeInSensitivity.MEDIUM
    var useCommunicationAudioRoute: Boolean = true
    var proactiveTtsMode: ProactiveTtsMode = ProactiveTtsMode.MANUAL
    var quietModeEnabled: Boolean = false
    var offlineTtsRate: Float = 1.0f
    var offlineTtsPitch: Float = 1.0f
    var offlineTtsVoiceId: String = ""
    var offlineTtsVoiceEn: String = ""
    var offlineTtsEmotionProsody: Boolean = true
    var currentClusterProvider: () -> String = { "ASSISTANT" }
    var offlineFallbackMatcher: ((input: String, lang: String) -> OfflineCommandBackend.ParsedIntent?)? = null
    var offlineDisambiguateHandler: ((input: String, lang: String) -> Boolean)? = null

    init {
        runCatching {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    runCatching {
                        tts?.setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build(),
                        )
                    }
                    tts?.setOnUtteranceProgressListener(
                        object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                val gen = parseUtteranceGen(utteranceId) ?: return
                                scope.launch {
                                    if (gen == speechArbiter.currentGeneration() &&
                                        speechArbiter.currentOwner() == SpeechOwner.LOCAL_TTS &&
                                        !_isMicCapturing.value &&
                                        _state.value != AgentState.LISTENING
                                    ) {
                                        _state.value = AgentState.SPEAKING
                                    }
                                }
                            }

                            override fun onDone(utteranceId: String?) {
                                val gen = parseUtteranceGen(utteranceId) ?: return
                                scope.launch {
                                    if (speechArbiter.releaseIfCurrent(SpeechOwner.LOCAL_TTS, gen)) {
                                        abandonSpeechAudioFocus()
                                        if (_state.value == AgentState.SPEAKING) {
                                            _state.value = if (activeBackend?.isReady == true) AgentState.IDLE else AgentState.DISCONNECTED
                                        }
                                        scheduleDuplexAutoResumeIfNeeded()
                                    }
                                }
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                val gen = parseUtteranceGen(utteranceId) ?: return
                                scope.launch {
                                    if (speechArbiter.releaseIfCurrent(SpeechOwner.LOCAL_TTS, gen)) {
                                        abandonSpeechAudioFocus()
                                        if (_state.value == AgentState.SPEAKING) {
                                            _state.value = if (activeBackend?.isReady == true) AgentState.IDLE else AgentState.DISCONNECTED
                                        }
                                    }
                                }
                            }
                        },
                    )
                    refreshOfflineVoices(forceApply = true)
                }
            }
        }
    }

    fun syncLanguage() {
        refreshOfflineVoices(forceApply = true)
    }

    fun refreshOfflineVoices(forceApply: Boolean = false) {
        if (!ttsReady) return
        val lang = DynamicLocaleManager.activeLanguageTag()
        val preferred = if (DynamicLocaleManager.isIndonesian(lang)) offlineTtsVoiceId else offlineTtsVoiceEn
        if (forceApply) OfflineTtsVoiceSelector.invalidateCache()
        _offlineVoices.value = OfflineTtsVoiceSelector.listOfflineVoices(tts, lang)
        _offlineTtsStatus.value = OfflineTtsVoiceSelector.applyBestOfflineVoice(
            tts = tts,
            targetLanguageTag = lang,
            preferredVoiceName = preferred,
            forceApply = forceApply,
        )
    }

    fun listOfflineVoices(languageTag: String = DynamicLocaleManager.activeLanguageTag()): List<OfflineVoiceOption> =
        if (ttsReady) OfflineTtsVoiceSelector.listOfflineVoices(tts, languageTag) else emptyList()

    fun updateOfflineTtsPreferences(
        rate: Float,
        pitch: Float,
        voiceId: String,
        voiceEn: String,
        emotionProsody: Boolean,
    ) {
        val voiceChanged = voiceId.trim() != offlineTtsVoiceId || voiceEn.trim() != offlineTtsVoiceEn
        offlineTtsRate = rate.coerceIn(0.75f, 1.35f)
        offlineTtsPitch = pitch.coerceIn(0.85f, 1.25f)
        offlineTtsVoiceId = voiceId.trim()
        offlineTtsVoiceEn = voiceEn.trim()
        offlineTtsEmotionProsody = emotionProsody
        if (voiceChanged || _offlineVoices.value.isEmpty()) {
            refreshOfflineVoices(forceApply = true)
        }
    }

    fun previewOfflineTts(sampleText: String? = null) {
        if (!ttsReady) return
        val isId = DynamicLocaleManager.isIndonesian()
        val text = sampleText?.takeIf { it.isNotBlank() } ?: if (isId) {
            "Halo, saya ScaleMind. Berat sekarang 125.42 g, suhu 92.5 °C, harga Rp 45.000/kg."
        } else {
            "Hello, I am ScaleMind. Current weight is 125.42 g, temperature 92.5 °C, ratio 1:15."
        }
        speakLocally(text, useAddQueue = false, forceSpeak = true, emotion = AgentEmotion.HAPPY)
    }

    fun updateTtsReadoutEnabled(enabled: Boolean) {
        ttsReadoutEnabled = enabled
        if (!enabled) {
            stopAllSpeech()
            if (_state.value == AgentState.SPEAKING) {
                _state.value = if (activeBackend?.isReady == true) AgentState.IDLE else AgentState.DISCONNECTED
            }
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
        if (now - lastContextPushMs < 1_500L) return
        lastContextPushMs = now
        val backend = activeBackend ?: return
        if (!backend.isReady) return
        scope.launch {
            if (backend.backendType == AgentBackendType.OPENAI_COMPAT && contextProvider != null) {
                val fullCtx = runCatching { contextProvider.invoke() }.getOrDefault("")
                if (fullCtx.isNotBlank()) {
                    backend.injectSystemContext("[FULL_CONTEXT]\n$fullCtx")
                    return@launch
                }
            }
            backend.injectSystemContext("[MEMORY_UPDATED]\n$cleaned")
        }
    }

    fun updateActiveCluster(clusterName: String) {
        val backend = activeBackend ?: return
        if (!backend.isReady || backend.backendType != AgentBackendType.OPENAI_COMPAT) return
        scope.launch {
            backend.injectSystemContext("[CLUSTER]$clusterName")
        }
    }

    fun resetTokenUsage() {
        _tokenUsage.value = TokenUsageStats()
    }

    fun loadCachedCatalog(presetKey: String): VendorCatalogSnapshot? =
        modelCatalogCache.loadSnapshot(presetKey)

    fun getWhisperModelCandidates(): List<VendorModelInfo> =
        modelCatalogCache.loadSnapshot(OpenAiProviderPreset.GROQ.id)?.sttModels().orEmpty()

    suspend fun syncVendorCatalog(config: AgentConfig): VendorSyncResult {
        val preset = OpenAiProviderPreset.fromId(config.openAiPresetId)
        val manifestEntry = modelCatalogCache.findManifestEntry(preset.id)
        val res = VendorCatalogClient.syncModels(
            preset = preset,
            configuredBaseUrl = config.openAiBaseUrl,
            apiKey = config.openAiApiKey,
            selectedModel = config.openAiModel,
            languageTag = config.languageTag,
            deprecatedModels = manifestEntry?.deprecatedModels?.toSet().orEmpty(),
        )
        res.snapshot?.let { modelCatalogCache.saveSnapshot(it) }
        return res
    }

    suspend fun syncGeminiCatalog(apiKey: String, selectedLiveModel: String): GeminiDualSyncResult {
        val manifestRest = modelCatalogCache.findManifestEntry(OpenAiProviderPreset.GEMINI_REST.id)
        val res = VendorCatalogClient.syncGeminiNativeModels(
            apiKey = apiKey,
            selectedLiveModel = selectedLiveModel,
            languageTag = DynamicLocaleManager.activeLanguageTag(),
            deprecatedModels = manifestRest?.deprecatedModels?.toSet().orEmpty(),
        )
        res.liveSnapshot?.let { modelCatalogCache.saveSnapshot(it) }
        res.restSnapshot?.let { modelCatalogCache.saveSnapshot(it) }
        return res
    }

    suspend fun testConnection(config: AgentConfig): ConnectionTestResult =
        when (config.backendType) {
            AgentBackendType.OFFLINE_LOCAL -> ConnectionTestResult(
                ok = true,
                latencyMs = 1L,
                message = if (DynamicLocaleManager.isIndonesian()) "Mode offline lokal siap (0 token)." else "Local offline mode ready (0 tokens).",
            )
            AgentBackendType.OPENAI_COMPAT -> {
                val sync = syncVendorCatalog(config)
                ConnectionTestResult(
                    ok = sync.ok,
                    latencyMs = sync.latencyMs,
                    message = sync.message,
                    errorKind = sync.errorKind,
                    catalogSnapshot = sync.snapshot,
                    selectedModelFound = sync.selectedModelFound,
                )
            }
            AgentBackendType.GEMINI_LIVE -> {
                val sync = syncGeminiCatalog(config.geminiApiKey, config.geminiModel)
                ConnectionTestResult(
                    ok = sync.ok,
                    latencyMs = sync.latencyMs,
                    message = sync.message,
                    errorKind = sync.errorKind,
                    catalogSnapshot = sync.liveSnapshot,
                    selectedModelFound = sync.selectedLiveModelFound,
                )
            }
        }

    fun connect(config: AgentConfig) {
        val enriched = config.copy(activeClusterName = currentClusterProvider())
        lastConfig = enriched
        scope.launch {
            disconnect()
            _lastError.value = null
            _backendType.value = enriched.backendType
            val backend: AgentBackend = createBackend(enriched.backendType)
            activeBackend = backend
            eventJob = scope.launch {
                backend.events.collect { event -> handleEvent(event) }
            }
            val memoryCtx = runCatching { contextProvider?.invoke().orEmpty() }.getOrDefault("")
            runCatching {
                Log.i(TAG, "Connecting backend=${enriched.backendType} lang=${enriched.languageTag} lowToken=${enriched.lowTokenMode} ctxChars=${memoryCtx.length}")
            }
            backend.connect(
                enriched.copy(
                    hasHardwareAec = audioPipeline.isHardwareAecAvailable,
                    memoryContext = memoryCtx,
                    bargeInEnabled = bargeInEnabled,
                    voiceInteractionMode = voiceInteractionMode,
                    bargeInSensitivity = bargeInSensitivity,
                    useCommunicationAudioRoute = useCommunicationAudioRoute,
                ),
                toolRegistry.allTools(),
            )
        }
    }

    private fun createBackend(type: AgentBackendType): AgentBackend = when (type) {
        AgentBackendType.OFFLINE_LOCAL -> OfflineCommandBackend().apply {
            fallbackIntentMatcher = offlineFallbackMatcher
            onLowConfidenceDisambiguate = offlineDisambiguateHandler
            lastAssistantMessageProvider = {
                _transcript.value.lastOrNull { it.role == TranscriptEntry.Role.ASSISTANT }?.text
            }
        }
        AgentBackendType.OPENAI_COMPAT -> OpenAiCompatBackend()
        AgentBackendType.GEMINI_LIVE -> GeminiLiveBackend()
    }

    fun sendText(text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        _lastError.value = null
        lastUserTextSent = cleaned
        lastFallbackHandledForText = ""
        stopAllSpeech()
        scope.launch {
            val cfg = lastConfig ?: AgentConfig(
                backendType = AgentBackendType.OFFLINE_LOCAL,
                languageTag = DynamicLocaleManager.activeLanguageTag(),
            )
            // Zero-token fast path for deterministic scale commands when Hybrid Offline-First is ON.
            if (cfg.backendType != AgentBackendType.OFFLINE_LOCAL && cfg.hybridOfflineFirst) {
                if (tryHandleOfflineFastPath(cleaned, isFallback = false)) {
                    return@launch
                }
            }
            val current = activeBackend
            if (current == null || _state.value == AgentState.DISCONNECTED) {
                disconnect()
                _backendType.value = cfg.backendType
                val backend = createBackend(cfg.backendType)
                activeBackend = backend
                eventJob = scope.launch {
                    backend.events.collect { event -> handleEvent(event) }
                }
                val memoryCtx = runCatching { contextProvider?.invoke().orEmpty() }.getOrDefault("")
                backend.connect(
                    cfg.copy(
                        languageTag = DynamicLocaleManager.activeLanguageTag(),
                        activeClusterName = currentClusterProvider(),
                        hasHardwareAec = audioPipeline.isHardwareAecAvailable,
                        memoryContext = memoryCtx,
                    ),
                    toolRegistry.allTools(),
                )
                backend.sendTextMessage(cleaned)
                return@launch
            }
            if (current.backendType == AgentBackendType.OPENAI_COMPAT) {
                current.injectSystemContext("[CLUSTER]${currentClusterProvider()}")
                contextProvider?.let { cp ->
                    val freshCtx = runCatching { cp.invoke() }.getOrDefault("")
                    if (freshCtx.isNotBlank()) {
                        current.injectSystemContext("[FULL_CONTEXT]\n$freshCtx")
                    }
                }
            }
            current.sendTextMessage(cleaned)
        }
    }

    fun postOfflineVisionReply(
        userQuery: String,
        reply: String,
        emotion: AgentEmotion = AgentEmotion.HAPPY,
    ) {
        appendEntry(TranscriptEntry.Role.USER, userQuery.trim(), AgentEmotion.NEUTRAL)
        appendEntry(TranscriptEntry.Role.ASSISTANT, reply.trim(), emotion)
        _emotion.value = emotion
        _state.value = AgentState.IDLE
        speakLocally(reply.trim(), useAddQueue = false, emotion = emotion)
    }

    /**
     * Streams a clean JPEG frame directly to Gemini Live without creating a chat transcript turn.
     */
    fun sendLiveVideoFrame(
        jpegBytes: ByteArray,
        mimeType: String = "image/jpeg",
        forceImmediate: Boolean = false,
    ) {
        val backend = activeBackend ?: return
        if (backend.backendType != AgentBackendType.GEMINI_LIVE) return
        scope.launch {
            backend.sendImageJpegFrameChecked(jpegBytes, mimeType, forceImmediate = forceImmediate)
        }
    }

    /**
     * Suspending version used by tools (e.g. `vision_capture_snapshot`) so the tool response
     * honestly reports whether the JPEG frame was actually delivered to the live session.
     */
    suspend fun sendLiveVideoFrameAndReport(
        jpegBytes: ByteArray,
        mimeType: String = "image/jpeg",
        forceImmediate: Boolean = true,
    ): Boolean {
        val backend = activeBackend ?: return false
        if (backend.backendType != AgentBackendType.GEMINI_LIVE) return false
        return backend.sendImageJpegFrameChecked(jpegBytes, mimeType, forceImmediate = forceImmediate)
    }

    fun isGeminiLiveActive(): Boolean =
        activeBackend?.backendType == AgentBackendType.GEMINI_LIVE && activeBackend?.isReady == true

    fun updateLiveVisionMode(modeName: String) {
        (activeBackend as? GeminiLiveBackend)?.updateLiveVisionModeLabel(modeName)
    }

    fun sendMultimodal(
        text: String,
        attachments: List<com.scalemind.core.ai.contract.ImageAttachment>,
    ) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        if (attachments.isEmpty()) {
            sendText(cleaned)
            return
        }
        _lastError.value = null
        lastUserTextSent = cleaned
        lastFallbackHandledForText = ""
        stopAllSpeech()
        scope.launch {
            val cfg = lastConfig ?: AgentConfig(
                backendType = AgentBackendType.OFFLINE_LOCAL,
                languageTag = DynamicLocaleManager.activeLanguageTag(),
            )
            var current = activeBackend
            if (current == null || _state.value == AgentState.DISCONNECTED) {
                disconnect()
                _backendType.value = cfg.backendType
                val backend = createBackend(cfg.backendType)
                activeBackend = backend
                eventJob = scope.launch {
                    backend.events.collect { event -> handleEvent(event) }
                }
                val memoryCtx = runCatching { contextProvider?.invoke().orEmpty() }.getOrDefault("")
                backend.connect(
                    cfg.copy(
                        languageTag = DynamicLocaleManager.activeLanguageTag(),
                        activeClusterName = currentClusterProvider(),
                        hasHardwareAec = audioPipeline.isHardwareAecAvailable,
                        memoryContext = memoryCtx,
                    ),
                    toolRegistry.allTools(),
                )
                current = backend
            } else if (current.backendType == AgentBackendType.OPENAI_COMPAT) {
                current.injectSystemContext("[CLUSTER]${currentClusterProvider()}")
                contextProvider?.let { cp ->
                    val freshCtx = runCatching { cp.invoke() }.getOrDefault("")
                    if (freshCtx.isNotBlank()) {
                        current.injectSystemContext("[FULL_CONTEXT]\n$freshCtx")
                    }
                }
            }
            if (current.backendType == AgentBackendType.GEMINI_LIVE) {
                val first = attachments.first()
                current.sendImageJpegFrameChecked(first.jpegBytes, first.mimeType, forceImmediate = true)
                current.sendTextMessage(cleaned)
            } else {
                current.sendMultimodalMessage(cleaned, attachments)
            }
        }
    }

    private suspend fun tryHandleOfflineFastPath(text: String, isFallback: Boolean): Boolean {
        val lang = DynamicLocaleManager.activeLanguageTag()
        val isId = lang == "id" || lang == "in"
        if (!isFallback && !OfflineCommandBackend.isStrictFastPathCommand(text)) return false
        val lastAssistant = _transcript.value.lastOrNull { it.role == TranscriptEntry.Role.ASSISTANT }?.text
        val parsed = OfflineCommandBackend.parseIntent(text, lang, lastAssistant) ?: return false

        // Always intercept safety-blocked calibration/reset requests locally.
        if (parsed.blockedReason != null) {
            appendEntry(TranscriptEntry.Role.USER, text, AgentEmotion.NEUTRAL)
            _emotion.value = AgentEmotion.ALERT
            appendEntry(TranscriptEntry.Role.ASSISTANT, parsed.blockedReason, AgentEmotion.ALERT)
            speakLocally(parsed.blockedReason)
            _tokenUsage.update { it.copy(offlineSavedCount = it.offlineSavedCount + 1) }
            _state.value = if (activeBackend?.isReady == true) AgentState.IDLE else _state.value
            return true
        }

        val toolName = parsed.toolName ?: return false
        val fastPathTools = if (isFallback) {
            setOf(
                "scale_get_status", "scale_tare", "scale_set_unit", "scale_hold_toggle",
                "scale_timer_control", "scale_ping", "maker_get_thermal_risk",
                "note_save", "price_save", "price_save_batch",
            )
        } else {
            setOf("scale_get_status", "scale_tare", "scale_set_unit", "scale_hold_toggle", "scale_timer_control", "scale_ping")
        }
        if (toolName !in fastPathTools) return false

        if (!isFallback) {
            appendEntry(TranscriptEntry.Role.USER, text, AgentEmotion.NEUTRAL)
        }
        val outcome = toolRegistry.invoke("fast_${System.currentTimeMillis()}", toolName, parsed.argsJson)
        val reply = when (outcome) {
            is ToolExecutionOutcome.Completed -> {
                val badge = if (isFallback) {
                    if (isId) "[Fallback Offline]" else "[Offline Fallback]"
                } else {
                    if (isId) "[Lokal 0 token]" else "[Local 0 tok]"
                }
                appendEntry(TranscriptEntry.Role.TOOL, "$toolName -> ok $badge", AgentEmotion.HAPPY)
                formatFastPathReply(toolName, outcome.resultJson, isId)
            }
            is ToolExecutionOutcome.Denied -> {
                appendEntry(TranscriptEntry.Role.TOOL, "$toolName -> denied", AgentEmotion.ALERT)
                if (isId) "Perintah ditolak oleh kebijakan keamanan." else "Command blocked by safety policy."
            }
            is ToolExecutionOutcome.AwaitingConfirmation -> {
                _pendingConfirmation.value = outcome.request
                return true
            }
        }
        _tokenUsage.update { it.copy(offlineSavedCount = it.offlineSavedCount + 1) }
        _emotion.value = AgentEmotion.HAPPY
        appendEntry(TranscriptEntry.Role.ASSISTANT, reply, AgentEmotion.HAPPY)
        speakLocally(reply)
        if (!isFallback) {
            _state.value = if (activeBackend?.isReady == true) AgentState.IDLE else AgentState.IDLE
        }
        return true
    }

    private fun formatFastPathReply(toolName: String, resultJson: String, isId: Boolean): String {
        val obj = runCatching { org.json.JSONObject(resultJson) }.getOrNull()
        return when (toolName) {
            "scale_tare" -> {
                val ok = obj?.optBoolean("ok", false) == true
                if (ok) {
                    if (isId) "Timbangan dinolkan." else "Scale tared."
                } else {
                    if (isId) "Gagal tare: pastikan timbangan terhubung." else "Tare failed: check scale connection."
                }
            }
            "scale_get_status" -> {
                val connected = obj?.optBoolean("connected", false) == true
                if (!connected) {
                    if (isId) "Timbangan belum terhubung." else "Scale is not connected."
                } else {
                    val w = obj.optDouble("weight_g", 0.0)
                    val unit = obj.optString("unit", "g")
                    val temp = if (obj.has("temp_c") && !obj.isNull("temp_c")) {
                        val t = obj.optDouble("temp_c")
                        if (isId) ", suhu %.1f °C".format(t) else ", temp %.1f °C".format(t)
                    } else ""
                    if (isId) "Berat saat ini %.2f %s%s.".format(w, unit, temp) else "Current weight %.2f %s%s.".format(w, unit, temp)
                }
            }
            "scale_set_unit" -> {
                val u = obj?.optString("unit", "g").orEmpty().ifBlank { "g" }
                if (isId) "Satuan diganti ke $u." else "Unit switched to $u."
            }
            "scale_hold_toggle" -> {
                val held = obj?.optBoolean("held", false) == true
                if (isId) {
                    if (held) "Angka timbangan ditahan." else "Tahan angka dilepas."
                } else {
                    if (held) "Weight reading held." else "Hold released."
                }
            }
            "scale_timer_control" -> if (isId) "Timer diperbarui." else "Timer updated."
            "scale_ping" -> {
                val rtt = obj?.optLong("rtt_ms", -1L) ?: -1L
                if (rtt >= 0L) {
                    if (isId) "Koneksi aktif (RTT ${rtt} ms)." else "Link healthy (RTT ${rtt} ms)."
                } else {
                    if (isId) "Ping selesai." else "Ping completed."
                }
            }
            "maker_get_thermal_risk" -> {
                val msg = obj?.optString("risk", "").orEmpty().ifBlank { resultJson.take(100) }
                if (isId) "Status termal: $msg." else "Thermal status: $msg."
            }
            "note_save" -> {
                val title = obj?.optString("title", "Catatan").orEmpty().ifBlank { "Catatan" }
                if (isId) "Catatan '$title' tersimpan." else "Note '$title' saved."
            }
            "price_save" -> {
                val name = obj?.optString("display_name", "").orEmpty()
                if (isId) "Harga $name disimpan ke daftar Niaga." else "Saved $name price to Commerce."
            }
            "price_save_batch" -> {
                val count = obj?.optInt("saved_count", 0) ?: 0
                if (isId) "$count harga barang disimpan ke daftar Niaga." else "Saved $count item prices to Commerce."
            }
            else -> if (isId) "Perintah selesai." else "Command completed."
        }
    }

    fun toggleDuplexSession() {
        if (_isDuplexSessionActive.value) {
            stopDuplexSession()
        } else {
            startVoiceCapture(ListenMode.REALTIME)
        }
    }

    fun stopDuplexSession() {
        duplexResumeJob?.cancel()
        duplexResumeJob = null
        _isDuplexSessionActive.value = false
        stopVoiceCapture()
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
        duplexResumeJob?.cancel()
        duplexResumeJob = null
        _lastError.value = null
        val wantDuplex = mode == ListenMode.REALTIME || voiceInteractionMode == VoiceInteractionMode.LIVE_DUPLEX
        _isDuplexSessionActive.value = wantDuplex
        if (bargeInEnabled && _state.value == AgentState.SPEAKING) {
            interruptOutputKeepMic("barge_in")
        } else {
            stopAllSpeech()
        }

        if (backend.usesRawPcmInput) {
            startRawPcmCapture(backend, if (wantDuplex) ListenMode.REALTIME else mode)
        } else {
            startSpeechRecognizerCapture(backend)
        }
    }

    /**
     * Interrupts AI audio playback (Gemini Live PCM, Neural TTS, or Local TTS) WITHOUT stopping
     * the active microphone capture so the user's barge-in words stream straight to the agent.
     */
    fun interruptOutputKeepMic(reason: String = "barge_in") {
        duplexResumeJob?.cancel()
        duplexResumeJob = null
        stopAllSpeech()
        _state.value = AgentState.LISTENING
        _emotion.value = AgentEmotion.SURPRISED
        scope.launch { activeBackend?.abort(reason) }
    }

    private fun scheduleDuplexAutoResumeIfNeeded() {
        if (!_isDuplexSessionActive.value) return
        if (voiceInteractionMode != VoiceInteractionMode.LIVE_DUPLEX) return
        val backend = activeBackend ?: return
        if (!backend.isReady || backend.usesRawPcmInput) return
        if (_isMicCapturing.value) return
        duplexResumeJob?.cancel()
        duplexResumeJob = scope.launch {
            delay(350L) // Brief anti-echo tail guard after TTS finishes
            if (_isDuplexSessionActive.value && !_isMicCapturing.value &&
                _state.value != AgentState.SPEAKING && _state.value != AgentState.THINKING
            ) {
                startSpeechRecognizerCapture(backend)
            }
        }
    }

    private fun startRawPcmCapture(backend: AgentBackend, mode: ListenMode) {
        usingSpeechRecognizer = false
        val isContinuous = mode == ListenMode.REALTIME
        val useComm = isContinuous && useCommunicationAudioRoute
        val res = audioPipeline.startCapture(
            onPcmChunk = { chunk ->
                // Executes sequentially inside AudioPipelineManager's IO coroutine (strict FIFO, zero churn).
                backend.sendAudioPcm16(chunk)
            },
            onSpeechStarted = {
                if (bargeInEnabled && _state.value == AgentState.SPEAKING) {
                    interruptOutputKeepMic("wake_word_detected")
                }
            },
            onSpeechEnded = {
                if (!isContinuous && mode == ListenMode.AUTO) {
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
                    _isDuplexSessionActive.value = false
                    _lastError.value = msg
                    _state.value = AgentState.ERROR
                }
            },
            continuousMode = isContinuous,
            useCommunicationRoute = useComm,
            bargeInRmsThreshold = bargeInSensitivity.speechRmsThreshold,
            bargeInSustainedFrames = bargeInSensitivity.sustainedFrames,
            isAiSpeakingProvider = { _state.value == AgentState.SPEAKING },
            onBargeInDetected = {
                if (bargeInEnabled) {
                    scope.launch { interruptOutputKeepMic("barge_in") }
                }
            },
        )
        if (res.isSuccess) {
            _isMicCapturing.value = true
            scope.launch { backend.startListening(mode) }
        } else {
            _isDuplexSessionActive.value = false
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
                        sendText(spoken)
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
        duplexResumeJob?.cancel()
        duplexResumeJob = null
        _isDuplexSessionActive.value = false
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
        duplexResumeJob?.cancel()
        duplexResumeJob = null
        _isDuplexSessionActive.value = false
        stopAllSpeech()
        stopSpeechRecognizer()
        usingSpeechRecognizer = false
        audioPipeline.stopCapture()
        _isMicCapturing.value = false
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
        duplexResumeJob?.cancel()
        duplexResumeJob = null
        _isDuplexSessionActive.value = false
        stopAllSpeech()
        flushPendingAssistantPersist()
        stopSpeechRecognizer()
        usingSpeechRecognizer = false
        audioPipeline.stopCapture()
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
        ttsWorkerJob?.cancel()
        ttsWorkerJob = null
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
            is AgentEvent.SpeakTextLocally -> {
                if (shouldUseNeuralTts()) {
                    enqueueNeuralSpeech(event.text, _emotion.value, isFinalSegment = true, resetPrevious = true)
                } else {
                    speakLocally(event.text, useAddQueue = false)
                }
            }
            is AgentEvent.SpeakSentence -> {
                if (!ttsReadoutEnabled) {
                    if (event.isFinalSegment) flushPendingAssistantPersist()
                } else if (shouldUseNeuralTts()) {
                    enqueueNeuralSpeech(event.text, event.emotion, event.isFinalSegment, resetPrevious = false)
                } else {
                    if (event.text.isNotBlank()) {
                        speakLocally(event.text, useAddQueue = localQueueStartedForTurn)
                        localQueueStartedForTurn = true
                    }
                    if (event.isFinalSegment) {
                        localQueueStartedForTurn = false
                        flushPendingAssistantPersist()
                    }
                }
            }
            // Non-blocking enqueue to IO playback queue (safe on Main thread).
            is AgentEvent.AudioPcmOut -> {
                val claim = speechArbiter.claim(SpeechOwner.LIVE_PCM, resetTurn = false)
                if (claim.shouldStopNeural) geminiTtsClient.cancelActive()
                if (claim.shouldStopLocal) runCatching { tts?.stop() }
                requestSpeechAudioFocus()
                audioPipeline.writePlaybackPcm24k(event.pcm24kMonoLe)
            }
            AgentEvent.AudioOutputStarted -> {
                val claim = speechArbiter.claim(SpeechOwner.LIVE_PCM, resetTurn = false)
                if (claim.shouldStopNeural) geminiTtsClient.cancelActive()
                if (claim.shouldStopLocal) runCatching { tts?.stop() }
                requestSpeechAudioFocus()
            }
            AgentEvent.AudioOutputStopped -> {
                speechArbiter.releaseIfCurrent(SpeechOwner.LIVE_PCM, speechArbiter.currentGeneration())
                audioPipeline.stopPlaybackImmediately()
                abandonSpeechAudioFocus()
                flushPendingAssistantPersist()
            }
            is AgentEvent.ToolCallRequested -> executeTool(event)
            is AgentEvent.TokenUsageRecorded -> {
                _tokenUsage.update { cur ->
                    cur.copy(
                        promptTokens = cur.promptTokens + event.promptTokens,
                        completionTokens = cur.completionTokens + event.completionTokens,
                        totalTokens = cur.totalTokens + event.totalTokens,
                        requestCount = cur.requestCount + 1,
                    )
                }
            }
            is AgentEvent.DiagnosticsUpdated -> {
                _diagnostics.value = event.diagnostics
            }
            is AgentEvent.Error -> {
                runCatching { Log.w(TAG, "Agent error kind=${event.kind}: ${event.message}") }
                _lastError.value = event.message
                val canFallback = lastConfig?.autoFallbackOffline == true &&
                    (event.kind == AgentErrorKind.RATE_LIMIT || event.kind == AgentErrorKind.QUOTA || event.kind == AgentErrorKind.NETWORK)
                if (canFallback && lastUserTextSent.isNotBlank() && lastFallbackHandledForText != lastUserTextSent) {
                    val candidate = lastUserTextSent
                    lastFallbackHandledForText = candidate
                    scope.launch {
                        tryHandleOfflineFastPath(candidate, isFallback = true)
                    }
                }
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

    private fun shouldUseNeuralTts(): Boolean {
        val cfg = lastConfig ?: return false
        return SpeechArbiter.resolveShouldUseNeural(
            backendType = cfg.backendType,
            ttsEngineMode = cfg.ttsEngineMode,
            ttsReadoutEnabled = ttsReadoutEnabled,
            hasGeminiKey = cfg.geminiApiKey.isNotBlank(),
        )
    }

    private fun stopAllSpeech() {
        speechArbiter.stopAll()
        playbackEndEstimatedMs = 0L
        localQueueStartedForTurn = false
        geminiTtsClient.cancelActive()
        while (ttsQueue.tryReceive().isSuccess) {
            // drain queued sentences immediately
        }
        audioPipeline.stopPlaybackImmediately()
        runCatching { tts?.stop() }
        abandonSpeechAudioFocus()
    }

    private fun cancelNeuralTts() {
        stopAllSpeech()
    }

    private fun enqueueNeuralSpeech(
        text: String,
        emotion: AgentEmotion,
        isFinalSegment: Boolean,
        resetPrevious: Boolean,
    ) {
        val claim = speechArbiter.claim(SpeechOwner.NEURAL_PCM, resetTurn = resetPrevious)
        if (claim.shouldStopNeural) geminiTtsClient.cancelActive()
        if (claim.shouldStopPcm) audioPipeline.stopPlaybackImmediately()
        if (claim.shouldStopLocal) runCatching { tts?.stop() }
        if (resetPrevious) {
            playbackEndEstimatedMs = 0L
            localQueueStartedForTurn = false
            while (ttsQueue.tryReceive().isSuccess) {
                // drain stale queued sentences
            }
        }
        requestSpeechAudioFocus()
        ensureTtsWorker()
        ttsQueue.trySend(
            TtsUtterance(
                generation = claim.generation,
                text = text,
                emotion = emotion,
                isFinalSegment = isFinalSegment,
            ),
        )
    }

    private fun ensureTtsWorker() {
        if (ttsWorkerJob?.isActive == true) return
        ttsWorkerJob = scope.launch {
            var neuralAudioEmittedForGen = -1L
            for (item in ttsQueue) {
                val activeGen = speechArbiter.currentGeneration()
                if (item.generation != activeGen) continue
                val cfg = lastConfig
                val clean = item.text.trim()
                if (clean.isNotEmpty() && cfg != null) {
                    val lockedToLocal = speechArbiter.isTurnLockedToLocal(item.generation)
                    if (!lockedToLocal && cfg.geminiApiKey.isNotBlank()) {
                        _state.value = AgentState.SPEAKING
                        val ok = geminiTtsClient.streamToPcm24k(
                            text = clean,
                            apiKey = cfg.geminiApiKey,
                            model = cfg.geminiTtsModel,
                            voiceName = cfg.geminiVoiceName,
                            emotion = item.emotion,
                            isIndonesian = DynamicLocaleManager.isIndonesian(),
                            onPcmChunk = { chunk ->
                                if (item.generation == speechArbiter.currentGeneration() &&
                                    !speechArbiter.isTurnLockedToLocal(item.generation)
                                ) {
                                    val now = System.currentTimeMillis()
                                    playbackEndEstimatedMs = maxOf(playbackEndEstimatedMs, now) + ((chunk.size * 1000L) / 48_000L)
                                    audioPipeline.writePlaybackPcm24k(chunk)
                                }
                            },
                            onError = { msg ->
                                runCatching { Log.w(TAG, "Gemini TTS fallback: $msg") }
                            },
                        )
                        if (item.generation != speechArbiter.currentGeneration()) continue
                        if (ok) {
                            neuralAudioEmittedForGen = item.generation
                        } else {
                            // Hard-stop any residual Neural PCM and lock the REST of this turn to Local TTS
                            // so voices NEVER overlap or ping-pong mid-answer.
                            audioPipeline.stopPlaybackImmediately()
                            playbackEndEstimatedMs = 0L
                            speechArbiter.lockTurnToLocal(item.generation)
                            speakLocallyInternal(
                                text = clean,
                                useAddQueue = false,
                                forceSpeak = false,
                                emotion = item.emotion,
                                generation = item.generation,
                            )
                            localQueueStartedForTurn = true
                        }
                    } else {
                        speakLocallyInternal(
                            text = clean,
                            useAddQueue = localQueueStartedForTurn,
                            forceSpeak = false,
                            emotion = item.emotion,
                            generation = item.generation,
                        )
                        localQueueStartedForTurn = true
                    }
                }
                if (item.isFinalSegment && item.generation == speechArbiter.currentGeneration()) {
                    localQueueStartedForTurn = false
                    flushPendingAssistantPersist()
                    if (!speechArbiter.isTurnLockedToLocal(item.generation) && neuralAudioEmittedForGen == item.generation) {
                        val remainingMs = (playbackEndEstimatedMs - System.currentTimeMillis()).coerceIn(0L, 12_000L)
                        if (remainingMs > 0L) {
                            withContext(Dispatchers.IO) { delay(remainingMs) }
                        }
                        if (speechArbiter.releaseIfCurrent(SpeechOwner.NEURAL_PCM, item.generation)) {
                            abandonSpeechAudioFocus()
                            if (_state.value == AgentState.SPEAKING) {
                                _state.value = if (activeBackend?.isReady == true) AgentState.IDLE else AgentState.DISCONNECTED
                            }
                            scheduleDuplexAutoResumeIfNeeded()
                        }
                    }
                }
            }
        }
    }

    fun speakProactiveNotice(text: String) {
        if (quietModeEnabled || text.isBlank()) return
        speakLocally(text = text.trim(), useAddQueue = false, forceSpeak = true, emotion = AgentEmotion.NEUTRAL)
    }

    private fun speakLocally(
        text: String,
        useAddQueue: Boolean = false,
        forceSpeak: Boolean = false,
        emotion: AgentEmotion = _emotion.value,
    ) {
        if ((!ttsReadoutEnabled && !forceSpeak) || !ttsReady) return
        val claim = speechArbiter.claim(SpeechOwner.LOCAL_TTS, resetTurn = !useAddQueue)
        if (claim.shouldStopNeural) {
            geminiTtsClient.cancelActive()
            while (ttsQueue.tryReceive().isSuccess) {
                // drain pending neural sentences
            }
        }
        if (claim.shouldStopPcm) {
            audioPipeline.stopPlaybackImmediately()
            playbackEndEstimatedMs = 0L
        }
        speakLocallyInternal(
            text = text,
            useAddQueue = useAddQueue,
            forceSpeak = forceSpeak,
            emotion = emotion,
            generation = claim.generation,
        )
    }

    private fun speakLocallyInternal(
        text: String,
        useAddQueue: Boolean,
        forceSpeak: Boolean,
        emotion: AgentEmotion,
        generation: Long,
    ) {
        if ((!ttsReadoutEnabled && !forceSpeak) || !ttsReady) return
        val engine = tts ?: return
        val lang = DynamicLocaleManager.activeLanguageTag()
        val isId = DynamicLocaleManager.isIndonesian(lang)
        val preferred = if (isId) offlineTtsVoiceId else offlineTtsVoiceEn
        // Uses cached voice selection — only calls setVoice() when locale/preference actually changed!
        _offlineTtsStatus.value = OfflineTtsVoiceSelector.applyBestOfflineVoice(engine, lang, preferred, forceApply = false)
        val (rate, pitch) = OfflineSpeechNormalizer.prosodyForEmotion(
            emotion = emotion,
            baseRate = offlineTtsRate,
            basePitch = offlineTtsPitch,
            enableEmotionProsody = offlineTtsEmotionProsody,
        )
        runCatching {
            engine.setSpeechRate(rate)
            engine.setPitch(pitch)
        }
        val spoken = OfflineSpeechNormalizer.normalize(text, isId)
        if (spoken.isBlank()) return
        requestSpeechAudioFocus()
        val queueMode = if (useAddQueue) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH
        val uttId = "sm_${generation}_${localUtteranceSeq.getAndIncrement()}"
        runCatching { engine.speak(spoken, queueMode, null, uttId) }
    }

    private fun parseUtteranceGen(utteranceId: String?): Long? {
        if (utteranceId.isNullOrBlank() || !utteranceId.startsWith("sm_")) return null
        return utteranceId.removePrefix("sm_").substringBefore('_').toLongOrNull()
    }

    private fun requestSpeechAudioFocus() {
        val am = audioManager ?: return
        if (hasAudioFocus) return
        val useComm = _isDuplexSessionActive.value && useCommunicationAudioRoute
        val usage = if (useComm) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA
        val legacyStream = if (useComm) AudioManager.STREAM_VOICE_CALL else AudioManager.STREAM_MUSIC
        val granted = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(usage)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    .setOnAudioFocusChangeListener { /* graceful transient ducking */ }
                    .build()
                audioFocusRequest = req
                am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    null,
                    legacyStream,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
                ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }
        }.getOrDefault(false)
        hasAudioFocus = granted
    }

    private fun abandonSpeechAudioFocus() {
        if (!hasAudioFocus) return
        val am = audioManager ?: return
        hasAudioFocus = false
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                (audioFocusRequest as? AudioFocusRequest)?.let { am.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        }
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
