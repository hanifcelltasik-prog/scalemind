package com.scalemind.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ai.audio.GeminiNeuralTtsClient
import com.scalemind.core.ai.audio.OfflineVoiceOption
import com.scalemind.core.ai.audio.TtsAvailabilityStatus
import com.scalemind.core.ai.backend.GeminiLiveProtocolCodec
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentConfig
import com.scalemind.core.ai.contract.AgentErrorKind
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.ConnectionTestResult
import com.scalemind.core.ai.contract.ConversationStyle
import com.scalemind.core.ai.contract.LiveSessionDiagnostics
import com.scalemind.core.ai.contract.OpenAiProviderPreset
import com.scalemind.core.ai.contract.TokenUsageStats
import com.scalemind.core.ai.contract.ToolScopeMode
import com.scalemind.core.ai.contract.TtsEngineMode
import com.scalemind.core.ai.security.AgentCredentialStore
import com.scalemind.core.ai.vendor.ModelCatalogCache
import com.scalemind.core.ai.vendor.ProviderConfigImporter
import com.scalemind.core.ai.vendor.VendorCatalogSnapshot
import com.scalemind.core.ai.vendor.VendorManifest
import com.scalemind.core.ai.vendor.VendorManifestClient
import com.scalemind.core.ui.components.SkeuoChip
import com.scalemind.core.ui.components.SkeuoLedDot
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoSegmentedBar
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.i18n.DynamicLocaleManager
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.settings.ScaleMindSettings
import com.scalemind.core.ui.settings.ScaleSettingsStore
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Hoisted draft state for AI settings so switching across Settings tabs
 * never discards API keys, provider models, or Test & Sync results.
 */
