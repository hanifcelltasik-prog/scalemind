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
    val isInstalled: Boolean = true,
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
    val activeVoiceId: String = "",
    val activeQualityLabel: String = "",
    val offlineVoiceCount: Int = 0,
)

/**
 * Selects the highest-quality truly OFFLINE & INSTALLED voice on the device
 * (`!isNetworkConnectionRequired` and not marked `notInstalled`).
 * Caches the last applied voice so `setLanguage()` never resets/stutters playback on every sentence.
 */
object OfflineTtsVoiceSelector {
    @Volatile
    private var lastAppliedKey: String = ""

    @Volatile
    private var lastAppliedStatus: TtsAvailabilityStatus = TtsAvailabilityStatus()

    fun invalidateCache() {
        lastAppliedKey = ""
    }

    /**
     * Pure-Kotlin voice ranker: strictly filters offline + installed voices matching the target language,
     * prioritizing `preferredVoiceName` (when present), exact country tag (`id-ID` / `en-US`),
     * highest quality, and lowest latency.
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
            v.isOffline && v.isInstalled && vLang in wantLangs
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
            val features = runCatching { v.features }.getOrNull().orEmpty()
            val notInstalled = features.any {
                it.equals("notInstalled", ignoreCase = true) ||
                    it.equals(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED, ignoreCase = true)
            }
            OfflineVoiceOption(
                name = v.name.orEmpty(),
                displayName = formatFriendlyVoiceName(v.name.orEmpty(), tag, v.quality),
                localeTag = tag,
                quality = v.quality,
                latency = v.latency,
                isOffline = !v.isNetworkConnectionRequired,
                isInstalled = !notInstalled,
            )
        }
        return rankOfflineCandidates(mapped, targetLanguageTag)
    }

    fun applyBestOfflineVoice(
        tts: TextToSpeech?,
        targetLanguageTag: String,
        preferredVoiceName: String = "",
        forceApply: Boolean = false,
    ): TtsAvailabilityStatus {
        if (tts == null) return TtsAvailabilityStatus()
        val wantId = targetLanguageTag == "id" || targetLanguageTag == "in"
        val cacheKey = "${if (wantId) "id" else "en"}|${preferredVoiceName.trim()}"
        if (!forceApply && cacheKey == lastAppliedKey && lastAppliedStatus.ready) {
            return lastAppliedStatus
        }

        val rawVoices = runCatching { tts.voices }.getOrNull().orEmpty()
        val offlineOptions = listOfflineVoices(tts, targetLanguageTag)
        val ranked = rankOfflineCandidates(offlineOptions, targetLanguageTag, preferredVoiceName)
        val best = ranked.firstOrNull()

        var missingData = false
        if (best != null) {
            // Do NOT call setLanguage() immediately before setVoice() — setLanguage() asynchronously
            // resets the engine's voice on Google/Samsung/MIUI TTS and overrides setVoice().
            val nativeVoice = rawVoices.firstOrNull { it.name == best.name }
            if (nativeVoice != null) {
                val res = runCatching { tts.setVoice(nativeVoice) }.getOrDefault(TextToSpeech.ERROR)
                if (res != TextToSpeech.SUCCESS) {
                    val targetLocale = if (wantId) Locale("id", "ID") else Locale.US
                    val fallbackRes = runCatching { tts.setLanguage(targetLocale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
                    missingData = fallbackRes == TextToSpeech.LANG_MISSING_DATA || fallbackRes == TextToSpeech.LANG_NOT_SUPPORTED
                }
            }
        } else {
            val targetLocale = if (wantId) Locale("id", "ID") else Locale.US
            val langRes = runCatching { tts.setLanguage(targetLocale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            missingData = langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED
        }

        val status = TtsAvailabilityStatus(
            ready = true,
            hasOfflineVoiceForLocale = best != null,
            missingLanguageData = missingData && best == null,
            activeVoiceName = best?.displayName.orEmpty(),
            activeVoiceId = best?.name.orEmpty(),
            activeQualityLabel = best?.qualityLabel.orEmpty(),
            offlineVoiceCount = offlineOptions.size,
        )
        lastAppliedKey = cacheKey
        lastAppliedStatus = status
        return status
    }

    /**
     * Produces distinct human-readable names for Android voice IDs such as
     * `id-id-x-idc-local` -> `IDC (id-ID · HQ)` instead of collapsing all to `Local`.
     */
    fun formatFriendlyVoiceName(rawName: String, localeTag: String, quality: Int): String {
        val cleanedRaw = rawName.substringBefore('#').trim()
        val tokens = cleanedRaw.split('-', '_').filter { it.isNotBlank() }
        val genericTokens = setOf("local", "network", "standard", "neural", "default", "x", "wavenet", "legacy")
        val localeParts = localeTag.lowercase(Locale.US).split('-', '_').toSet()
        val variant = tokens.lastOrNull { t ->
            val low = t.lowercase(Locale.US)
            low !in genericTokens && low !in localeParts
        }
        val label = when {
            variant != null && variant.length <= 4 -> variant.uppercase(Locale.US)
            variant != null -> variant.replaceFirstChar { it.titlecase(Locale.getDefault()) }
            else -> localeTag.ifBlank { "System" }
        }
        val qTag = when {
            quality >= Voice.QUALITY_VERY_HIGH -> "HQ+"
            quality >= Voice.QUALITY_HIGH -> "HQ"
            else -> "Std"
        }
        return "$label ($localeTag · $qTag)"
    }
}
