package com.scalemind.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ai.backend.GeminiLiveProtocolCodec
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentConfig
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.ConnectionTestResult
import com.scalemind.core.ai.contract.OpenAiProviderPreset
import com.scalemind.core.ai.contract.TokenUsageStats
import com.scalemind.core.ai.contract.ToolScopeMode
import com.scalemind.core.ai.security.AgentCredentialStore
import com.scalemind.core.scalelink.protocol.ScaleCommand
import com.scalemind.core.ui.components.SkeuoChip
import com.scalemind.core.ui.components.SkeuoLedDot
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoSegmentedBar
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.i18n.DynamicLocaleManager
import com.scalemind.core.ui.settings.ScaleMindSettings
import com.scalemind.core.ui.settings.ScaleSettingsStore
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import kotlinx.coroutines.launch

/**
 * Clean, user-friendly AI configuration tab using progressive disclosure:
 * - Leading Live Status Card (state LED, active provider/model, session token meter)
 * - Mode Switcher: Offline | Gemini Live | Multi-AI (OpenAI-Compatible)
 * - Contextual provider panel (only relevant fields visible, per-provider encrypted keys)
 * - Low-Token & Reliability controls + inline Test Connection + atomic Save & Connect
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiSettingsTab(
    settings: ScaleMindSettings,
    settingsStore: ScaleSettingsStore,
    credentialStore: AgentCredentialStore,
    agentState: AgentState,
    agentLastError: String?,
    tokenUsage: TokenUsageStats,
    onTestConnection: suspend (AgentConfig) -> ConnectionTestResult,
    onDisconnectAgent: () -> Unit,
    onResetTokenUsage: () -> Unit,
    onReconnectAgent: () -> Unit,
    onSendScaleCommand: (ScaleCommand) -> Unit,
    onClearChat: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    val scope = rememberCoroutineScope()
    val secureStorageOk = credentialStore.isPersistentSecureStorageAvailable

    var selectedBackend by remember(settings.aiBackendName) {
        mutableStateOf(AgentBackendType.fromName(settings.aiBackendName))
    }
    var selectedPresetId by remember(settings.openAiPresetId) {
        mutableStateOf(OpenAiProviderPreset.fromId(settings.openAiPresetId).id)
    }
    val activePreset = OpenAiProviderPreset.fromId(selectedPresetId)

    // Keep per-preset drafts in memory so switching providers never loses unsaved edits.
    val providerKeyDrafts = remember {
        mutableStateMapOf<String, String>().apply {
            OpenAiProviderPreset.entries.forEach { p ->
                put(p.id, credentialStore.getProviderApiKey(p.id))
            }
        }
    }
    val providerUrlDrafts = remember {
        mutableStateMapOf<String, String>().apply {
            OpenAiProviderPreset.entries.forEach { p ->
                val stored = if (p.id == settings.openAiPresetId && settings.openAiBaseUrl.isNotBlank()) {
                    settings.openAiBaseUrl
                } else {
                    p.defaultBaseUrl
                }
                put(p.id, stored)
            }
        }
    }
    val providerModelDrafts = remember {
        mutableStateMapOf<String, String>().apply {
            OpenAiProviderPreset.entries.forEach { p ->
                val stored = if (p.id == settings.openAiPresetId && settings.openAiModel.isNotBlank()) {
                    settings.openAiModel
                } else {
                    p.defaultModel
                }
                put(p.id, stored)
            }
        }
    }

    var geminiKey by remember { mutableStateOf(credentialStore.getGeminiApiKey()) }
    var geminiModel by remember(settings.geminiModel) { mutableStateOf(settings.geminiModel) }
    var geminiVoice by remember(settings.geminiVoiceName) { mutableStateOf(settings.geminiVoiceName) }
    var showGeminiCustomModel by remember { mutableStateOf(geminiModel !in GeminiLiveProtocolCodec.PRESET_MODELS) }
    var showKeyPlain by remember { mutableStateOf(false) }
    var showAdvancedUrl by remember(selectedPresetId) {
        mutableStateOf(activePreset.defaultBaseUrl.isEmpty() || activePreset == OpenAiProviderPreset.OLLAMA)
    }

    var lowTokenMode by remember(settings.lowTokenMode) { mutableStateOf(settings.lowTokenMode) }
    var toolScope by remember(settings.toolScopeMode) { mutableStateOf(ToolScopeMode.fromName(settings.toolScopeMode)) }
    var hybridOffline by remember(settings.hybridOfflineFirst) { mutableStateOf(settings.hybridOfflineFirst) }
    var autoFallback by remember(settings.autoFallbackOffline) { mutableStateOf(settings.autoFallbackOffline) }
    var groqWhisper by remember(settings.groqWhisperSttEnabled) { mutableStateOf(settings.groqWhisperSttEnabled) }

    var isTesting by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<ConnectionTestResult?>(null) }
    var confirmClearArmed by remember { mutableStateOf(false) }

    val buildDraftConfig: () -> AgentConfig = {
        val rawKey = providerKeyDrafts[activePreset.id].orEmpty().trim()
        val effectiveKey = if (rawKey.isEmpty() && activePreset == OpenAiProviderPreset.GEMINI_REST) {
            geminiKey.trim()
        } else {
            rawKey
        }
        AgentConfig(
            backendType = selectedBackend,
            languageTag = DynamicLocaleManager.activeLanguageTag(),
            openAiPresetId = activePreset.id,
            openAiBaseUrl = providerUrlDrafts[activePreset.id].orEmpty().trim(),
            openAiApiKey = effectiveKey,
            openAiModel = providerModelDrafts[activePreset.id].orEmpty().trim(),
            groqApiKeyForStt = providerKeyDrafts[OpenAiProviderPreset.GROQ.id].orEmpty().trim(),
            geminiApiKey = geminiKey.trim(),
            geminiModel = geminiModel.trim().ifEmpty { "gemini-4-live" },
            geminiVoiceName = geminiVoice.trim().ifEmpty { "Aoede" },
            lowTokenMode = lowTokenMode,
            toolScopeMode = toolScope,
            hybridOfflineFirst = hybridOffline,
            autoFallbackOffline = autoFallback,
            groqWhisperSttEnabled = groqWhisper,
        )
    }

    val persistAllDrafts: () -> Unit = {
        settingsStore.setAiBackendName(selectedBackend.name)
        settingsStore.setOpenAiPresetId(activePreset.id)
        settingsStore.setOpenAiBaseUrl(providerUrlDrafts[activePreset.id].orEmpty())
        settingsStore.setOpenAiModel(providerModelDrafts[activePreset.id].orEmpty())
        settingsStore.setGeminiModel(geminiModel)
        settingsStore.setGeminiVoiceName(geminiVoice)
        settingsStore.setLowTokenMode(lowTokenMode)
        settingsStore.setToolScopeMode(toolScope.name)
        settingsStore.setHybridOfflineFirst(hybridOffline)
        settingsStore.setAutoFallbackOffline(autoFallback)
        settingsStore.setGroqWhisperSttEnabled(groqWhisper)
        credentialStore.setGeminiApiKey(geminiKey)
        OpenAiProviderPreset.entries.forEach { p ->
            credentialStore.setProviderApiKey(p.id, providerKeyDrafts[p.id].orEmpty())
        }
    }

    // 1. Leading Live AI Status Card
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
            val savedModel = OpenAiProviderPreset.resolveModel(savedPreset, settings.openAiModel)
            "${savedPreset.displayName} | ${savedModel.ifBlank { "-" }}"
        }
    }

    SkeuoSectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            TextButton(onClick = onResetTokenUsage) {
                Text(
                    text = stringResource(R.string.ai_status_reset_usage),
                    style = SkeuoTypography.microLabel,
                    color = colors.labelEngraved,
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
            selectedIndex = modes.indexOf(selectedBackend).coerceAtLeast(0),
            onSelect = { idx ->
                selectedBackend = modes[idx]
                testResult = null
            },
        )
    }

    // 3. Contextual Configuration Panel
    when (selectedBackend) {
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
            SkeuoSectionCard {
                OutlinedTextField(
                    value = geminiKey,
                    onValueChange = {
                        geminiKey = it
                        testResult = null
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
                    hasKey = geminiKey.trim().isNotEmpty(),
                    secureStorageOk = secureStorageOk,
                    reusedHint = false,
                )
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.ai_gemini_model_preset), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    GeminiLiveProtocolCodec.PRESET_MODELS.forEach { presetModel ->
                        SkeuoChip(
                            label = presetModel,
                            selected = !showGeminiCustomModel && geminiModel == presetModel,
                            accentColor = colors.accentCyan,
                            onClick = {
                                showGeminiCustomModel = false
                                geminiModel = presetModel
                            },
                        )
                    }
                    SkeuoChip(
                        label = "Custom",
                        selected = showGeminiCustomModel,
                        accentColor = colors.accentCyan,
                        onClick = { showGeminiCustomModel = true },
                    )
                }
                if (showGeminiCustomModel) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = geminiModel,
                        onValueChange = { geminiModel = it },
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
                            selected = geminiVoice == v,
                            accentColor = colors.ledEmeraldActive,
                            onClick = { geminiVoice = v },
                        )
                    }
                }
            }
        }

        AgentBackendType.OPENAI_COMPAT -> {
            SkeuoSectionCard {
                Text(stringResource(R.string.ai_provider_label), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OpenAiProviderPreset.entries.forEach { preset ->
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
                                selectedPresetId = preset.id
                                testResult = null
                            },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))

                val curKey = providerKeyDrafts[activePreset.id].orEmpty()
                val curUrl = providerUrlDrafts[activePreset.id].orEmpty()
                val curModel = providerModelDrafts[activePreset.id].orEmpty()
                val reusingGeminiKey = activePreset == OpenAiProviderPreset.GEMINI_REST && curKey.isBlank() && geminiKey.trim().isNotEmpty()

                if (activePreset != OpenAiProviderPreset.OLLAMA) {
                    OutlinedTextField(
                        value = curKey,
                        onValueChange = {
                            providerKeyDrafts[activePreset.id] = it
                            testResult = null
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
                        providerModelDrafts[activePreset.id] = it
                        testResult = null
                    },
                    label = { Text(stringResource(R.string.ai_provider_model)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = { showAdvancedUrl = !showAdvancedUrl }) {
                        Text(
                            stringResource(if (showAdvancedUrl) R.string.ai_advanced_hide else R.string.ai_advanced_show),
                            style = SkeuoTypography.microLabel,
                            color = colors.cyanText,
                        )
                    }
                }

                if (showAdvancedUrl) {
                    OutlinedTextField(
                        value = curUrl,
                        onValueChange = {
                            providerUrlDrafts[activePreset.id] = it
                            testResult = null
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

                val hasGroqKey = providerKeyDrafts[OpenAiProviderPreset.GROQ.id].orEmpty().trim().isNotEmpty()
                if (activePreset == OpenAiProviderPreset.GROQ || hasGroqKey) {
                    Spacer(Modifier.height(6.dp))
                    AiToggleRow(stringResource(R.string.ai_whisper_toggle), groqWhisper) { groqWhisper = it }
                    Text(
                        text = stringResource(R.string.ai_whisper_hint),
                        style = SkeuoTypography.microLabel,
                        color = colors.labelEngraved,
                    )
                }
            }
        }
    }

    // 4. Token Optimization & Reliability Card
    SkeuoSectionCard {
        Text(
            text = stringResource(R.string.ai_opt_section),
            style = SkeuoTypography.microLabel,
            color = colors.emeraldText,
        )
        Spacer(Modifier.height(4.dp))
        AiToggleRow(stringResource(R.string.ai_opt_low_token), lowTokenMode) { lowTokenMode = it }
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
            selectedIndex = scopes.indexOf(toolScope).coerceAtLeast(1),
            onSelect = { toolScope = scopes[it] },
        )
        Spacer(Modifier.height(6.dp))
        AiToggleRow(stringResource(R.string.ai_opt_hybrid_offline), hybridOffline) { hybridOffline = it }
        AiToggleRow(stringResource(R.string.ai_opt_auto_fallback), autoFallback) { autoFallback = it }
    }

    // 5. Inline Test Result + Action Buttons
    if (testResult != null) {
        val tr = testResult!!
        SkeuoSectionCard {
            Text(
                text = tr.message,
                style = SkeuoTypography.body.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                color = if (tr.ok) colors.emeraldText else colors.crimsonText,
            )
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SkeuoTactileButton(
            label = stringResource(if (isTesting) R.string.ai_btn_testing else R.string.ai_btn_test),
            icon = SkeuoIcons.Link,
            enabled = !isTesting,
            accentColor = colors.accentCyan,
            modifier = Modifier.weight(1f),
            onClick = {
                isTesting = true
                testResult = null
                val draft = buildDraftConfig()
                scope.launch {
                    testResult = onTestConnection(draft)
                    isTesting = false
                }
            },
        )
        SkeuoTactileButton(
            label = stringResource(R.string.settings_save_connect),
            icon = SkeuoIcons.Check,
            selected = true,
            accentColor = colors.ledEmeraldActive,
            modifier = Modifier.weight(1.2f),
            onClick = {
                persistAllDrafts()
                onReconnectAgent()
                onClose()
            },
        )
    }

    // 6. Scale Stream Rate & Destructive Clear Chat (2-tap confirm)
    SkeuoSectionCard {
        Text(stringResource(R.string.settings_stream_rate), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(5, 10, 20).forEach { hz ->
                SkeuoTactileButton(
                    "$hz Hz",
                    onClick = { onSendScaleCommand(ScaleCommand.StreamRate(hz)) },
                    accentColor = colors.accentCyan,
                    modifier = Modifier.weight(1f),
                    height = 38.dp,
                )
            }
        }
    }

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
        Text(label, style = SkeuoTypography.body.copy(fontSize = 13.sp), color = colors.lcdDigitPrimary, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
