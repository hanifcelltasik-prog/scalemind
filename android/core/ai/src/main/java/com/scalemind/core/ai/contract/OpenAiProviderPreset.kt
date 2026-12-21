package com.scalemind.core.ai.contract

import java.net.URI
import java.util.Locale

/**
 * Curated OpenAI-compatible provider presets for ScaleMind AI.
 * Each preset keeps its own encrypted API key slot in `AgentCredentialStore`
 * so switching providers never overwrites or leaks another provider's credential.
 */
enum class OpenAiProviderPreset(
    val id: String,
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val apiKeyRequired: Boolean,
    val supportsWhisperStt: Boolean,
    val isFreeTier: Boolean,
    val isLocal: Boolean,
    val supportsModelsEndpoint: Boolean = true,
) {
    GROQ(
        id = "GROQ",
        displayName = "Groq",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        defaultModel = "openai/gpt-oss-20b",
        apiKeyRequired = true,
        supportsWhisperStt = true,
        isFreeTier = true,
        isLocal = false,
    ),
    OPENROUTER_FREE(
        id = "OPENROUTER_FREE",
        displayName = "OpenRouter Free",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultModel = "openrouter/free",
        apiKeyRequired = true,
        supportsWhisperStt = false,
        isFreeTier = true,
        isLocal = false,
    ),
    GEMINI_REST(
        id = "GEMINI_REST",
        displayName = "Gemini REST",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        defaultModel = "gemini-4-hydrogen",
        apiKeyRequired = true,
        supportsWhisperStt = false,
        isFreeTier = true,
        isLocal = false,
    ),
    CEREBRAS(
        id = "CEREBRAS",
        displayName = "Cerebras",
        defaultBaseUrl = "https://api.cerebras.ai/v1",
        defaultModel = "qwen-3.8-27b",
        apiKeyRequired = true,
        supportsWhisperStt = false,
        isFreeTier = true,
        isLocal = false,
    ),
    CLOUDFLARE(
        id = "CLOUDFLARE",
        displayName = "Cloudflare AI",
        defaultBaseUrl = "",
        defaultModel = "@cf/meta/llama-3.3-70b-instruct",
        apiKeyRequired = true,
        supportsWhisperStt = false,
        isFreeTier = true,
        isLocal = false,
        supportsModelsEndpoint = false,
    ),
    META_MUSE(
        id = "META_MUSE",
        displayName = "Meta Muse",
        defaultBaseUrl = "https://api.meta.ai/v1",
        defaultModel = "muse-ember-1.1",
        apiKeyRequired = true,
        supportsWhisperStt = false,
        isFreeTier = false,
        isLocal = false,
    ),
    OLLAMA(
        id = "OLLAMA",
        displayName = "Ollama Local",
        defaultBaseUrl = "http://10.0.2.2:11434/v1",
        defaultModel = "llama3.2",
        apiKeyRequired = false,
        supportsWhisperStt = false,
        isFreeTier = true,
        isLocal = true,
    ),
    CUSTOM(
        id = "CUSTOM",
        displayName = "Custom",
        defaultBaseUrl = "",
        defaultModel = "",
        apiKeyRequired = false,
        supportsWhisperStt = false,
        isFreeTier = false,
        isLocal = false,
    ),
    ;

    companion object {
        fun fromId(raw: String?): OpenAiProviderPreset {
            val norm = raw?.trim()?.uppercase(Locale.US) ?: return GROQ
            return entries.firstOrNull { it.id == norm } ?: GROQ
        }

        /**
         * Normalizes an OpenAI-compatible base URL: trims whitespace, removes trailing slashes,
         * and strips accidental `/chat/completions` suffix so callers can append it consistently.
         * Returns empty string when invalid (must start with `http://` or `https://`).
         */
        fun normalizeBaseUrl(raw: String): String {
            var clean = raw.trim().trimEnd('/')
            if (clean.isEmpty()) return ""
            if (!clean.startsWith("https://", ignoreCase = true) && !clean.startsWith("http://", ignoreCase = true)) {
                return ""
            }
            if (clean.endsWith("/chat/completions", ignoreCase = true)) {
                clean = clean.substring(0, clean.length - "/chat/completions".length).trimEnd('/')
            }
            return clean
        }

        /**
         * Detects `http://` URLs targeting hosts outside Android's default cleartext allow-list
         * (`localhost`, `127.0.0.1`, `10.0.2.2`), so the UI can warn users before saving.
         */
        fun isCleartextLanUrl(raw: String): Boolean {
            val clean = raw.trim()
            if (!clean.startsWith("http://", ignoreCase = true)) return false
            val host = runCatching { URI(clean).host?.lowercase(Locale.US) }.getOrNull() ?: return true
            return host != "localhost" && host != "127.0.0.1" && host != "10.0.2.2"
        }

        fun resolveBaseUrl(preset: OpenAiProviderPreset, configuredUrl: String): String {
            val candidate = configuredUrl.trim().ifEmpty { preset.defaultBaseUrl }
            return normalizeBaseUrl(candidate)
        }

        fun resolveModel(preset: OpenAiProviderPreset, configuredModel: String): String =
            configuredModel.trim().ifEmpty { preset.defaultModel }

        fun resolveBaseUrlWithManifest(
            preset: OpenAiProviderPreset,
            configuredUrl: String,
            manifestUrl: String?,
        ): String {
            val candidate = configuredUrl.trim()
                .ifEmpty { manifestUrl?.trim().orEmpty() }
                .ifEmpty { preset.defaultBaseUrl }
            return normalizeBaseUrl(candidate)
        }

        fun resolveModelWithManifest(
            preset: OpenAiProviderPreset,
            configuredModel: String,
            manifestRecommendedModel: String?,
        ): String = configuredModel.trim()
            .ifEmpty { manifestRecommendedModel?.trim().orEmpty() }
            .ifEmpty { preset.defaultModel }
    }
}
