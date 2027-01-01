package com.scalemind.ai

import android.app.Application
import com.scalemind.core.ai.contract.AgentEmotion
import com.scalemind.core.ai.contract.TranscriptEntry
import com.scalemind.core.ai.memory.AgentContextBuilder
import com.scalemind.core.ai.memory.MemoryItem
import com.scalemind.core.ai.memory.NoteItem
import com.scalemind.core.ai.memory.PatternItem
import com.scalemind.core.ai.memory.PatternLearnerEngine
import com.scalemind.core.ai.offline.OfflineIntentTrainer
import com.scalemind.core.ai.offline.TrainerStats
import com.scalemind.core.ai.offline.TrainingExample
import com.scalemind.core.ai.proactive.ContainerProfileInfo
import com.scalemind.core.ai.proactive.ItemPriceInfo
import com.scalemind.core.ai.proactive.ScaleProactiveEngine
import com.scalemind.core.ai.recipe.NoteRecipeParser
import com.scalemind.core.ai.recipe.RecipeRunnerEngine
import com.scalemind.core.ai.recipe.RecipeSessionStatus
import com.scalemind.core.ai.security.AgentCredentialStore
import com.scalemind.core.ai.session.AgentSessionController
import com.scalemind.core.data.ScaleMindDatabase
import com.scalemind.core.data.entity.AgentMemoryEntity
import com.scalemind.core.data.entity.AgentMessageEntity
import com.scalemind.core.data.entity.AgentNoteEntity
import com.scalemind.core.data.entity.ContainerProfileEntity
import com.scalemind.core.data.entity.ItemPriceEntity
import com.scalemind.core.data.entity.OfflineTrainingExampleEntity
import com.scalemind.core.data.entity.RecipeSessionStateEntity
import com.scalemind.core.data.entity.ScalePatternEntity
import com.scalemind.core.scalelink.protocol.ScaleCommand
import com.scalemind.core.scalelink.transport.ScaleTransportManager
import com.scalemind.feature.barista.audio.BrewCoachCuePlayer
import com.scalemind.feature.barista.data.BaristaDraftPrefs
import com.scalemind.feature.barista.engine.BaristaBrewController
import com.scalemind.feature.barista.engine.BaristaVoiceCue
import com.scalemind.feature.barista.engine.BrewSideEffect
import com.scalemind.feature.barista.engine.CoachCueEvent
import com.scalemind.core.ui.audio.ScaleAudioBeepPlayer
import com.scalemind.core.ui.audio.ScaleBeepEngine
import com.scalemind.core.ui.audio.ScaleBeepEvent
import com.scalemind.core.ui.i18n.DynamicLocaleManager
import com.scalemind.core.ui.settings.ScaleSettingsStore
import com.scalemind.core.ui.time.AppTimeConfig
import com.scalemind.core.ui.time.AppTimeManager
import com.scalemind.core.ui.time.HeaderClockMode
import com.scalemind.core.ui.time.TimeZoneMode
import com.scalemind.core.vision.VisionRuntimeCoordinator
import com.scalemind.core.vision.contract.LocalVisionEngineMode
import com.scalemind.core.vision.contract.VisionConfig
import com.scalemind.core.vision.contract.VisionTriggerMode
import com.scalemind.core.vision.training.VisionMatchSensitivity
import com.scalemind.core.vision.training.VisionPrototypeStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.conscrypt.Conscrypt
import java.security.Security
import java.util.Calendar

