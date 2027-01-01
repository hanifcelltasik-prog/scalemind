package com.scalemind.feature.barista.engine

import com.scalemind.core.data.entity.BaristaRecipeWithSteps
import com.scalemind.core.scalelink.protocol.TelemetryFrame
import com.scalemind.core.ui.i18n.MassUnit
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
    val coachStatus: BrewCoachStatus? = null,
    val frozenDraft: FrozenBrewDraft? = null,
    val audioCueEnabled: Boolean = true,
    val ttsCoachEnabled: Boolean = false,
    val displayUnit: MassUnit = MassUnit.GRAMS,
) {
    val isBrewActive: Boolean
        get() = snapshot.state == BaristaBrewState.BREWING ||
            snapshot.state == BaristaBrewState.PAUSED ||
            snapshot.state == BaristaBrewState.TARE_SETTLING
}

/**
 * Application-scoped Barista state holder shared by BOTH `:feature:barista` UI and `:core:ai` tools.
 * Survives tab switches (e.g., jumping to Assistant to talk to AI mid-brew never resets the timer or curve).
 */
class BaristaBrewController(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val onTareRequest: () -> Unit = {},
    private val onSideEffectCue: (BrewSideEffect) -> Unit = {},
    private val onCoachCue: (CoachCueEvent) -> Unit = {},
    private val onCoachAnnouncement: (String) -> Unit = {},
    private val isIndonesianProvider: () -> Boolean = { false },
) {
    private val lock = Any()
    private val flowFilter = BaristaFlowFilter()
    private val fsm = BaristaBrewFsm(
        initialMode = BaristaBrewMode.POUR_OVER,
        initialDoseGrams = 15f,
        initialTargetRatio = 15f,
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
        BaristaUiState(snapshot = fsm.snapshot(0L)),
    )
    val state: StateFlow<BaristaUiState> = _state.asStateFlow()

    fun onTelemetry(frame: TelemetryFrame) {
        val nowMs = clockMs()
        val cueEvents = mutableListOf<CoachCueEvent>()
        val sideEffects = mutableListOf<BrewSideEffect>()
        var shouldAnnounceStart = false
        var shouldAnnounceFreeze = false
        var newDraft: FrozenBrewDraft? = null

        synchronized(lock) {
            val filtered = flowFilter.pushSample(
                massGrams = frame.weightGrams,
                temperatureCelsius = frame.temperatureCelsius,
                timestampMs = if (frame.timestampMs > 0L) frame.timestampMs else nowMs,
            )
            lastKnownTempC = filtered.temperatureCelsius

            val result = fsm.onTelemetry(
                scaleWeightGrams = filtered.massGrams,
                flowRateGs = filtered.smoothedFlowRateGs,
                nowMs = nowMs,
            )
            sideEffects.addAll(result.sideEffects)

            result.sideEffects.forEach { eff ->
                when (eff) {
                    BrewSideEffect.BrewStarted -> {
                        clearRecordingLocked()
                        shouldAnnounceStart = true
                    }
                    BrewSideEffect.BrewAutoFrozen -> {
                        newDraft = captureFrozenDraftLocked(result.snapshot)
                        shouldAnnounceFreeze = true
                    }
                    BrewSideEffect.RequestAutoTare,
                    BrewSideEffect.BrewAutoPaused,
                    BrewSideEffect.BrewAutoResumed,
                    -> Unit
                }
            }

            var coachStatus: BrewCoachStatus? = _state.value.coachStatus
            if (result.snapshot.state == BaristaBrewState.BREWING) {
                if (filtered.smoothedFlowRateGs > peakFlowGs) {
                    peakFlowGs = filtered.smoothedFlowRateGs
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
                            flowRateGs = filtered.smoothedFlowRateGs,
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
                    frozenDraft = newDraft ?: cur.frozenDraft,
                )
            }
        }

        // Dispatch callbacks outside lock to prevent deadlocks
        sideEffects.forEach { eff ->
            if (eff == BrewSideEffect.RequestAutoTare) {
                onTareRequest()
            }
            onSideEffectCue(eff)
        }
        if (shouldAnnounceStart) {
            maybeAnnounce(
                if (isIndonesianProvider()) "Seduhan dimulai." else "Brew started.",
            )
        }
        if (shouldAnnounceFreeze) {
            maybeAnnounce(
                if (isIndonesianProvider()) "Seduhan selesai. Silakan simpan catatan rasa." else "Brew complete. Ready to save tasting notes.",
            )
        }
        cueEvents.forEach { cue ->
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

    /** Refreshes live elapsed timer between telemetry frames while brewing or paused. */
    fun refreshTimerTick() {
        val nowMs = clockMs()
        synchronized(lock) {
            val snap = fsm.snapshot(nowMs)
            if (snap.state == BaristaBrewState.BREWING || snap.state == BaristaBrewState.PAUSED) {
                _state.update { it.copy(snapshot = snap) }
            }
        }
    }

    fun setMode(mode: BaristaBrewMode) {
        val nowMs = clockMs()
        synchronized(lock) {
            flowFilter.reset()
            clearRecordingLocked()
            val snap = fsm.setMode(mode, nowMs)
            _state.update {
                it.copy(
                    snapshot = snap,
                    phase = BrewPhase.IDLE,
                    peakFlowGs = 0f,
                    avgTempCelsius = null,
                    recordedPoints = emptyList(),
                    coachStatus = null,
                )
            }
        }
    }

    fun configureDoseAndRatio(doseGrams: Float, targetRatio: Float, lockAndArm: Boolean = false) {
        val nowMs = clockMs()
        synchronized(lock) {
            var snap = fsm.configureDoseAndRatio(doseGrams, targetRatio, nowMs)
            if (lockAndArm) {
                snap = fsm.lockDoseAndArm(nowMs, snap.currentWeightGrams)
            }
            _state.update { it.copy(snapshot = snap) }
        }
    }

    fun loadRecipe(bundle: BaristaRecipeWithSteps) {
        val nowMs = clockMs()
        synchronized(lock) {
            activeRecipe = bundle
            val targetMode = if (bundle.recipe.method.equals("ESPRESSO", ignoreCase = true)) {
                BaristaBrewMode.ESPRESSO
            } else {
                BaristaBrewMode.POUR_OVER
            }
            flowFilter.reset()
            fsm.setMode(targetMode, nowMs)
            val snap = fsm.configureDoseAndRatio(
                dose = bundle.recipe.coffeeWeightGrams,
                ratio = bundle.recipe.targetRatio,
                nowMs = nowMs,
            )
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

    fun lockDoseAndArm() {
        val nowMs = clockMs()
        synchronized(lock) {
            val snap = fsm.lockDoseAndArm(nowMs, fsm.snapshot(nowMs).currentWeightGrams)
            _state.update { it.copy(snapshot = snap) }
        }
    }

    fun toggleTiming() {
        val nowMs = clockMs()
        var started = false
        synchronized(lock) {
            val res = fsm.toggleTiming(nowMs)
            if (res.sideEffects.contains(BrewSideEffect.BrewStarted)) {
                clearRecordingLocked()
                started = true
            }
            _state.update {
                it.copy(
                    snapshot = res.snapshot,
                    peakFlowGs = peakFlowGs,
                    recordedPoints = recordedPoints.toList(),
                )
            }
        }
        if (started) {
            onSideEffectCue(BrewSideEffect.BrewStarted)
            maybeAnnounce(if (isIndonesianProvider()) "Seduhan dimulai." else "Brew started.")
        }
    }

    fun startBrewing() {
        val nowMs = clockMs()
        var started = false
        synchronized(lock) {
            val res = fsm.startBrewing(nowMs)
            if (res.sideEffects.contains(BrewSideEffect.BrewStarted)) {
                clearRecordingLocked()
                started = true
            }
            _state.update {
                it.copy(
                    snapshot = res.snapshot,
                    peakFlowGs = peakFlowGs,
                    recordedPoints = recordedPoints.toList(),
                )
            }
        }
        if (started) {
            onSideEffectCue(BrewSideEffect.BrewStarted)
        }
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
        synchronized(lock) {
            val res = fsm.stopAndFreeze(nowMs)
            val draft = captureFrozenDraftLocked(res.snapshot)
            _state.update {
                it.copy(
                    snapshot = res.snapshot,
                    frozenDraft = draft,
                )
            }
        }
        onSideEffectCue(BrewSideEffect.BrewAutoFrozen)
    }

    fun reset() {
        val nowMs = clockMs()
        synchronized(lock) {
            flowFilter.reset()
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
                    frozenDraft = null,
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
            _state.update {
                it.copy(ghostTitle = title, ghostPoints = points)
            }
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
            _state.update { it.copy(audioCueEnabled = enabled) }
        }
    }

    fun setTtsCoachEnabled(enabled: Boolean) {
        synchronized(lock) {
            _state.update { it.copy(ttsCoachEnabled = enabled) }
        }
    }

    /** Compact context string injected into AI system prompts when user is brewing. */
    fun buildPromptSummary(isId: Boolean): String? {
        val s = _state.value
        if (!s.isBrewActive && s.activeRecipe == null) return null
        val snap = s.snapshot
        val sec = (snap.elapsedMillis / 1000L).toInt()
        val recipeName = s.activeRecipe?.recipe?.title
        val stagePart = s.coachStatus?.activeStage?.let { st ->
            if (isId) ", tahap=${st.title}(target ${st.targetCumulativeGrams.toInt()}g)"
            else ", stage=${st.title}(target ${st.targetCumulativeGrams.toInt()}g)"
        }.orEmpty()
        return if (isId) {
            String.format(
                Locale.US,
                "Barista aktif: mode=%s, state=%s, dose=%.1fg, yield=%.1fg/%.0fg (1:%.1f), waktu=%02d:%02d, flow=%.1fg/s%s%s",
                snap.mode.name,
                snap.state.name,
                snap.doseGrams,
                snap.currentWeightGrams,
                snap.targetWaterGrams,
                snap.liveRatio,
                sec / 60,
                sec % 60,
                snap.flowRateGs,
                recipeName?.let { ", resep=$it" }.orEmpty(),
                stagePart,
            )
        } else {
            String.format(
                Locale.US,
                "Active Barista brew: mode=%s, state=%s, dose=%.1fg, yield=%.1fg/%.0fg (1:%.1f), time=%02d:%02d, flow=%.1fg/s%s%s",
                snap.mode.name,
                snap.state.name,
                snap.doseGrams,
                snap.currentWeightGrams,
                snap.targetWaterGrams,
                snap.liveRatio,
                sec / 60,
                sec % 60,
                snap.flowRateGs,
                recipeName?.let { ", recipe=$it" }.orEmpty(),
                stagePart,
            )
        }
    }

    private fun maybeAnnounce(text: String) {
        if (_state.value.ttsCoachEnabled) {
            onCoachAnnouncement(text)
        }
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
        defaultBeanName = activeRecipe?.recipe?.title ?: "Single Origin",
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
