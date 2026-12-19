package com.scalemind.core.ai.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Stores sensitive AI tokens & API keys using EncryptedSharedPreferences (Android Keystore).
 * Never hardcode API keys in source or APK resources.
 * Note: API 23 Keystore quirks are caught gracefully with an in-memory fallback for that session.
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

    val isPersistentSecureStorageAvailable: Boolean
        get() = securePrefs != null

    fun getGeminiApiKey(): String = read(KEY_GEMINI_API)
    fun setGeminiApiKey(value: String) = write(KEY_GEMINI_API, value.trim())

    fun getXiaozhiBearerToken(): String = read(KEY_XIAOZHI_TOKEN)
    fun setXiaozhiBearerToken(value: String) = write(KEY_XIAOZHI_TOKEN, value.trim())

    fun clearAll() {
        memoryFallback.clear()
        securePrefs?.edit()?.clear()?.apply()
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
        private const val KEY_XIAOZHI_TOKEN = "xiaozhi_token"
    }
}