class ScaleMindApplication : Application() {
    val database: ScaleMindDatabase by lazy { ScaleMindDatabase.getInstance(applicationContext) }
    val transport: ScaleTransportManager by lazy { ScaleTransportManager(applicationContext) }
    val settingsStore: ScaleSettingsStore by lazy { ScaleSettingsStore(applicationContext) }
    val beepEngine: ScaleBeepEngine by lazy { ScaleBeepEngine() }
    val beepPlayer: ScaleAudioBeepPlayer by lazy { ScaleAudioBeepPlayer(applicationContext) }
    val credentialStore: AgentCredentialStore by lazy { AgentCredentialStore(applicationContext) }
    val proactiveEngine: ScaleProactiveEngine by lazy { ScaleProactiveEngine() }
    val recipeRunner: RecipeRunnerEngine by lazy { RecipeRunnerEngine() }
    val offlineTrainer: OfflineIntentTrainer by lazy { OfflineIntentTrainer() }
    val baristaDraftPrefs: BaristaDraftPrefs by lazy { BaristaDraftPrefs(applicationContext) }
    val baristaCuePlayer: BrewCoachCuePlayer by lazy { BrewCoachCuePlayer(applicationContext) }
    val baristaController: BaristaBrewController by lazy {
        BaristaBrewController(
            draftPrefs = baristaDraftPrefs,
            onTareRequest = { appScope.launch { transport.sendCommand(ScaleCommand.Tare) } },
            onSideEffectCue = { eff ->
                val audioOn = baristaController.state.value.audioCueEnabled
                when (eff) {
                    BrewSideEffect.BrewStarted -> baristaCuePlayer.playBrewStartCue(audioOn)
                    BrewSideEffect.BrewAutoFrozen -> baristaCuePlayer.playTargetReachedCue(audioOn)
                    is BrewSideEffect.CountdownTick -> baristaCuePlayer.playCountdownTick(audioOn)
                    BrewSideEffect.CountdownComplete -> baristaCuePlayer.playBrewStartCue(audioOn)
                    BrewSideEffect.SaturationSlow -> baristaCuePlayer.playWarningCue(audioOn)
                    else -> Unit
                }
            },
            onCoachCue = { cue ->
                val audioOn = baristaController.state.value.audioCueEnabled
                when (cue) {
                    is CoachCueEvent.PreStageTransition -> baristaCuePlayer.playPreStageCue(audioOn)
                    is CoachCueEvent.TargetMassReached -> baristaCuePlayer.playTargetReachedCue(audioOn)
                }
            },
            onAdvisorCue = { cue ->
                val audioOn = baristaController.state.value.audioCueEnabled
                when (cue) {
                    BaristaVoiceCue.ESPRESSO_SATURATION_SLOW,
                    BaristaVoiceCue.HAND_EXCEEDED,
                    BaristaVoiceCue.ESPRESSO_EXCEEDED,
                    BaristaVoiceCue.HAND_FAST_FINISH,
                    -> baristaCuePlayer.playWarningCue(audioOn)
                    BaristaVoiceCue.HAND_NEAR,
                    BaristaVoiceCue.ESPRESSO_NEAR,
                    -> baristaCuePlayer.playPreStageCue(audioOn)
                    BaristaVoiceCue.HAND_REACHED,
                    BaristaVoiceCue.ESPRESSO_REACHED,
                    -> baristaCuePlayer.playTargetReachedCue(audioOn)
                    else -> Unit
                }
            },
            onCoachAnnouncement = { msg ->
                if (!agentController.isMicCapturing.value) {
                    agentController.speakProactiveNotice(msg)
                }
            },
            isIndonesianProvider = { DynamicLocaleManager.isIndonesian() },
        )
    }

    // Lazy Total-Disable Vision Coordinator: never allocated until the user enables Vision in Settings.
    @Volatile
    private var visionCoordinatorInstance: VisionRuntimeCoordinator? = null

    private val visionPrototypeStore: VisionPrototypeStore by lazy {
        VisionPrototypeStore(applicationContext)
    }

    fun visionCoordinatorOrNull(): VisionRuntimeCoordinator? = visionCoordinatorInstance

