package com.scalemind.core.scalelink.calibration

import kotlin.math.abs
import kotlin.math.round

enum class CalibrationHealth {
    EXCELLENT,
    GOOD,
    NEEDS_CALIBRATION,
    DEFAULTS,
}

data class CalibrationVerificationResult(
    val errorGrams: Float,
    val errorPercent: Float,
    val accuracyPercent: Float,
    val withinTolerance: Boolean,
    val recommendedTolerancePercent: Float,
)

object CalibrationAccuracyMath {
    const val MIN_REFERENCE_MASS_G = 10.0f
    const val MAX_REFERENCE_MASS_G = 500_000.0f
    const val MIN_CAPACITY_G = 50.0f
    const val MAX_CAPACITY_G = 500_000.0f
    const val MIN_TEMP_C = -20.0f
    const val MAX_TEMP_C = 125.0f

    fun isValidReferenceMass(grams: Float, capacityGrams: Float = MAX_CAPACITY_G): Boolean =
        grams.isFinite() && grams in MIN_REFERENCE_MASS_G..capacityGrams.coerceAtLeast(MIN_REFERENCE_MASS_G)

    fun isValidCapacity(grams: Float): Boolean =
        grams.isFinite() && grams in MIN_CAPACITY_G..MAX_CAPACITY_G

    fun isValidReferenceTemp(tempC: Float): Boolean =
        tempC.isFinite() && tempC in MIN_TEMP_C..MAX_TEMP_C

    fun evaluateVerification(
        measuredGrams: Float,
        referenceGrams: Float,
        readabilityGrams: Float = 0.01f,
        tolerancePercent: Float? = null,
    ): CalibrationVerificationResult {
        val tolPct = tolerancePercent ?: when {
            referenceGrams <= 100f -> 0.50f
            referenceGrams <= 1000f -> 0.25f
            else -> 0.20f
        }
        if (!referenceGrams.isFinite() || referenceGrams <= 0f) {
            return CalibrationVerificationResult(0f, 100f, 0f, false, tolPct)
        }
        val err = round((measuredGrams - referenceGrams) * 1000.0) / 1000.0
        val errPct = (abs(measuredGrams - referenceGrams) / referenceGrams) * 100.0
        val acc = round((100.0 - errPct).coerceIn(0.0, 100.0) * 100.0) / 100.0
        val minAllowedAbsErr = (readabilityGrams * 2.0f).coerceAtLeast(0.02f)
        val pass = errPct <= tolPct || abs(err) <= minAllowedAbsErr
        return CalibrationVerificationResult(
            errorGrams = err.toFloat(),
            errorPercent = (round(errPct * 1000.0) / 1000.0).toFloat(),
            accuracyPercent = acc.toFloat(),
            withinTolerance = pass,
            recommendedTolerancePercent = tolPct,
        )
    }

    fun utilizationPercent(weightGrams: Float, capacityGrams: Float): Float {
        if (!capacityGrams.isFinite() || capacityGrams <= 0f) return 0f
        return ((abs(weightGrams) / capacityGrams) * 100f).coerceIn(0f, 120f)
    }

    fun isNearOverload(weightGrams: Float, capacityGrams: Float, overloadPct: Float = 105f): Boolean {
        if (!capacityGrams.isFinite() || capacityGrams <= 0f) return false
        return (abs(weightGrams) / capacityGrams) * 100f >= (overloadPct - 10f).coerceAtLeast(85f)
    }

    fun estimateResolutionDivisions(capacityGrams: Float, readabilityGrams: Float): Long {
        if (!capacityGrams.isFinite() || !readabilityGrams.isFinite() || readabilityGrams <= 0f) return 0L
        return (capacityGrams / readabilityGrams).toLong().coerceAtLeast(1L)
    }

    fun recommendedReferenceMasses(capacityGrams: Float): List<Float> = when {
        capacityGrams <= 600f -> listOf(50f, 100f, 200f, 500f)
        capacityGrams <= 2_500f -> listOf(100f, 200f, 500f, 1000f)
        capacityGrams <= 10_000f -> listOf(200f, 500f, 1000f, 2000f)
        capacityGrams <= 30_000f -> listOf(1000f, 2000f, 5000f, 10_000f)
        else -> listOf(5000f, 10_000f, 20_000f, 50_000f)
    }.filter { it <= capacityGrams }

    fun evaluateHealth(
        calFlags: Int?,
        nvsStatus: String?,
        lastVerifyAccuracyPct: Float?,
    ): CalibrationHealth {
        if (nvsStatus == "DEFAULTS" || nvsStatus == "CRC_RESET") return CalibrationHealth.DEFAULTS
        val zeroDone = calFlags != null && (calFlags and 1) != 0
        val spanDone = calFlags != null && (calFlags and 2) != 0
        if (!zeroDone || !spanDone) return CalibrationHealth.NEEDS_CALIBRATION
        return when {
            lastVerifyAccuracyPct != null && lastVerifyAccuracyPct >= 99.8f -> CalibrationHealth.EXCELLENT
            lastVerifyAccuracyPct != null && lastVerifyAccuracyPct < 99.0f -> CalibrationHealth.NEEDS_CALIBRATION
            else -> CalibrationHealth.GOOD
        }
    }
}
