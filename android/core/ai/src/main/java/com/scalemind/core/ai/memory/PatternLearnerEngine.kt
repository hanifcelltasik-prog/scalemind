package com.scalemind.core.ai.memory

import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure deterministic, offline local pattern learner ($0 cost, zero cloud leakage).
 * Tracks running averages of weight/temperature, preferred units, and active hours per domain/label.
 * Promotes repeated patterns (sampleCount >= PROMOTION_THRESHOLD) into LEARNED memory candidates,
 * while strictly refusing to overwrite USER-authored or pinned memories.
 */
object PatternLearnerEngine {
    const val PROMOTION_THRESHOLD = 3

    data class Observation(
        val patternKey: String,
        val domain: String,
        val label: String,
        val weightGrams: Float? = null,
        val tempCelsius: Float? = null,
        val unitSymbol: String? = null,
        val hourOfDay: Int? = null,
        val nowMs: Long = System.currentTimeMillis(),
    )

    data class UpdateResult(
        val updatedPattern: PatternItem,
        val promotedMemory: MemoryItem? = null,
    )

    fun normalizeKey(raw: String): String =
        raw.trim()
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9:_\\- ]"), "")
            .replace(Regex("\\s+"), "_")
            .take(48)
            .ifEmpty { "general" }

    fun applyObservation(
        existing: PatternItem?,
        obs: Observation,
        existingMemory: MemoryItem? = null,
        languageTag: String = "id",
    ): UpdateResult {
        val normKey = normalizeKey(obs.patternKey)
        val updated = if (existing == null) {
            PatternItem(
                patternKey = normKey,
                domain = obs.domain.uppercase(Locale.US),
                label = obs.label.trim().ifEmpty { normKey }.take(40),
                typicalWeightGrams = obs.weightGrams?.takeIf { it.isFinite() },
                typicalTempC = obs.tempCelsius?.takeIf { it.isFinite() },
                typicalUnit = obs.unitSymbol,
                typicalHourOfDay = obs.hourOfDay?.coerceIn(0, 23),
                sampleCount = 1,
                lastSeenMs = obs.nowMs,
            )
        } else {
            val newCount = existing.sampleCount + 1
            val newWeight = runningAvg(existing.typicalWeightGrams, obs.weightGrams, existing.sampleCount)
            val newTemp = runningAvg(existing.typicalTempC, obs.tempCelsius, existing.sampleCount)
            val newHour = if (obs.hourOfDay != null && existing.typicalHourOfDay != null) {
                runningAvg(existing.typicalHourOfDay.toFloat(), obs.hourOfDay.toFloat(), existing.sampleCount)?.roundToInt()?.coerceIn(0, 23)
            } else {
                obs.hourOfDay?.coerceIn(0, 23) ?: existing.typicalHourOfDay
            }
            existing.copy(
                label = obs.label.trim().ifEmpty { existing.label }.take(40),
                typicalWeightGrams = newWeight,
                typicalTempC = newTemp,
                typicalUnit = obs.unitSymbol ?: existing.typicalUnit,
                typicalHourOfDay = newHour,
                sampleCount = newCount,
                lastSeenMs = obs.nowMs,
            )
        }

        val promoted = buildPromotedMemory(updated, existingMemory, languageTag)
        return UpdateResult(updatedPattern = updated, promotedMemory = promoted)
    }

    private fun buildPromotedMemory(
        pattern: PatternItem,
        existingMemory: MemoryItem?,
        languageTag: String,
    ): MemoryItem? {
        if (pattern.sampleCount < PROMOTION_THRESHOLD) return null
        // Never overwrite user-pinned or manually authored memories.
        if (existingMemory != null && (existingMemory.pinned || existingMemory.source == "USER")) {
            return null
        }
        val isId = languageTag == "id" || languageTag == "in"
        val confidence = min(0.95f, 0.45f + pattern.sampleCount * 0.1f)
        val details = buildList {
            pattern.typicalWeightGrams?.let { add(String.format(Locale.US, "rata-rata %.1f g", it).let { s -> if (isId) s else String.format(Locale.US, "avg %.1f g", it) }) }
            pattern.typicalTempC?.let { add(String.format(Locale.US, "%.1f °C", it)) }
            pattern.typicalUnit?.let { add(if (isId) "satuan $it" else "unit $it") }
            pattern.typicalHourOfDay?.let { add(AgentContextBuilder.hourWindowLabel(it, isId)) }
        }.joinToString(", ")

        val content = if (isId) {
            "Pola '${pattern.label}' terdeteksi ${pattern.sampleCount}x${if (details.isNotEmpty()) " ($details)" else ""}."
        } else {
            "Pattern '${pattern.label}' observed ${pattern.sampleCount}x${if (details.isNotEmpty()) " ($details)" else ""}."
        }

        return MemoryItem(
            id = existingMemory?.id ?: 0,
            key = "pattern:${pattern.patternKey}",
            category = "HABIT",
            content = content,
            confidence = confidence,
            source = "LEARNED",
            hitCount = pattern.sampleCount,
            pinned = false,
            updatedAtMs = pattern.lastSeenMs,
        )
    }

    private fun runningAvg(prev: Float?, sample: Float?, prevCount: Int): Float? {
        val validSample = sample?.takeIf { it.isFinite() }
        if (validSample == null) return prev
        if (prev == null || prevCount <= 0) return validSample
        return ((prev * prevCount) + validSample) / (prevCount + 1)
    }
}
