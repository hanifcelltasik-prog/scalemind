package com.scalemind.ai

import kotlin.math.abs

/**
 * Timestamped Ordinary Least Squares (OLS) sliding-window flow-rate estimator (dm/dt in g/s).
 * Deduplicates repeated frames when BT streams faster (20 Hz) than HX711 hardware (10 SPS / 80 SPS),
 * eliminating staircase oscillation while staying responsive during real pours.
 */
class FlowRateEstimator(
    private val defaultDtSeconds: Float = 0.05f,
    private val windowMs: Long = 1_000L,
) {
    private val timesMs = ArrayDeque<Long>(48)
    private val weights = ArrayDeque<Float>(48)
    private var lastSyntheticTsMs = 0L
    private var lastWeight = Float.NaN
    private var lastTimestampMs = Long.MIN_VALUE
    private var smoothedFlow = 0f

    fun pushAndCompute(weightGrams: Float): Float {
        lastSyntheticTsMs += (defaultDtSeconds * 1000f).toLong().coerceAtLeast(1L)
        return pushAndCompute(weightGrams, lastSyntheticTsMs)
    }

    fun pushAndCompute(weightGrams: Float, timestampMs: Long): Float {
        if (!weightGrams.isFinite()) return smoothedFlow

        // Handle ESP32 reboot / backwards timestamp cleanly
        if (lastTimestampMs != Long.MIN_VALUE && timestampMs < lastTimestampMs) {
            reset()
        }
        // Skip exact duplicate timestamp frames (same Core 1 snapshot streamed twice at 20 Hz vs 11.2 SPS)
        if (timestampMs == lastTimestampMs) {
            return smoothedFlow
        }

        lastTimestampMs = timestampMs
        lastWeight = weightGrams
        timesMs.addLast(timestampMs)
        weights.addLast(weightGrams)

        val cutoff = timestampMs - windowMs
        while (timesMs.size > 3 && timesMs.first() < cutoff) {
            timesMs.removeFirst()
            weights.removeFirst()
        }

        if (timesMs.size < 3 || (timesMs.last() - timesMs.first()) < 250L) {
            return 0f
        }

        val n = timesMs.size
        val t0 = timesMs.first()
        var sumT = 0.0
        var sumW = 0.0
        for (i in 0 until n) {
            sumT += (timesMs[i] - t0) / 1000.0
            sumW += weights[i].toDouble()
        }
        val meanT = sumT / n
        val meanW = sumW / n

        var num = 0.0
        var den = 0.0
        for (i in 0 until n) {
            val dt = ((timesMs[i] - t0) / 1000.0) - meanT
            num += dt * (weights[i].toDouble() - meanW)
            den += dt * dt
        }
        if (den < 1e-6) return smoothedFlow

        val rawSlope = (num / den).toFloat()
        smoothedFlow = if (abs(rawSlope) < 0.10f) {
            0f
        } else {
            (0.40f * rawSlope) + (0.60f * smoothedFlow)
        }
        return if (abs(smoothedFlow) < 0.10f) 0f else smoothedFlow
    }

    fun reset() {
        timesMs.clear()
        weights.clear()
        lastSyntheticTsMs = 0L
        lastWeight = Float.NaN
        lastTimestampMs = Long.MIN_VALUE
        smoothedFlow = 0f
    }
}
