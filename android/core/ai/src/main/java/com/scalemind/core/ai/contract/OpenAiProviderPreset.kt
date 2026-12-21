package com.scalemind.core.ai.contract

import java.net.URI
import java.util.Locale

enum class ProviderGroup {
    FREE_DEV,
    POPULAR,
    LOCAL,
    CUSTOM,
}

/**
 * Curated directory of popular OpenAI-compatible AI providers for ScaleMind AI.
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
    val group: ProviderGroup = ProviderGroup.FREE_DEV,
    val keyPrefixes: List<String> = emptyList(),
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
        group = ProviderGroup.FREE_DEV,
        keyPrefixes = listOf("gsk_"),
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
        group = ProviderGroup.FREE_DEV,
        keyPrefixes = listOf("sk-or-"),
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
        group = ProviderGroup.FREE_DEV,
        keyPrefixes = listOf("AIza"),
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
        group = ProviderGroup.FREE_DEV,
        keyPrefixes = listOf("csk-"),
    ),
    MISTRAL(
        id = "MISTRAL",
        displayName = "Mistral AI",
        defaultBaseUrl = "https://api.mistral.ai/v1",
        defaultModel = "mistral-small-latest",
        apiKeyRequired = true,
        supportsWhisperStt = false,
        isFreeTier = true,
        isLocal = false,
        group = ProviderGroup.FREE_DEV,
    ),
    NVIDIA_NIM(
        id = "NVIDIA_NIM",
        displayName = "NVIDIA NIM",
        defaultBaseUrl = "https://integrate.api.nvidia.com/v1",
        defaultModel = "meta/llama-3.1-8b-instruct",
        apiKeyRequired = true,
        supportsWhisperStt = false,
        isFreeTier = true,
        isLocal = false,
        group = ProviderGroup.FREE_DEV,
        keyPrefixes = listOf("nvapi-"),
    ),
    SAMBANOVA(
        id = "SAMBANOVA",
        displayName = "SambaNova",
        defaultBaseUrl = "https://api.sambanova.ai/v1",
        defaultModel = "Meta-Llama-3.3-70B-Instruct",
        apiKeyRequired = true,
        supportsWhisperStt = false,
        isFreeTier = true,
        isLocal = false,
        group = ProviderGroup.FREE_DEV,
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
        group = ProviderGroup.FREE_DEV,
    ),
    DEEPSEEK(
        id = "DEEPSEEK",
        displayName = "DeepSeek",
        defaultBaseUrl = "https://api.deepseek.com/v1",
        defaultModel = "deepseek-chat",
        apiKeyRequired = true,
        supportsWhisperStt = false,
        isFreeTier = false,
        isLocal = false,
        group = ProviderGroup.POPULAR,
    ),
    OPENAI(
        id = "OPENAI",
        displayName = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4.1-mini",
        apiKeyRequired = true,
        supportsWhisperStt = false,
        isFreeTier = false,
        isLocal = false,
        group = ProviderGroup.POPULAR,
        keyPrefixes = listOf("sk-proj-"),
    ),
    TOGETHER(
        id = "TOGETHER",
        displayName = "Together AI",
        defaultBaseUrl = "https://api.together.xyz/v1",
        defaultModel = "meta-llama/Llama-3.3-70B-Instruct-Turbo",
        apiKeyRequired = true,
        supportsWhisperStt = false,
        isFreeTier = false,
        isLocal = false,
        group = ProviderGroup.POPULAR,
        keyPrefixes = listOf("tgp_v1_"),
    ),
    FIREWORKS(
        id = "FIREWORKS",
        displayName = "Fireworks AI",
        defaultBaseUrl = "https://api.fireworks.ai/inference/v1",
        defaultModel = "accounts/fireworks/models/llama-v3p3-70b-instruct",
        apiKeyRequired = true,
        supportsWhisperStt = false,
        isFreeTier = false,
        isLocal = false,
        group = ProviderGroup.POPULAR,
        keyPrefixes = listOf("fw_"),
    ),
    SILICONFLOW(
        id = "SILICONFLOW",
        displayName = "SiliconFlow",
        defaultBaseUrl = "https://api.siliconflow.com/v1",
        defaultModel = "Qwen/Qwen2.5-72B-Instruct",
        apiKeyRequired = true,
        supportsWhisperStt = false,
        isFreeTier = true,
        isLocal = false,
        group = ProviderGroup.POPULAR,
    ),
    XAI(
        id = "XAI",
        displayName = "xAI Grok",
        defaultBaseUrl = "https://api.x.ai/v1",
        defaultModel = "grok-3-mini",
        apiKeyRequired = true,
        supportsWhisperStt = false,
        isFreeTier = false,
        isLocal = false,
        group = ProviderGroup.POPULAR,
        keyPrefixes = listOf("xai-"),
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
        group = ProviderGroup.POPULAR,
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
        group = ProviderGroup.LOCAL,
    ),
    LM_STUDIO(
        id = "LM_STUDIO",
        displayName = "LM Studio",
        defaultBaseUrl = "http://10.0.2.2:1234/v1",
        defaultModel = "local-model",
        apiKeyRequired = false,
        supportsWhisperStt = false,
        isFreeTier = true,
        isLocal = true,
        group = ProviderGroup.LOCAL,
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
        group = ProviderGroup.CUSTOM,
    ),
    ;

    companion object {
        val QUICK_PINNED = listOf(GROQ, OPENROUTER_FREE, GEMINI_REST, OLLAMA)

        fun fromId(raw: String?): OpenAiProviderPreset {
            val norm = raw?.trim()?.uppercase(Locale.US) ?: return GROQ
            return entries.firstOrNull { it.id == norm } ?: GROQ
        }

        fun detectByApiKey(rawKey: String): OpenAiProviderPreset? {
            val clean = rawKey.trim()
            if (clean.length < 12) return null
            return entries.firstOrNull { preset ->
                preset.keyPrefixes.any { prefix -> clean.startsWith(prefix) }
            } ?: if (clean.startsWith("sk-") && !clean.startsWith("sk-or-")) OPENAI else null
        }

        fun matchByBaseUrl(rawUrl: String): OpenAiProviderPreset? {
            val norm = normalizeBaseUrl(rawUrl).lowercase(Locale.US)
            if (norm.isEmpty()) return null
            val uri = runCatching { URI(norm) }.getOrNull()
            if (uri != null) {
                if (uri.port == 11434) return OLLAMA
                if (uri.port == 1234) return LM_STUDIO
            }
            return entries.firstOrNull { p ->
                val def = p.defaultBaseUrl.lowercase(Locale.US)
                if (def.isEmpty()) {
                    false
                } else if (norm == def || norm.startsWith(def)) {
                    true
                } else {
                    val defUri = runCatching { URI(def) }.getOrNull()
                    uri != null &&
                        defUri != null &&
                        !uri.host.isNullOrBlank() &&
                        uri.host.equals(defUri.host, ignoreCase = true) &&
                        uri.port == defUri.port
                }
            }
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
