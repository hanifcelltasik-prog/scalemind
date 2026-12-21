package com.scalemind.core.ai.audio

import com.scalemind.core.ai.contract.AgentEmotion
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Pure-Kotlin speech text normalizer and emotion-aware prosody mapper for realistic,
 * natural-sounding 100% offline Text-to-Speech (EN/ID).
 */
object OfflineSpeechNormalizer {
    private val MARKDOWN_LINK_REGEX = Regex("\\[([^\\]]+)]\\([^)]+\\)")
    private val CODE_BLOCK_REGEX = Regex("```[\\s\\S]*?```")
    private val BULLET_PREFIX_REGEX = Regex("(?m)^\\s*(?:[-*•]+|\\d+[.)])\\s+")
    private val HEADER_PREFIX_REGEX = Regex("(?m)^\\s*#{1,6}\\s*")
    private val MULTI_SPACE_REGEX = Regex("[ \\t]{2,}")
    private val MULTI_NEWLINE_REGEX = Regex("\\n+")

    private val CURRENCY_PER_UNIT_ID_REGEX = Regex(
        "\\bRp\\.?\\s*([\\d.,]+)\\s*/\\s*(kg|ons|100\\s*g|oz|lb|g)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val CURRENCY_ID_REGEX = Regex("\\bRp\\.?\\s*([\\d.,]+)\\b", RegexOption.IGNORE_CASE)
    private val RATIO_REGEX = Regex("\\b(\\d+(?:[.,]\\d+)?)\\s*:\\s*(\\d+(?:[.,]\\d+)?)\\b")
    private val TEMP_C_REGEX = Regex("(-?\\d+(?:[.,]\\d+)?)\\s*°\\s*[Cc]\\b")
    private val FLOW_REGEX = Regex("(-?\\d+(?:[.,]\\d+)?)\\s*g\\s*/\\s*s\\b", RegexOption.IGNORE_CASE)
    private val MASS_REGEX = Regex("(-?\\d+(?:[.,]\\d+)?)\\s*(kg|mg|gram|grams|gr|g|oz|lb|ml|hz|ms|kb)\\b", RegexOption.IGNORE_CASE)
    private val PERCENT_REGEX = Regex("(-?\\d+(?:[.,]\\d+)?)\\s*%")

    fun normalize(raw: String, isIndonesian: Boolean): String {
        var text = raw.trim()
        if (text.isEmpty()) return ""

        // Strip markdown syntax so TTS never reads "bintang" / "backtick" / "hash"
        text = CODE_BLOCK_REGEX.replace(text, " ")
        text = MARKDOWN_LINK_REGEX.replace(text, "$1")
        text = HEADER_PREFIX_REGEX.replace(text, "")
        text = BULLET_PREFIX_REGEX.replace(text, "")
        text = text.replace("**", "").replace("__", "").replace("*", "").replace("`", "")

        // Expand Indonesian currency with unit (e.g. "Rp 45.000/kg")
        text = CURRENCY_PER_UNIT_ID_REGEX.replace(text) { m ->
            val num = parsePlainAmount(m.groupValues[1])
            val unitWord = expandUnit(m.groupValues[2], isIndonesian)
            val amountSpoken = if (num != null && isIndonesian) {
                formatRupiahSpokenId(num)
            } else if (num != null) {
                "$num rupiah"
            } else {
                m.groupValues[1]
            }
            if (isIndonesian) "$amountSpoken per $unitWord" else "$amountSpoken per $unitWord"
        }

        // Expand standalone Indonesian currency ("Rp 12.500")
        text = CURRENCY_ID_REGEX.replace(text) { m ->
            val num = parsePlainAmount(m.groupValues[1])
            if (num != null && isIndonesian) {
                formatRupiahSpokenId(num)
            } else if (num != null) {
                "$num rupiah"
            } else {
                m.value
            }
        }

        // Expand ratios (e.g. "1:15", "2:1")
        text = RATIO_REGEX.replace(text) { m ->
            val a = formatDecimal(m.groupValues[1], isIndonesian)
            val b = formatDecimal(m.groupValues[2], isIndonesian)
            if (isIndonesian) "$a banding $b" else "$a to $b"
        }

        // Expand temperatures ("92.5 °C")
        text = TEMP_C_REGEX.replace(text) { m ->
            val num = formatDecimal(m.groupValues[1], isIndonesian)
            if (isIndonesian) "$num derajat celsius" else "$num degrees celsius"
        }

        // Expand flow rate ("4.2 g/s")
        text = FLOW_REGEX.replace(text) { m ->
            val num = formatDecimal(m.groupValues[1], isIndonesian)
            if (isIndonesian) "$num gram per detik" else "$num grams per second"
        }

        // Expand mass / unit / diagnostic abbreviations ("125.42 g", "18 ms", "20 Hz")
        text = MASS_REGEX.replace(text) { m ->
            val numStr = m.groupValues[1]
            val unitRaw = m.groupValues[2]
            val unitLower = unitRaw.lowercase(Locale.US)
            val spokenNum = when {
                unitLower == "g" || unitLower == "gr" || unitLower == "gram" || unitLower == "grams" -> {
                    formatWeightDecimal(numStr, isIndonesian)
                }
                else -> formatDecimal(numStr, isIndonesian)
            }
            "$spokenNum ${expandUnit(unitRaw, isIndonesian)}"
        }

        // Expand percentage
        text = PERCENT_REGEX.replace(text) { m ->
            val num = formatDecimal(m.groupValues[1], isIndonesian)
            if (isIndonesian) "$num persen" else "$num percent"
        }

        // Clean technical arrows and separators into natural pauses
        text = text.replace("->", if (isIndonesian) ", menjadi " else ", to ")
            .replace("→", if (isIndonesian) ", menjadi " else ", to ")
            .replace("·", ", ")
            .replace("•", ", ")
            .replace("|", ", ")
            .replace("±", if (isIndonesian) " plus minus " else " plus or minus ")
        text = MULTI_NEWLINE_REGEX.replace(text, ". ")
        text = MULTI_SPACE_REGEX.replace(text, " ").trim()
        return text
    }

    /**
     * Maps [AgentEmotion] to subtle, natural speech rate & pitch adjustments around the user's
     * configured baseline, clamped safely to avoid chipmunk or sluggish audio.
     */
    fun prosodyForEmotion(
        emotion: AgentEmotion,
        baseRate: Float,
        basePitch: Float,
        enableEmotionProsody: Boolean,
    ): Pair<Float, Float> {
        val safeRate = baseRate.coerceIn(0.75f, 1.35f)
        val safePitch = basePitch.coerceIn(0.85f, 1.25f)
        if (!enableEmotionProsody) return safeRate to safePitch
        val (rateDelta, pitchDelta) = when (emotion) {
            AgentEmotion.HAPPY -> 0.03f to 0.05f
            AgentEmotion.ALERT -> 0.08f to 0.06f
            AgentEmotion.ANGRY -> 0.06f to -0.04f
            AgentEmotion.THINKING -> -0.04f to 0.0f
            AgentEmotion.SURPRISED -> 0.05f to 0.08f
            AgentEmotion.SAD -> -0.08f to -0.06f
            AgentEmotion.SLEEPY -> -0.10f to -0.08f
            AgentEmotion.NEUTRAL -> 0.0f to 0.0f
        }
        val finalRate = (safeRate + rateDelta).coerceIn(0.65f, 1.50f)
        val finalPitch = (safePitch + pitchDelta).coerceIn(0.75f, 1.40f)
        return finalRate to finalPitch
    }

    private fun expandUnit(unit: String, isIndonesian: Boolean): String = when (unit.trim().lowercase(Locale.US)) {
        "kg" -> "kilogram"
        "g", "gr", "gram", "grams" -> if (isIndonesian) "gram" else "grams"
        "mg" -> if (isIndonesian) "miligram" else "milligrams"
        "ons", "100g", "100 g" -> if (isIndonesian) "ons" else "hundred grams"
        "oz" -> if (isIndonesian) "ounce" else "ounces"
        "lb" -> if (isIndonesian) "pon" else "pounds"
        "ml" -> if (isIndonesian) "mililiter" else "milliliters"
        "hz" -> "hertz"
        "ms" -> if (isIndonesian) "milidetik" else "milliseconds"
        "kb" -> if (isIndonesian) "kilobita" else "kilobytes"
        else -> unit
    }

    private fun formatDecimal(raw: String, isIndonesian: Boolean): String {
        val clean = raw.replace(',', '.')
        val d = clean.toDoubleOrNull() ?: return raw
        if (d == d.roundToLong().toDouble()) return d.roundToLong().toString()
        val formatted = if (clean.contains('.') && clean.substringAfter('.').length > 2) {
            String.format(Locale.US, "%.2f", d).trimEnd('0').trimEnd('.')
        } else {
            clean.trimEnd('0').trimEnd('.')
        }
        return if (isIndonesian) formatted.replace(".", " koma ") else formatted
    }

    private fun formatWeightDecimal(raw: String, isIndonesian: Boolean): String {
        val clean = raw.replace(',', '.')
        val d = clean.toDoubleOrNull() ?: return raw
        if (d == d.roundToLong().toDouble()) return d.roundToLong().toString()
        // Round larger readings (>= 10 g) to 1 decimal for cleaner, more human speech.
        val formatted = if (kotlin.math.abs(d) >= 10.0) {
            String.format(Locale.US, "%.1f", d).trimEnd('0').trimEnd('.')
        } else {
            String.format(Locale.US, "%.2f", d).trimEnd('0').trimEnd('.')
        }
        return if (isIndonesian) formatted.replace(".", " koma ") else formatted
    }

    private fun parsePlainAmount(raw: String): Long? {
        val cleaned = raw.trim()
        if (Regex("^\\d{1,3}(?:\\.\\d{3})+$").matches(cleaned)) {
            return cleaned.replace(".", "").toLongOrNull()
        }
        if (Regex("^\\d{1,3}(?:,\\d{3})+$").matches(cleaned)) {
            return cleaned.replace(",", "").toLongOrNull()
        }
        return cleaned.replace(',', '.').toDoubleOrNull()?.roundToLong()
    }

    private fun formatRupiahSpokenId(amount: Long): String {
        if (amount <= 0L) return "nol rupiah"
        return when {
            amount >= 1_000_000L && amount % 1_000_000L == 0L -> "${amount / 1_000_000L} juta rupiah"
            amount >= 1_000_000L -> {
                val jt = amount / 1_000_000L
                val remRb = (amount % 1_000_000L) / 1_000L
                if (remRb > 0L) "$jt juta $remRb ribu rupiah" else "$jt juta rupiah"
            }
            amount >= 1_000L && amount % 1_000L == 0L -> "${amount / 1_000L} ribu rupiah"
            amount >= 1_000L -> {
                val rb = amount / 1_000L
                val rem = amount % 1_000L
                "$rb ribu $rem rupiah"
            }
            else -> "$amount rupiah"
        }
    }
}
