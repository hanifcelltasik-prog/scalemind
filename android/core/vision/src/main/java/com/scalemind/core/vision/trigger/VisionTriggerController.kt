package com.scalemind.core.vision.trigger

import com.scalemind.core.vision.contract.TriggerReason
import com.scalemind.core.vision.contract.VisionConfig
import com.scalemind.core.vision.contract.VisionTriggerMode
import kotlin.math.abs

/**
 * Thread-safe trigger gate enforcing Total Disable, EVENT_DRIVEN throttling + scale stability delta,
 * and strict ON_DEMAND manual gating.
 */
class VisionTriggerController(
    initialConfig: VisionConfig = VisionConfig(),
) {
    @Volatile
    private var config: VisionConfig = initialConfig

    private var lastInferenceMs: Long = Long.MIN_VALUE / 4
    private var lastEventCaptureMs: Long = Long.MIN_VALUE / 4
    private var lastCapturedWeightGrams: Float? = null
    private var pendingReason: TriggerReason? = null

    @Synchronized
    fun updateConfig(newConfig: VisionConfig) {
        val wasEnabled = config.enabled
        config = newConfig
        if (!newConfig.enabled || (!wasEnabled && newConfig.enabled)) {
            resetInternal()
        }
    }

    @Synchronized
    fun currentConfig(): VisionConfig = config

    @Synchronized
    fun onScaleReading(weightGrams: Float, isStable: Boolean, nowMs: Long): TriggerReason? {
        val cfg = config
        if (!cfg.enabled || cfg.mode != VisionTriggerMode.EVENT_DRIVEN) return null
        if (!isStable || weightGrams.isNaN() || weightGrams.isInfinite()) return null

        val prev = lastCapturedWeightGrams
        val deltaOk = prev == null || abs(weightGrams - prev) >= cfg.stableWeightDeltaGrams
        val cooldownOk = (nowMs - lastEventCaptureMs) >= cfg.eventCooldownMs
        if (!deltaOk || !cooldownOk) return null

        lastCapturedWeightGrams = weightGrams
        lastEventCaptureMs = nowMs
        pendingReason = TriggerReason.SCALE_STABLE_CHANGE
        return TriggerReason.SCALE_STABLE_CHANGE
    }

    @Synchronized
    fun evaluateFrameGate(nowMs: Long): TriggerReason? {
        val cfg = config
        if (!cfg.enabled) return null

        val pending = pendingReason
        if (pending != null) {
            pendingReason = null
            lastInferenceMs = nowMs
            return pending
        }

        if (cfg.mode != VisionTriggerMode.EVENT_DRIVEN) return null
        if ((nowMs - lastInferenceMs) < cfg.minFrameIntervalMs) return null

        lastInferenceMs = nowMs
        return TriggerReason.LIVE_THROTTLED
    }

    @Synchronized
    fun requestManualCapture() {
        if (!config.enabled) return
        pendingReason = TriggerReason.MANUAL_CAPTURE
    }

    @Synchronized
    fun requestToolCapture() {
        if (!config.enabled) return
        pendingReason = TriggerReason.AI_TOOL_REQUEST
    }

    @Synchronized
    fun reset() {
        resetInternal()
    }

    private fun resetInternal() {
        lastInferenceMs = Long.MIN_VALUE / 4
        lastEventCaptureMs = Long.MIN_VALUE / 4
        lastCapturedWeightGrams = null
        pendingReason = null
    }
}
