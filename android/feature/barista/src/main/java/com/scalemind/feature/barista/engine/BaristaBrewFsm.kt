package com.scalemind.feature.barista.engine

import kotlin.math.abs

enum class BaristaBrewMode {
    MANUAL,
    POUR_OVER,
    ESPRESSO,
}

enum class BaristaBrewState {
    IDLE,
    DOSING,
    ARMED,
    TARE_SETTLING,
    BREWING,
    PAUSED,
    AUTO_FREEZE,
    COMPLETED,
}

sealed interface BrewSideEffect {
    data object RequestAutoTare : BrewSideEffect
    data object BrewStarted : BrewSideEffect
    data object BrewAutoPaused : BrewSideEffect
    data object BrewAutoResumed : BrewSideEffect
    data object BrewAutoFrozen : BrewSideEffect
}

data class BrewFsmSnapshot(
    val mode: BaristaBrewMode,
    val state: BaristaBrewState,
    val doseGrams: Float,
    val currentWeightGrams: Float,
    val flowRateGs: Float,
    val elapsedMillis: Long,
    val liveRatio: Float,
    val targetWaterGrams: Float,
    val targetRatio: Float,
    val frozenWeightGrams: Float?,
    val frozenElapsedMillis: Long?,
    val pauseRemainingSeconds: Int?,
)

data class BrewFsmStepResult(
    val snapshot: BrewFsmSnapshot,
    val sideEffects: List<BrewSideEffect>,
)

/**
 * Deterministic, hardened brew state machine supporting MANUAL, POUR_OVER, and ESPRESSO modes.
 * Driven purely by injected timestamps and telemetry samples so it is 100% deterministic in tests.
 *
 * Hardening fixes over SmartScale TimemoreBrewFsm:
 * - Anti-false-start guard: POUR_OVER ARMED->BREWING requires sustained rise (>=0.8g in 200ms)
 *   OR 2 consecutive frames >= 0.6g (eliminates single-spike table-bump triggers).
 * - Post-tare cooldown (350ms) so hardware tare transients do not trigger auto-start.
 * - Explicit pause()/resume() helpers for clean bidirectional AI tool control.
 */
