package com.scalemind.core.ai.audio

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

data class OfflineVoiceOption(
    val name: String,
    val displayName: String,
    val localeTag: String,
    val quality: Int,
    val latency: Int,
    val isOffline: Boolean,
) {
    val qualityLabel: String
        get() = when {
            quality >= Voice.QUALITY_VERY_HIGH -> "Very High"
            quality >= Voice.QUALITY_HIGH -> "High"
            quality >= Voice.QUALITY_NORMAL -> "Normal"
            else -> "Low"
        }
}

data class TtsAvailabilityStatus(
    val ready: Boolean = false,
    val hasOfflineVoiceForLocale: Boolean = false,
    val missingLanguageData: Boolean = false,
    val activeVoiceName: String = "",
    val activeQualityLabel: String = "",
    val offlineVoiceCount: Int = 0,
)

/**
 * Selects the highest-quality truly OFFLINE voice installed on the device (`!isNetworkConnectionRequired`),
 * while keeping pure ranking helpers JVM-testable without an Android runtime.
 */
object OfflineTtsVoiceSelector {
    /**
     * Pure-Kotlin voice ranker: strictly filters offline voices matching the requested language,
     * prioritizing exact country tag (`id-ID` / `en-US`), highest quality, lowest latency,
     * and preferring `preferredVoiceName` when still present.
     */
    fun rankOfflineCandidates(
        candidates: List<OfflineVoiceOption>,
        targetLanguageTag: String,
        preferredVoiceName: String = "",
    ): List<OfflineVoiceOption> {
        val wantId = targetLanguageTag == "id" || targetLanguageTag == "in"
        val wantLangs = if (wantId) setOf("id", "in") else setOf("en")
        val exactLocale = if (wantId) "id-id" else "en-us"

        val offlineMatching = candidates.filter { v ->
            val vLang = v.localeTag.substringBefore('-').substringBefore('_').lowercase(Locale.US)
            v.isOffline && vLang in wantLangs
        }

        val prefNorm = preferredVoiceName.trim()
        return offlineMatching.sortedWith(
            compareByDescending<OfflineVoiceOption> { prefNorm.isNotEmpty() && it.name.equals(prefNorm, ignoreCase = true) }
                .thenByDescending { it.localeTag.replace('_', '-').lowercase(Locale.US) == exactLocale }
                .thenByDescending { it.quality }
                .thenBy { it.latency }
                .thenBy { it.name },
        )
    }

    fun listOfflineVoices(tts: TextToSpeech?, targetLanguageTag: String): List<OfflineVoiceOption> {
        if (tts == null) return emptyList()
        val rawVoices = runCatching { tts.voices }.getOrNull() ?: return emptyList()
        val mapped = rawVoices.map { v ->
            val tag = v.locale?.toLanguageTag().orEmpty()
            OfflineVoiceOption(
                name = v.name.orEmpty(),
                displayName = formatFriendlyVoiceName(v.name.orEmpty(), tag, v.quality),
                localeTag = tag,
                quality = v.quality,
                latency = v.latency,
                isOffline = !v.isNetworkConnectionRequired,
            )
        }
        return rankOfflineCandidates(mapped, targetLanguageTag)
    }

    fun applyBestOfflineVoice(
        tts: TextToSpeech?,
        targetLanguageTag: String,
        preferredVoiceName: String = "",
    ): TtsAvailabilityStatus {
        if (tts == null) return TtsAvailabilityStatus()
        val wantId = targetLanguageTag == "id" || targetLanguageTag == "in"
        val targetLocale = if (wantId) Locale("id", "ID") else Locale.US

        val langRes = runCatching { tts.setLanguage(targetLocale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        val missingData = langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED

        val rawVoices = runCatching { tts.voices }.getOrNull().orEmpty()
        val offlineOptions = listOfflineVoices(tts, targetLanguageTag)
        val ranked = rankOfflineCandidates(offlineOptions, targetLanguageTag, preferredVoiceName)
        val best = ranked.firstOrNull()

        if (best != null) {
            val nativeVoice = rawVoices.firstOrNull { it.name == best.name }
            if (nativeVoice != null) {
                runCatching { tts.setVoice(nativeVoice) }
            }
        }

        return TtsAvailabilityStatus(
            ready = true,
            hasOfflineVoiceForLocale = best != null,
            missingLanguageData = missingData && best == null,
            activeVoiceName = best?.displayName.orEmpty(),
            activeQualityLabel = best?.qualityLabel.orEmpty(),
            offlineVoiceCount = offlineOptions.size,
        )
    }

    fun formatFriendlyVoiceName(rawName: String, localeTag: String, quality: Int): String {
        val compact = rawName
            .substringAfterLast('-')
            .substringBefore('#')
            .replace('_', ' ')
            .replaceFirstChar { it.titlecase(Locale.getDefault()) }
            .ifBlank { localeTag.ifBlank { "System" } }
        val qTag = when {
            quality >= Voice.QUALITY_VERY_HIGH -> "HQ+"
            quality >= Voice.QUALITY_HIGH -> "HQ"
            else -> "Std"
        }
        return "$compact ($localeTag · $qTag)"
    }
}