@Stable
class AiSettingsDraftState(
    initialSettings: ScaleMindSettings,
    private val settingsStore: ScaleSettingsStore,
    private val credentialStore: AgentCredentialStore,
    private val catalogCache: ModelCatalogCache,
) {
    var selectedBackend by mutableStateOf(AgentBackendType.fromName(initialSettings.aiBackendName))
    var selectedPresetId by mutableStateOf(OpenAiProviderPreset.fromId(initialSettings.openAiPresetId).id)
    val activePreset: OpenAiProviderPreset
        get() = OpenAiProviderPreset.fromId(selectedPresetId)

    var activeManifest by mutableStateOf<VendorManifest?>(catalogCache.loadManifest())
    val providerKeyDrafts = mutableStateMapOf<String, String>().apply {
        OpenAiProviderPreset.entries.forEach { p ->
            put(p.id, credentialStore.getProviderApiKey(p.id))
        }
    }
    val providerUrlDrafts = mutableStateMapOf<String, String>().apply {
        OpenAiProviderPreset.entries.forEach { p ->
            val manifestUrl = activeManifest?.entries?.firstOrNull { it.presetId == p.id }?.defaultBaseUrl
            put(p.id, initialSettings.presetBaseUrl(p.id, manifestUrl ?: p.defaultBaseUrl))
        }
    }
    val providerModelDrafts = mutableStateMapOf<String, String>().apply {
        OpenAiProviderPreset.entries.forEach { p ->
            val manifestRec = activeManifest?.entries?.firstOrNull { it.presetId == p.id }?.recommendedModel
            put(p.id, initialSettings.presetModel(p.id, manifestRec ?: p.defaultModel))
        }
    }
    val catalogSnapshots = mutableStateMapOf<String, VendorCatalogSnapshot>().apply {
        catalogCache.loadSnapshot(VendorCatalogSnapshot.GEMINI_LIVE_KEY)?.let {
            put(VendorCatalogSnapshot.GEMINI_LIVE_KEY, it)
        }
        OpenAiProviderPreset.entries.forEach { p ->
            catalogCache.loadSnapshot(p.id)?.let { put(p.id, it) }
        }
    }

    var geminiKey by mutableStateOf(credentialStore.getGeminiApiKey())
    var geminiModel by mutableStateOf(initialSettings.geminiModel)
    var geminiVoice by mutableStateOf(initialSettings.geminiVoiceName)
    var showGeminiCustomModel by mutableStateOf(initialSettings.geminiModel !in GeminiLiveProtocolCodec.PRESET_MODELS)

    var lowTokenMode by mutableStateOf(initialSettings.lowTokenMode)
    var toolScope by mutableStateOf(ToolScopeMode.fromName(initialSettings.toolScopeMode))
    var hybridOffline by mutableStateOf(initialSettings.hybridOfflineFirst)
    var autoFallback by mutableStateOf(initialSettings.autoFallbackOffline)
    var groqWhisper by mutableStateOf(initialSettings.groqWhisperSttEnabled)
    var sseStreamingEnabled by mutableStateOf(initialSettings.sseStreamingEnabled)
    var ttsEngineMode by mutableStateOf(TtsEngineMode.fromName(initialSettings.ttsEngineMode))
    var geminiTtsModel by mutableStateOf(initialSettings.geminiTtsModel)
    var conversationStyle by mutableStateOf(ConversationStyle.fromName(initialSettings.conversationStyle))
    var manifestUrlDraft by mutableStateOf(initialSettings.vendorManifestUrl)

    var isTesting by mutableStateOf(false)
    var testResult by mutableStateOf<ConnectionTestResult?>(null)
    var showModelPicker by mutableStateOf(false)
    var showProviderDirectory by mutableStateOf(false)
    var showProviderImport by mutableStateOf(false)
    var showLiveInfoSheet by mutableStateOf(false)

    fun effectiveGeminiKeyDraft(): String {
        val direct = geminiKey.trim()
        if (direct.isNotEmpty()) return direct
        val rest = providerKeyDrafts[OpenAiProviderPreset.GEMINI_REST.id].orEmpty().trim()
        return if (rest.startsWith("AIza")) rest else ""
    }

    fun effectiveProviderKeyDraft(preset: OpenAiProviderPreset): String {
        val raw = providerKeyDrafts[preset.id].orEmpty().trim()
        if (raw.isNotEmpty()) return raw
        if (preset == OpenAiProviderPreset.GEMINI_REST) return geminiKey.trim()
        return ""
    }

    fun buildDraftConfig(): AgentConfig {
        val preset = activePreset
        return AgentConfig(
            backendType = selectedBackend,
            languageTag = DynamicLocaleManager.activeLanguageTag(),
            openAiPresetId = preset.id,
            openAiBaseUrl = providerUrlDrafts[preset.id].orEmpty().trim(),
            openAiApiKey = effectiveProviderKeyDraft(preset),
            openAiModel = providerModelDrafts[preset.id].orEmpty().trim(),
            groqApiKeyForStt = providerKeyDrafts[OpenAiProviderPreset.GROQ.id].orEmpty().trim(),
            geminiApiKey = effectiveGeminiKeyDraft(),
            geminiModel = geminiModel.trim().ifEmpty { "gemini-4-live" },
            geminiVoiceName = geminiVoice.trim().ifEmpty { "Aoede" },
            lowTokenMode = lowTokenMode,
            toolScopeMode = toolScope,
            hybridOfflineFirst = hybridOffline,
            autoFallbackOffline = autoFallback,
            groqWhisperSttEnabled = groqWhisper,
            sseStreamingEnabled = sseStreamingEnabled,
            ttsEngineMode = ttsEngineMode,
            geminiTtsModel = geminiTtsModel,
            conversationStyle = conversationStyle,
        )
    }

    fun hasUnsavedChanges(saved: ScaleMindSettings): Boolean {
        if (selectedBackend != AgentBackendType.fromName(saved.aiBackendName)) return true
        if (selectedPresetId != OpenAiProviderPreset.fromId(saved.openAiPresetId).id) return true
        if (geminiKey.trim() != credentialStore.getGeminiApiKey()) return true
        if (geminiModel.trim() != saved.geminiModel.trim()) return true
        if (geminiVoice.trim() != saved.geminiVoiceName.trim()) return true
        if (lowTokenMode != saved.lowTokenMode) return true
        if (toolScope != ToolScopeMode.fromName(saved.toolScopeMode)) return true
        if (hybridOffline != saved.hybridOfflineFirst) return true
        if (autoFallback != saved.autoFallbackOffline) return true
        if (groqWhisper != saved.groqWhisperSttEnabled) return true
        if (sseStreamingEnabled != saved.sseStreamingEnabled) return true
        if (ttsEngineMode != TtsEngineMode.fromName(saved.ttsEngineMode)) return true
        if (geminiTtsModel.trim() != saved.geminiTtsModel.trim()) return true
        if (conversationStyle != ConversationStyle.fromName(saved.conversationStyle)) return true
        if (manifestUrlDraft.trim() != saved.vendorManifestUrl.trim()) return true

        for (p in OpenAiProviderPreset.entries) {
            if (providerKeyDrafts[p.id].orEmpty().trim() != credentialStore.getProviderApiKey(p.id)) return true
            val manifestUrl = activeManifest?.entries?.firstOrNull { it.presetId == p.id }?.defaultBaseUrl
            val manifestRec = activeManifest?.entries?.firstOrNull { it.presetId == p.id }?.recommendedModel
            val savedUrl = saved.presetBaseUrl(p.id, manifestUrl ?: p.defaultBaseUrl)
            val savedModel = saved.presetModel(p.id, manifestRec ?: p.defaultModel)
            if (providerUrlDrafts[p.id].orEmpty().trim() != savedUrl.trim()) return true
            if (providerModelDrafts[p.id].orEmpty().trim() != savedModel.trim()) return true
        }
        return false
    }

    fun persistAll() {
        settingsStore.setAiBackendName(selectedBackend.name)
        val existingUrls = settingsStore.settings.value.openAiPresetUrls
        val existingModels = settingsStore.settings.value.openAiPresetModels
        OpenAiProviderPreset.entries.forEach { p ->
            val url = providerUrlDrafts[p.id].orEmpty().trim()
            val model = providerModelDrafts[p.id].orEmpty().trim()
            val isAct = p.id == activePreset.id
            val hadOverride = existingUrls.containsKey(p.id) || existingModels.containsKey(p.id)
            if (isAct || url != p.defaultBaseUrl || model != p.defaultModel || hadOverride) {
                settingsStore.saveOpenAiPresetOverride(
                    presetId = p.id,
                    baseUrl = url.takeIf { it != p.defaultBaseUrl } ?: if (isAct) url else "",
                    model = model.takeIf { it != p.defaultModel } ?: if (isAct) model else "",
                    makeActive = isAct,
                )
            }
            credentialStore.setProviderApiKey(p.id, providerKeyDrafts[p.id].orEmpty())
        }
        settingsStore.setGeminiModel(geminiModel)
        settingsStore.setGeminiVoiceName(geminiVoice)
        settingsStore.setLowTokenMode(lowTokenMode)
        settingsStore.setToolScopeMode(toolScope.name)
        settingsStore.setHybridOfflineFirst(hybridOffline)
        settingsStore.setAutoFallbackOffline(autoFallback)
        settingsStore.setGroqWhisperSttEnabled(groqWhisper)
        settingsStore.setSseStreamingEnabled(sseStreamingEnabled)
        settingsStore.setTtsEngineMode(ttsEngineMode.name)
        settingsStore.setGeminiTtsModel(geminiTtsModel)
        settingsStore.setConversationStyle(conversationStyle.name)
        settingsStore.setVendorManifestUrl(manifestUrlDraft)
        credentialStore.setGeminiApiKey(geminiKey)
    }

    fun runSyncAndTest(
        scope: CoroutineScope,
        onTestConnection: suspend (AgentConfig) -> ConnectionTestResult,
    ) {
        if (isTesting) return
        isTesting = true
        testResult = null
        val draftCfg = buildDraftConfig()
        scope.launch {
            val res = onTestConnection(draftCfg)
            testResult = res
            catalogCache.loadSnapshot(VendorCatalogSnapshot.GEMINI_LIVE_KEY)?.let {
                catalogSnapshots[VendorCatalogSnapshot.GEMINI_LIVE_KEY] = it
            }
            OpenAiProviderPreset.entries.forEach { p ->
                catalogCache.loadSnapshot(p.id)?.let { catalogSnapshots[p.id] = it }
            }
            isTesting = false
        }
    }
}

@Composable
fun rememberAiSettingsDraftState(
    settings: ScaleMindSettings,
    settingsStore: ScaleSettingsStore,
    credentialStore: AgentCredentialStore,
    catalogCache: ModelCatalogCache,
): AiSettingsDraftState = remember {
    AiSettingsDraftState(
        initialSettings = settings,
        settingsStore = settingsStore,
        credentialStore = credentialStore,
        catalogCache = catalogCache,
    )
}