class BaristaBrewFsm(
    initialMode: BaristaBrewMode = BaristaBrewMode.POUR_OVER,
    initialDoseGrams: Float = 15.0f,
    initialTargetRatio: Float = 15.0f,
) {
    private var mode: BaristaBrewMode = initialMode
    private var state: BaristaBrewState = BaristaBrewState.IDLE
    private var doseGrams: Float = initialDoseGrams.coerceAtLeast(0.1f)
    private var targetRatio: Float = initialTargetRatio.coerceAtLeast(0.5f)

    private var baselineOffsetGrams: Float = 0f
    private var currentBrewedWeightGrams: Float = 0f
    private var lastFlowRateGs: Float = 0f
    private var prevScaleWeightGrams: Float = 0f
    private var hasPrevSample: Boolean = false

    private var activeBrewedMs: Long = 0L
    private var segmentStartMs: Long = 0L
    private var pausedAtMs: Long = 0L
    private var prePauseBrewedGrams: Float = 0f

    private var frozenWeightGrams: Float? = null
    private var frozenElapsedMillis: Long? = null

    // Stability / dosing tracking
    private var stabilityAnchorGrams: Float = 0f
    private var stabilityStartMs: Long = -1L

    // Espresso tare-settling guard
    private var tareSettlingStartMs: Long = 0L
    private var sawPostTareZero: Boolean = false

    // Post-tare transient cooldown (ms)
    private var tareCooldownUntilMs: Long = 0L

    // Consecutive sustained rise counter for POUR_OVER auto-start
    private var consecutiveRiseSamples: Int = 0

    // 200ms rolling ring for Pour-Over auto-start (+0.8g within 200ms)
    private val recentWindowMs = LongArray(8)
    private val recentWindowGrams = FloatArray(8)
    private var recentCount = 0
    private var recentWriteIdx = 0

    fun setMode(newMode: BaristaBrewMode, nowMs: Long = 0L): BrewFsmSnapshot {
        if (mode == newMode) return snapshot(nowMs)
        mode = newMode
        if (newMode == BaristaBrewMode.ESPRESSO && targetRatio > 5.0f) {
            doseGrams = 18.0f
            targetRatio = 2.0f
        } else if (newMode == BaristaBrewMode.POUR_OVER && targetRatio <= 4.0f) {
            doseGrams = 15.0f
            targetRatio = 15.0f
        }
        reset(nowMs)
        return snapshot(nowMs)
    }

    fun configureDoseAndRatio(dose: Float, ratio: Float, nowMs: Long = 0L): BrewFsmSnapshot {
        if (dose.isFinite()) doseGrams = dose.coerceIn(0.5f, 500f)
        if (ratio.isFinite()) targetRatio = ratio.coerceIn(0.5f, 40f)
        return snapshot(nowMs)
    }

    fun lockDoseAndArm(nowMs: Long, currentScaleGrams: Float = 0f): BrewFsmSnapshot {
        if (state == BaristaBrewState.IDLE || state == BaristaBrewState.DOSING) {
            baselineOffsetGrams = if (currentScaleGrams.isFinite()) currentScaleGrams.coerceAtLeast(0f) else 0f
            state = BaristaBrewState.ARMED
            consecutiveRiseSamples = 0
            clearRecentWindow()
        }
        return snapshot(nowMs)
    }

    fun reset(nowMs: Long = 0L): BrewFsmSnapshot {
        state = BaristaBrewState.IDLE
        baselineOffsetGrams = 0f
        currentBrewedWeightGrams = 0f
        lastFlowRateGs = 0f
        prevScaleWeightGrams = 0f
        hasPrevSample = false
        activeBrewedMs = 0L
        segmentStartMs = nowMs
        pausedAtMs = 0L
        prePauseBrewedGrams = 0f
        frozenWeightGrams = null
        frozenElapsedMillis = null
        stabilityAnchorGrams = 0f
        stabilityStartMs = -1L
        tareSettlingStartMs = 0L
        sawPostTareZero = false
        tareCooldownUntilMs = 0L
        consecutiveRiseSamples = 0
        clearRecentWindow()
        return snapshot(nowMs)
    }

    fun onTareExecuted(nowMs: Long): BrewFsmSnapshot {
        baselineOffsetGrams = 0f
        currentBrewedWeightGrams = 0f
        prevScaleWeightGrams = 0f
        hasPrevSample = false
        consecutiveRiseSamples = 0
        tareCooldownUntilMs = nowMs + TARE_COOLDOWN_MS
        clearRecentWindow()
        if (state == BaristaBrewState.DOSING || state == BaristaBrewState.IDLE) {
            stabilityStartMs = -1L
        }
        if (state == BaristaBrewState.TARE_SETTLING) {
            tareSettlingStartMs = nowMs
        }
        return snapshot(nowMs)
    }

    fun startBrewing(nowMs: Long): BrewFsmStepResult {
        val effects = mutableListOf<BrewSideEffect>()
        when (state) {
            BaristaBrewState.IDLE, BaristaBrewState.DOSING, BaristaBrewState.ARMED -> {
                activeBrewedMs = 0L
                segmentStartMs = nowMs
                frozenWeightGrams = null
                frozenElapsedMillis = null
                state = BaristaBrewState.BREWING
                effects += BrewSideEffect.BrewStarted
            }
            BaristaBrewState.PAUSED -> {
                segmentStartMs = nowMs
                state = BaristaBrewState.BREWING
                effects += BrewSideEffect.BrewAutoResumed
            }
            BaristaBrewState.AUTO_FREEZE, BaristaBrewState.COMPLETED -> {
                reset(nowMs)
                activeBrewedMs = 0L
                segmentStartMs = nowMs
                state = BaristaBrewState.BREWING
                effects += BrewSideEffect.BrewStarted
            }
            BaristaBrewState.BREWING, BaristaBrewState.TARE_SETTLING -> Unit
        }
        return BrewFsmStepResult(snapshot(nowMs), effects)
    }

    fun pauseBrewing(nowMs: Long): BrewFsmStepResult {
        val effects = mutableListOf<BrewSideEffect>()
        if (state == BaristaBrewState.BREWING) {
            activeBrewedMs += (nowMs - segmentStartMs).coerceAtLeast(0L)
            pausedAtMs = nowMs
            prePauseBrewedGrams = currentBrewedWeightGrams
            state = BaristaBrewState.PAUSED
        }
        return BrewFsmStepResult(snapshot(nowMs), effects)
    }

    fun resumeBrewing(nowMs: Long): BrewFsmStepResult {
        val effects = mutableListOf<BrewSideEffect>()
        if (state == BaristaBrewState.PAUSED) {
            segmentStartMs = nowMs
            state = BaristaBrewState.BREWING
        }
        return BrewFsmStepResult(snapshot(nowMs), effects)
    }

    fun toggleTiming(nowMs: Long): BrewFsmStepResult = when (state) {
        BaristaBrewState.IDLE, BaristaBrewState.DOSING, BaristaBrewState.ARMED -> startBrewing(nowMs)
        BaristaBrewState.BREWING -> pauseBrewing(nowMs)
        BaristaBrewState.PAUSED -> resumeBrewing(nowMs)
        BaristaBrewState.AUTO_FREEZE, BaristaBrewState.COMPLETED -> BrewFsmStepResult(reset(nowMs), emptyList())
        BaristaBrewState.TARE_SETTLING -> BrewFsmStepResult(snapshot(nowMs), emptyList())
    }

    fun stopAndFreeze(nowMs: Long): BrewFsmStepResult {
        val effects = mutableListOf<BrewSideEffect>()
        if (state == BaristaBrewState.BREWING || state == BaristaBrewState.PAUSED) {
            val totalMs = currentElapsedMillis(nowMs)
            activeBrewedMs = totalMs
            frozenElapsedMillis = totalMs
            frozenWeightGrams = currentBrewedWeightGrams
            state = BaristaBrewState.AUTO_FREEZE
            effects += BrewSideEffect.BrewAutoFrozen
        }
        return BrewFsmStepResult(snapshot(nowMs), effects)
    }

    fun markCompleted(nowMs: Long): BrewFsmSnapshot {
        if (state == BaristaBrewState.AUTO_FREEZE ||
            state == BaristaBrewState.BREWING ||
            state == BaristaBrewState.PAUSED
        ) {
            if (frozenWeightGrams == null) {
                frozenWeightGrams = currentBrewedWeightGrams
            }
            if (frozenElapsedMillis == null) {
                frozenElapsedMillis = currentElapsedMillis(nowMs)
            }
            state = BaristaBrewState.COMPLETED
        }
        return snapshot(nowMs)
    }

    fun onTelemetry(
        scaleWeightGrams: Float,
        flowRateGs: Float,
        nowMs: Long,
    ): BrewFsmStepResult {
        val safeWeight = if (scaleWeightGrams.isFinite()) scaleWeightGrams else prevScaleWeightGrams
        val safeFlow = if (flowRateGs.isFinite()) flowRateGs.coerceAtLeast(0f) else 0f
        val effects = mutableListOf<BrewSideEffect>()
        lastFlowRateGs = safeFlow
        val deltaFromPrev = if (hasPrevSample) safeWeight - prevScaleWeightGrams else 0f

        when (mode) {
            BaristaBrewMode.MANUAL -> {
                currentBrewedWeightGrams = safeWeight.coerceAtLeast(0f)
            }
            BaristaBrewMode.POUR_OVER -> {
                handlePourOver(safeWeight, deltaFromPrev, nowMs, effects)
            }
            BaristaBrewMode.ESPRESSO -> {
                handleEspresso(safeWeight, deltaFromPrev, nowMs, effects)
            }
        }

        prevScaleWeightGrams = safeWeight
        hasPrevSample = true
        return BrewFsmStepResult(snapshot(nowMs), effects)
    }

    private fun handlePourOver(
        scaleWeightGrams: Float,
        deltaFromPrev: Float,
        nowMs: Long,
        effects: MutableList<BrewSideEffect>,
    ) {
        when (state) {
            BaristaBrewState.IDLE, BaristaBrewState.DOSING -> {
                currentBrewedWeightGrams = 0f
                if (nowMs < tareCooldownUntilMs) return
                if (scaleWeightGrams > 1.0f) {
                    state = BaristaBrewState.DOSING
                    if (stabilityStartMs < 0L || abs(scaleWeightGrams - stabilityAnchorGrams) > 0.1f) {
                        stabilityAnchorGrams = scaleWeightGrams
                        stabilityStartMs = nowMs
                    } else if (nowMs - stabilityStartMs >= POUR_OVER_DOSE_STABLE_MS) {
                        doseGrams = scaleWeightGrams
                        baselineOffsetGrams = scaleWeightGrams
                        state = BaristaBrewState.ARMED
                        consecutiveRiseSamples = 0
                        clearRecentWindow()
                        recordRecentSample(nowMs, 0f)
                    }
                } else {
                    state = BaristaBrewState.IDLE
                    stabilityStartMs = -1L
                }
            }
            BaristaBrewState.ARMED -> {
                val brewed = (scaleWeightGrams - baselineOffsetGrams).coerceAtLeast(0f)
                currentBrewedWeightGrams = brewed
                if (nowMs < tareCooldownUntilMs) return
                recordRecentSample(nowMs, brewed)
                if (brewed >= POUR_OVER_START_CONSECUTIVE_G) {
                    consecutiveRiseSamples++
                } else {
                    consecutiveRiseSamples = 0
                }
                val burstDetected = hasRecentRise(nowMs, thresholdGrams = POUR_OVER_START_BURST_G, windowMs = 200L)
                val sustainedDetected = consecutiveRiseSamples >= 2
                if (burstDetected || sustainedDetected) {
                    activeBrewedMs = 0L
                    segmentStartMs = nowMs
                    state = BaristaBrewState.BREWING
                    consecutiveRiseSamples = 0
                    effects += BrewSideEffect.BrewStarted
                }
            }
            BaristaBrewState.BREWING -> {
                val brewed = (scaleWeightGrams - baselineOffsetGrams).coerceAtLeast(0f)
                // Detect server lift: sudden negative drop > 50g while brewed mass > 50g
                if (currentBrewedWeightGrams > 50.0f &&
                    (deltaFromPrev < -50.0f || brewed < currentBrewedWeightGrams - 50.0f)
                ) {
                    activeBrewedMs += (nowMs - segmentStartMs).coerceAtLeast(0L)
                    pausedAtMs = nowMs
                    prePauseBrewedGrams = currentBrewedWeightGrams
                    state = BaristaBrewState.PAUSED
                    effects += BrewSideEffect.BrewAutoPaused
                } else {
                    currentBrewedWeightGrams = brewed
                }
            }
            BaristaBrewState.PAUSED -> {
                val pauseDuration = (nowMs - pausedAtMs).coerceAtLeast(0L)
                val brewed = (scaleWeightGrams - baselineOffsetGrams).coerceAtLeast(0f)
                if (pauseDuration > POUR_OVER_PAUSE_TIMEOUT_MS) {
                    frozenWeightGrams = prePauseBrewedGrams
                    frozenElapsedMillis = activeBrewedMs
                    currentBrewedWeightGrams = prePauseBrewedGrams
                    state = BaristaBrewState.AUTO_FREEZE
                    effects += BrewSideEffect.BrewAutoFrozen
                } else if (scaleWeightGrams > 10.0f && brewed >= prePauseBrewedGrams - 15.0f) {
                    currentBrewedWeightGrams = brewed
                    segmentStartMs = nowMs
                    state = BaristaBrewState.BREWING
                    effects += BrewSideEffect.BrewAutoResumed
                }
            }
            BaristaBrewState.AUTO_FREEZE, BaristaBrewState.COMPLETED, BaristaBrewState.TARE_SETTLING -> Unit
        }
    }

    private fun handleEspresso(
        scaleWeightGrams: Float,
        deltaFromPrev: Float,
        nowMs: Long,
        effects: MutableList<BrewSideEffect>,
    ) {
        when (state) {
            BaristaBrewState.IDLE -> {
                currentBrewedWeightGrams = 0f
                if (nowMs < tareCooldownUntilMs) return
                if (scaleWeightGrams > 10.0f) {
                    if (stabilityStartMs < 0L || abs(scaleWeightGrams - stabilityAnchorGrams) > 0.15f) {
                        stabilityAnchorGrams = scaleWeightGrams
                        stabilityStartMs = nowMs
                    } else if (nowMs - stabilityStartMs >= ESPRESSO_CUP_STABLE_MS) {
                        tareSettlingStartMs = nowMs
                        sawPostTareZero = false
                        state = BaristaBrewState.TARE_SETTLING
                        effects += BrewSideEffect.RequestAutoTare
                    }
                } else {
                    stabilityStartMs = -1L
                }
            }
            BaristaBrewState.TARE_SETTLING -> {
                currentBrewedWeightGrams = 0f
                val elapsed = (nowMs - tareSettlingStartMs).coerceAtLeast(0L)
                if (abs(scaleWeightGrams) <= 0.3f) {
                    sawPostTareZero = true
                }
                if (sawPostTareZero && elapsed >= ESPRESSO_TARE_SETTLE_MS) {
                    baselineOffsetGrams = 0f
                    consecutiveRiseSamples = 0
                    state = BaristaBrewState.ARMED
                } else if (elapsed >= ESPRESSO_TARE_FALLBACK_MS) {
                    // Fallback if tare command was delayed/offline: re-anchor relative to cup mass
                    baselineOffsetGrams = scaleWeightGrams.coerceAtLeast(0f)
                    consecutiveRiseSamples = 0
                    state = BaristaBrewState.ARMED
                }
            }
            BaristaBrewState.ARMED -> {
                val yieldG = (scaleWeightGrams - baselineOffsetGrams).coerceAtLeast(0f)
                currentBrewedWeightGrams = yieldG
                if (yieldG > 0.25f) {
                    activeBrewedMs = 0L
                    segmentStartMs = nowMs
                    state = BaristaBrewState.BREWING
                    effects += BrewSideEffect.BrewStarted
                }
            }
            BaristaBrewState.BREWING -> {
                val rawYield = scaleWeightGrams - baselineOffsetGrams
                // Detect cup removal (drop > 10g or scale reading below -10g after taring cup)
                if (deltaFromPrev < -10.0f || rawYield < -10.0f) {
                    val finalElapsed = currentElapsedMillis(nowMs)
                    activeBrewedMs = finalElapsed
                    frozenWeightGrams = currentBrewedWeightGrams
                    frozenElapsedMillis = finalElapsed
                    state = BaristaBrewState.AUTO_FREEZE
                    effects += BrewSideEffect.BrewAutoFrozen
                } else {
                    currentBrewedWeightGrams = rawYield.coerceAtLeast(0f)
                }
            }
            BaristaBrewState.PAUSED,
            BaristaBrewState.AUTO_FREEZE,
            BaristaBrewState.COMPLETED,
            BaristaBrewState.DOSING,
            -> Unit
        }
    }

    fun snapshot(nowMs: Long = 0L): BrewFsmSnapshot {
        val displayWeight = frozenWeightGrams ?: currentBrewedWeightGrams
        val elapsed = frozenElapsedMillis ?: currentElapsedMillis(nowMs)
        val liveRatio = if (doseGrams > 0f) displayWeight / doseGrams else 0f
        val pauseRemaining = if (state == BaristaBrewState.PAUSED && mode == BaristaBrewMode.POUR_OVER) {
            val remMs = (POUR_OVER_PAUSE_TIMEOUT_MS - (nowMs - pausedAtMs)).coerceAtLeast(0L)
            (remMs / 1000L).toInt()
        } else {
            null
        }
        return BrewFsmSnapshot(
            mode = mode,
            state = state,
            doseGrams = doseGrams,
            currentWeightGrams = displayWeight,
            flowRateGs = lastFlowRateGs,
            elapsedMillis = elapsed,
            liveRatio = liveRatio,
            targetWaterGrams = doseGrams * targetRatio,
            targetRatio = targetRatio,
            frozenWeightGrams = frozenWeightGrams,
            frozenElapsedMillis = frozenElapsedMillis,
            pauseRemainingSeconds = pauseRemaining,
        )
    }

    private fun currentElapsedMillis(nowMs: Long): Long = when (state) {
        BaristaBrewState.BREWING -> activeBrewedMs + (nowMs - segmentStartMs).coerceAtLeast(0L)
        BaristaBrewState.PAUSED -> activeBrewedMs
        BaristaBrewState.AUTO_FREEZE, BaristaBrewState.COMPLETED -> frozenElapsedMillis ?: activeBrewedMs
        else -> 0L
    }

    private fun clearRecentWindow() {
        recentCount = 0
        recentWriteIdx = 0
    }

    private fun recordRecentSample(nowMs: Long, massGrams: Float) {
        recentWindowMs[recentWriteIdx] = nowMs
        recentWindowGrams[recentWriteIdx] = massGrams
        recentWriteIdx = (recentWriteIdx + 1) % recentWindowMs.size
        if (recentCount < recentWindowMs.size) recentCount++
    }

    private fun hasRecentRise(nowMs: Long, thresholdGrams: Float, windowMs: Long): Boolean {
        if (recentCount < 2) return false
        val newestIdx = (recentWriteIdx - 1 + recentWindowMs.size) % recentWindowMs.size
        val newestMass = recentWindowGrams[newestIdx]
        for (i in 0 until recentCount) {
            val age = nowMs - recentWindowMs[i]
            if (age in 0L..windowMs && newestMass - recentWindowGrams[i] >= thresholdGrams) {
                return true
            }
        }
        return false
    }

    companion object {
        const val POUR_OVER_DOSE_STABLE_MS = 1_500L
        const val POUR_OVER_PAUSE_TIMEOUT_MS = 40_000L
        const val POUR_OVER_START_BURST_G = 0.8f
        const val POUR_OVER_START_CONSECUTIVE_G = 0.6f
        const val ESPRESSO_CUP_STABLE_MS = 1_000L
        const val ESPRESSO_TARE_SETTLE_MS = 400L
        const val ESPRESSO_TARE_FALLBACK_MS = 1_500L
        const val TARE_COOLDOWN_MS = 350L
    }
}
