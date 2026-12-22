package com.scalemind.core.ui.audio

import kotlin.math.abs

enum class BeepPriority {
    NORMAL,
    MEDIUM,
    ACTION,
    URGENT,
}

enum class ScaleBeepEvent(
    val priority: BeepPriority,
    val cooldownMs: Long,
) {
    STABLE_LOCK(BeepPriority.NORMAL, 2_500L),
    WEIGHT_CHANGE(BeepPriority.NORMAL, 1_200L),
    CONTAINER_DETECTED(BeepPriority.MEDIUM, 4_000L),
    ZERO_DRIFT(BeepPriority.MEDIUM, 15_000L),
    TARE_OK(BeepPriority.ACTION, 400L),
    SNAPSHOT_SAVED(BeepPriority.ACTION, 400L),
    RECIPE_STEP_DONE(BeepPriority.ACTION, 1_000L),
    TARE_ERROR(BeepPriority.URGENT, 1_000L),
    THERMAL_CRITICAL(BeepPriority.URGENT, 8_000L),
    LINK_CONNECTED(BeepPriority.ACTION, 2_000L),
    STREAM_STALE(BeepPriority.MEDIUM, 15_000L),
    LINK_LOST(BeepPriority.URGENT, 3_000L),
    PTT_START(BeepPriority.ACTION, 200L),
    PTT_STOP(BeepPriority.ACTION, 200L),
    PTT_DENIED(BeepPriority.ACTION, 400L),
}

/**
 * Pure-Kotlin state machine governing smart scale audio beeps with hysteresis,
 * per-event cooldowns, quiet-mode prioritization, and TTS collision avoidance.
 */
class ScaleBeepEngine(
    private val stableMinGrams: Float = 1.0f,
    private val stableDeltaGrams: Float = 1.0f,
    private val weightChangeThresholdGrams: Float = 5.0f,
) {
    @Volatile var masterEnabled: Boolean = true
    @Volatile var beepOnStable: Boolean = true
    @Volatile var beepOnWeightChange: Boolean = true
    @Volatile var quietModeEnabled: Boolean = false

    private var initialized: Boolean = false
    private var lastStable: Boolean = false
    private var lastWeightGrams: Float = 0f
    private var lastStableAnnouncedWeightG: Float = Float.NaN
    private val lastPlayedMs = mutableMapOf<ScaleBeepEvent, Long>()

    fun reset() {
        initialized = false
        lastStable = false
        lastWeightGrams = 0f
        lastStableAnnouncedWeightG = Float.NaN
    }

    /**
     * Evaluates a live raw telemetry frame (safe at 20 Hz). Returns a beep event or null.
     */
    @Synchronized
    fun onFrame(
        weightGrams: Float,
        isStable: Boolean,
        agentSpeaking: Boolean,
        nowMs: Long,
    ): ScaleBeepEvent? {
        if (!weightGrams.isFinite()) return null
        if (!initialized) {
            initialized = true
            lastStable = isStable
            lastWeightGrams = weightGrams
            return null
        }

        val wasStable = lastStable
        val prevWeight = lastWeightGrams
        lastStable = isStable
        lastWeightGrams = weightGrams

        // 1. Transition into stable lock with meaningful load change
        if (isStable && !wasStable && abs(weightGrams) >= stableMinGrams) {
            val changedEnough = lastStableAnnouncedWeightG.isNaN() ||
                abs(weightGrams - lastStableAnnouncedWeightG) >= stableDeltaGrams
            if (changedEnough && beepOnStable && tryAcquire(ScaleBeepEvent.STABLE_LOCK, agentSpeaking, nowMs)) {
                lastStableAnnouncedWeightG = weightGrams
                return ScaleBeepEvent.STABLE_LOCK
            }
        }

        // 2. Significant weight change (>= 5 g by default) to avoid jitter spam
        if (abs(weightGrams - prevWeight) >= weightChangeThresholdGrams) {
            if (beepOnWeightChange && tryAcquire(ScaleBeepEvent.WEIGHT_CHANGE, agentSpeaking, nowMs)) {
                return ScaleBeepEvent.WEIGHT_CHANGE
            }
        }

        // Clear last stable announced weight when scale returns to near-zero empty pan
        if (isStable && abs(weightGrams) < stableMinGrams) {
            lastStableAnnouncedWeightG = Float.NaN
        }
        return null
    }

    /**
     * Checks whether a discrete semantic/action/urgent event should play right now.
     */
    @Synchronized
    fun shouldPlay(
        event: ScaleBeepEvent,
        agentSpeaking: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (event == ScaleBeepEvent.STABLE_LOCK && !beepOnStable) return false
        if (event == ScaleBeepEvent.WEIGHT_CHANGE && !beepOnWeightChange) return false
        return tryAcquire(event, agentSpeaking, nowMs)
    }

    private fun tryAcquire(
        event: ScaleBeepEvent,
        agentSpeaking: Boolean,
        nowMs: Long,
    ): Boolean {
        if (!masterEnabled) return false
        if (quietModeEnabled && event.priority != BeepPriority.URGENT && event.priority != BeepPriority.ACTION) {
            return false
        }
        if (agentSpeaking && event.priority == BeepPriority.NORMAL) {
            return false
        }
        val prevMs = lastPlayedMs[event] ?: 0L
        if (prevMs != 0L && nowMs - prevMs < event.cooldownMs) {
            return false
        }
        lastPlayedMs[event] = nowMs
        return true
    }
}