/**
 * Structured, conflict-free AI & Voice configuration tab:
 * 1. Live Status Hero Card (LED, mode/model, token meter, session telemetry, error banner)
 * 2. AI Backend Mode Switcher (`Offline` | `Gemini Live` | `Multi-AI`)
 * 3. Mode-Scoped Core Setup (only controls relevant to the selected backend)
 * 4. Unified Voice & Speech Style Card (global Voice/Barge-In controls + Neural/Local TTS)
 * 5. Collapsible Advanced Card (only in Cloud modes: Low-Token, Tool Scope, Fallback, Manifest)
 * 6. Transcript Reset Danger Zone
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiSettingsTab(
    draft: AiSettingsDraftState,
    settings: ScaleMindSettings,
    settingsStore: ScaleSettingsStore,
    credentialStore: AgentCredentialStore,
    catalogCache: ModelCatalogCache,
    agentState: AgentState,
    agentLastError: String?,
    tokenUsage: TokenUsageStats,
    diagnostics: LiveSessionDiagnostics,
    onTestConnection: suspend (AgentConfig) -> ConnectionTestResult,
    onDisconnectAgent: () -> Unit,
    onResetTokenUsage: () -> Unit,
    onReconnectAgent: () -> Unit,
    onClearChat: () -> Unit,
    offlineTtsStatus: TtsAvailabilityStatus = TtsAvailabilityStatus(),
    offlineVoices: List<OfflineVoiceOption> = emptyList(),
    onTestOfflineVoice: () -> Unit = {},
    onRefreshOfflineVoices: () -> Unit = {},
) {
    val colors = LocalSkeuoColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val secureStorageOk = credentialStore.isPersistentSecureStorageAvailable
    val activePreset = draft.activePreset

    var showKeyPlain by remember { mutableStateOf(false) }
    var showAdvancedUrl by remember(draft.selectedPresetId) {
        mutableStateOf(activePreset.defaultBaseUrl.isEmpty() || activePreset.isLocal)
    }
    var showAdvancedCard by remember { mutableStateOf(false) }
    var showFallbackTtsCard by remember { mutableStateOf(false) }
    var isSyncingManifest by remember { mutableStateOf(false) }
    var manifestMessage by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var confirmClearArmed by remember { mutableStateOf(false) }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(diagnostics.isConnected, diagnostics.connectedAtMs) {
        while (diagnostics.isConnected && diagnostics.connectedAtMs > 0L) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    // 1. Hero Card: Active AI Status & Diagnostics
    val statusLedColor = when (agentState) {
        AgentState.IDLE, AgentState.LISTENING, AgentState.SPEAKING -> colors.ledEmeraldActive
        AgentState.THINKING -> colors.accentCyan
        AgentState.ALERT, AgentState.ERROR -> colors.ledCrimsonAlert
        AgentState.DISCONNECTED -> colors.labelEngraved
    }
    val statusText = when (agentState) {
        AgentState.IDLE, AgentState.LISTENING, AgentState.SPEAKING -> stringResource(R.string.ai_state_ready)
        AgentState.THINKING -> stringResource(R.string.ai_state_connecting)
        AgentState.ALERT, AgentState.ERROR -> stringResource(R.string.ai_state_error)
        AgentState.DISCONNECTED -> stringResource(R.string.ai_state_offline)
    }
    val activeSummary = when (AgentBackendType.fromName(settings.aiBackendName)) {
        AgentBackendType.OFFLINE_LOCAL -> stringResource(R.string.ai_mode_offline)
        AgentBackendType.GEMINI_LIVE -> "Gemini Live | ${settings.geminiModel}"
        AgentBackendType.OPENAI_COMPAT -> {
            val savedPreset = OpenAiProviderPreset.fromId(settings.openAiPresetId)
            val savedModel = OpenAiProviderPreset.resolveModel(savedPreset, settings.presetModel(savedPreset.id, savedPreset.defaultModel))
            "${savedPreset.displayName} | ${savedModel.ifBlank { "-" }}"
        }
    }

    SkeuoSectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                SkeuoLedDot(
                    color = statusLedColor,
                    active = agentState != AgentState.DISCONNECTED,
                    size = 10.dp,
                )
                Column {
                    Text(
                        text = stringResource(R.string.ai_status_title),
                        style = SkeuoTypography.microLabel,
                        color = colors.labelEngraved,
                    )
                    Text(
                        text = "$statusText | $activeSummary",
                        style = SkeuoTypography.body.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
                        color = colors.lcdDigitPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (agentState != AgentState.DISCONNECTED) {
                TextButton(onClick = onDisconnectAgent) {
                    Text(
                        text = stringResource(R.string.ai_status_disconnect),
                        style = SkeuoTypography.microLabel,
                        color = colors.crimsonText,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(
                    R.string.ai_status_usage,
                    tokenUsage.requestCount,
                    tokenUsage.totalTokens,
                    tokenUsage.offlineSavedCount,
                ),
                style = SkeuoTypography.microLabel,
                color = colors.cyanText,
            )
            Row {
                if (diagnostics.isConnected || diagnostics.lastErrorKind != AgentErrorKind.NONE) {
                    TextButton(onClick = { draft.showLiveInfoSheet = true }) {
                        Text(
                            text = stringResource(R.string.ai_live_info_btn),
                            style = SkeuoTypography.microLabel,
                            color = colors.emeraldText,
                        )
                    }
                }
                TextButton(onClick = onResetTokenUsage) {
                    Text(
                        text = stringResource(R.string.ai_status_reset_usage),
                        style = SkeuoTypography.microLabel,
                        color = colors.labelEngraved,
                    )
                }
            }
        }
        if (diagnostics.isConnected && diagnostics.backendType == AgentBackendType.GEMINI_LIVE) {
            val uptime = if (diagnostics.connectedAtMs > 0L) {
                formatDurationMmSs(((nowMs - diagnostics.connectedAtMs) / 1000L).coerceAtLeast(0L))
            } else {
                "00:00"
            }
            val idleSec = if (diagnostics.lastActivityAtMs > 0L) {
                (120L - ((nowMs - diagnostics.lastActivityAtMs) / 1000L).coerceAtLeast(0L)).coerceAtLeast(0L)
            } else {
                null
            }
            val rttPart = if (diagnostics.lastLatencyMs > 0L) " | ${diagnostics.lastLatencyMs} ms" else ""
            val idlePart = idleSec?.let { " | Idle ${formatDurationMmSs(it)}" }.orEmpty()
            Text(
                text = "Live $uptime | Turns ${diagnostics.turnCount} | Tools ${diagnostics.toolCallCount} (${diagnostics.activeToolCount}/${diagnostics.totalToolCount})$rttPart$idlePart",
                style = SkeuoTypography.microLabel,
                color = if ((idleSec != null && idleSec < 30L) || !diagnostics.goAwayTimeLeft.isNullOrBlank()) colors.amberText else colors.labelEngraved,
            )
            if (!diagnostics.goAwayTimeLeft.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.ai_live_goaway_fmt, diagnostics.goAwayTimeLeft!!),
                    style = SkeuoTypography.microLabel,
                    color = colors.amberText,
                )
            }
        }
        if (!agentLastError.isNullOrBlank()) {
            Text(
                text = agentLastError,
                style = SkeuoTypography.microLabel,
                color = colors.crimsonText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    // 2. Backend Mode Switcher
    SkeuoSectionCard {
        Text(
            text = stringResource(R.string.settings_ai_section),
            style = SkeuoTypography.microLabel,
            color = colors.cyanText,
        )
        Spacer(Modifier.height(6.dp))
        val modes = listOf(
            AgentBackendType.OFFLINE_LOCAL,
            AgentBackendType.GEMINI_LIVE,
            AgentBackendType.OPENAI_COMPAT,
        )
        SkeuoSegmentedBar(
            items = listOf(
                stringResource(R.string.ai_mode_offline),
                stringResource(R.string.ai_mode_gemini),
                stringResource(R.string.ai_mode_multi),
            ),
            selectedIndex = modes.indexOf(draft.selectedBackend).coerceAtLeast(0),
            onSelect = { idx ->
                draft.selectedBackend = modes[idx]
                draft.testResult = null
            },
        )
    }

    // 3. Mode-Scoped Core Setup
    when (draft.selectedBackend) {
        AgentBackendType.OFFLINE_LOCAL -> {
            SkeuoSectionCard {
                Text(
                    text = stringResource(R.string.ai_offline_card_title),
                    style = SkeuoTypography.cardTitle.copy(fontSize = 14.sp),
                    color = colors.emeraldText,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.ai_offline_card_desc),
                    style = SkeuoTypography.body.copy(fontSize = 13.sp),
                    color = colors.labelEngraved,
                )
            }
        }

        AgentBackendType.GEMINI_LIVE -> {
            val liveSnap = draft.catalogSnapshots[VendorCatalogSnapshot.GEMINI_LIVE_KEY]
            val liveCount = liveSnap?.liveModels()?.size ?: 0
            val effLiveKey = draft.effectiveGeminiKeyDraft()
            val reusedFromRest = draft.geminiKey.trim().isEmpty() && effLiveKey.isNotEmpty()
            SkeuoSectionCard {
                OutlinedTextField(
                    value = draft.geminiKey,
                    onValueChange = {
                        draft.geminiKey = it
                        draft.testResult = null
                    },
                    label = { Text(stringResource(R.string.settings_gemini_key)) },
                    visualTransformation = if (showKeyPlain) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { showKeyPlain = !showKeyPlain }) {
                            Text(
                                stringResource(if (showKeyPlain) R.string.ai_hide_key else R.string.ai_show_key),
                                style = SkeuoTypography.microLabel,
                                color = colors.cyanText,
                            )
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                KeyStatusLine(
                    hasKey = effLiveKey.isNotEmpty(),
                    secureStorageOk = secureStorageOk,
                    reusedHint = reusedFromRest,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SkeuoChip(
                        label = stringResource(R.string.ai_btn_sync_gemini),
                        icon = SkeuoIcons.Reset,
                        accentColor = colors.accentCyan,
                        onClick = { if (!draft.isTesting) draft.runSyncAndTest(scope, onTestConnection) },
                    )
                    SkeuoChip(
                        label = if (liveCount > 0) stringResource(R.string.ai_btn_pick_models, liveCount) else stringResource(R.string.ai_btn_pick_models_empty),
                        selected = liveCount > 0,
                        accentColor = colors.ledEmeraldActive,
                        onClick = {
                            if (liveCount > 0) draft.showModelPicker = true
                            else if (!draft.isTesting) draft.runSyncAndTest(scope, onTestConnection)
                        },
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.ai_gemini_model_preset), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    GeminiLiveProtocolCodec.PRESET_MODELS.forEach { preset ->
                        SkeuoChip(
                            label = preset,
                            selected = !draft.showGeminiCustomModel && draft.geminiModel == preset,
                            accentColor = colors.accentCyan,
                            onClick = {
                                draft.showGeminiCustomModel = false
                                draft.geminiModel = preset
                                draft.testResult = null
                            },
                        )
                    }
                    SkeuoChip(
                        label = "Custom",
                        selected = draft.showGeminiCustomModel,
                        accentColor = colors.accentCyan,
                        onClick = { draft.showGeminiCustomModel = true },
                    )
                }
                if (draft.showGeminiCustomModel) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = draft.geminiModel,
                        onValueChange = {
                            draft.geminiModel = it
                            draft.testResult = null
                        },
                        label = { Text(stringResource(R.string.ai_gemini_custom_model)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.ai_gemini_voice_preset), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    GeminiLiveProtocolCodec.PRESET_VOICES.forEach { v ->
                        SkeuoChip(
                            label = v,
                            selected = draft.geminiVoice == v,
                            accentColor = colors.ledEmeraldActive,
                            onClick = { draft.geminiVoice = v },
                        )
                    }
                }
            }
        }

        AgentBackendType.OPENAI_COMPAT -> {
            val activeSnap = draft.catalogSnapshots[activePreset.id]
            val availableChatCount = activeSnap?.chatModels()?.size ?: 0
            SkeuoSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.ai_provider_label),
                        style = SkeuoTypography.microLabel,
                        color = colors.labelEngraved,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { draft.showProviderImport = true }) {
                        Text(
                            text = stringResource(R.string.ai_provider_import_btn),
                            style = SkeuoTypography.microLabel,
                            color = colors.emeraldText,
                        )
                    }
                    TextButton(onClick = { draft.showProviderDirectory = true }) {
                        Text(
                            text = stringResource(R.string.ai_provider_directory_btn, OpenAiProviderPreset.entries.size),
                            style = SkeuoTypography.microLabel,
                            color = colors.cyanText,
                        )
                    }
                }
                val visibleQuickPresets = remember(activePreset) {
                    if (activePreset in OpenAiProviderPreset.QUICK_PINNED) {
                        OpenAiProviderPreset.QUICK_PINNED
                    } else {
                        OpenAiProviderPreset.QUICK_PINNED + activePreset
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    visibleQuickPresets.forEach { preset ->
                        val tierTag = when {
                            preset.isLocal -> stringResource(R.string.ai_provider_badge_local)
                            preset.isFreeTier -> stringResource(R.string.ai_provider_badge_free)
                            preset == OpenAiProviderPreset.CUSTOM -> ""
                            else -> stringResource(R.string.ai_provider_badge_paid)
                        }
                        val chipLabel = if (tierTag.isNotEmpty()) "${preset.displayName} ($tierTag)" else preset.displayName
                        SkeuoChip(
                            label = chipLabel,
                            selected = activePreset == preset,
                            accentColor = if (preset.isFreeTier) colors.ledEmeraldActive else colors.accentCyan,
                            onClick = {
                                draft.selectedPresetId = preset.id
                                draft.testResult = null
                            },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))

                val curKey = draft.providerKeyDrafts[activePreset.id].orEmpty()
                val curUrl = draft.providerUrlDrafts[activePreset.id].orEmpty()
                val curModel = draft.providerModelDrafts[activePreset.id].orEmpty()
                val reusingGeminiKey = activePreset == OpenAiProviderPreset.GEMINI_REST &&
                    curKey.trim().isEmpty() &&
                    draft.geminiKey.trim().isNotEmpty()

                if (activePreset != OpenAiProviderPreset.OLLAMA && activePreset != OpenAiProviderPreset.LM_STUDIO) {
                    OutlinedTextField(
                        value = curKey,
                        onValueChange = {
                            draft.providerKeyDrafts[activePreset.id] = it
                            draft.testResult = null
                        },
                        label = {
                            Text(
                                if (activePreset.apiKeyRequired) {
                                    stringResource(R.string.ai_provider_api_key, activePreset.displayName)
                                } else {
                                    stringResource(R.string.ai_provider_key_optional)
                                },
                            )
                        },
                        visualTransformation = if (showKeyPlain) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = { showKeyPlain = !showKeyPlain }) {
                                Text(
                                    stringResource(if (showKeyPlain) R.string.ai_hide_key else R.string.ai_show_key),
                                    style = SkeuoTypography.microLabel,
                                    color = colors.cyanText,
                                )
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(4.dp))
                    KeyStatusLine(
                        hasKey = curKey.trim().isNotEmpty() || reusingGeminiKey,
                        secureStorageOk = secureStorageOk,
                        reusedHint = reusingGeminiKey,
                    )
                    Spacer(Modifier.height(6.dp))
                }

                OutlinedTextField(
                    value = curModel,
                    onValueChange = {
                        draft.providerModelDrafts[activePreset.id] = it
                        draft.testResult = null
                    },
                    label = { Text(stringResource(R.string.ai_provider_model)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SkeuoChip(
                        label = if (availableChatCount > 0) {
                            stringResource(R.string.ai_btn_pick_models, availableChatCount)
                        } else {
                            stringResource(R.string.ai_btn_pick_models_empty)
                        },
                        selected = availableChatCount > 0,
                        accentColor = colors.ledEmeraldActive,
                        onClick = {
                            if (availableChatCount > 0) draft.showModelPicker = true
                            else if (!draft.isTesting) draft.runSyncAndTest(scope, onTestConnection)
                        },
                    )
                    TextButton(onClick = { showAdvancedUrl = !showAdvancedUrl }) {
                        Text(
                            stringResource(if (showAdvancedUrl) R.string.ai_advanced_hide else R.string.ai_advanced_show),
                            style = SkeuoTypography.microLabel,
                            color = colors.cyanText,
                        )
                    }
                }

                if (draft.testResult?.selectedModelFound == false) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.ai_model_missing_warning),
                        style = SkeuoTypography.microLabel,
                        color = colors.amberText,
                    )
                }

                if (activeSnap != null && activeSnap.syncedAtMs > 0L && availableChatCount > 0) {
                    Text(
                        text = stringResource(
                            R.string.ai_picker_synced_fmt,
                            formatRelativeAge(activeSnap.syncedAtMs, DynamicLocaleManager.isIndonesian()),
                            availableChatCount,
                        ),
                        style = SkeuoTypography.microLabel,
                        color = colors.labelEngraved,
                    )
                }

                if (showAdvancedUrl) {
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(
                        value = curUrl,
                        onValueChange = {
                            draft.providerUrlDrafts[activePreset.id] = it
                            draft.testResult = null
                        },
                        label = { Text(stringResource(R.string.ai_provider_base_url)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (OpenAiProviderPreset.isCleartextLanUrl(curUrl)) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.ai_cleartext_warning),
                        style = SkeuoTypography.microLabel,
                        color = colors.amberText,
                    )
                }

                Spacer(Modifier.height(4.dp))
                AiToggleRow(stringResource(R.string.ai_voice_sse_toggle), draft.sseStreamingEnabled) {
                    draft.sseStreamingEnabled = it
                }

                val hasGroqKey = draft.providerKeyDrafts[OpenAiProviderPreset.GROQ.id].orEmpty().trim().isNotEmpty()
                if (activePreset == OpenAiProviderPreset.GROQ || hasGroqKey) {
                    AiToggleRow(stringResource(R.string.ai_whisper_toggle), draft.groqWhisper) {
                        draft.groqWhisper = it
                    }
                    Text(
                        text = stringResource(R.string.ai_whisper_hint),
                        style = SkeuoTypography.microLabel,
                        color = colors.labelEngraved,
                    )
                }
            }
        }
    }

    // 4. Unified Voice & Conversation Style Card (single source of truth for Voice Output + Barge-In)
    val effectiveGeminiKey = draft.effectiveGeminiKeyDraft()
    val geminiKeyFromRestOnly = draft.geminiKey.trim().isEmpty() && effectiveGeminiKey.isNotEmpty()
    SkeuoSectionCard {
        Text(
            text = stringResource(R.string.ai_voice_section),
            style = SkeuoTypography.microLabel,
            color = colors.emeraldText,
        )
        Spacer(Modifier.height(4.dp))
        AiToggleRow(stringResource(R.string.settings_tts), settings.aiTtsReadoutEnabled) {
            settingsStore.setAiTtsReadoutEnabled(it)
        }
        AiToggleRow(stringResource(R.string.settings_barge_in), settings.aiBargeInEnabled) {
            settingsStore.setAiBargeInEnabled(it)
        }

        if (!settings.aiTtsReadoutEnabled) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.ai_voice_muted_hint),
                style = SkeuoTypography.microLabel,
                color = colors.amberText,
            )
        } else {
            when (draft.selectedBackend) {
                AgentBackendType.OFFLINE_LOCAL -> {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.ai_voice_offline_note),
                        style = SkeuoTypography.microLabel,
                        color = colors.labelEngraved,
                    )
                    OfflineTtsSettingsSection(
                        settings = settings,
                        settingsStore = settingsStore,
                        offlineTtsStatus = offlineTtsStatus,
                        offlineVoices = offlineVoices,
                        onTestOfflineVoice = onTestOfflineVoice,
                        onRefreshOfflineVoices = onRefreshOfflineVoices,
                    )
                }

                AgentBackendType.GEMINI_LIVE -> {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.ai_voice_gemini_live_note),
                        style = SkeuoTypography.microLabel,
                        color = colors.labelEngraved,
                    )
                    if (draft.ttsEngineMode == TtsEngineMode.LOCAL_ANDROID) {
                        OfflineTtsSettingsSection(
                            settings = settings,
                            settingsStore = settingsStore,
                            offlineTtsStatus = offlineTtsStatus,
                            offlineVoices = offlineVoices,
                            onTestOfflineVoice = onTestOfflineVoice,
                            onRefreshOfflineVoices = onRefreshOfflineVoices,
                        )
                    } else if (draft.ttsEngineMode == TtsEngineMode.AUTO_NEURAL) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showFallbackTtsCard = !showFallbackTtsCard },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.offline_tts_fallback_title),
                                style = SkeuoTypography.microLabel,
                                color = colors.cyanText,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = stringResource(if (showFallbackTtsCard) R.string.ai_hide_key else R.string.ai_show_key),
                                style = SkeuoTypography.microLabel,
                                color = colors.cyanText,
                            )
                        }
                        AnimatedVisibility(visible = showFallbackTtsCard) {
                            OfflineTtsSettingsSection(
                                settings = settings,
                                settingsStore = settingsStore,
                                offlineTtsStatus = offlineTtsStatus,
                                offlineVoices = offlineVoices,
                                onTestOfflineVoice = onTestOfflineVoice,
                                onRefreshOfflineVoices = onRefreshOfflineVoices,
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    ConversationStyleSelector(
                        selected = draft.conversationStyle,
                        onSelect = { draft.conversationStyle = it },
                    )
                }

                AgentBackendType.OPENAI_COMPAT -> {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.ai_voice_engine_label),
                        style = SkeuoTypography.microLabel,
                        color = colors.labelEngraved,
                    )
                    Spacer(Modifier.height(4.dp))
                    val engineModes = listOf(
                        TtsEngineMode.AUTO_NEURAL,
                        TtsEngineMode.GEMINI_NEURAL,
                        TtsEngineMode.LOCAL_ANDROID,
                    )
                    SkeuoSegmentedBar(
                        items = listOf(
                            stringResource(R.string.ai_voice_engine_auto),
                            stringResource(R.string.ai_voice_engine_neural),
                            stringResource(R.string.ai_voice_engine_local),
                        ),
                        selectedIndex = engineModes.indexOf(draft.ttsEngineMode).coerceAtLeast(0),
                        onSelect = { draft.ttsEngineMode = engineModes[it] },
                    )
                    if (draft.ttsEngineMode != TtsEngineMode.LOCAL_ANDROID) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.ai_voice_tts_model_label),
                            style = SkeuoTypography.microLabel,
                            color = colors.labelEngraved,
                        )
                        Spacer(Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            GeminiNeuralTtsClient.PRESET_TTS_MODELS.forEach { m ->
                                SkeuoChip(
                                    label = m,
                                    selected = draft.geminiTtsModel == m,
                                    accentColor = colors.accentCyan,
                                    onClick = { draft.geminiTtsModel = m },
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.ai_gemini_voice_preset),
                            style = SkeuoTypography.microLabel,
                            color = colors.labelEngraved,
                        )
                        Spacer(Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            GeminiLiveProtocolCodec.PRESET_VOICES.forEach { v ->
                                SkeuoChip(
                                    label = v,
                                    selected = draft.geminiVoice == v,
                                    accentColor = colors.ledEmeraldActive,
                                    onClick = { draft.geminiVoice = v },
                                )
                            }
                        }
                        if (geminiKeyFromRestOnly) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.ai_voice_gemini_key_reused_note),
                                style = SkeuoTypography.microLabel,
                                color = colors.emeraldText,
                            )
                        } else if (effectiveGeminiKey.isEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.ai_voice_neural_need_gemini_key),
                                style = SkeuoTypography.microLabel,
                                color = colors.amberText,
                            )
                            Spacer(Modifier.height(4.dp))
                            OutlinedTextField(
                                value = draft.geminiKey,
                                onValueChange = { draft.geminiKey = it },
                                label = { Text(stringResource(R.string.settings_gemini_key)) },
                                visualTransformation = if (showKeyPlain) VisualTransformation.None else PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    if (draft.ttsEngineMode == TtsEngineMode.LOCAL_ANDROID) {
                        OfflineTtsSettingsSection(
                            settings = settings,
                            settingsStore = settingsStore,
                            offlineTtsStatus = offlineTtsStatus,
                            offlineVoices = offlineVoices,
                            onTestOfflineVoice = onTestOfflineVoice,
                            onRefreshOfflineVoices = onRefreshOfflineVoices,
                        )
                    } else if (draft.ttsEngineMode == TtsEngineMode.AUTO_NEURAL) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showFallbackTtsCard = !showFallbackTtsCard },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.offline_tts_fallback_title),
                                style = SkeuoTypography.microLabel,
                                color = colors.cyanText,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = stringResource(if (showFallbackTtsCard) R.string.ai_hide_key else R.string.ai_show_key),
                                style = SkeuoTypography.microLabel,
                                color = colors.cyanText,
                            )
                        }
                        AnimatedVisibility(visible = showFallbackTtsCard) {
                            OfflineTtsSettingsSection(
                                settings = settings,
                                settingsStore = settingsStore,
                                offlineTtsStatus = offlineTtsStatus,
                                offlineVoices = offlineVoices,
                                onTestOfflineVoice = onTestOfflineVoice,
                                onRefreshOfflineVoices = onRefreshOfflineVoices,
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    ConversationStyleSelector(
                        selected = draft.conversationStyle,
                        onSelect = { draft.conversationStyle = it },
                    )
                }
            }
        }
    }

    // 5. Collapsible Advanced Card (only for Cloud modes; zero dead controls for Offline)
    if (draft.selectedBackend != AgentBackendType.OFFLINE_LOCAL) {
        val onLbl = stringResource(R.string.ai_adv_on)
        val offLbl = stringResource(R.string.ai_adv_off)
        val scopeLbl = when (draft.toolScope) {
            ToolScopeMode.CORE -> stringResource(R.string.ai_scope_core)
            ToolScopeMode.CONTEXTUAL -> stringResource(R.string.ai_scope_contextual)
            ToolScopeMode.ALL -> stringResource(R.string.ai_scope_all)
        }
        SkeuoSectionCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showAdvancedCard = !showAdvancedCard },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ai_adv_section_title),
                        style = SkeuoTypography.microLabel,
                        color = colors.cyanText,
                    )
                    if (!showAdvancedCard) {
                        Text(
                            text = stringResource(
                                R.string.ai_adv_summary_fmt,
                                if (draft.lowTokenMode) onLbl else offLbl,
                                scopeLbl,
                                if (draft.hybridOffline) onLbl else offLbl,
                            ),
                            style = SkeuoTypography.microLabel,
                            color = colors.labelEngraved,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = stringResource(if (showAdvancedCard) R.string.ai_hide_key else R.string.ai_show_key),
                    style = SkeuoTypography.microLabel,
                    color = colors.cyanText,
                )
            }

            AnimatedVisibility(visible = showAdvancedCard) {
                Column {
                    Spacer(Modifier.height(6.dp))
                    AiToggleRow(stringResource(R.string.ai_opt_low_token), draft.lowTokenMode) {
                        draft.lowTokenMode = it
                    }
                    Text(
                        text = stringResource(R.string.ai_opt_low_token_hint),
                        style = SkeuoTypography.microLabel,
                        color = colors.labelEngraved,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.ai_opt_tool_scope),
                        style = SkeuoTypography.microLabel,
                        color = colors.labelEngraved,
                    )
                    Spacer(Modifier.height(4.dp))
                    val scopes = listOf(ToolScopeMode.CORE, ToolScopeMode.CONTEXTUAL, ToolScopeMode.ALL)
                    SkeuoSegmentedBar(
                        items = listOf(
                            stringResource(R.string.ai_scope_core),
                            stringResource(R.string.ai_scope_contextual),
                            stringResource(R.string.ai_scope_all),
                        ),
                        selectedIndex = scopes.indexOf(draft.toolScope).coerceAtLeast(0),
                        onSelect = { draft.toolScope = scopes[it] },
                    )
                    Spacer(Modifier.height(6.dp))
                    AiToggleRow(stringResource(R.string.ai_opt_hybrid_offline), draft.hybridOffline) {
                        draft.hybridOffline = it
                    }
                    AiToggleRow(stringResource(R.string.ai_opt_auto_fallback), draft.autoFallback) {
                        draft.autoFallback = it
                    }

                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.ai_manifest_section),
                        style = SkeuoTypography.microLabel,
                        color = colors.labelEngraved,
                    )
                    val m = draft.activeManifest
                    Text(
                        text = if (m != null) {
                            stringResource(R.string.ai_manifest_status_fmt, m.version, m.updatedAt.ifBlank { "-" })
                        } else {
                            stringResource(R.string.ai_manifest_status_none)
                        },
                        style = SkeuoTypography.microLabel,
                        color = if (m != null) colors.emeraldText else colors.labelEngraved,
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = draft.manifestUrlDraft,
                        onValueChange = {
                            draft.manifestUrlDraft = it
                            manifestMessage = null
                        },
                        label = { Text(stringResource(R.string.ai_manifest_url_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        SkeuoTactileButton(
                            label = stringResource(R.string.ai_manifest_copy_template),
                            icon = SkeuoIcons.Copy,
                            height = 36.dp,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("scalemind_vendor_manifest.json", VendorManifestClient.sampleTemplateJson()))
                                Toast.makeText(context, context.getString(R.string.ai_manifest_template_copied), Toast.LENGTH_SHORT).show()
                            },
                        )
                        SkeuoTactileButton(
                            label = stringResource(if (isSyncingManifest) R.string.ai_btn_testing else R.string.ai_manifest_sync_btn),
                            icon = SkeuoIcons.Reset,
                            enabled = !isSyncingManifest,
                            accentColor = colors.accentCyan,
                            height = 36.dp,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                isSyncingManifest = true
                                manifestMessage = null
                                val targetUrl = draft.manifestUrlDraft.trim()
                                scope.launch {
                                    val res = VendorManifestClient.fetchManifest(targetUrl)
                                    res.onSuccess { mf ->
                                        catalogCache.saveManifest(mf)
                                        settingsStore.setVendorManifestUrl(targetUrl)
                                        draft.activeManifest = mf
                                        manifestMessage = true to "Manifest v${mf.version} (${mf.entries.size} entries)"
                                    }.onFailure { err ->
                                        manifestMessage = false to (err.message ?: "Manifest sync failed")
                                    }
                                    isSyncingManifest = false
                                }
                            },
                        )
                    }
                    manifestMessage?.let { (ok, msg) ->
                        Spacer(Modifier.height(4.dp))
                        Text(msg, style = SkeuoTypography.microLabel, color = if (ok) colors.emeraldText else colors.crimsonText)
                    }
                }
            }
        }
    }

    // 6. Transcript Danger / Reset Zone
    SkeuoSectionCard {
        Text(
            text = stringResource(R.string.ai_danger_section),
            style = SkeuoTypography.microLabel,
            color = colors.crimsonText,
        )
        Spacer(Modifier.height(6.dp))
        SkeuoTactileButton(
            label = stringResource(if (confirmClearArmed) R.string.ai_clear_chat_confirm else R.string.settings_clear_chat),
            icon = SkeuoIcons.Trash,
            onClick = {
                if (confirmClearArmed) {
                    confirmClearArmed = false
                    onClearChat()
                } else {
                    confirmClearArmed = true
                }
            },
            isDestructive = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (draft.showModelPicker) {
        val isLive = draft.selectedBackend == AgentBackendType.GEMINI_LIVE
        val snap = if (isLive) draft.catalogSnapshots[VendorCatalogSnapshot.GEMINI_LIVE_KEY] else draft.catalogSnapshots[activePreset.id]
        ModelPickerSheet(
            providerTitle = if (isLive) "Gemini Live" else activePreset.displayName,
            snapshot = snap,
            selectedModelId = if (isLive) draft.geminiModel else draft.providerModelDrafts[activePreset.id].orEmpty(),
            liveOnly = isLive,
            isRefreshing = draft.isTesting,
            onRefresh = { draft.runSyncAndTest(scope, onTestConnection) },
            onSelectModel = { chosen ->
                if (isLive) {
                    draft.geminiModel = chosen.id
                    draft.showGeminiCustomModel = chosen.id !in GeminiLiveProtocolCodec.PRESET_MODELS
                } else {
                    draft.providerModelDrafts[activePreset.id] = chosen.id
                }
                draft.testResult = draft.testResult?.copy(selectedModelFound = true)
            },
            onDismiss = { draft.showModelPicker = false },
        )
    }

    if (draft.showProviderDirectory) {
        ProviderDirectorySheet(
            activePreset = activePreset,
            hasSavedKey = { preset ->
                draft.effectiveProviderKeyDraft(preset).isNotEmpty()
            },
            onSelectPreset = { chosen ->
                draft.selectedPresetId = chosen.id
                draft.testResult = null
            },
            onDismiss = { draft.showProviderDirectory = false },
        )
    }

    if (draft.showProviderImport) {
        ProviderImportDialog(
            onApply = { importedItems, reuseGemini ->
                importedItems.forEach { item ->
                    if (item.baseUrl.isNotBlank()) {
                        draft.providerUrlDrafts[item.preset.id] = item.baseUrl
                    }
                    if (item.model.isNotBlank()) {
                        draft.providerModelDrafts[item.preset.id] = item.model
                    }
                    if (item.apiKey.isNotBlank()) {
                        draft.providerKeyDrafts[item.preset.id] = item.apiKey
                    }
                }
                if (reuseGemini) {
                    val geminiCand = importedItems.firstNotNullOfOrNull { it.geminiKeyCandidate }
                    if (!geminiCand.isNullOrBlank()) {
                        draft.geminiKey = geminiCand
                    }
                }
                importedItems.firstOrNull()?.let { first ->
                    draft.selectedBackend = AgentBackendType.OPENAI_COMPAT
                    draft.selectedPresetId = first.preset.id
                }
                draft.testResult = null
                Toast.makeText(
                    context,
                    context.getString(R.string.ai_provider_applied_toast, importedItems.size),
                    Toast.LENGTH_SHORT,
                ).show()
            },
            buildSafeExportJson = {
                val entries = OpenAiProviderPreset.entries.map { p ->
                    Triple(
                        p.id,
                        draft.providerUrlDrafts[p.id].orEmpty(),
                        draft.providerModelDrafts[p.id].orEmpty(),
                    )
                }
                ProviderConfigImporter.exportSafeJson(entries)
            },
            onDismiss = { draft.showProviderImport = false },
        )
    }

    if (draft.showLiveInfoSheet) {
        GeminiLiveInfoSheet(
            agentState = agentState,
            diagnostics = diagnostics,
            tokenUsage = tokenUsage,
            onReconnect = {
                draft.persistAll()
                onReconnectAgent()
            },
            onDismiss = { draft.showLiveInfoSheet = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OfflineTtsSettingsSection(
    settings: ScaleMindSettings,
    settingsStore: ScaleSettingsStore,
    offlineTtsStatus: TtsAvailabilityStatus,
    offlineVoices: List<OfflineVoiceOption>,
    onTestOfflineVoice: () -> Unit,
    onRefreshOfflineVoices: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    val context = LocalContext.current
    val isIdLang = DynamicLocaleManager.isIndonesian()
    val selectedVoiceName = if (isIdLang) settings.offlineTtsVoiceId else settings.offlineTtsVoiceEn

    Spacer(Modifier.height(6.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            offlineTtsStatus.missingLanguageData -> {
                Text(
                    text = stringResource(R.string.offline_tts_missing_data),
                    style = SkeuoTypography.microLabel,
                    color = colors.amberText,
                    modifier = Modifier.weight(1f),
                )
            }
            offlineTtsStatus.activeVoiceName.isNotBlank() -> {
                Text(
                    text = stringResource(
                        R.string.offline_tts_active_fmt,
                        offlineTtsStatus.activeVoiceName,
                        offlineTtsStatus.offlineVoiceCount,
                    ),
                    style = SkeuoTypography.microLabel,
                    color = colors.emeraldText,
                    modifier = Modifier.weight(1f),
                )
            }
            else -> Spacer(Modifier.weight(1f))
        }
        TextButton(onClick = onRefreshOfflineVoices) {
            Text(
                text = stringResource(R.string.offline_tts_refresh),
                style = SkeuoTypography.microLabel,
                color = colors.cyanText,
            )
        }
    }
    if (offlineVoices.isNotEmpty()) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SkeuoChip(
                label = stringResource(R.string.offline_tts_voice_auto),
                selected = selectedVoiceName.isBlank(),
                accentColor = colors.ledEmeraldActive,
                onClick = {
                    if (isIdLang) settingsStore.setOfflineTtsVoiceId("") else settingsStore.setOfflineTtsVoiceEn("")
                },
            )
            offlineVoices.take(8).forEach { voice ->
                SkeuoChip(
                    label = voice.displayName,
                    selected = selectedVoiceName.equals(voice.name, ignoreCase = true),
                    accentColor = colors.accentCyan,
                    onClick = {
                        if (isIdLang) settingsStore.setOfflineTtsVoiceId(voice.name) else settingsStore.setOfflineTtsVoiceEn(voice.name)
                    },
                )
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Text(
        text = stringResource(R.string.offline_tts_rate_fmt, settings.offlineTtsRate),
        style = SkeuoTypography.microLabel,
        color = colors.labelEngraved,
    )
    Slider(
        value = settings.offlineTtsRate,
        onValueChange = { settingsStore.setOfflineTtsRate(it) },
        valueRange = 0.75f..1.35f,
    )
    Text(
        text = stringResource(R.string.offline_tts_pitch_fmt, settings.offlineTtsPitch),
        style = SkeuoTypography.microLabel,
        color = colors.labelEngraved,
    )
    Slider(
        value = settings.offlineTtsPitch,
        onValueChange = { settingsStore.setOfflineTtsPitch(it) },
        valueRange = 0.85f..1.25f,
    )
    AiToggleRow(stringResource(R.string.offline_tts_emotion_prosody), settings.offlineTtsEmotionProsody) {
        settingsStore.setOfflineTtsEmotionProsody(it)
    }
    Spacer(Modifier.height(6.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SkeuoTactileButton(
            label = stringResource(R.string.offline_tts_btn_test),
            icon = SkeuoIcons.Play,
            selected = true,
            accentColor = colors.ledEmeraldActive,
            height = 38.dp,
            onClick = onTestOfflineVoice,
            modifier = Modifier.weight(1f),
        )
        if (offlineTtsStatus.missingLanguageData || offlineVoices.isEmpty()) {
            SkeuoTactileButton(
                label = stringResource(R.string.offline_tts_btn_download),
                icon = SkeuoIcons.Save,
                accentColor = colors.accentCyan,
                height = 38.dp,
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ConversationStyleSelector(
    selected: ConversationStyle,
    onSelect: (ConversationStyle) -> Unit,
) {
    val colors = LocalSkeuoColors.current
    Text(
        text = stringResource(R.string.ai_voice_style_label),
        style = SkeuoTypography.microLabel,
        color = colors.labelEngraved,
    )
    Spacer(Modifier.height(4.dp))
    val styles = listOf(ConversationStyle.NATURAL, ConversationStyle.CONCISE)
    SkeuoSegmentedBar(
        items = listOf(
            stringResource(R.string.ai_voice_style_natural),
            stringResource(R.string.ai_voice_style_concise),
        ),
        selectedIndex = styles.indexOf(selected).coerceAtLeast(0),
        onSelect = { onSelect(styles[it]) },
    )
}

@Composable
private fun KeyStatusLine(
    hasKey: Boolean,
    secureStorageOk: Boolean,
    reusedHint: Boolean,
) {
    val colors = LocalSkeuoColors.current
    val text = when {
        reusedHint -> stringResource(R.string.settings_key_status_reused)
        hasKey && secureStorageOk -> stringResource(R.string.settings_key_status_saved)
        hasKey -> stringResource(R.string.settings_key_status_memory)
        else -> stringResource(R.string.settings_key_status_empty)
    }
    Text(
        text = text,
        style = SkeuoTypography.microLabel,
        color = if (hasKey) colors.emeraldText else colors.amberText,
    )
}

@Composable
private fun AiToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val colors = LocalSkeuoColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = SkeuoTypography.body.copy(fontSize = 13.sp),
            color = colors.lcdDigitPrimary,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
