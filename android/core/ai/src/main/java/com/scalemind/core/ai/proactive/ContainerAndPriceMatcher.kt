package com.scalemind.core.ai.proactive

import com.scalemind.core.ai.memory.PatternLearnerEngine
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Pure deterministic matcher & slot extractor for smart item pricing and container tare IDs.
 * Explicitly distinguishes Indonesian market "ons" (100 g) from imperial "oz" (28.3495 g).
 */
object ContainerAndPriceMatcher {
    const val STALE_PRICE_DAYS = 30
    const val MILLIS_PER_DAY = 86_400_000L
    const val GRAMS_PER_KG = 1000f
    const val GRAMS_PER_ONS_ID = 100f
    const val GRAMS_PER_OZ_IMPERIAL = 28.3495f

    data class ParsedPriceInput(
        val displayName: String,
        val itemKey: String,
        val pricePerBaseUnit: Long,
        val baseUnitGrams: Float,
        val baseUnitLabel: String,
        val currency: String = "IDR",
    )

    data class ParsedContainerInput(
        val action: String, // SAVE | LIST | DELETE
        val name: String = "",
        val containerKey: String = "",
    )

    fun computeToleranceGrams(tareGrams: Float): Float =
        max(2.0f, abs(tareGrams) * 0.015f)

    /**
     * Returns all saved containers matching [weightGrams] within their tolerance band,
     * sorted by closest delta first, then highest usage count.
     */
    fun matchContainers(
        weightGrams: Float,
        containers: List<ContainerProfileInfo>,
    ): List<ContainerProfileInfo> {
        if (weightGrams < 5.0f || containers.isEmpty()) return emptyList()
        return containers
            .mapNotNull { c ->
                val tol = max(c.toleranceGrams, computeToleranceGrams(c.tareWeightGrams))
                val diff = abs(weightGrams - c.tareWeightGrams)
                if (diff <= tol) c to diff else null
            }
            .sortedWith(compareBy<Pair<ContainerProfileInfo, Float>> { it.second }.thenByDescending { it.first.useCount })
            .map { it.first }
    }

    fun estimatePrice(
        netGrams: Float,
        item: ItemPriceInfo,
        nowMs: Long = System.currentTimeMillis(),
        confidenceReason: String = "FREQUENT",
    ): PriceEstimate {
        val safeNet = netGrams.coerceAtLeast(0f)
        val safeBase = item.baseUnitGrams.coerceAtLeast(0.01f)
        val rawTotal = (safeNet.toDouble() / safeBase.toDouble()) * item.pricePerBaseUnit.toDouble()
        val total = rawTotal.roundToLong().coerceAtLeast(0L)
        val ageDays = if (item.updatedAtMs > 0L && nowMs >= item.updatedAtMs) {
            ((nowMs - item.updatedAtMs) / MILLIS_PER_DAY).toInt()
        } else {
            0
        }
        return PriceEstimate(
            item = item,
            netWeightGrams = safeNet,
            estimatedTotal = total,
            isStale = item.updatedAtMs > 0L && ageDays > STALE_PRICE_DAYS,
            ageDays = ageDays,
            confidenceReason = confidenceReason,
        )
    }

    /**
     * Human-in-the-loop candidate ranking (since a loadcell alone cannot visually identify an item):
     * 1) Active session hint (user just mentioned/selected this item)
     * 2) Typical weight band match (within ±35% of typicalUnitWeightG)
     * 3) Frequency x recency fallback (top 3)
     */
    fun rankPriceCandidates(
        netGrams: Float,
        items: List<ItemPriceInfo>,
        activeItemHint: String? = null,
        maxResults: Int = 3,
        nowMs: Long = System.currentTimeMillis(),
    ): List<PriceEstimate> {
        if (netGrams < 2.0f || items.isEmpty()) return emptyList()
        val hintNorm = activeItemHint?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }

