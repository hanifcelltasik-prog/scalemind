package com.scalemind.feature.barista.engine

import com.scalemind.core.data.entity.BaristaBeanEntity
import com.scalemind.core.data.entity.BaristaRecipeWithSteps
import com.scalemind.core.scalelink.protocol.TelemetryFrame
import com.scalemind.core.ui.i18n.MassUnit
import com.scalemind.feature.barista.data.BaristaDraftPrefs
import com.scalemind.feature.barista.data.BaristaDraftSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

data class BaristaChartPoint(
    val timestampMs: Long,
    val massGrams: Float,
    val flowRateGs: Float,
    val temperatureCelsius: Float? = null,
)

/**
 * Immutable snapshot captured when a brew freezes or finishes manually so the
 * SCA sensory modal always saves the exact curve/metrics even if live telemetry continues.
 */
data class FrozenBrewDraft(
    val snapshot: BrewFsmSnapshot,
    val peakFlowGs: Float,
    val avgTempCelsius: Float?,
    val activeRecipeId: String?,
    val activeBeanId: String?,
    val defaultBeanName: String,
    val recordedPoints: List<BaristaChartPoint>,
)

data class BaristaUiState(
    val snapshot: BrewFsmSnapshot,
    val thermalZone: BrewThermalZone = BrewThermalZone.NO_PROBE,
    val phase: BrewPhase = BrewPhase.IDLE,
    val liveTempCelsius: Float? = null,
    val peakFlowGs: Float = 0f,
    val avgTempCelsius: Float? = null,
    val recordedPoints: List<BaristaChartPoint> = emptyList(),
    val ghostPoints: List<BaristaChartPoint> = emptyList(),
    val ghostTitle: String? = null,
    val activeRecipe: BaristaRecipeWithSteps? = null,
    val activeBeanId: String? = null,
    val activeBeanName: String? = null,
    val coachStatus: BrewCoachStatus? = null,
    val lastAdvisorCue: BaristaVoiceCue? = null,
    val frozenDraft: FrozenBrewDraft? = null,
    val audioCueEnabled: Boolean = true,
    val ttsCoachEnabled: Boolean = false,
    val countdownEnabled: Boolean = false,
    val displayUnit: MassUnit = MassUnit.GRAMS,
    val isReplaying: Boolean = false,
    val isReplayPaused: Boolean = false,
    val replaySpeed: Int = 1,
    val replayProgress: Float = 0f,
    val replaySourceTitle: String? = null,
) {
    val isBrewActive: Boolean
        get() = snapshot.state == BaristaBrewState.BREWING ||
            snapshot.state == BaristaBrewState.SATURATING ||
            snapshot.state == BaristaBrewState.PAUSED ||
            snapshot.state == BaristaBrewState.TARE_SETTLING ||
            snapshot.state == BaristaBrewState.ARMED_COUNTDOWN
}

/**
 * Application-scoped Barista state holder shared by BOTH `:feature:barista` UI and `:core:ai` tools.
 * Survives tab switches and persists dose/ratio/mode drafts across app restarts.
 */
