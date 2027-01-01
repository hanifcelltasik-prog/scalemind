package com.scalemind.feature.barista.data

import android.content.Context

data class BaristaDraftSettings(
    val lastMode: String = "POUR_OVER",
    val pourOverDoseG: Float = 15.0f,
    val pourOverRatio: Float = 15.0f,
    val espressoDoseG: Float = 18.0f,
    val espressoRatio: Float = 2.0f,
    val countdownEnabled: Boolean = false,
    val audioCueEnabled: Boolean = true,
    val ttsCoachEnabled: Boolean = false,
    val activeBeanId: String? = null,
    val activeBeanName: String? = null,
)

/**
 * Lightweight local draft persistence (replaces Timemore PresetRatioDrafts DataStore
 * without adding extra dependencies). Preserves brew parameters across app restarts.
 */
class BaristaDraftPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): BaristaDraftSettings = BaristaDraftSettings(
        lastMode = prefs.getString(KEY_MODE, "POUR_OVER") ?: "POUR_OVER",
        pourOverDoseG = prefs.getFloat(KEY_PO_DOSE, 15.0f).coerceIn(1f, 500f),
        pourOverRatio = prefs.getFloat(KEY_PO_RATIO, 15.0f).coerceIn(1f, 40f),
        espressoDoseG = prefs.getFloat(KEY_ESP_DOSE, 18.0f).coerceIn(1f, 100f),
        espressoRatio = prefs.getFloat(KEY_ESP_RATIO, 2.0f).coerceIn(0.5f, 10f),
        countdownEnabled = prefs.getBoolean(KEY_COUNTDOWN, false),
        audioCueEnabled = prefs.getBoolean(KEY_AUDIO, true),
        ttsCoachEnabled = prefs.getBoolean(KEY_TTS, false),
        activeBeanId = prefs.getString(KEY_BEAN_ID, null),
        activeBeanName = prefs.getString(KEY_BEAN_NAME, null),
    )

    fun save(settings: BaristaDraftSettings) {
        prefs.edit()
            .putString(KEY_MODE, settings.lastMode)
            .putFloat(KEY_PO_DOSE, settings.pourOverDoseG)
            .putFloat(KEY_PO_RATIO, settings.pourOverRatio)
            .putFloat(KEY_ESP_DOSE, settings.espressoDoseG)
            .putFloat(KEY_ESP_RATIO, settings.espressoRatio)
            .putBoolean(KEY_COUNTDOWN, settings.countdownEnabled)
            .putBoolean(KEY_AUDIO, settings.audioCueEnabled)
            .putBoolean(KEY_TTS, settings.ttsCoachEnabled)
            .putString(KEY_BEAN_ID, settings.activeBeanId)
            .putString(KEY_BEAN_NAME, settings.activeBeanName)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "scalemind_barista_drafts"
        private const val KEY_MODE = "last_mode"
        private const val KEY_PO_DOSE = "po_dose"
        private const val KEY_PO_RATIO = "po_ratio"
        private const val KEY_ESP_DOSE = "esp_dose"
        private const val KEY_ESP_RATIO = "esp_ratio"
        private const val KEY_COUNTDOWN = "countdown_enabled"
        private const val KEY_AUDIO = "audio_enabled"
        private const val KEY_TTS = "tts_enabled"
        private const val KEY_BEAN_ID = "active_bean_id"
        private const val KEY_BEAN_NAME = "active_bean_name"
    }
}
