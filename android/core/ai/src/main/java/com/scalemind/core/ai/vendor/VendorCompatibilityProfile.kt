package com.scalemind.core.ai.vendor

import com.scalemind.core.ai.contract.OpenAiProviderPreset
import java.util.Locale

enum class TokenLimitField {
    MAX_TOKENS,
    MAX_COMPLETION_TOKENS,
    OMIT_WHEN_THINKING,
}

/**
 * Per-vendor compatibility rules so `OpenAiCompatBackend` adapts request payloads
 * and SSE streaming behavior cleanly across all supported OpenAI-compatible providers.
 */
data class VendorCompatibilityProfile(
    val tokenLimitField: TokenLimitField = TokenLimitField.MAX_TOKENS,
    val retryWithoutTokenLimitOn400: Boolean = false,
    val stripModelsPrefix: Boolean = false,
    val includeToolNameInToolMsg: Boolean = false,
    val minGeminiOutputLimit: Int = 1024,
    val sendOpenRouterHeaders: Boolean = false,
    val omitTemperatureForReasoningModels: Boolean = false,
    val supportsStreaming: Boolean = true,
    val supportsStreamOptions: Boolean = true,
) {
    fun normalizeModelForRequest(rawModel: String): String {
        val clean = rawModel.trim()
        return if (stripModelsPrefix && clean.startsWith("models/", ignoreCase = true)) {
            clean.substring("models/".length)
        } else {
            clean
        }
    }

    fun isThinkingOrReasoningModel(model: String): Boolean {
        val m = model.lowercase(Locale.US)
        return m.contains("thinking") ||
            m.contains("reasoning") ||
            m.contains("reasoner") ||
            m.startsWith("gemini-4-") ||
            m.startsWith("gemini-3.8-") ||
            m.startsWith("o1") ||
            m.startsWith("o3")
    }

    companion object {
        fun forPreset(preset: OpenAiProviderPreset): VendorCompatibilityProfile = when (preset) {
            OpenAiProviderPreset.GROQ -> VendorCompatibilityProfile(
                tokenLimitField = TokenLimitField.MAX_TOKENS,
                retryWithoutTokenLimitOn400 = true,
                supportsStreamOptions = true,
            )
            OpenAiProviderPreset.CEREBRAS -> VendorCompatibilityProfile(
                // Cerebras reserves ~16k output tokens unless max_completion_tokens is sent explicitly.
                tokenLimitField = TokenLimitField.MAX_COMPLETION_TOKENS,
                retryWithoutTokenLimitOn400 = false,
                supportsStreamOptions = true,
            )
            OpenAiProviderPreset.GEMINI_REST -> VendorCompatibilityProfile(
                tokenLimitField = TokenLimitField.OMIT_WHEN_THINKING,
                retryWithoutTokenLimitOn400 = true,
                stripModelsPrefix = true,
                includeToolNameInToolMsg = true,
                minGeminiOutputLimit = 1024,
                supportsStreamOptions = false,
            )
            OpenAiProviderPreset.OPENROUTER_FREE -> VendorCompatibilityProfile(
                tokenLimitField = TokenLimitField.MAX_TOKENS,
                retryWithoutTokenLimitOn400 = true,
                sendOpenRouterHeaders = true,
                supportsStreamOptions = true,
            )
            OpenAiProviderPreset.META_MUSE -> VendorCompatibilityProfile(
                tokenLimitField = TokenLimitField.MAX_COMPLETION_TOKENS,
                retryWithoutTokenLimitOn400 = true,
                omitTemperatureForReasoningModels = true,
                supportsStreamOptions = false,
            )
            OpenAiProviderPreset.OPENAI,
            OpenAiProviderPreset.TOGETHER,
            OpenAiProviderPreset.FIREWORKS,
            OpenAiProviderPreset.DEEPSEEK,
            OpenAiProviderPreset.XAI,
            -> VendorCompatibilityProfile(
                tokenLimitField = TokenLimitField.MAX_TOKENS,
                retryWithoutTokenLimitOn400 = true,
                omitTemperatureForReasoningModels = true,
                supportsStreamOptions = true,
            )
            OpenAiProviderPreset.MISTRAL,
            OpenAiProviderPreset.NVIDIA_NIM,
            OpenAiProviderPreset.SAMBANOVA,
            OpenAiProviderPreset.SILICONFLOW,
            -> VendorCompatibilityProfile(
                tokenLimitField = TokenLimitField.MAX_TOKENS,
                retryWithoutTokenLimitOn400 = true,
                supportsStreamOptions = false,
            )
            OpenAiProviderPreset.CLOUDFLARE,
            OpenAiProviderPreset.OLLAMA,
            OpenAiProviderPreset.LM_STUDIO,
            OpenAiProviderPreset.CUSTOM,
            -> VendorCompatibilityProfile(
                tokenLimitField = TokenLimitField.MAX_TOKENS,
                retryWithoutTokenLimitOn400 = true,
                supportsStreamOptions = false,
            )
        }
    }
}