class BaristaBrewController(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val draftPrefs: BaristaDraftPrefs? = null,
    private val onTareRequest: () -> Unit = {},
    private val onSideEffectCue: (BrewSideEffect) -> Unit = {},
    private val onCoachCue: (CoachCueEvent) -> Unit = {},
    private val onAdvisorCue: (BaristaVoiceCue) -> Unit = {},
    private val onCoachAnnouncement: (String) -> Unit = {},
    private val isIndonesianProvider: () -> Boolean = { false },
) {
    private val lock = Any()
    private val flowFilter = BaristaFlowFilter()
    private val cueAdvisor = BaristaCueAdvisor()
    private val replayEngine = BaristaReplayEngine()

    private var draft: BaristaDraftSettings = draftPrefs?.load() ?: BaristaDraftSettings()
    private val initialMode = runCatching { BaristaBrewMode.valueOf(draft.lastMode) }.getOrDefault(BaristaBrewMode.POUR_OVER)
    private val initialDose = if (initialMode == BaristaBrewMode.ESPRESSO) draft.espressoDoseG else draft.pourOverDoseG
    private val initialRatio = if (initialMode == BaristaBrewMode.ESPRESSO) draft.espressoRatio else draft.pourOverRatio

    private val fsm = BaristaBrewFsm(
        initialMode = initialMode,
        initialDoseGrams = initialDose,
        initialTargetRatio = initialRatio,
        initialCountdownEnabled = draft.countdownEnabled,
    )
    private var coachEngine = BrewCoachEngine(emptyList())
    private var activeRecipe: BaristaRecipeWithSteps? = null
    private var recordedPoints = ArrayList<BaristaChartPoint>(400)
    private var peakFlowGs = 0f
    private var tempSum = 0f
    private var tempSamples = 0
    private var lastPointRecordMs = -1L
    private var lastKnownTempC: Float? = null

    private val _state = MutableStateFlow(
        BaristaUiState(
            snapshot = fsm.snapshot(0L),
            audioCueEnabled = draft.audioCueEnabled,
            ttsCoachEnabled = draft.ttsCoachEnabled,
            countdownEnabled = draft.countdownEnabled,
            activeBeanId = draft.activeBeanId,
            activeBeanName = draft.activeBeanName,
        ),
    )
    val state: StateFlow<BaristaUiState> = _state.asStateFlow()

    fun onTelemetry(frame: TelemetryFrame) {
        if (replayEngine.isActive) return
        processTelemetrySample(
            massGrams = frame.weightGrams,
            temperatureCelsius = frame.temperatureCelsius,
            sampleTimestampMs = if (frame.timestampMs > 0L) frame.timestampMs else clockMs(),
            isReplaySample = false,
        )
    }

    private fun processTelemetrySample(
        massGrams: Float,
        temperatureCelsius: Float?,
        sampleTimestampMs: Long,
        isReplaySample: Boolean,
        forcedFlowRateGs: Float? = null,
    ) {
        val nowMs = clockMs()
        val cueEvents = mutableListOf<CoachCueEvent>()
        val sideEffects = mutableListOf<BrewSideEffect>()
        val advisorCues = mutableListOf<BaristaVoiceCue>()
        var newDraft: FrozenBrewDraft? = null

        synchronized(lock) {
            val filtered = flowFilter.pushSample(
                massGrams = massGrams,
                temperatureCelsius = temperatureCelsius,
                timestampMs = sampleTimestampMs,
            )
            val effectiveFlow = forcedFlowRateGs ?: filtered.smoothedFlowRateGs
            lastKnownTempC = filtered.temperatureCelsius

            val result = fsm.onTelemetry(
                scaleWeightGrams = filtered.massGrams,
                flowRateGs = effectiveFlow,
                nowMs = nowMs,
            )
            sideEffects.addAll(result.sideEffects)

            result.sideEffects.forEach { eff ->
                when (eff) {
                    BrewSideEffect.BrewStarted -> {
                        if (result.snapshot.mode != BaristaBrewMode.ESPRESSO || recordedPoints.isEmpty()) {
                            clearRecordingLocked()
                        }
                    }
                    BrewSideEffect.SaturationStarted -> {
                        clearRecordingLocked()
                    }
                    BrewSideEffect.BrewAutoFrozen -> {
                        if (!isReplaySample) {
                            newDraft = captureFrozenDraftLocked(result.snapshot)
                        }
                    }
                    else -> Unit
                }
            }

            var coachStatus: BrewCoachStatus? = _state.value.coachStatus
            if (result.snapshot.state == BaristaBrewState.BREWING ||
                result.snapshot.state == BaristaBrewState.SATURATING
            ) {
                if (effectiveFlow > peakFlowGs) {
                    peakFlowGs = effectiveFlow
                }
                filtered.temperatureCelsius?.let {
                    tempSum += it
                    tempSamples++
                }
                val elapsedMs = result.snapshot.elapsedMillis
                if (lastPointRecordMs < 0L || elapsedMs - lastPointRecordMs >= POINT_SAMPLE_INTERVAL_MS) {
                    lastPointRecordMs = elapsedMs
                    appendChartPointLocked(
                        BaristaChartPoint(
                            timestampMs = elapsedMs,
                            massGrams = result.snapshot.currentWeightGrams,
                            flowRateGs = effectiveFlow,
                            temperatureCelsius = filtered.temperatureCelsius,
                        ),
                    )
                }
                coachStatus = coachEngine.evaluate(
                    elapsedSeconds = (elapsedMs / 1000L).toInt(),
                    currentMassGrams = result.snapshot.currentWeightGrams,
                )
                cueEvents.addAll(coachStatus.cues)
            }

            val targetDur = activeRecipe?.recipe?.targetTimeSeconds ?: 180
            advisorCues.addAll(cueAdvisor.evaluate(result.snapshot, targetDurationSeconds = targetDur))

            _state.update { cur ->
                cur.copy(
                    snapshot = result.snapshot,
                    thermalZone = filtered.thermalZone,
                    phase = filtered.phase,
                    liveTempCelsius = filtered.temperatureCelsius,
                    peakFlowGs = peakFlowGs,
                    avgTempCelsius = computeAvgTempLocked(),
                    recordedPoints = recordedPoints.toList(),
                    coachStatus = coachStatus,
                    lastAdvisorCue = advisorCues.lastOrNull() ?: cur.lastAdvisorCue,
                    frozenDraft = newDraft ?: cur.frozenDraft,
                    isReplaying = replayEngine.isActive,
                    isReplayPaused = replayEngine.isPaused,
                    replaySpeed = replayEngine.speedMultiplier,
                    replayProgress = replayEngine.progressFraction(),
                    replaySourceTitle = replayEngine.sourceTitle,
                )
            }
        }

        if (!isReplaySample) {
            dispatchSideEffects(sideEffects)
            dispatchCoachCues(cueEvents)
            dispatchAdvisorCues(advisorCues)
        }
    }

    /** Refreshes live elapsed timer, countdown 3-2-1, saturation-slow warning, and replay playback. */
    fun refreshTimerTick() {
        val nowMs = clockMs()
        if (replayEngine.isActive) {
            val due = replayEngine.pollDuePoints(nowMs)
            due.forEach { pt ->
                processTelemetrySample(
                    massGrams = pt.massGrams,
                    temperatureCelsius = pt.temperatureCelsius,
                    sampleTimestampMs = pt.timestampMs + 1_000L,
                    isReplaySample = true,
                    forcedFlowRateGs = pt.flowRateGs,
                )
            }
            if (!replayEngine.isActive) {
                _state.update {
                    it.copy(
                        isReplaying = false,
                        isReplayPaused = false,
                        replayProgress = 1f,
                    )
                }
            } else {
                _state.update {
                    it.copy(
                        isReplaying = true,
                        isReplayPaused = replayEngine.isPaused,
                        replayProgress = replayEngine.progressFraction(),
                    )
                }
            }
            return
        }

        val sideEffects = mutableListOf<BrewSideEffect>()
        val advisorCues = mutableListOf<BaristaVoiceCue>()
        synchronized(lock) {
            val tickRes = fsm.tick(nowMs)
            sideEffects.addAll(tickRes.sideEffects)
            val snap = tickRes.snapshot
            if (snap.state == BaristaBrewState.BREWING ||
                snap.state == BaristaBrewState.PAUSED ||
                snap.state == BaristaBrewState.ARMED_COUNTDOWN ||
                snap.state == BaristaBrewState.SATURATING
            ) {
                val targetDur = activeRecipe?.recipe?.targetTimeSeconds ?: 180
                advisorCues.addAll(cueAdvisor.evaluate(snap, targetDurationSeconds = targetDur))
                _state.update {
                    it.copy(
                        snapshot = snap,
                        lastAdvisorCue = advisorCues.lastOrNull() ?: it.lastAdvisorCue,
                    )
                }
            }
        }
        dispatchSideEffects(sideEffects)
        dispatchAdvisorCues(advisorCues)
    }

    fun startReplay(title: String, sourcePoints: List<BaristaChartPoint>, speed: Int = 2) {
        if (sourcePoints.size < 2) return
        val nowMs = clockMs()
        synchronized(lock) {
            flowFilter.reset()
            cueAdvisor.reset()
            clearRecordingLocked()
            fsm.reset(nowMs)
            fsm.startBrewing(nowMs)
            replayEngine.start(title, sourcePoints, speed = speed, nowRealMs = nowMs)
            _state.update {
                it.copy(
                    snapshot = fsm.snapshot(nowMs),
                    recordedPoints = emptyList(),
                    peakFlowGs = 0f,
                    isReplaying = true,
                    isReplayPaused = false,
                    replaySpeed = speed.coerceIn(1, 4),
                    replayProgress = 0f,
                    replaySourceTitle = title,
                )
            }
        }
    }

    fun setReplaySpeed(speed: Int) {
        replayEngine.setSpeed(speed)
        _state.update { it.copy(replaySpeed = replayEngine.speedMultiplier) }
    }

    fun toggleReplayPause() {
        replayEngine.togglePause(clockMs())
        _state.update { it.copy(isReplayPaused = replayEngine.isPaused) }
    }

    fun stopReplay() {
        replayEngine.stop()
        _state.update {
            it.copy(
                isReplaying = false,
                isReplayPaused = false,
                replayProgress = 0f,
                replaySourceTitle = null,
            )
        }
    }

    fun setMode(mode: BaristaBrewMode) {
        val nowMs = clockMs()
        replayEngine.stop()
        synchronized(lock) {
            flowFilter.reset()
            cueAdvisor.reset()
            clearRecordingLocked()
            val snap = fsm.setMode(mode, nowMs)
            val savedDose = if (mode == BaristaBrewMode.ESPRESSO) draft.espressoDoseG else draft.pourOverDoseG
            val savedRatio = if (mode == BaristaBrewMode.ESPRESSO) draft.espressoRatio else draft.pourOverRatio
            val configured = fsm.configureDoseAndRatio(savedDose, savedRatio, nowMs)
            draft = draft.copy(lastMode = mode.name)
            persistDraftLocked()
            _state.update {
                it.copy(
                    snapshot = if (activeRecipe == null) configured else snap,
                    phase = BrewPhase.IDLE,
                    peakFlowGs = 0f,
                    avgTempCelsius = null,
                    recordedPoints = emptyList(),
                    coachStatus = null,
                    lastAdvisorCue = null,
                    isReplaying = false,
                    replaySourceTitle = null,
                )
            }
        }
    }

    fun configureDoseAndRatio(doseGrams: Float, targetRatio: Float, lockAndArm: Boolean = false) {
        val nowMs = clockMs()
        synchronized(lock) {
            var snap = fsm.configureDoseAndRatio(doseGrams, targetRatio, nowMs)
            draft = if (snap.mode == BaristaBrewMode.ESPRESSO) {
                draft.copy(espressoDoseG = snap.doseGrams, espressoRatio = snap.targetRatio)
            } else {
                draft.copy(pourOverDoseG = snap.doseGrams, pourOverRatio = snap.targetRatio)
            }
            persistDraftLocked()
            if (lockAndArm) {
                snap = fsm.lockDoseAndArm(nowMs, snap.currentWeightGrams)
            }
            _state.update { it.copy(snapshot = snap) }
        }
    }

    fun loadRecipe(bundle: BaristaRecipeWithSteps) {
        val nowMs = clockMs()
        replayEngine.stop()
        synchronized(lock) {
            activeRecipe = bundle
            val targetMode = if (bundle.recipe.method.equals("ESPRESSO", ignoreCase = true)) {
                BaristaBrewMode.ESPRESSO
            } else {
                BaristaBrewMode.POUR_OVER
            }
            flowFilter.reset()
            cueAdvisor.reset()
            fsm.setMode(targetMode, nowMs)
            val snap = fsm.configureDoseAndRatio(
                dose = bundle.recipe.coffeeWeightGrams,
                ratio = bundle.recipe.targetRatio,
                nowMs = nowMs,
            )
            draft = if (targetMode == BaristaBrewMode.ESPRESSO) {
                draft.copy(lastMode = targetMode.name, espressoDoseG = snap.doseGrams, espressoRatio = snap.targetRatio)
            } else {
                draft.copy(lastMode = targetMode.name, pourOverDoseG = snap.doseGrams, pourOverRatio = snap.targetRatio)
            }
            persistDraftLocked()
            val stages = bundle.steps.sortedBy { it.stepOrder }.map {
                CoachStage(
                    stepOrder = it.stepOrder,
                    title = it.title,
                    targetCumulativeGrams = it.targetCumulativeGrams,
                    startTimeSeconds = it.startTimeSeconds,
                    durationSeconds = it.durationSeconds,
                    instruction = it.instruction,
                )
            }
            coachEngine = BrewCoachEngine(stages)
            clearRecordingLocked()
            _state.update {
                it.copy(
                    snapshot = snap,
                    activeRecipe = bundle,
                    peakFlowGs = 0f,
                    avgTempCelsius = null,
                    recordedPoints = emptyList(),
                    coachStatus = null,
                    lastAdvisorCue = null,
                    isReplaying = false,
                    replaySourceTitle = null,
                )
            }
        }
    }

    fun clearActiveRecipe() {
        synchronized(lock) {
            activeRecipe = null
            coachEngine = BrewCoachEngine(emptyList())
            _state.update { it.copy(activeRecipe = null, coachStatus = null) }
        }
    }

    fun selectActiveBean(bean: BaristaBeanEntity?) {
        synchronized(lock) {
            draft = draft.copy(activeBeanId = bean?.id, activeBeanName = bean?.name)
            persistDraftLocked()
            _state.update { it.copy(activeBeanId = bean?.id, activeBeanName = bean?.name) }
        }
    }

    fun lockDoseAndArm() {
        val nowMs = clockMs()
        synchronized(lock) {
            val snap = fsm.lockDoseAndArm(nowMs, fsm.snapshot(nowMs).currentWeightGrams)
            _state.update { it.copy(snapshot = snap) }
        }
    }

    fun toggleTiming() {
        if (replayEngine.isActive) {
            toggleReplayPause()
            return
        }
        val nowMs = clockMs()
        val effects: List<BrewSideEffect>
        synchronized(lock) {
            val res = fsm.toggleTiming(nowMs)
            effects = res.sideEffects
            if (effects.contains(BrewSideEffect.BrewStarted)) {
                clearRecordingLocked()
                cueAdvisor.reset()
            }
            _state.update {
                it.copy(
                    snapshot = res.snapshot,
                    peakFlowGs = peakFlowGs,
                    recordedPoints = recordedPoints.toList(),
                )
            }
        }
        dispatchSideEffects(effects)
        if (effects.contains(BrewSideEffect.BrewStarted)) {
            maybeAnnounce(if (isIndonesianProvider()) "Seduhan dimulai." else "Brew started.")
        }
    }

    fun startBrewing() {
        val nowMs = clockMs()
        val effects: List<BrewSideEffect>
        synchronized(lock) {
            val res = fsm.startBrewing(nowMs)
            effects = res.sideEffects
            if (effects.contains(BrewSideEffect.BrewStarted)) {
                clearRecordingLocked()
                cueAdvisor.reset()
            }
            _state.update {
                it.copy(
                    snapshot = res.snapshot,
                    peakFlowGs = peakFlowGs,
                    recordedPoints = recordedPoints.toList(),
                )
            }
        }
        dispatchSideEffects(effects)
    }

    fun pauseBrewing() {
        val nowMs = clockMs()
        synchronized(lock) {
            val res = fsm.pauseBrewing(nowMs)
            _state.update { it.copy(snapshot = res.snapshot) }
        }
    }

    fun resumeBrewing() {
        val nowMs = clockMs()
        synchronized(lock) {
            val res = fsm.resumeBrewing(nowMs)
            _state.update { it.copy(snapshot = res.snapshot) }
        }
    }

    fun stopAndFreeze() {
        val nowMs = clockMs()
        if (replayEngine.isActive) {
            stopReplay()
            return
        }
        synchronized(lock) {
            val res = fsm.stopAndFreeze(nowMs)
            val draftFrozen = captureFrozenDraftLocked(res.snapshot)
            _state.update {
                it.copy(
                    snapshot = res.snapshot,
                    frozenDraft = draftFrozen,
                )
            }
        }
        onSideEffectCue(BrewSideEffect.BrewAutoFrozen)
    }

    fun reset() {
        val nowMs = clockMs()
        replayEngine.stop()
        synchronized(lock) {
            flowFilter.reset()
            cueAdvisor.reset()
            clearRecordingLocked()
            val snap = fsm.reset(nowMs)
            _state.update {
                it.copy(
                    snapshot = snap,
                    phase = BrewPhase.IDLE,
                    peakFlowGs = 0f,
                    avgTempCelsius = null,
                    recordedPoints = emptyList(),
                    coachStatus = null,
                    lastAdvisorCue = null,
                    frozenDraft = null,
                    isReplaying = false,
                    isReplayPaused = false,
                    replayProgress = 0f,
                    replaySourceTitle = null,
                )
            }
        }
    }

    fun requestTare() {
        onTareRequest()
        val nowMs = clockMs()
        synchronized(lock) {
            val snap = fsm.onTareExecuted(nowMs)
            _state.update { it.copy(snapshot = snap) }
        }
    }

    fun markSensoryCompleted() {
        val nowMs = clockMs()
        synchronized(lock) {
            val snap = fsm.markCompleted(nowMs)
            _state.update { it.copy(snapshot = snap, frozenDraft = null) }
        }
    }

    fun dismissSensoryDraft() {
        synchronized(lock) {
            _state.update { it.copy(frozenDraft = null) }
        }
    }

    fun setGhostCurve(title: String, points: List<BaristaChartPoint>) {
        synchronized(lock) {
            _state.update { it.copy(ghostTitle = title, ghostPoints = points) }
        }
    }

    fun clearGhostCurve() {
        synchronized(lock) {
            _state.update { it.copy(ghostTitle = null, ghostPoints = emptyList()) }
        }
    }

    fun toggleUnit() {
        synchronized(lock) {
            _state.update {
                val next = if (it.displayUnit == MassUnit.GRAMS) MassUnit.OUNCES else MassUnit.GRAMS
                it.copy(displayUnit = next)
            }
        }
    }

    fun setAudioCueEnabled(enabled: Boolean) {
        synchronized(lock) {
            draft = draft.copy(audioCueEnabled = enabled)
            persistDraftLocked()
            _state.update { it.copy(audioCueEnabled = enabled) }
        }
    }

    fun setTtsCoachEnabled(enabled: Boolean) {
        synchronized(lock) {
            draft = draft.copy(ttsCoachEnabled = enabled)
            persistDraftLocked()
            _state.update { it.copy(ttsCoachEnabled = enabled) }
        }
    }

    fun setCountdownEnabled(enabled: Boolean) {
        synchronized(lock) {
            fsm.setCountdownEnabled(enabled)
            draft = draft.copy(countdownEnabled = enabled)
            persistDraftLocked()
            _state.update { it.copy(countdownEnabled = enabled) }
        }
    }

    fun buildPromptSummary(isId: Boolean): String? {
        val s = _state.value
        if (!s.isBrewActive && s.activeRecipe == null && s.activeBeanName == null) return null
        val snap = s.snapshot
        val sec = (snap.elapsedMillis / 1000L).toInt()
        val recipeName = s.activeRecipe?.recipe?.title
        val beanPart = s.activeBeanName?.let { if (isId) ", biji=$it" else ", bean=$it" }.orEmpty()
        val satPart = if (snap.saturationPhase == SaturationPhase.TIMING || snap.saturationElapsedMillis > 0L) {
            val satS = snap.saturationElapsedMillis / 1000L
            val warn = if (snap.saturationSlowWarning) "(slow!)" else ""
            if (isId) ", saturasi=${satS}d$warn" else ", saturation=${satS}s$warn"
        } else {
            ""
        }
        val stagePart = s.coachStatus?.activeStage?.let { st ->
            if (isId) ", tahap=${st.title}(target ${st.targetCumulativeGrams.toInt()}g)"
            else ", stage=${st.title}(target ${st.targetCumulativeGrams.toInt()}g)"
        }.orEmpty()
        return if (isId) {
            String.format(
                Locale.US,
                "Barista aktif: mode=%s, state=%s, dose=%.1fg, yield=%.1fg/%.0fg (1:%.1f), waktu=%02d:%02d, flow=%.1fg/s%s%s%s%s",
                snap.mode.name,
                snap.state.name,
                snap.doseGrams,
                snap.currentWeightGrams,
                snap.targetWaterGrams,
                snap.liveRatio,
                sec / 60,
                sec % 60,
                snap.flowRateGs,
                beanPart,
                satPart,
                recipeName?.let { ", resep=$it" }.orEmpty(),
                stagePart,
            )
        } else {
            String.format(
                Locale.US,
                "Active Barista brew: mode=%s, state=%s, dose=%.1fg, yield=%.1fg/%.0fg (1:%.1f), time=%02d:%02d, flow=%.1fg/s%s%s%s%s",
                snap.mode.name,
                snap.state.name,
                snap.doseGrams,
                snap.currentWeightGrams,
                snap.targetWaterGrams,
                snap.liveRatio,
                sec / 60,
                sec % 60,
                snap.flowRateGs,
                beanPart,
                satPart,
                recipeName?.let { ", recipe=$it" }.orEmpty(),
                stagePart,
            )
        }
    }

    private fun dispatchSideEffects(effects: List<BrewSideEffect>) {
        effects.forEach { eff ->
            if (eff == BrewSideEffect.RequestAutoTare) {
                onTareRequest()
            }
            onSideEffectCue(eff)
        }
    }

    private fun dispatchCoachCues(cues: List<CoachCueEvent>) {
        cues.forEach { cue ->
            onCoachCue(cue)
            when (cue) {
                is CoachCueEvent.PreStageTransition -> {
                    val s = cue.upcomingStage
                    val msg = if (isIndonesianProvider()) {
                        String.format(Locale.US, "Siap tahap %s, target %.0f gram.", s.title, s.targetCumulativeGrams)
                    } else {
                        String.format(Locale.US, "Next stage %s, target %.0f grams.", s.title, s.targetCumulativeGrams)
                    }
                    maybeAnnounce(msg)
                }
                is CoachCueEvent.TargetMassReached -> {
                    val msg = if (isIndonesianProvider()) {
                        String.format(Locale.US, "Target %.0f gram tercapai.", cue.stage.targetCumulativeGrams)
                    } else {
                        String.format(Locale.US, "Target %.0f grams reached.", cue.stage.targetCumulativeGrams)
                    }
                    maybeAnnounce(msg)
                }
            }
        }
    }

    private fun dispatchAdvisorCues(cues: List<BaristaVoiceCue>) {
        cues.forEach { cue ->
            onAdvisorCue(cue)
            val msg = BaristaCueAdvisor.spokenText(cue, isIndonesianProvider())
            if (msg.isNotBlank()) {
                maybeAnnounce(msg)
            }
        }
    }

    private fun maybeAnnounce(text: String) {
        if (_state.value.ttsCoachEnabled) {
            onCoachAnnouncement(text)
        }
    }

    private fun persistDraftLocked() {
        draftPrefs?.save(draft)
    }

    private fun clearRecordingLocked() {
        recordedPoints.clear()
        peakFlowGs = 0f
        tempSum = 0f
        tempSamples = 0
        lastPointRecordMs = -1L
        coachEngine.reset()
    }

    private fun computeAvgTempLocked(): Float? =
        if (tempSamples > 0) tempSum / tempSamples else lastKnownTempC

    private fun captureFrozenDraftLocked(snap: BrewFsmSnapshot): FrozenBrewDraft = FrozenBrewDraft(
        snapshot = snap,
        peakFlowGs = peakFlowGs,
        avgTempCelsius = computeAvgTempLocked(),
        activeRecipeId = activeRecipe?.recipe?.id,
        activeBeanId = draft.activeBeanId,
        defaultBeanName = draft.activeBeanName ?: activeRecipe?.recipe?.title ?: "Single Origin",
        recordedPoints = recordedPoints.toList(),
    )

    private fun appendChartPointLocked(point: BaristaChartPoint) {
        recordedPoints.add(point)
        if (recordedPoints.size > MAX_RECORDED_POINTS) {
            val compacted = ArrayList<BaristaChartPoint>(MAX_RECORDED_POINTS / 2 + 2)
            compacted.add(recordedPoints.first())
            var i = 1
            while (i < recordedPoints.size - 1) {
                compacted.add(recordedPoints[i])
                i += 2
            }
            compacted.add(recordedPoints.last())
            recordedPoints = compacted
        }
    }

    companion object {
        private const val POINT_SAMPLE_INTERVAL_MS = 200L
        private const val MAX_RECORDED_POINTS = 900
    }
}