        val scored = items.map { item ->
            val nameLower = item.displayName.lowercase(Locale.US)
            val keyLower = item.itemKey.lowercase(Locale.US)
            val aliasesLower = item.aliases.map { it.lowercase(Locale.US) }

            val hintMatch = hintNorm != null && (
                keyLower == hintNorm ||
                    nameLower.contains(hintNorm) ||
                    hintNorm.contains(nameLower) ||
                    aliasesLower.any { it.contains(hintNorm) || hintNorm.contains(it) }
                )
            val typicalW = item.typicalUnitWeightG
            val weightMatch = typicalW != null && typicalW > 0f &&
                abs(netGrams - typicalW) / typicalW <= 0.35f

            val reason = when {
                hintMatch -> "SESSION_HINT"
                weightMatch -> "WEIGHT_MATCH"
                else -> "FREQUENT"
            }
            val rankScore = when (reason) {
                "SESSION_HINT" -> 1000
                "WEIGHT_MATCH" -> 500
                else -> 100
            } + item.useCount.coerceAtMost(200)

            Triple(rankScore, estimatePrice(netGrams, item, nowMs, reason), item.updatedAtMs)
        }

        return scored
            .sortedWith(
                compareByDescending<Triple<Int, PriceEstimate, Long>> { it.first }
                    .thenByDescending { it.third },
            )
            .take(maxResults)
            .map { it.second }
    }

    fun formatCurrency(amount: Long, currency: String = "IDR"): String {
        return when (currency.uppercase(Locale.US)) {
            "IDR", "RP" -> {
                val symbols = DecimalFormatSymbols(Locale.US).apply {
                    groupingSeparator = '.'
                    decimalSeparator = ','
                }
                val formatted = DecimalFormat("#,###", symbols).format(amount)
                "Rp $formatted"
            }
            "USD" -> {
                val symbols = DecimalFormatSymbols(Locale.US)
                "$${DecimalFormat("#,###", symbols).format(amount)}"
            }
            else -> "$currency $amount"
        }
    }

    /**
     * Parses bilingual natural price commands, e.g.:
     * - "ingat harga apel Rp 38.000 per kg"
     * - "simpan harga mangga 25rb/kg"
     * - "harga telur 28k per 100g"
     * - "ganti harga cabai jadi 12 ribu per ons" (ons = 100g ID)
     * - "save price banana 15000/kg"
     */
    fun parsePriceCommand(input: String): ParsedPriceInput? {
        val raw = input.trim()
        val q = raw.lowercase(Locale.US)
        if (!q.contains("harga") && !q.contains("price")) return null

        val prefixStripped = raw
            .replaceFirst(
                Regex("^(?:ingat|simpan|update|ganti|ubah|set|save|remember|change)\\s+(?:harga|price)\\s+", RegexOption.IGNORE_CASE),
                "",
            )
            .replaceFirst(Regex("^(?:harga|price)\\s+", RegexOption.IGNORE_CASE), "")
            .trim()

        // Match currency/amount token such as "rp 38.000", "38rb", "25 ribu", "28k", "15000", "38,000"
        val priceRegex = Regex(
            "(?:rp\\.?\\s*)?(\\d+(?:[.,]\\d{3})*|\\d+(?:[.,]\\d+)?)\\s*(rb|ribu|k|jt|juta)?",
            RegexOption.IGNORE_CASE,
        )
        val priceMatch = priceRegex.find(prefixStripped) ?: return null
        val namePart = prefixStripped.substring(0, priceMatch.range.first)
            .replace(Regex("\\s+(?:jadi|sebesar|is|=|:|Rp\\.?)$", RegexOption.IGNORE_CASE), "")
            .trim()
        if (namePart.isEmpty()) return null

        val numRaw = priceMatch.groupValues[1]
        val suffix = priceMatch.groupValues[2].lowercase(Locale.US)
        val multiplier = when (suffix) {
            "rb", "ribu", "k" -> 1_000.0
            "jt", "juta" -> 1_000_000.0
            else -> 1.0
        }
        val numericValue = parseLocalizedNumber(numRaw, hasUnitMultiplier = multiplier > 1.0) ?: return null
        val amountLong = (numericValue * multiplier).roundToLong()
        if (amountLong <= 0L) return null

        val tail = prefixStripped.substring(priceMatch.range.last + 1).lowercase(Locale.US)
        val (baseGrams, baseLabel) = parseBaseUnit(tail)

        val displayName = namePart
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .joinToString(" ") { w -> w.replaceFirstChar { ch -> ch.titlecase(Locale.getDefault()) } }
            .take(40)
        val itemKey = PatternLearnerEngine.normalizeKey(displayName)
        return ParsedPriceInput(
            displayName = displayName,
            itemKey = itemKey,
            pricePerBaseUnit = amountLong,
            baseUnitGrams = baseGrams,
            baseUnitLabel = baseLabel,
            currency = "IDR",
        )
    }

    /**
     * Parses bilingual container commands:
     * - "simpan wadah ini sebagai mangkok putih"
     * - "save container glass bowl"
     * - "daftar wadah" / "list containers"
     * - "hapus wadah mangkok putih" / "delete container glass bowl"
     */
    fun parseContainerCommand(input: String): ParsedContainerInput? {
        val raw = input.trim()
        val q = raw.lowercase(Locale.US)
        if (!q.contains("wadah") && !q.contains("container") && !q.contains("mangkok") && !q.contains("mangkuk")) {
            return null
        }

        if (q.contains("daftar wadah") || q.contains("lihat wadah") || q.contains("list container") || q.contains("show container")) {
            return ParsedContainerInput(action = "LIST")
        }

        if (q.startsWith("hapus wadah") || q.startsWith("delete container") || q.startsWith("remove container")) {
            val target = raw.replaceFirst(
                Regex("^(?:hapus\\s+wadah|delete\\s+container|remove\\s+container)\\s+", RegexOption.IGNORE_CASE),
                "",
            ).trim()
            if (target.isNotEmpty()) {
                return ParsedContainerInput(
                    action = "DELETE",
                    name = target.take(40),
                    containerKey = PatternLearnerEngine.normalizeKey(target),
                )
            }
        }

        val saveRegex = Regex(
            "^(?:simpan|save|catat|jadikan|set)\\s+(?:berat\\s+)?(?:wadah|container)(?:\\s+ini)?\\s*(?:sebagai|as|named|bernama|=|:)?\\s+(.+)$",
            RegexOption.IGNORE_CASE,
        )
        val altRegex = Regex("^(?:ini\\s+)(?:wadah\\s+|mangkok\\s+|mangkuk\\s+)(.+)$", RegexOption.IGNORE_CASE)
        val extracted = saveRegex.find(raw)?.groupValues?.get(1)
            ?: if (q.startsWith("ini mangkok ") || q.startsWith("ini mangkuk ")) {
                raw.replaceFirst(Regex("^ini\\s+", RegexOption.IGNORE_CASE), "")
            } else {
                altRegex.find(raw)?.groupValues?.get(1)
            }

        val cleaned = extracted?.trim()?.trim('"', '\'', '.').orEmpty()
        if (cleaned.isNotEmpty()) {
            val displayName = cleaned.split(Regex("\\s+")).joinToString(" ") { w ->
                w.replaceFirstChar { it.titlecase(Locale.getDefault()) }
            }.take(40)
            return ParsedContainerInput(
                action = "SAVE",
                name = displayName,
                containerKey = PatternLearnerEngine.normalizeKey(displayName),
            )
        }
        return null
    }

    private fun parseBaseUnit(tail: String): Pair<Float, String> = when {
        tail.contains("100g") || tail.contains("100 g") || tail.contains("100 gram") -> GRAMS_PER_ONS_ID to "100g"
        tail.contains("ons") -> GRAMS_PER_ONS_ID to "ons"
        tail.contains("oz") || tail.contains("ounce") -> GRAMS_PER_OZ_IMPERIAL to "oz"
        Regex("(?:/|per\\s*)\\s*(?:g|gr|gram)\\b").containsMatchIn(tail) -> 1f to "g"
        Regex("(?:/|per\\s*)\\s*(?:kg|kilo|kilogram)\\b").containsMatchIn(tail) -> GRAMS_PER_KG to "kg"
        else -> GRAMS_PER_KG to "kg"
    }

    private fun parseLocalizedNumber(numRaw: String, hasUnitMultiplier: Boolean): Double? {
        val cleaned = numRaw.trim()
        // "38.000" or "1.250.000" -> Indonesian thousand separator
        if (Regex("^\\d{1,3}(?:\\.\\d{3})+$").matches(cleaned)) {
            return cleaned.replace(".", "").toDoubleOrNull()
        }
        // "38,000" -> comma thousand separator
        if (Regex("^\\d{1,3}(?:,\\d{3})+$").matches(cleaned)) {
            return cleaned.replace(",", "").toDoubleOrNull()
        }
        val normalized = cleaned.replace(',', '.')
        val v = normalized.toDoubleOrNull() ?: return null
        return if (hasUnitMultiplier) v else v
    }
}
