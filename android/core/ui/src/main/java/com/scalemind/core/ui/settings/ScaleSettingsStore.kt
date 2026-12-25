package com.scalemind.core.ui.settings

import android.content.Context
import android.content.SharedPreferences
import com.scalemind.core.ui.haptics.HapticGuard
import com.scalemind.core.ui.i18n.MassUnit
import com.scalemind.core.ui.theme.InstrumentThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

data class ScaleMindSettings(
    val themeMode: InstrumentThemeMode = InstrumentThemeMode.DARKROOM_CARBON,
    val defaultUnit: MassUnit = MassUnit.GRAMS,
    val hapticEnabled: Boolean = true,
    val keepScreenOn: Boolean = true,
    val beepEnabled: Boolean = true,
    val beepOnStable: Boolean = true,
    val beepOnWeightChange: Boolean = true,
    val aiBackendName: String = "OFFLINE_LOCAL",
    val openAiPresetId: String = "GROQ",
    val openAiBaseUrl: String = "",
    val openAiModel: String = "",
    val openAiPresetUrls: Map<String, String> = emptyMap(),
    val openAiPresetModels: Map<String, String> = emptyMap(),
    val geminiModel: String = "gemini-4-live",
    val geminiVoiceName: String = "Aoede",
    val lowTokenMode: Boolean = false,
    val toolScopeMode: String = "ALL", // CORE | CONTEXTUAL | ALL
    val hybridOfflineFirst: Boolean = true,
    val autoFallbackOffline: Boolean = true,
    val groqWhisperSttEnabled: Boolean = false,
    val sseStreamingEnabled: Boolean = true,
    val ttsEngineMode: String = "AUTO_NEURAL", // AUTO_NEURAL | GEMINI_NEURAL | LOCAL_ANDROID
    val geminiTtsModel: String = "gemini-3.8-flash-lite-tts",
    val offlineTtsRate: Float = 1.0f,
    val offlineTtsPitch: Float = 1.0f,
    val offlineTtsVoiceId: String = "",
    val offlineTtsVoiceEn: String = "",
    val offlineTtsEmotionProsody: Boolean = true,
    val conversationStyle: String = "NATURAL", // NATURAL | CONCISE
    val vendorManifestUrl: String = "",
    val aiBargeInEnabled: Boolean = true,
    val voiceInteractionMode: String = "LIVE_DUPLEX", // LIVE_DUPLEX | TURN_BASED_PTT
    val bargeInSensitivity: String = "MEDIUM", // LOW | MEDIUM | HIGH
    val audioCommRouteEnabled: Boolean = true,
    val aiOverlayEnabled: Boolean = true,
    val aiTtsReadoutEnabled: Boolean = true,
    val ledPulseSyncEnabled: Boolean = true,
    val thermalAlertThresholdC: Float = 60.0f,
    // Proactive Scale Intelligence (Phase 1)
    val proactiveAutoRespondEnabled: Boolean = true,
    val proactiveTtsMode: String = "MANUAL", // MANUAL | AUTO
    val autoTareMode: String = "CONFIRM", // OFF | CONFIRM | AUTO
    val quietModeEnabled: Boolean = false,
    // Cached local calibration snapshot (visible even before ESP32 reconnects)
    val lastCalTimestampMs: Long = 0L,
    val lastCalScaleFactor: Float = 0f,
    val lastCalZeroOffset: Long = 0L,
    val lastCalVerifyAccuracyPct: Float = 0f,
    val lastCalVerifyErrorG: Float = 0f,
    val lastCalCapacityG: Float = 5000f,
    val lastCalLoadCellType: Int = 1,
    val lastCalNvsStatus: String = "",
    // Last connected scale hardware (for smart highlighting & optional auto-reconnect)
    val lastBtAddress: String = "",
    val lastBtName: String = "",
    val lastBtMode: String = "",
    val autoConnectLastScale: Boolean = false,
    // Time & Timezone settings
    val timeZoneMode: String = "AUTO_DEVICE", // AUTO_DEVICE | WIB | WITA | WIT | UTC | MANUAL_OFFSET
    val timeManualOffsetMinutes: Int = 420,
    val timeUse24Hour: Boolean = true,
    val timeShowSeconds: Boolean = false,
    val headerClockMode: String = "DATE_TIME", // OFF | TIME_ONLY | DATE_TIME
    // Smart Connection Notifications
    val connectionAlertsEnabled: Boolean = true,
    val connectionAlertsTtsEnabled: Boolean = false,
    // Optional Hybrid 2-Tier Vision (default OFF = Total Disable)
    val visionEnabled: Boolean = false,
    val visionTriggerMode: String = "EVENT_DRIVEN", // EVENT_DRIVEN | ON_DEMAND
    val visionDeltaGrams: Float = 5.0f,
    val visionCooldownMs: Long = 1800L,
    val visionMaxSnapshotDimPx: Int = 640, // 512 | 640 | 768
    val visionMatchSensitivity: String = "BALANCED", // STRICT | BALANCED | RELAXED
    val visionWeightFusionEnabled: Boolean = true,
    val visionAutoBurstCount: Int = 5, // 3 | 5 | 8
    val visionTemporalSmoothing: Boolean = true,
    val visionUseCenterReticleOnly: Boolean = true,
    val visionEngineMode: String = "HYBRID_DETECT_THEN_EMBED", // COCO_ONLY | PROTOTYPE_ONLY | HYBRID_DETECT_THEN_EMBED | HYBRID_PARALLEL
    val visionMaxRoiPerFrame: Int = 3, // 1 | 3 | 5
) {
    fun presetBaseUrl(presetId: String, defaultBaseUrl: String = ""): String {
        val norm = presetId.trim().uppercase(Locale.US)
        val mapped = openAiPresetUrls[norm]?.trim().orEmpty()
        if (mapped.isNotEmpty()) return mapped
        if (openAiPresetId.equals(norm, ignoreCase = true) && openAiBaseUrl.isNotBlank()) {
            return openAiBaseUrl.trim()
        }
        return defaultBaseUrl.trim()
    }

    fun presetModel(presetId: String, defaultModel: String = ""): String {
        val norm = presetId.trim().uppercase(Locale.US)
        val mapped = openAiPresetModels[norm]?.trim().orEmpty()
        if (mapped.isNotEmpty()) return mapped
        if (openAiPresetId.equals(norm, ignoreCase = true) && openAiModel.isNotBlank()) {
            return openAiModel.trim()
        }
        return defaultModel.trim()
    }
}

class ScaleSettingsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load()).also {
        HapticGuard.enabled = it.value.hapticEnabled
    }
    val settings: StateFlow<ScaleMindSettings> = _settings.asStateFlow()

    fun setThemeMode(mode: InstrumentThemeMode) = update({ it.copy(themeMode = mode) }) {
        putString(KEY_THEME, mode.name)
    }

    fun setDefaultUnit(unit: MassUnit) = update({ it.copy(defaultUnit = unit) }) {
        putString(KEY_UNIT, unit.name)
    }

    fun setHapticEnabled(enabled: Boolean) {
        HapticGuard.enabled = enabled
        update({ it.copy(hapticEnabled = enabled) }) { putBoolean(KEY_HAPTIC, enabled) }
    }

    fun setKeepScreenOn(enabled: Boolean) = update({ it.copy(keepScreenOn = enabled) }) {
        putBoolean(KEY_KEEP_SCREEN_ON, enabled)
    }

    fun setBeepEnabled(enabled: Boolean) = update({ it.copy(beepEnabled = enabled) }) {
        putBoolean(KEY_BEEP_ENABLED, enabled)
    }

    fun setBeepOnStable(enabled: Boolean) = update({ it.copy(beepOnStable = enabled) }) {
        putBoolean(KEY_BEEP_STABLE, enabled)
    }

    fun setBeepOnWeightChange(enabled: Boolean) = update({ it.copy(beepOnWeightChange = enabled) }) {
        putBoolean(KEY_BEEP_WEIGHT_CHANGE, enabled)
    }

    fun setAiBackendName(name: String) = update({ it.copy(aiBackendName = name) }) {
        putString(KEY_AI_BACKEND, name)
    }

    fun setOpenAiPresetId(presetId: String) {
        val norm = presetId.trim().uppercase(Locale.US)
        update({ cur ->
            val resolvedUrl = cur.presetBaseUrl(norm, "")
            val resolvedModel = cur.presetModel(norm, "")
            cur.copy(
                openAiPresetId = norm,
                openAiBaseUrl = resolvedUrl,
                openAiModel = resolvedModel,
            )
        }) {
            val cur = _settings.value
            putString(KEY_OAI_PRESET, norm)
            putString(KEY_OAI_BASE_URL, cur.openAiBaseUrl)
            putString(KEY_OAI_MODEL, cur.openAiModel)
        }
    }

    fun setOpenAiBaseUrl(url: String) {
        val clean = url.trim()
        update({ cur ->
            val norm = cur.openAiPresetId.trim().uppercase(Locale.US)
            val nextUrls = cur.openAiPresetUrls.toMutableMap().apply {
                if (clean.isEmpty()) remove(norm) else put(norm, clean)
            }
            cur.copy(openAiBaseUrl = clean, openAiPresetUrls = nextUrls)
        }) {
            putString(KEY_OAI_BASE_URL, clean)
            putString(KEY_OAI_PRESET_URLS, PresetOverrideCodec.encode(_settings.value.openAiPresetUrls))
        }
    }

    fun setOpenAiModel(model: String) {
        val clean = model.trim()
        update({ cur ->
            val norm = cur.openAiPresetId.trim().uppercase(Locale.US)
            val nextModels = cur.openAiPresetModels.toMutableMap().apply {
                if (clean.isEmpty()) remove(norm) else put(norm, clean)
            }
            cur.copy(openAiModel = clean, openAiPresetModels = nextModels)
        }) {
            putString(KEY_OAI_MODEL, clean)
            putString(KEY_OAI_PRESET_MODELS, PresetOverrideCodec.encode(_settings.value.openAiPresetModels))
        }
    }

    fun saveOpenAiPresetOverride(presetId: String, baseUrl: String?, model: String?, makeActive: Boolean = false) {
        val norm = presetId.trim().uppercase(Locale.US)
        val cleanUrl = baseUrl?.trim()
        val cleanModel = model?.trim()
        update({ cur ->
            val nextUrls = cur.openAiPresetUrls.toMutableMap()
            if (cleanUrl != null) {
                if (cleanUrl.isEmpty()) nextUrls.remove(norm) else nextUrls[norm] = cleanUrl
            }
            val nextModels = cur.openAiPresetModels.toMutableMap()
            if (cleanModel != null) {
                if (cleanModel.isEmpty()) nextModels.remove(norm) else nextModels[norm] = cleanModel
            }
            val activePreset = if (makeActive) norm else cur.openAiPresetId
            val updated = cur.copy(
                openAiPresetId = activePreset,
                openAiPresetUrls = nextUrls,
                openAiPresetModels = nextModels,
            )
            updated.copy(
                openAiBaseUrl = updated.presetBaseUrl(activePreset, ""),
                openAiModel = updated.presetModel(activePreset, ""),
            )
        }) {
            val cur = _settings.value
            putString(KEY_OAI_PRESET, cur.openAiPresetId)
            putString(KEY_OAI_BASE_URL, cur.openAiBaseUrl)
            putString(KEY_OAI_MODEL, cur.openAiModel)
            putString(KEY_OAI_PRESET_URLS, PresetOverrideCodec.encode(cur.openAiPresetUrls))
            putString(KEY_OAI_PRESET_MODELS, PresetOverrideCodec.encode(cur.openAiPresetModels))
        }
    }

    fun setLowTokenMode(enabled: Boolean) = update({ it.copy(lowTokenMode = enabled) }) {
        putBoolean(KEY_AI_LOW_TOKEN, enabled)
    }

    fun setToolScopeMode(mode: String) {
        val norm = when (mode.uppercase()) {
            "CORE" -> "CORE"
            "CONTEXTUAL" -> "CONTEXTUAL"
            else -> "ALL"
        }
        update({ it.copy(toolScopeMode = norm) }) {
            putString(KEY_AI_TOOL_SCOPE, norm)
        }
    }

    fun setHybridOfflineFirst(enabled: Boolean) = update({ it.copy(hybridOfflineFirst = enabled) }) {
        putBoolean(KEY_AI_HYBRID_OFFLINE, enabled)
    }

    fun setAutoFallbackOffline(enabled: Boolean) = update({ it.copy(autoFallbackOffline = enabled) }) {
        putBoolean(KEY_AI_AUTO_FALLBACK, enabled)
    }

    fun setGroqWhisperSttEnabled(enabled: Boolean) = update({ it.copy(groqWhisperSttEnabled = enabled) }) {
        putBoolean(KEY_AI_GROQ_WHISPER, enabled)
    }

    fun setSseStreamingEnabled(enabled: Boolean) = update({ it.copy(sseStreamingEnabled = enabled) }) {
        putBoolean(KEY_AI_SSE_STREAM, enabled)
    }

    fun setTtsEngineMode(mode: String) {
        val norm = when (mode.uppercase()) {
            "GEMINI_NEURAL" -> "GEMINI_NEURAL"
            "LOCAL_ANDROID" -> "LOCAL_ANDROID"
            else -> "AUTO_NEURAL"
        }
        update({ it.copy(ttsEngineMode = norm) }) {
            putString(KEY_AI_TTS_ENGINE, norm)
        }
    }

    fun setGeminiTtsModel(model: String) {
        val norm = model.trim().ifEmpty { "gemini-3.8-flash-lite-tts" }
        update({ it.copy(geminiTtsModel = norm) }) {
            putString(KEY_AI_GEMINI_TTS_MODEL, norm)
        }
    }

    fun setOfflineTtsRate(rate: Float) {
        val safe = rate.coerceIn(0.75f, 1.35f)
        update({ it.copy(offlineTtsRate = safe) }) {
            putFloat(KEY_OFFLINE_TTS_RATE, safe)
        }
    }

    fun setOfflineTtsPitch(pitch: Float) {
        val safe = pitch.coerceIn(0.85f, 1.25f)
        update({ it.copy(offlineTtsPitch = safe) }) {
            putFloat(KEY_OFFLINE_TTS_PITCH, safe)
        }
    }

    fun setOfflineTtsVoiceId(voiceName: String) = update({ it.copy(offlineTtsVoiceId = voiceName.trim()) }) {
        putString(KEY_OFFLINE_TTS_VOICE_ID, voiceName.trim())
    }

    fun setOfflineTtsVoiceEn(voiceName: String) = update({ it.copy(offlineTtsVoiceEn = voiceName.trim()) }) {
        putString(KEY_OFFLINE_TTS_VOICE_EN, voiceName.trim())
    }

    fun setOfflineTtsEmotionProsody(enabled: Boolean) = update({ it.copy(offlineTtsEmotionProsody = enabled) }) {
        putBoolean(KEY_OFFLINE_TTS_EMOTION, enabled)
    }

    fun setConversationStyle(style: String) {
        val norm = if (style.equals("CONCISE", ignoreCase = true)) "CONCISE" else "NATURAL"
        update({ it.copy(conversationStyle = norm) }) {
            putString(KEY_AI_CONV_STYLE, norm)
        }
    }

    fun setVendorManifestUrl(url: String) = update({ it.copy(vendorManifestUrl = url.trim()) }) {
        putString(KEY_VENDOR_MANIFEST_URL, url.trim())
    }

    fun setGeminiModel(model: String) = update({ it.copy(geminiModel = model.trim().ifEmpty { "gemini-4-live" }) }) {
        putString(KEY_GEMINI_MODEL, model.trim().ifEmpty { "gemini-4-live" })
    }

    fun setGeminiVoiceName(voice: String) = update({ it.copy(geminiVoiceName = voice.trim().ifEmpty { "Aoede" }) }) {
        putString(KEY_GEMINI_VOICE, voice.trim().ifEmpty { "Aoede" })
    }

    fun setAiBargeInEnabled(enabled: Boolean) = update({ it.copy(aiBargeInEnabled = enabled) }) {
        putBoolean(KEY_BARGE_IN, enabled)
    }

    fun setVoiceInteractionMode(mode: String) {
        val norm = if (mode.equals("TURN_BASED_PTT", ignoreCase = true)) "TURN_BASED_PTT" else "LIVE_DUPLEX"
        update({ it.copy(voiceInteractionMode = norm) }) {
            putString(KEY_VOICE_INTERACTION_MODE, norm)
        }
    }

    fun setBargeInSensitivity(sensitivity: String) {
        val norm = when (sensitivity.uppercase(Locale.US)) {
            "LOW" -> "LOW"
            "HIGH" -> "HIGH"
            else -> "MEDIUM"
        }
        update({ it.copy(bargeInSensitivity = norm) }) {
            putString(KEY_BARGE_IN_SENSITIVITY, norm)
        }
    }

    fun setAudioCommRouteEnabled(enabled: Boolean) = update({ it.copy(audioCommRouteEnabled = enabled) }) {
        putBoolean(KEY_AUDIO_COMM_ROUTE, enabled)
    }

    fun setAiOverlayEnabled(enabled: Boolean) = update({ it.copy(aiOverlayEnabled = enabled) }) {
        putBoolean(KEY_OVERLAY, enabled)
    }

    fun setAiTtsReadoutEnabled(enabled: Boolean) = update({ it.copy(aiTtsReadoutEnabled = enabled) }) {
        putBoolean(KEY_TTS_READOUT, enabled)
    }

    fun setLedPulseSyncEnabled(enabled: Boolean) = update({ it.copy(ledPulseSyncEnabled = enabled) }) {
        putBoolean(KEY_LED_PULSE_SYNC, enabled)
    }

    fun setThermalAlertThresholdC(thresholdC: Float) =
        update({ it.copy(thermalAlertThresholdC = thresholdC.coerceIn(30f, 120f)) }) {
            putFloat(KEY_THERMAL_ALERT, thresholdC.coerceIn(30f, 120f))
        }

    fun setProactiveAutoRespondEnabled(enabled: Boolean) =
        update({ it.copy(proactiveAutoRespondEnabled = enabled) }) {
            putBoolean(KEY_PROACTIVE_AUTO, enabled)
        }

    fun setProactiveTtsMode(mode: String) {
        val norm = if (mode.equals("AUTO", ignoreCase = true)) "AUTO" else "MANUAL"
        update({ it.copy(proactiveTtsMode = norm) }) {
            putString(KEY_PROACTIVE_TTS_MODE, norm)
        }
    }

    fun setAutoTareMode(mode: String) {
        val norm = when (mode.uppercase()) {
            "OFF" -> "OFF"
            "AUTO" -> "AUTO"
            else -> "CONFIRM"
        }
        update({ it.copy(autoTareMode = norm) }) {
            putString(KEY_AUTO_TARE_MODE, norm)
        }
    }

    fun setQuietModeEnabled(enabled: Boolean) =
        update({ it.copy(quietModeEnabled = enabled) }) {
            putBoolean(KEY_QUIET_MODE, enabled)
        }

    fun saveLastConnectedScale(address: String, name: String, mode: String) {
        val cleanAddr = address.trim().uppercase()
        val cleanName = name.trim()
        val cleanMode = mode.trim().uppercase()
        update({
            it.copy(
                lastBtAddress = cleanAddr,
                lastBtName = cleanName,
                lastBtMode = cleanMode,
            )
        }) {
            putString(KEY_LAST_BT_ADDRESS, cleanAddr)
            putString(KEY_LAST_BT_NAME, cleanName)
            putString(KEY_LAST_BT_MODE, cleanMode)
        }
    }

    fun clearLastConnectedScale() = update({
        it.copy(lastBtAddress = "", lastBtName = "", lastBtMode = "")
    }) {
        remove(KEY_LAST_BT_ADDRESS)
        remove(KEY_LAST_BT_NAME)
        remove(KEY_LAST_BT_MODE)
    }

    fun setAutoConnectLastScale(enabled: Boolean) =
        update({ it.copy(autoConnectLastScale = enabled) }) {
            putBoolean(KEY_AUTO_CONNECT_LAST, enabled)
        }

    fun setTimeZoneMode(mode: String) {
        val norm = mode.trim().uppercase(Locale.US)
        update({ it.copy(timeZoneMode = norm) }) {
            putString(KEY_TIME_ZONE_MODE, norm)
        }
    }

    fun setTimeManualOffsetMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(-720, 840)
        update({ it.copy(timeManualOffsetMinutes = clamped) }) {
            putInt(KEY_TIME_MANUAL_OFFSET, clamped)
        }
    }

    fun setTimeUse24Hour(enabled: Boolean) =
        update({ it.copy(timeUse24Hour = enabled) }) {
            putBoolean(KEY_TIME_24H, enabled)
        }

    fun setTimeShowSeconds(enabled: Boolean) =
        update({ it.copy(timeShowSeconds = enabled) }) {
            putBoolean(KEY_TIME_SECONDS, enabled)
        }

    fun setHeaderClockMode(mode: String) {
        val norm = when (mode.trim().uppercase(Locale.US)) {
            "OFF" -> "OFF"
            "TIME_ONLY" -> "TIME_ONLY"
            else -> "DATE_TIME"
        }
        update({ it.copy(headerClockMode = norm) }) {
            putString(KEY_HEADER_CLOCK_MODE, norm)
        }
    }

    fun setConnectionAlertsEnabled(enabled: Boolean) =
        update({ it.copy(connectionAlertsEnabled = enabled) }) {
            putBoolean(KEY_CONN_ALERTS_ENABLED, enabled)
        }

    fun setConnectionAlertsTtsEnabled(enabled: Boolean) =
        update({ it.copy(connectionAlertsTtsEnabled = enabled) }) {
            putBoolean(KEY_CONN_ALERTS_TTS, enabled)
        }

    fun setVisionEnabled(enabled: Boolean) =
        update({ it.copy(visionEnabled = enabled) }) {
            putBoolean(KEY_VISION_ENABLED, enabled)
        }

    fun setVisionTriggerMode(mode: String) =
        update({ it.copy(visionTriggerMode = mode) }) {
            putString(KEY_VISION_TRIGGER_MODE, mode)
        }

    fun setVisionDeltaGrams(grams: Float) {
        val clamped = grams.coerceIn(1.0f, 100.0f)
        update({ it.copy(visionDeltaGrams = clamped) }) { putFloat(KEY_VISION_DELTA_G, clamped) }
    }

    fun setVisionCooldownMs(ms: Long) {
        val clamped = ms.coerceIn(500L, 10_000L)
        update({ it.copy(visionCooldownMs = clamped) }) { putLong(KEY_VISION_COOLDOWN_MS, clamped) }
    }

    fun setVisionMaxSnapshotDimPx(dim: Int) {
        val safe = if (dim in setOf(512, 640, 768)) dim else 640
        update({ it.copy(visionMaxSnapshotDimPx = safe) }) { putInt(KEY_VISION_MAX_DIM, safe) }
    }

    fun setVisionMatchSensitivity(value: String) {
        update({ it.copy(visionMatchSensitivity = value) }) {
            putString(KEY_VISION_SENSITIVITY, value)
        }
    }

    fun setVisionWeightFusionEnabled(enabled: Boolean) {
        update({ it.copy(visionWeightFusionEnabled = enabled) }) {
            putBoolean(KEY_VISION_WEIGHT_FUSION, enabled)
        }
    }

    fun setVisionAutoBurstCount(count: Int) {
        val safe = if (count in setOf(3, 5, 8)) count else 5
        update({ it.copy(visionAutoBurstCount = safe) }) {
            putInt(KEY_VISION_AUTO_BURST, safe)
        }
    }

    fun setVisionTemporalSmoothing(enabled: Boolean) {
        update({ it.copy(visionTemporalSmoothing = enabled) }) {
            putBoolean(KEY_VISION_TEMPORAL_SMOOTH, enabled)
        }
    }

    fun setVisionUseCenterReticleOnly(enabled: Boolean) {
        update({ it.copy(visionUseCenterReticleOnly = enabled) }) {
            putBoolean(KEY_VISION_CENTER_RETICLE_ONLY, enabled)
        }
    }

    fun setVisionEngineMode(mode: String) {
        val safe = mode.trim().uppercase(Locale.US)
        update({ it.copy(visionEngineMode = safe) }) {
            putString(KEY_VISION_ENGINE_MODE, safe)
        }
    }

    fun setVisionMaxRoiPerFrame(count: Int) {
        val safe = if (count in setOf(1, 3, 5)) count else 3
        update({ it.copy(visionMaxRoiPerFrame = safe) }) {
            putInt(KEY_VISION_MAX_ROI_PER_FRAME, safe)
        }
    }

    fun saveCalibrationSnapshot(
        timestampMs: Long = System.currentTimeMillis(),
        scaleFactor: Float? = null,
        zeroOffset: Long? = null,
        verifyAccuracyPct: Float? = null,
        verifyErrorG: Float? = null,
        capacityG: Float? = null,
        loadCellType: Int? = null,
        nvsStatus: String? = null,
    ) = update({ cur ->
        cur.copy(
            lastCalTimestampMs = timestampMs,
            lastCalScaleFactor = scaleFactor ?: cur.lastCalScaleFactor,
            lastCalZeroOffset = zeroOffset ?: cur.lastCalZeroOffset,
            lastCalVerifyAccuracyPct = verifyAccuracyPct ?: cur.lastCalVerifyAccuracyPct,
            lastCalVerifyErrorG = verifyErrorG ?: cur.lastCalVerifyErrorG,
            lastCalCapacityG = capacityG ?: cur.lastCalCapacityG,
            lastCalLoadCellType = loadCellType ?: cur.lastCalLoadCellType,
            lastCalNvsStatus = nvsStatus ?: cur.lastCalNvsStatus,
        )
    }) {
        putLong(KEY_CAL_TS, timestampMs)
        scaleFactor?.let { putFloat(KEY_CAL_SCALE, it) }
        zeroOffset?.let { putLong(KEY_CAL_ZERO, it) }
        verifyAccuracyPct?.let { putFloat(KEY_CAL_ACC, it) }
        verifyErrorG?.let { putFloat(KEY_CAL_ERR_G, it) }
        capacityG?.let { putFloat(KEY_CAL_CAP_G, it) }
        loadCellType?.let { putInt(KEY_CAL_LC_TYPE, it) }
        nvsStatus?.let { putString(KEY_CAL_NVS, it) }
    }

    private fun update(
        transform: (ScaleMindSettings) -> ScaleMindSettings,
        persist: SharedPreferences.Editor.() -> Unit,
    ) {
        _settings.update(transform)
        prefs.edit().apply(persist).apply()
    }

    private fun load(): ScaleMindSettings {
        val themeRaw = prefs.getString(KEY_THEME, InstrumentThemeMode.DARKROOM_CARBON.name)
        val unitRaw = prefs.getString(KEY_UNIT, MassUnit.GRAMS.name)
        val storedBackend = prefs.getString(KEY_AI_BACKEND, "OFFLINE_LOCAL") ?: "OFFLINE_LOCAL"
        val migratedBackend = if (storedBackend == "XIAOZHI_WS") {
            prefs.edit().putString(KEY_AI_BACKEND, "OFFLINE_LOCAL").remove(LEGACY_KEY_XZ_URL).apply()
            "OFFLINE_LOCAL"
        } else {
            storedBackend
        }
        val savedPreset = prefs.getString(KEY_OAI_PRESET, "GROQ") ?: "GROQ"
        val rawModel = prefs.getString(KEY_OAI_MODEL, "") ?: ""
        val migratedModel = if (savedPreset == "GROQ" && rawModel == "llama-3.3-70b-versatile") {
            prefs.edit().putString(KEY_OAI_MODEL, "openai/gpt-oss-20b").apply()
            "openai/gpt-oss-20b"
        } else {
            rawModel
        }
        val legacyBaseUrl = prefs.getString(KEY_OAI_BASE_URL, "") ?: ""
        val decodedUrls = PresetOverrideCodec.decode(prefs.getString(KEY_OAI_PRESET_URLS, "").orEmpty()).toMutableMap()
        if (legacyBaseUrl.isNotBlank() && !decodedUrls.containsKey(savedPreset.uppercase(Locale.US))) {
            decodedUrls[savedPreset.uppercase(Locale.US)] = legacyBaseUrl.trim()
        }
        val decodedModels = PresetOverrideCodec.decode(prefs.getString(KEY_OAI_PRESET_MODELS, "").orEmpty()).toMutableMap()
        if (migratedModel.isNotBlank() && !decodedModels.containsKey(savedPreset.uppercase(Locale.US))) {
            decodedModels[savedPreset.uppercase(Locale.US)] = migratedModel.trim()
        }
        val powerMigrated = prefs.getBoolean(KEY_AI_POWER_MIGRATED_V1, false)
        val rawLowToken = prefs.getBoolean(KEY_AI_LOW_TOKEN, false)
        val rawToolScope = prefs.getString(KEY_AI_TOOL_SCOPE, "ALL") ?: "ALL"
        val effectiveLowToken: Boolean
        val effectiveToolScope: String
        if (!powerMigrated) {
            effectiveLowToken = false
            effectiveToolScope = "ALL"
            prefs.edit()
                .putBoolean(KEY_AI_POWER_MIGRATED_V1, true)
                .putBoolean(KEY_AI_LOW_TOKEN, false)
                .putString(KEY_AI_TOOL_SCOPE, "ALL")
                .apply()
        } else {
            effectiveLowToken = rawLowToken
            effectiveToolScope = rawToolScope
        }
        return ScaleMindSettings(
            themeMode = InstrumentThemeMode.entries.firstOrNull { it.name == themeRaw } ?: InstrumentThemeMode.DARKROOM_CARBON,
            defaultUnit = MassUnit.entries.firstOrNull { it.name == unitRaw } ?: MassUnit.GRAMS,
            hapticEnabled = prefs.getBoolean(KEY_HAPTIC, true),
            keepScreenOn = prefs.getBoolean(KEY_KEEP_SCREEN_ON, true),
            beepEnabled = prefs.getBoolean(KEY_BEEP_ENABLED, true),
            beepOnStable = prefs.getBoolean(KEY_BEEP_STABLE, true),
            beepOnWeightChange = prefs.getBoolean(KEY_BEEP_WEIGHT_CHANGE, true),
            aiBackendName = migratedBackend,
            openAiPresetId = savedPreset,
            openAiBaseUrl = decodedUrls[savedPreset.uppercase(Locale.US)] ?: legacyBaseUrl,
            openAiModel = decodedModels[savedPreset.uppercase(Locale.US)] ?: migratedModel,
            openAiPresetUrls = decodedUrls,
            openAiPresetModels = decodedModels,
            geminiModel = prefs.getString(KEY_GEMINI_MODEL, "gemini-4-live") ?: "gemini-4-live",
            geminiVoiceName = prefs.getString(KEY_GEMINI_VOICE, "Aoede") ?: "Aoede",
            lowTokenMode = effectiveLowToken,
            toolScopeMode = effectiveToolScope,
            hybridOfflineFirst = prefs.getBoolean(KEY_AI_HYBRID_OFFLINE, true),
            autoFallbackOffline = prefs.getBoolean(KEY_AI_AUTO_FALLBACK, true),
            groqWhisperSttEnabled = prefs.getBoolean(KEY_AI_GROQ_WHISPER, false),
            sseStreamingEnabled = prefs.getBoolean(KEY_AI_SSE_STREAM, true),
            ttsEngineMode = prefs.getString(KEY_AI_TTS_ENGINE, "AUTO_NEURAL") ?: "AUTO_NEURAL",
            geminiTtsModel = prefs.getString(KEY_AI_GEMINI_TTS_MODEL, "gemini-3.8-flash-lite-tts") ?: "gemini-3.8-flash-lite-tts",
            offlineTtsRate = prefs.getFloat(KEY_OFFLINE_TTS_RATE, 1.0f).coerceIn(0.75f, 1.35f),
            offlineTtsPitch = prefs.getFloat(KEY_OFFLINE_TTS_PITCH, 1.0f).coerceIn(0.85f, 1.25f),
            offlineTtsVoiceId = prefs.getString(KEY_OFFLINE_TTS_VOICE_ID, "") ?: "",
            offlineTtsVoiceEn = prefs.getString(KEY_OFFLINE_TTS_VOICE_EN, "") ?: "",
            offlineTtsEmotionProsody = prefs.getBoolean(KEY_OFFLINE_TTS_EMOTION, true),
            conversationStyle = prefs.getString(KEY_AI_CONV_STYLE, "NATURAL") ?: "NATURAL",
            vendorManifestUrl = prefs.getString(KEY_VENDOR_MANIFEST_URL, "") ?: "",
            aiBargeInEnabled = prefs.getBoolean(KEY_BARGE_IN, true),
            voiceInteractionMode = prefs.getString(KEY_VOICE_INTERACTION_MODE, "LIVE_DUPLEX") ?: "LIVE_DUPLEX",
            bargeInSensitivity = prefs.getString(KEY_BARGE_IN_SENSITIVITY, "MEDIUM") ?: "MEDIUM",
            audioCommRouteEnabled = prefs.getBoolean(KEY_AUDIO_COMM_ROUTE, true),
            aiOverlayEnabled = prefs.getBoolean(KEY_OVERLAY, true),
            aiTtsReadoutEnabled = prefs.getBoolean(KEY_TTS_READOUT, true),
            ledPulseSyncEnabled = prefs.getBoolean(KEY_LED_PULSE_SYNC, true),
            thermalAlertThresholdC = prefs.getFloat(KEY_THERMAL_ALERT, 60.0f),
            proactiveAutoRespondEnabled = prefs.getBoolean(KEY_PROACTIVE_AUTO, true),
            proactiveTtsMode = prefs.getString(KEY_PROACTIVE_TTS_MODE, "MANUAL") ?: "MANUAL",
            autoTareMode = prefs.getString(KEY_AUTO_TARE_MODE, "CONFIRM") ?: "CONFIRM",
            quietModeEnabled = prefs.getBoolean(KEY_QUIET_MODE, false),
            lastCalTimestampMs = prefs.getLong(KEY_CAL_TS, 0L),
            lastCalScaleFactor = prefs.getFloat(KEY_CAL_SCALE, 0f),
            lastCalZeroOffset = prefs.getLong(KEY_CAL_ZERO, 0L),
            lastCalVerifyAccuracyPct = prefs.getFloat(KEY_CAL_ACC, 0f),
            lastCalVerifyErrorG = prefs.getFloat(KEY_CAL_ERR_G, 0f),
            lastCalCapacityG = prefs.getFloat(KEY_CAL_CAP_G, 5000f),
            lastCalLoadCellType = prefs.getInt(KEY_CAL_LC_TYPE, 1),
            lastCalNvsStatus = prefs.getString(KEY_CAL_NVS, "") ?: "",
            lastBtAddress = prefs.getString(KEY_LAST_BT_ADDRESS, "") ?: "",
            lastBtName = prefs.getString(KEY_LAST_BT_NAME, "") ?: "",
            lastBtMode = prefs.getString(KEY_LAST_BT_MODE, "") ?: "",
            autoConnectLastScale = prefs.getBoolean(KEY_AUTO_CONNECT_LAST, false),
            timeZoneMode = prefs.getString(KEY_TIME_ZONE_MODE, "AUTO_DEVICE") ?: "AUTO_DEVICE",
            timeManualOffsetMinutes = prefs.getInt(KEY_TIME_MANUAL_OFFSET, 420).coerceIn(-720, 840),
            timeUse24Hour = prefs.getBoolean(KEY_TIME_24H, true),
            timeShowSeconds = prefs.getBoolean(KEY_TIME_SECONDS, false),
            headerClockMode = prefs.getString(KEY_HEADER_CLOCK_MODE, "DATE_TIME") ?: "DATE_TIME",
            connectionAlertsEnabled = prefs.getBoolean(KEY_CONN_ALERTS_ENABLED, true),
            connectionAlertsTtsEnabled = prefs.getBoolean(KEY_CONN_ALERTS_TTS, false),
            visionEnabled = prefs.getBoolean(KEY_VISION_ENABLED, false),
            visionTriggerMode = prefs.getString(KEY_VISION_TRIGGER_MODE, "EVENT_DRIVEN") ?: "EVENT_DRIVEN",
            visionDeltaGrams = prefs.getFloat(KEY_VISION_DELTA_G, 5.0f).coerceIn(1.0f, 100.0f),
            visionCooldownMs = prefs.getLong(KEY_VISION_COOLDOWN_MS, 1800L).coerceIn(500L, 10_000L),
            visionMaxSnapshotDimPx = prefs.getInt(KEY_VISION_MAX_DIM, 640).let { if (it in setOf(512, 640, 768)) it else 640 },
            visionMatchSensitivity = prefs.getString(KEY_VISION_SENSITIVITY, "BALANCED") ?: "BALANCED",
            visionWeightFusionEnabled = prefs.getBoolean(KEY_VISION_WEIGHT_FUSION, true),
            visionAutoBurstCount = prefs.getInt(KEY_VISION_AUTO_BURST, 5).let { if (it in setOf(3, 5, 8)) it else 5 },
            visionTemporalSmoothing = prefs.getBoolean(KEY_VISION_TEMPORAL_SMOOTH, true),
            visionUseCenterReticleOnly = prefs.getBoolean(KEY_VISION_CENTER_RETICLE_ONLY, true),
            visionEngineMode = prefs.getString(KEY_VISION_ENGINE_MODE, "HYBRID_DETECT_THEN_EMBED")
                ?: "HYBRID_DETECT_THEN_EMBED",
            visionMaxRoiPerFrame = prefs.getInt(KEY_VISION_MAX_ROI_PER_FRAME, 3)
                .let { if (it in setOf(1, 3, 5)) it else 3 },
        )
    }

    companion object {
        private const val PREFS_NAME = "scalemind_settings"
        private const val KEY_THEME = "theme"
        private const val KEY_UNIT = "unit"
        private const val KEY_HAPTIC = "haptic"
        private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        private const val KEY_BEEP_ENABLED = "beep_enabled"
        private const val KEY_BEEP_STABLE = "beep_stable"
        private const val KEY_BEEP_WEIGHT_CHANGE = "beep_weight_change"
        private const val KEY_AI_BACKEND = "ai_backend"
        private const val LEGACY_KEY_XZ_URL = "xz_url"
        private const val KEY_OAI_PRESET = "oai_preset"
        private const val KEY_OAI_BASE_URL = "oai_base_url"
        private const val KEY_OAI_MODEL = "oai_model"
        private const val KEY_OAI_PRESET_URLS = "oai_preset_urls"
        private const val KEY_OAI_PRESET_MODELS = "oai_preset_models"
        private const val KEY_AI_LOW_TOKEN = "ai_low_token"
        private const val KEY_AI_TOOL_SCOPE = "ai_tool_scope"
        private const val KEY_AI_POWER_MIGRATED_V1 = "ai_power_migrated_v1"
        private const val KEY_AI_HYBRID_OFFLINE = "ai_hybrid_offline"
        private const val KEY_AI_AUTO_FALLBACK = "ai_auto_fallback"
        private const val KEY_AI_GROQ_WHISPER = "ai_groq_whisper"
        private const val KEY_AI_SSE_STREAM = "ai_sse_stream"
        private const val KEY_AI_TTS_ENGINE = "ai_tts_engine"
        private const val KEY_AI_GEMINI_TTS_MODEL = "ai_gemini_tts_model"
        private const val KEY_OFFLINE_TTS_RATE = "offline_tts_rate"
        private const val KEY_OFFLINE_TTS_PITCH = "offline_tts_pitch"
        private const val KEY_OFFLINE_TTS_VOICE_ID = "offline_tts_voice_id"
        private const val KEY_OFFLINE_TTS_VOICE_EN = "offline_tts_voice_en"
        private const val KEY_OFFLINE_TTS_EMOTION = "offline_tts_emotion_prosody"
        private const val KEY_AI_CONV_STYLE = "ai_conv_style"
        private const val KEY_VENDOR_MANIFEST_URL = "vendor_manifest_url"
        private const val KEY_GEMINI_MODEL = "gemini_model"
        private const val KEY_GEMINI_VOICE = "gemini_voice"
        private const val KEY_BARGE_IN = "barge_in"
        private const val KEY_VOICE_INTERACTION_MODE = "voice_interaction_mode"
        private const val KEY_BARGE_IN_SENSITIVITY = "barge_in_sensitivity"
        private const val KEY_AUDIO_COMM_ROUTE = "audio_comm_route_enabled"
        private const val KEY_OVERLAY = "overlay"
        private const val KEY_TTS_READOUT = "tts_readout"
        private const val KEY_LED_PULSE_SYNC = "led_pulse_sync"
        private const val KEY_THERMAL_ALERT = "thermal_alert"
        private const val KEY_PROACTIVE_AUTO = "proactive_auto_respond"
        private const val KEY_PROACTIVE_TTS_MODE = "proactive_tts_mode"
        private const val KEY_AUTO_TARE_MODE = "auto_tare_mode"
        private const val KEY_QUIET_MODE = "quiet_mode"
        private const val KEY_CAL_TS = "cal_ts"
        private const val KEY_CAL_SCALE = "cal_scale"
        private const val KEY_CAL_ZERO = "cal_zero"
        private const val KEY_CAL_ACC = "cal_verify_acc"
        private const val KEY_CAL_ERR_G = "cal_verify_err_g"
        private const val KEY_CAL_CAP_G = "cal_cap_g"
        private const val KEY_CAL_LC_TYPE = "cal_lc_type"
        private const val KEY_CAL_NVS = "cal_nvs"
        private const val KEY_LAST_BT_ADDRESS = "last_bt_address"
        private const val KEY_LAST_BT_NAME = "last_bt_name"
        private const val KEY_LAST_BT_MODE = "last_bt_mode"
        private const val KEY_AUTO_CONNECT_LAST = "auto_connect_last_scale"
        private const val KEY_TIME_ZONE_MODE = "time_zone_mode"
        private const val KEY_TIME_MANUAL_OFFSET = "time_manual_offset_min"
        private const val KEY_TIME_24H = "time_use_24h"
        private const val KEY_TIME_SECONDS = "time_show_seconds"
        private const val KEY_HEADER_CLOCK_MODE = "header_clock_mode"
        private const val KEY_CONN_ALERTS_ENABLED = "connection_alerts_enabled"
        private const val KEY_CONN_ALERTS_TTS = "connection_alerts_tts"
        private const val KEY_VISION_ENABLED = "vision_enabled"
        private const val KEY_VISION_TRIGGER_MODE = "vision_trigger_mode"
        private const val KEY_VISION_DELTA_G = "vision_delta_grams"
        private const val KEY_VISION_COOLDOWN_MS = "vision_cooldown_ms"
        private const val KEY_VISION_MAX_DIM = "vision_max_snapshot_dim_px"
        private const val KEY_VISION_SENSITIVITY = "vision_match_sensitivity"
        private const val KEY_VISION_WEIGHT_FUSION = "vision_weight_fusion_enabled"
        private const val KEY_VISION_AUTO_BURST = "vision_auto_burst_count"
        private const val KEY_VISION_TEMPORAL_SMOOTH = "vision_temporal_smoothing"
        private const val KEY_VISION_CENTER_RETICLE_ONLY = "vision_center_reticle_only"
        private const val KEY_VISION_ENGINE_MODE = "vision_engine_mode"
        private const val KEY_VISION_MAX_ROI_PER_FRAME = "vision_max_roi_per_frame"
    }
}

object PresetOverrideCodec {
    fun encode(entries: Map<String, String>): String {
        if (entries.isEmpty()) return ""
        return entries.entries
            .filter { it.key.isNotBlank() && it.value.isNotBlank() }
            .sortedBy { it.key }
            .joinToString("\n") { (k, v) ->
                val normK = URLEncoder.encode(k.trim().uppercase(Locale.US), "UTF-8")
                val normV = URLEncoder.encode(v.trim(), "UTF-8")
                "$normK=$normV"
            }
    }

    fun decode(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (line in raw.lines()) {
            val idx = line.indexOf('=')
            if (idx <= 0) continue
            val k = runCatching { URLDecoder.decode(line.substring(0, idx), "UTF-8") }.getOrNull()?.trim()?.uppercase(Locale.US).orEmpty()
            val v = runCatching { URLDecoder.decode(line.substring(idx + 1), "UTF-8") }.getOrNull()?.trim().orEmpty()
            if (k.isNotEmpty() && v.isNotEmpty()) {
                out[k] = v
            }
        }
        return out
    }
}
