package com.scalemind.core.scalelink.transport

import kotlin.math.abs
import kotlin.math.sin

enum class SimulationScenario {
    STATIC_WEIGHT,
    POUR_OVER_V60,
    ESPRESSO_SHOT,
    THERMAL_RUNAWAY,
}

data class SimulatedRawSample(
    val rawMassGrams: Float,
    val isStable: Boolean,
    val temperatureCelsius: Float,
)

object BaristaSimulationGenerator {
    fun sample(scenario: SimulationScenario, tick: Long): SimulatedRawSample {
        return when (scenario) {
            SimulationScenario.STATIC_WEIGHT -> {
                val rawMass = 125.40f + (sin(tick * 0.12) * 0.03).toFloat()
                val stable = abs(sin(tick * 0.12)) < 0.7
                val temp = 92.5f + (sin(tick * 0.03) * 0.2).toFloat()
                SimulatedRawSample(rawMass, stable, temp)
            }

            SimulationScenario.POUR_OVER_V60 -> {
                val cycleTick = tick % 2400L // 120s cycle @ 20Hz
                val t = cycleTick * 0.05f
                val rawMass = when {
                    t < 2.5f -> 0f
                    t < 4.0f -> lerp(0f, 15.0f, (t - 2.5f) / 1.5f)
                    t < 7.5f -> 15.0f
                    t < 19.5f -> lerp(15.0f, 60.0f, (t - 7.5f) / 12.0f)
                    t < 35.0f -> 60.0f
                    t < 80.0f -> lerp(60.0f, 240.0f, (t - 35.0f) / 45.0f)
                    else -> 240.0f
                }
                val isPouring = (t in 2.5f..4.0f) || (t in 7.5f..19.5f) || (t in 35.0f..80.0f)
                val temp = 93.0f - (t * 0.015f)
                SimulatedRawSample(rawMass, isStable = !isPouring, temperatureCelsius = temp)
            }

            SimulationScenario.ESPRESSO_SHOT -> {
                val cycleTick = tick % 1000L // 50s cycle @ 20Hz
                val t = cycleTick * 0.05f
                val rawMass = when {
                    t < 1.5f -> 0f
                    t < 7.0f -> 120.0f // cup placed (120g) + pre-infusion
                    t < 35.0f -> lerp(120.0f, 156.0f, (t - 7.0f) / 28.0f) // 36g yield in 28s
                    t < 40.0f -> 156.0f
                    else -> 0f // cup removed
                }
                val isExtracting = t in 7.0f..35.0f
                val temp = 93.2f + (sin(tick * 0.04) * 0.15).toFloat()
                SimulatedRawSample(rawMass, isStable = !isExtracting, temperatureCelsius = temp)
            }

            SimulationScenario.THERMAL_RUNAWAY -> {
                val cycleTick = tick % 600L // 30s cycle @ 20Hz
                val t = cycleTick * 0.05f
                val rawMass = 150.0f + (sin(tick * 0.05) * 0.04).toFloat()
                // Ramps from 35C -> 72C to demonstrate proactive AI > 60C thermal runaway warning
                val temp = if (t < 20f) lerp(35.0f, 72.0f, t / 20.0f) else lerp(72.0f, 35.0f, (t - 20f) / 10.0f)
                SimulatedRawSample(rawMass, isStable = true, temperatureCelsius = temp)
            }
        }
    }

    private fun lerp(start: Float, end: Float, fraction: Float): Float {
        val f = fraction.coerceIn(0f, 1f)
        return start + (end - start) * f
    }
}
