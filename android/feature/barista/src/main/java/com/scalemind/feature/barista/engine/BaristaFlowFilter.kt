package com.scalemind.feature.barista.engine

import kotlin.math.abs

enum class BrewPhase {
    IDLE,
    BLOOMING,
    BLOOM_PAUSE,
    MAIN_POUR,
    DRAWDOWN,
}

enum class BrewThermalZone {
    NO_PROBE,
    TOO_COOL,
    OPTIMAL,
    TOO_HOT,
}

data class BaristaFilteredSample(
    val massGrams: Float,
    val rawFlowRateGs: Float,
    val smoothedFlowRateGs: Float,
    val thermalZone: BrewThermalZone,
    val phase: BrewPhase,
    val temperatureCelsius: Float?,
)

/**
 * Timestamped Ordinary Least Squares (OLS) sliding-window flow-rate filter + EMA low-pass stage
 * with automatic brew phase detection and thermal zone classification.
 *
 * Improvements over SmartScale's fixed-dt Savitzky-Golay filter:
 * - Deduplicates repeated ESP32 timestamps when BLE/SPP streams faster (20 Hz) than HX711 (~11.2 SPS).
 * - Handles ESP32 reboot / backward timestamps cleanly without spikes.
 * - Sanitizes NaN / Infinite inputs so UI gauges and charts never break.
 */
class BaristaFlowFilter(
    private val windowMs: Long = 1_000L,
    private val minSpanMs: Long = 250L,
    private val emaAlpha: Float = 0.35f,
    private val noiseFloorGs: Float = 0.10f,
) {
    private val timesMs = ArrayDeque<Long>(48)
    private val weights = ArrayDeque<Float>(48)

    private var lastTimestampMs: Long = Long.MIN_VALUE
    private var lastSafeMass: Float = 0f
    private var lastRawFlowGs: Float = 0f
    private var prevEmaFlowGs: Float = 0f
    private var lastSyntheticTsMs: Long = 0L

    private var hadBloomPause = false
    private var enteredMainPour = false

    fun reset() {
        timesMs.clear()
        weights.clear()
        lastTimestampMs = Long.MIN_VALUE
        lastSafeMass = 0f
        lastRawFlowGs = 0f
        prevEmaFlowGs = 0f
        lastSyntheticTsMs = 0L
        hadBloomPause = false
        enteredMainPour = false
    }

    /** Convenience overload for synthetic 20 Hz ticks (dt = 50 ms). */
    fun pushSample(massGrams: Float, temperatureCelsius: Float?): BaristaFilteredSample {
        lastSyntheticTsMs += 50L
        return pushSample(massGrams, temperatureCelsius, lastSyntheticTsMs)
    }

    fun pushSample(
        massGrams: Float,
        temperatureCelsius: Float?,
        timestampMs: Long,
    ): BaristaFilteredSample {
        val safeMass = if (massGrams.isFinite()) massGrams else lastSafeMass
        val safeTemp = temperatureCelsius?.takeIf { it.isFinite() }

        // Handle ESP32 reboot or clock jump backwards
        if (lastTimestampMs != Long.MIN_VALUE && timestampMs < lastTimestampMs) {
            timesMs.clear()
            weights.clear()
            lastRawFlowGs = 0f
            prevEmaFlowGs = 0f
            lastTimestampMs = Long.MIN_VALUE
        }

        // Deduplicate repeated timestamp frames (prevents staircase spikes)
        if (timestampMs == lastTimestampMs) {
            val zone = classifyBrewTemperature(safeTemp)
            val phase = evaluatePhase(safeMass, prevEmaFlowGs)
            return BaristaFilteredSample(
                massGrams = safeMass,
                rawFlowRateGs = lastRawFlowGs,
                smoothedFlowRateGs = prevEmaFlowGs,
                thermalZone = zone,
                phase = phase,
                temperatureCelsius = safeTemp,
            )
        }

        lastTimestampMs = timestampMs
        lastSafeMass = safeMass
        timesMs.addLast(timestampMs)
        weights.addLast(safeMass)

        val cutoff = timestampMs - windowMs
        while (timesMs.size > 3 && timesMs.first() < cutoff) {
            timesMs.removeFirst()
            weights.removeFirst()
        }

        val rawSlope = computeOlsSlopeGs()
        lastRawFlowGs = rawSlope.coerceAtLeast(0f)

        val emaFlow = when {
            timesMs.size < 3 || (timesMs.last() - timesMs.first()) < minSpanMs -> 0f
            abs(rawSlope) < noiseFloorGs -> 0f
            else -> {
                val positiveRaw = rawSlope.coerceAtLeast(0f)
                val blended = (emaAlpha * positiveRaw) + ((1f - emaAlpha) * prevEmaFlowGs)
                if (blended < noiseFloorGs) 0f else blended
            }
        }
        prevEmaFlowGs = emaFlow

        val zone = classifyBrewTemperature(safeTemp)
        val phase = evaluatePhase(safeMass, emaFlow)
        return BaristaFilteredSample(
            massGrams = safeMass,
            rawFlowRateGs = lastRawFlowGs,
            smoothedFlowRateGs = emaFlow,
            thermalZone = zone,
            phase = phase,
            temperatureCelsius = safeTemp,
        )
    }

    private fun computeOlsSlopeGs(): Float {
        val n = timesMs.size
        if (n < 3 || (timesMs.last() - timesMs.first()) < minSpanMs) return 0f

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
        if (den < 1e-6) return prevEmaFlowGs
        return (num / den).toFloat()
    }

    private fun evaluatePhase(massGrams: Float, flowRateGs: Float): BrewPhase {
        if (massGrams <= 0.5f && flowRateGs < 0.2f) {
            hadBloomPause = false
            enteredMainPour = false
            return BrewPhase.IDLE
        }
        if (timesMs.size >= 5 && !enteredMainPour && massGrams in 25f..65f && flowRateGs < 0.2f) {
            hadBloomPause = true
            return BrewPhase.BLOOM_PAUSE
        }
        if (!hadBloomPause && !enteredMainPour && massGrams <= 65f) {
            return BrewPhase.BLOOMING
        }
        if (flowRateGs >= 0.2f) {
            enteredMainPour = true
            return BrewPhase.MAIN_POUR
        }
        return if (enteredMainPour || massGrams > 65f) {
            BrewPhase.DRAWDOWN
        } else {
            BrewPhase.BLOOMING
        }
    }

    companion object {
        fun classifyBrewTemperature(tempC: Float?): BrewThermalZone = when {
            tempC == null || !tempC.isFinite() -> BrewThermalZone.NO_PROBE
            tempC < 91.0f -> BrewThermalZone.TOO_COOL
            tempC <= 94.0f -> BrewThermalZone.OPTIMAL
            else -> BrewThermalZone.TOO_HOT
        }
    }
}