    @Synchronized
    fun getOrCreateVisionCoordinator(): VisionRuntimeCoordinator {
        val current = visionCoordinatorInstance
        if (current != null) return current
        val s = settingsStore.settings.value
        val cfg = VisionConfig(
            enabled = s.visionEnabled,
            mode = VisionTriggerMode.fromName(s.visionTriggerMode),
            engineMode = LocalVisionEngineMode.fromName(s.visionEngineMode),
            maxRoiEmbeddingsPerFrame = s.visionMaxRoiPerFrame,
            stableWeightDeltaGrams = s.visionDeltaGrams,
            eventCooldownMs = s.visionCooldownMs,
            maxSnapshotDimensionPx = s.visionMaxSnapshotDimPx,
        )
        return VisionRuntimeCoordinator(applicationContext, initialConfig = cfg).also { coord ->
            coord.setPrototypeDataProvider {
                visionPrototypeStore.currentDatasetVersion() to visionPrototypeStore.loadAll()
            }
            coord.updatePrototypeMatcherConfig(
                sensitivity = VisionMatchSensitivity.fromName(s.visionMatchSensitivity),
                weightFusionEnabled = s.visionWeightFusionEnabled,
            )
            visionCoordinatorInstance = coord
        }
    }

    @Synchronized
    fun syncVisionConfigFromSettings() {
        val s = settingsStore.settings.value
        if (!s.visionEnabled) {
            releaseVisionIfActive()
            return
        }
        val coord = getOrCreateVisionCoordinator()
        coord.updatePrototypeMatcherConfig(
            sensitivity = VisionMatchSensitivity.fromName(s.visionMatchSensitivity),
            weightFusionEnabled = s.visionWeightFusionEnabled,
        )
        coord.updateConfig(
            VisionConfig(
                enabled = true,
                mode = VisionTriggerMode.fromName(s.visionTriggerMode),
                engineMode = LocalVisionEngineMode.fromName(s.visionEngineMode),
                maxRoiEmbeddingsPerFrame = s.visionMaxRoiPerFrame,
                stableWeightDeltaGrams = s.visionDeltaGrams,
                eventCooldownMs = s.visionCooldownMs,
                maxSnapshotDimensionPx = s.visionMaxSnapshotDimPx,
            ),
        )
    }

