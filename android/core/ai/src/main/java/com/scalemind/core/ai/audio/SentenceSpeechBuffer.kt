package com.scalemind.core.ai.audio

/**
 * Splits streaming SSE text deltas into clean, natural sentence chunks for pipelined Neural TTS
 * so audio synthesis starts on Sentence #1 while Sentence #2 is still streaming from the LLM.
 */
class SentenceSpeechBuffer(
    private val minChunkChars: Int = DEFAULT_MIN_CHUNK_CHARS,
    private val maxChunkChars: Int = DEFAULT_MAX_CHUNK_CHARS,
) {
    private val buf = StringBuilder()

    fun append(delta: String): List<String> {
        if (delta.isEmpty()) return emptyList()
        buf.append(delta)
        val ready = mutableListOf<String>()
        while (true) {
            val splitIdx = findSplitIndex(buf)
            if (splitIdx < 0) break
            val rawSlice = buf.substring(0, splitIdx).trim()
            buf.delete(0, splitIdx)
            val cleaned = sanitizeForSpeech(rawSlice)
            if (cleaned.isNotEmpty()) {
                ready.add(cleaned)
            }
        }
        return ready
    }

    fun flush(): String? {
        val raw = buf.toString().trim()
        buf.clear()
        val cleaned = sanitizeForSpeech(raw)
        return cleaned.ifEmpty { null }
    }

    fun clear() {
        buf.clear()
    }

    private fun findSplitIndex(sb: CharSequence): Int {
        if (sb.length < minChunkChars) return -1
        for (i in minChunkChars until sb.length) {
            val c = sb[i]
            if (c == '\n') {
                return i + 1
            }
            if ((c == '.' || c == '!' || c == '?') && i + 1 < sb.length && sb[i + 1].isWhitespace()) {
                // Avoid splitting inside decimal numbers such as `15.5 g`
                val prevIsDigit = i > 0 && sb[i - 1].isDigit()
                val nextNonSpaceIsDigit = i + 2 < sb.length && sb[i + 2].isDigit()
                if (c == '.' && prevIsDigit && nextNonSpaceIsDigit) continue
                return i + 1
            }
        }
        if (sb.length >= maxChunkChars) {
            // Fallback split at whitespace near maxChunkChars so TTS never stalls on long run-on output
            for (i in maxChunkChars - 1 downTo minChunkChars) {
                if (sb[i].isWhitespace()) return i + 1
            }
            return maxChunkChars
        }
        return -1
    }

    companion object {
        const val DEFAULT_MIN_CHUNK_CHARS = 24
        const val DEFAULT_MAX_CHUNK_CHARS = 220

        fun sanitizeForSpeech(raw: String): String {
            if (raw.isBlank()) return ""
            return raw
                .replace(Regex("```[\\s\\S]*?```"), " ")
                .replace("**", "")
                .replace("__", "")
                .replace("`", "")
                .replace(Regex("^#+\\s*", RegexOption.MULTILINE), "")
                .replace(Regex("^[-*]\\s+", RegexOption.MULTILINE), "")
                .replace(Regex("\\s+"), " ")
                .trim()
        }
    }
}
