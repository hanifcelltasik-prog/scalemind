package com.scalemind.core.ai.memory

import com.scalemind.core.ai.contract.TranscriptEntry
import com.scalemind.core.ai.proactive.ContainerAndPriceMatcher
import com.scalemind.core.ai.proactive.ContainerProfileInfo
import com.scalemind.core.ai.proactive.ItemPriceInfo
import java.util.Locale

data class MemoryItem(
    val id: Long = 0,
    val key: String,
    val category: String = "CONTEXT", // PREFERENCE | HABIT | CONTEXT | RECIPE
    val content: String,
    val confidence: Float = 1.0f,
    val source: String = "USER", // USER | AI | LEARNED
    val hitCount: Int = 1,
    val pinned: Boolean = false,
    val updatedAtMs: Long = 0L,
)

data class NoteItem(
    val id: Long = 0,
    val title: String,
    val body: String,
    val category: String = "GENERAL", // GENERAL | BARISTA | CULINARY | RESIN | IDEA
    val weightGrams: Float? = null,
    val tempCelsius: Float? = null,
    val pinned: Boolean = false,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

data class PatternItem(
    val id: Long = 0,
    val patternKey: String,
    val domain: String,
    val label: String,
    val typicalWeightGrams: Float? = null,
    val typicalTempC: Float? = null,
    val typicalUnit: String? = null,
    val typicalHourOfDay: Int? = null,
    val sampleCount: Int = 1,
    val lastSeenMs: Long = 0L,
)

/**
 * Pure-Kotlin token-budgeted context assembler for continuous memory across sessions & restarts.
 * Prioritizes: pinned memories -> learned patterns -> pinned/recent notes -> recent chat turns.
 */
object AgentContextBuilder {
    const val DEFAULT_MAX_CHARS = 2400

    fun buildPromptBlock(
        languageTag: String,
        memories: List<MemoryItem>,
        patterns: List<PatternItem>,
        notes: List<NoteItem>,
        recentMessages: List<TranscriptEntry>,
        maxChars: Int = DEFAULT_MAX_CHARS,
        activeContainer: ContainerProfileInfo? = null,
        topPrices: List<ItemPriceInfo> = emptyList(),
        activeRecipeSummary: String? = null,
        localTimeAnchor: String? = null,
        activeVisionSummary: String? = null,
    ): String {
        val isId = languageTag == "id" || languageTag == "in"
        val sections = mutableListOf<String>()

        if (!localTimeAnchor.isNullOrBlank()) {
            val header = if (isId) "[WAKTU LOKAL]" else "[LOCAL TIME]"
            sections.add("$header ${localTimeAnchor.trim()}")
        }

        if (activeContainer != null) {
            val header = if (isId) "[WADAH AKTIF]" else "[ACTIVE CONTAINER]"
            sections.add("$header ${activeContainer.name} (${String.format(Locale.US, "%.1fg", activeContainer.tareWeightGrams)})")
        }

        if (!activeRecipeSummary.isNullOrBlank()) {
            val header = if (isId) "[RESEP AKTIF]" else "[ACTIVE RECIPE]"
            sections.add("$header ${activeRecipeSummary.trim().take(160)}")
        }

        if (!activeVisionSummary.isNullOrBlank()) {
            val header = if (isId) "[VISUAL]" else "[VISION]"
            sections.add("$header ${activeVisionSummary.trim().take(200)}")
        }

        if (topPrices.isNotEmpty()) {
            val header = if (isId) "[HARGA BARANG]" else "[ITEM PRICES]"
            val lines = topPrices.take(15).map { p ->
                "${p.displayName}: ${ContainerAndPriceMatcher.formatCurrency(p.pricePerBaseUnit, p.currency)}/${p.baseUnitLabel}"
            }
            sections.add("$header ${lines.joinToString(", ")}")
        }

        val sortedMemories = memories
            .sortedWith(compareByDescending<MemoryItem> { it.pinned }.thenByDescending { it.confidence }.thenByDescending { it.updatedAtMs })
            .take(12)
        if (sortedMemories.isNotEmpty()) {
            val header = if (isId) "[MEMORI PENGGUNA]" else "[USER MEMORY]"
            val lines = sortedMemories.map { m ->
                val pin = if (m.pinned) "* " else "- "
                "$pin${m.key}: ${m.content.trim().take(140)}"
            }
            sections.add((listOf(header) + lines).joinToString("\n"))
        }

        val strongPatterns = patterns
            .filter { it.sampleCount >= 2 }
            .sortedWith(compareByDescending<PatternItem> { it.sampleCount }.thenByDescending { it.lastSeenMs })
            .take(6)
        if (strongPatterns.isNotEmpty()) {
            val header = if (isId) "[POLA KEBIASAAN]" else "[LEARNED PATTERNS]"
            val lines = strongPatterns.map { p -> formatPatternLine(p, isId) }
            sections.add((listOf(header) + lines).joinToString("\n"))
        }

        val topNotes = notes
            .sortedWith(compareByDescending<NoteItem> { it.pinned }.thenByDescending { it.updatedAtMs })
            .take(6)
        if (topNotes.isNotEmpty()) {
            val header = if (isId) "[CATATAN TERKAIT]" else "[KEY NOTES]"
            val lines = topNotes.map { n ->
                val meta = buildList {
                    n.weightGrams?.let { add(String.format(Locale.US, "%.1fg", it)) }
                    n.tempCelsius?.let { add(String.format(Locale.US, "%.1f°C", it)) }
                }.joinToString("/")
                val suffix = if (meta.isNotEmpty()) " ($meta)" else ""
                "- #${n.id} ${n.title.trim().take(40)}$suffix: ${n.body.trim().replace('\n', ' ').take(120)}"
            }
            sections.add((listOf(header) + lines).joinToString("\n"))
        }

        val recentTurns = recentMessages
            .filter { it.role == TranscriptEntry.Role.USER || it.role == TranscriptEntry.Role.ASSISTANT }
            .takeLast(8)
        if (recentTurns.isNotEmpty()) {
            val header = if (isId) "[RINGKASAN PERCAKAPAN TERAKHIR]" else "[RECENT CONVERSATION]"
            val lines = recentTurns.map { t ->
                val who = if (t.role == TranscriptEntry.Role.USER) "U" else "A"
                "$who: ${t.text.trim().replace('\n', ' ').take(140)}"
            }
            sections.add((listOf(header) + lines).joinToString("\n"))
        }

        if (sections.isEmpty()) return ""
        val joined = sections.joinToString("\n")
        return if (joined.length <= maxChars) joined else joined.take(maxChars - 3).trimEnd() + "..."
    }

    private fun formatPatternLine(p: PatternItem, isId: Boolean): String {
        val parts = mutableListOf<String>()
        p.typicalWeightGrams?.let { parts.add(String.format(Locale.US, "~%.1fg", it)) }
        p.typicalTempC?.let { parts.add(String.format(Locale.US, "~%.1f°C", it)) }
        p.typicalUnit?.let { parts.add(if (isId) "unit=$it" else "unit=$it") }
        p.typicalHourOfDay?.let { h ->
            val window = hourWindowLabel(h, isId)
            parts.add(window)
        }
        val detail = if (parts.isNotEmpty()) " (${parts.joinToString(", ")})" else ""
        return "- ${p.label}$detail x${p.sampleCount}"
    }

    fun hourWindowLabel(hour: Int, isId: Boolean): String = when (hour) {
        in 5..10 -> if (isId) "pagi" else "morning"
        in 11..14 -> if (isId) "siang" else "midday"
        in 15..18 -> if (isId) "sore" else "afternoon"
        else -> if (isId) "malam" else "night"
    }
}
