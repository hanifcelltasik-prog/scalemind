package com.scalemind.core.ai.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.util.Locale

/**
 * Stores sensitive AI tokens & API keys using EncryptedSharedPreferences (Android Keystore).
 * Never hardcode API keys in source or APK resources.
 * Each OpenAI-compatible provider preset gets its own encrypted slot so keys never collide.
 * Note: rare OEM Android Keystore quirks (API 24+) are caught gracefully with an in-memory fallback for that session.
 */
class AgentCredentialStore(context: Context) {
    private val memoryFallback = LinkedHashMap<String, String>()
    private val securePrefs: SharedPreferences? = runCatching {
        val masterKey = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context.applicationContext,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }.getOrNull()

    init {
        // Lazy cleanup of removed legacy XiaoZhi token slot.
        runCatching {
            if (securePrefs?.contains(LEGACY_KEY_XIAOZHI_TOKEN) == true) {
                securePrefs.edit().remove(LEGACY_KEY_XIAOZHI_TOKEN).apply()
            }
        }
    }

    val isPersistentSecureStorageAvailable: Boolean
        get() = securePrefs != null

    fun getGeminiApiKey(): String = read(KEY_GEMINI_API)
    fun setGeminiApiKey(value: String) = write(KEY_GEMINI_API, value.trim())

    fun getProviderApiKey(presetId: String): String = read(providerKey(presetId))

    fun setProviderApiKey(presetId: String, value: String) = write(providerKey(presetId), value.trim())

    fun hasProviderApiKey(presetId: String): Boolean = getProviderApiKey(presetId).isNotEmpty()

    /**
     * Resolves the effective API key for a preset. `GEMINI_REST` can reuse the Gemini Live key
     * seamlessly when its dedicated slot is empty so users do not need to paste the same key twice.
     */
    fun resolveEffectiveProviderKey(presetId: String): String {
        val direct = getProviderApiKey(presetId)
        if (direct.isNotEmpty()) return direct
        if (presetId.trim().equals("GEMINI_REST", ignoreCase = true)) {
            return getGeminiApiKey()
        }
        return ""
    }

    /**
     * Symmetric lookup for Gemini Live & Neural TTS: prefers the dedicated Gemini key slot,
     * and falls back to an `AIza...` key saved in `GEMINI_REST` so users never hit duplicate prompts.
     */
    fun resolveEffectiveGeminiKey(): String {
        val direct = getGeminiApiKey()
        if (direct.isNotEmpty()) return direct
        val restKey = getProviderApiKey("GEMINI_REST")
        return if (restKey.startsWith("AIza")) restKey else ""
    }

    fun clearAll() {
        memoryFallback.clear()
        securePrefs?.edit()?.clear()?.apply()
    }

    private fun providerKey(presetId: String): String {
        val clean = presetId.trim().uppercase(Locale.US).replace(Regex("[^A-Z0-9_]"), "_")
        return "$KEY_OPENAI_PREFIX$clean"
    }

    private fun read(key: String): String =
        securePrefs?.getString(key, null) ?: memoryFallback[key].orEmpty()

    private fun write(key: String, value: String) {
        if (securePrefs != null) {
            securePrefs.edit().putString(key, value).apply()
        } else {
            memoryFallback[key] = value
        }
    }

    companion object {
        private const val PREFS_NAME = "scalemind_ai_secrets"
        private const val KEY_GEMINI_API = "gemini_api_key"
        private const val KEY_OPENAI_PREFIX = "openai_key_"
        private const val LEGACY_KEY_XIAOZHI_TOKEN = "xiaozhi_token"
    }
}