    @Synchronized
    fun releaseVisionIfActive() {
        val current = visionCoordinatorInstance ?: return
        runCatching { current.releaseAll() }
        visionCoordinatorInstance = null
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var cachedSeedExamples: List<TrainingExample> = emptyList()
    private val _trainerStats = MutableStateFlow(offlineTrainer.getStats())
    val trainerStats: StateFlow<TrainerStats> = _trainerStats.asStateFlow()

    val agentController: AgentSessionController by lazy {
        AgentSessionController(
            context = applicationContext,
            onPersistMessage = { entry ->
                database.agentMessageDao().insert(
                    AgentMessageEntity(
                        sessionId = "default",
                        role = entry.role.name,
                        text = entry.text,
                        emotion = entry.emotion.wireName,
                        timestampMs = entry.timestampMs,
                    ),
                )
            },
            contextProvider = { buildLiveAgentContext() },
        )
    }

    override fun onCreate() {
        super.onCreate()
        // Enable TLS 1.3 via Conscrypt on Android 6.0-9 (API 23-28)
        runCatching { Security.insertProviderAt(Conscrypt.newProvider(), 1) }
        val initSettings = settingsStore.settings.value
        AppTimeManager.currentConfig = AppTimeConfig(
            timeZoneMode = TimeZoneMode.fromName(initSettings.timeZoneMode),
            manualOffsetMinutes = initSettings.timeManualOffsetMinutes,
            use24Hour = initSettings.timeUse24Hour,
            showSeconds = initSettings.timeShowSeconds,
            headerClockMode = HeaderClockMode.fromName(initSettings.headerClockMode),
        )
        proactiveEngine.recipeHook = recipeRunner
        appScope.launch {
            initializeOfflineTrainer()
            restoreActiveRecipeSession()
        }
    }

    suspend fun initializeOfflineTrainer() = withContext(Dispatchers.IO) {
        val seedJson = runCatching {
            assets.open("offline_intents_seed.json").bufferedReader().use { it.readText() }
        }.getOrDefault("{\"examples\":[]}")
        val seeds = OfflineIntentTrainer.parseExamplesJson(seedJson, defaultSource = "SEED")
        cachedSeedExamples = seeds
        val userEntities = database.offlineTrainingDao().getAll()
        val userExamples = userEntities.map {
            TrainingExample(
                text = it.text,
                intentName = it.intentName,
                languageTag = it.languageTag,
                source = it.source,
            )
        }
        offlineTrainer.loadSeedAndUser(seeds, userExamples)
        _trainerStats.value = offlineTrainer.getStats()
    }

    suspend fun teachOfflineIntent(
        text: String,
        intentName: String,
        lang: String = DynamicLocaleManager.activeLanguageTag(),
        source: String = "USER_CORRECTION",
    ): Boolean = withContext(Dispatchers.IO) {
        val normLang = OfflineIntentTrainer.normalizeLang(lang)
        val ex = TrainingExample(text = text.trim(), intentName = intentName, languageTag = normLang, source = source)
        val ok = offlineTrainer.addUserExample(ex)
        if (ok) {
            database.offlineTrainingDao().upsert(
                OfflineTrainingExampleEntity(
                    text = ex.text,
                    normalizedText = OfflineIntentTrainer.normalizeText(ex.text),
                    intentName = ex.intentName,
                    languageTag = ex.languageTag,
                    source = ex.source,
                    createdAtMs = System.currentTimeMillis(),
                ),
            )
            _trainerStats.value = offlineTrainer.getStats()
        }
        ok
    }

    suspend fun deleteOfflineExample(entity: OfflineTrainingExampleEntity) = withContext(Dispatchers.IO) {
        database.offlineTrainingDao().deleteById(entity.id)
        offlineTrainer.removeUserExample(entity.text, entity.languageTag)
        _trainerStats.value = offlineTrainer.getStats()
    }

    suspend fun updateOfflineExample(
        existing: OfflineTrainingExampleEntity,
        newPhrase: String,
        newIntent: String,
    ): Boolean = withContext(Dispatchers.IO) {
        val cleaned = newPhrase.trim()
        if (cleaned.isEmpty()) return@withContext false
        val normLang = OfflineIntentTrainer.normalizeLang(existing.languageTag)
        val updated = TrainingExample(text = cleaned, intentName = newIntent, languageTag = normLang, source = existing.source)
        val added = offlineTrainer.addUserExample(updated)
        if (!added) return@withContext false
        // Remove old phrase if normalized text changed
        val oldNorm = OfflineIntentTrainer.normalizeText(existing.text)
        val newNorm = OfflineIntentTrainer.normalizeText(cleaned)
        if (oldNorm != newNorm) {
            offlineTrainer.removeUserExample(existing.text, existing.languageTag)
            database.offlineTrainingDao().deleteById(existing.id)
        }
        database.offlineTrainingDao().upsert(
            OfflineTrainingExampleEntity(
                id = if (oldNorm == newNorm) existing.id else 0L,
                text = cleaned,
                normalizedText = newNorm,
                intentName = newIntent,
                languageTag = normLang,
                source = existing.source,
                createdAtMs = System.currentTimeMillis(),
            ),
        )
        _trainerStats.value = offlineTrainer.getStats()
        true
    }

    suspend fun resetOfflineTrainerToSeed() = withContext(Dispatchers.IO) {
        database.offlineTrainingDao().clearAll()
        offlineTrainer.loadSeedAndUser(cachedSeedExamples, emptyList())
        _trainerStats.value = offlineTrainer.getStats()
    }

    suspend fun importOfflineTrainingJson(json: String): Int = withContext(Dispatchers.IO) {
        val imported = offlineTrainer.importExamplesJson(json, source = "IMPORTED")
        if (imported.isNotEmpty()) {
            val now = System.currentTimeMillis()
            database.offlineTrainingDao().upsertAll(
                imported.map { ex ->
                    OfflineTrainingExampleEntity(
                        text = ex.text,
                        normalizedText = OfflineIntentTrainer.normalizeText(ex.text),
                        intentName = ex.intentName,
                        languageTag = ex.languageTag,
                        source = ex.source,
                        createdAtMs = now,
                    )
                },
            )
            _trainerStats.value = offlineTrainer.getStats()
        }
        imported.size
    }

    suspend fun persistActiveRecipeSession() = withContext(Dispatchers.IO) {
        val s = recipeRunner.state.value
        if (s.steps.isEmpty()) return@withContext
        val now = System.currentTimeMillis()
        database.recipeSessionDao().upsert(
            RecipeSessionStateEntity(
                id = s.sessionId,
                noteId = s.noteId,
                title = s.title,
                stepsJson = NoteRecipeParser.stepsToJson(s.steps),
                currentStepIndex = s.currentStepIndex,
                scaleFactor = s.scaleFactor,
                status = s.status.name,
                actualLogJson = recipeRunner.actualsToJson(),
                startedAtMs = now,
                updatedAtMs = now,
            ),
        )
    }

    private suspend fun restoreActiveRecipeSession() {
        val active = runCatching { database.recipeSessionDao().getActive() }.getOrNull() ?: return
        val steps = NoteRecipeParser.stepsFromJson(active.stepsJson)
        if (steps.isEmpty()) return
        recipeRunner.start(
            title = active.title,
            steps = steps,
            noteId = active.noteId,
            sessionId = active.id,
            scaleFactor = active.scaleFactor,
            startStepIndex = active.currentStepIndex,
            isId = DynamicLocaleManager.isIndonesian(),
        )
        if (active.status == RecipeSessionStatus.PAUSED.name) {
            recipeRunner.pauseOrResume()
        }
    }

    suspend fun buildLiveAgentContext(): String = withContext(Dispatchers.IO) {
        val lang = DynamicLocaleManager.activeLanguageTag()
        val memories = database.agentMemoryDao().getTopForContext(12).map { it.toDomain() }
        val patterns = database.scalePatternDao().getTopPatterns(minSamples = 2, limit = 6).map { it.toDomain() }
        val notes = database.agentNoteDao().getPinnedOrRecent(6).map { it.toDomain() }
        val recentMsgs = database.agentMessageDao().getRecent(10).map { it.toTranscript() }
        val topPrices = database.itemPriceDao().getAll().take(15).map { it.toDomain() }
        val isId = lang == "id" || lang == "in"
        val combinedRecipeSummary = listOfNotNull(
            recipeRunner.buildPromptSummary(isId),
            baristaController.buildPromptSummary(isId),
        ).joinToString(" | ").ifBlank { null }
        AgentContextBuilder.buildPromptBlock(
            languageTag = lang,
            memories = memories,
            patterns = patterns,
            notes = notes,
            recentMessages = recentMsgs,
            maxChars = if (settingsStore.settings.value.lowTokenMode) 900 else AgentContextBuilder.DEFAULT_MAX_CHARS,
            activeContainer = proactiveEngine.activeContainer,
            topPrices = topPrices,
            activeRecipeSummary = combinedRecipeSummary,
            localTimeAnchor = AppTimeManager.formatAiTimeAnchor(
                ms = System.currentTimeMillis(),
                locale = if (lang == "id" || lang == "in") java.util.Locale("id", "ID") else java.util.Locale.US,
            ),
            activeVisionSummary = if (
                settingsStore.settings.value.visionEnabled &&
                visionCoordinatorInstance?.isBypassingLocalInference != true
            ) {
                visionCoordinatorInstance?.latestContextSummary()
            } else {
                null
            },
        )
    }

    suspend fun loadHydratedTranscript(limit: Int = 50): List<TranscriptEntry> = withContext(Dispatchers.IO) {
        database.agentMessageDao().getRecent(limit).map { it.toTranscript() }
    }

    suspend fun recordPatternObservation(
        domain: String,
        label: String,
        weightGrams: Float? = null,
        tempCelsius: Float? = null,
        unitSymbol: String? = null,
    ) = withContext(Dispatchers.IO) {
        val normKey = PatternLearnerEngine.normalizeKey("${domain.lowercase()}:$label")
        val existing = database.scalePatternDao().getByKey(normKey)?.toDomain()
        val existingMem = database.agentMemoryDao().getByKey("pattern:$normKey")?.toDomain()
        val hour = AppTimeManager.hourOfDay(System.currentTimeMillis())
        val result = PatternLearnerEngine.applyObservation(
            existing = existing,
            obs = PatternLearnerEngine.Observation(
                patternKey = normKey,
                domain = domain,
                label = label,
                weightGrams = weightGrams,
                tempCelsius = tempCelsius,
                unitSymbol = unitSymbol,
                hourOfDay = hour,
            ),
            existingMemory = existingMem,
            languageTag = DynamicLocaleManager.activeLanguageTag(),
        )
        database.scalePatternDao().upsert(result.updatedPattern.toEntity())
        result.promotedMemory?.let { mem ->
            database.agentMemoryDao().upsert(mem.toEntity())
        }
    }
}

fun AgentMemoryEntity.toDomain(): MemoryItem = MemoryItem(
    id = id,
    key = key,
    category = category,
    content = content,
    confidence = confidence,
    source = source,
    hitCount = hitCount,
    pinned = pinned,
    updatedAtMs = updatedAtMs,
)

fun MemoryItem.toEntity(): AgentMemoryEntity = AgentMemoryEntity(
    id = id,
    key = key,
    category = category,
    content = content,
    confidence = confidence,
    source = source,
    hitCount = hitCount,
    pinned = pinned,
    updatedAtMs = updatedAtMs,
)

fun AgentNoteEntity.toDomain(): NoteItem = NoteItem(
    id = id,
    title = title,
    body = body,
    category = category,
    weightGrams = weightGrams,
    tempCelsius = tempCelsius,
    pinned = pinned,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs,
)

fun ScalePatternEntity.toDomain(): PatternItem = PatternItem(
    id = id,
    patternKey = patternKey,
    domain = domain,
    label = label,
    typicalWeightGrams = typicalWeightGrams,
    typicalTempC = typicalTempC,
    typicalUnit = typicalUnit,
    typicalHourOfDay = typicalHourOfDay,
    sampleCount = sampleCount,
    lastSeenMs = lastSeenMs,
)

fun PatternItem.toEntity(): ScalePatternEntity = ScalePatternEntity(
    id = id,
    patternKey = patternKey,
    domain = domain,
    label = label,
    typicalWeightGrams = typicalWeightGrams,
    typicalTempC = typicalTempC,
    typicalUnit = typicalUnit,
    typicalHourOfDay = typicalHourOfDay,
    sampleCount = sampleCount,
    lastSeenMs = lastSeenMs,
)

fun AgentMessageEntity.toTranscript(): TranscriptEntry = TranscriptEntry(
    id = id,
    role = runCatching { TranscriptEntry.Role.valueOf(role) }.getOrDefault(TranscriptEntry.Role.SYSTEM),
    text = text,
    emotion = AgentEmotion.fromWire(emotion),
    timestampMs = timestampMs,
)

fun ItemPriceEntity.toDomain(): ItemPriceInfo = ItemPriceInfo(
    id = id,
    itemKey = itemKey,
    displayName = displayName,
    aliases = aliasesCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() },
    pricePerBaseUnit = pricePerBaseUnit,
    baseUnitGrams = baseUnitGrams,
    baseUnitLabel = baseUnitLabel,
    currency = currency,
    typicalUnitWeightG = typicalUnitWeightG,
    useCount = useCount,
    updatedAtMs = updatedAtMs,
)

fun ContainerProfileEntity.toDomain(): ContainerProfileInfo = ContainerProfileInfo(
    id = id,
    containerKey = containerKey,
    name = name,
    tareWeightGrams = tareWeightGrams,
    toleranceGrams = toleranceGrams,
    autoTareEnabled = autoTareEnabled,
    useCount = useCount,
    lastUsedMs = lastUsedMs,
    source = source,
)
