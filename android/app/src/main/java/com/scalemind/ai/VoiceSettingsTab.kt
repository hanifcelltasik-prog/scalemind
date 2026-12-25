package com.scalemind.ai

import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ai.audio.GeminiNeuralTtsClient
import com.scalemind.core.ai.audio.OfflineVoiceOption
import com.scalemind.core.ai.audio.TtsAvailabilityStatus
import com.scalemind.core.ai.backend.GeminiLiveProtocolCodec
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.BargeInSensitivity
import com.scalemind.core.ai.contract.ConversationStyle
import com.scalemind.core.ai.contract.TtsEngineMode
import com.scalemind.core.ai.contract.VoiceInteractionMode
import com.scalemind.core.ai.security.AgentCredentialStore
import com.scalemind.core.ui.components.SkeuoChip
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoSegmentedBar
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.i18n.DynamicLocaleManager
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.settings.ScaleMindSettings
import com.scalemind.core.ui.settings.ScaleSettingsStore
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography

/**
 * Dedicated Settings tab for Voice, Full-Duplex, Barge-In, AEC Routing, and TTS.
 * Every control here persists immediately to `ScaleSettingsStore` (no mixed draft/live ambiguity).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceSettingsTab(
    settings: ScaleMindSettings,
    settingsStore: ScaleSettingsStore,
    credentialStore: AgentCredentialStore,
    offlineTtsStatus: TtsAvailabilityStatus,
    offlineVoices: List<OfflineVoiceOption>,
    onTestOfflineVoice: () -> Unit,
    onRefreshOfflineVoices: () -> Unit,
    onReconnectNeeded: () -> Unit = {},
) {
    val colors = LocalSkeuoColors.current
    val backend = AgentBackendType.fromName(settings.aiBackendName)
    val voiceMode = VoiceInteractionMode.fromName(settings.voiceInteractionMode)
    val bargeSens = BargeInSensitivity.fromName(settings.bargeInSensitivity)
    val ttsMode = TtsEngineMode.fromName(settings.ttsEngineMode)
    val convStyle = ConversationStyle.fromName(settings.conversationStyle)
    var showFallbackTts by remember { mutableStateOf(false) }

    // 1. Interaction Mode & Full-Duplex / Barge-In Card
    SkeuoSectionCard {
        Text(
            text = stringResource(R.string.voice_tab_duplex_section),
            style = SkeuoTypography.microLabel,
            color = colors.emeraldText,
        )
        Spacer(Modifier.height(6.dp))
        val modes = listOf(VoiceInteractionMode.LIVE_DUPLEX, VoiceInteractionMode.TURN_BASED_PTT)
        SkeuoSegmentedBar(
            items = listOf(
                stringResource(R.string.voice_mode_duplex),
                stringResource(R.string.voice_mode_ptt),
            ),
            selectedIndex = modes.indexOf(voiceMode).coerceAtLeast(0),
            onSelect = { idx ->
                settingsStore.setVoiceInteractionMode(modes[idx].name)
            },
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (voiceMode == VoiceInteractionMode.LIVE_DUPLEX) {
                stringResource(R.string.voice_mode_duplex_hint)
            } else {
                stringResource(R.string.voice_mode_ptt_hint)
            },
            style = SkeuoTypography.microLabel,
            color = colors.labelEngraved,
        )
        Spacer(Modifier.height(8.dp))
        VoiceToggleRow(
            label = stringResource(R.string.settings_barge_in),
            checked = settings.aiBargeInEnabled,
        ) { enabled ->
            settingsStore.setAiBargeInEnabled(enabled)
            if (backend == AgentBackendType.GEMINI_LIVE) {
                onReconnectNeeded()
            }
        }
        if (settings.aiBargeInEnabled) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.voice_barge_sens_label),
                style = SkeuoTypography.microLabel,
                color = colors.labelEngraved,
            )
            Spacer(Modifier.height(4.dp))
            val sensList = listOf(BargeInSensitivity.LOW, BargeInSensitivity.MEDIUM, BargeInSensitivity.HIGH)
            SkeuoSegmentedBar(
                items = listOf(
                    stringResource(R.string.voice_sens_low),
                    stringResource(R.string.voice_sens_med),
                    stringResource(R.string.voice_sens_high),
                ),
                selectedIndex = sensList.indexOf(bargeSens).coerceAtLeast(1),
                onSelect = { idx ->
                    settingsStore.setBargeInSensitivity(sensList[idx].name)
                    if (backend == AgentBackendType.GEMINI_LIVE) {
                        onReconnectNeeded()
                    }
                },
            )
        }
        Spacer(Modifier.height(6.dp))
        VoiceToggleRow(
            label = stringResource(R.string.voice_comm_route_label),
            checked = settings.audioCommRouteEnabled,
        ) { enabled ->
            settingsStore.setAudioCommRouteEnabled(enabled)
        }
        Text(
            text = stringResource(R.string.voice_comm_route_hint),
            style = SkeuoTypography.microLabel,
            color = colors.labelEngraved,
        )
    }

    // 2. Voice Output (TTS) & Style Card
    SkeuoSectionCard {
        Text(
            text = stringResource(R.string.ai_voice_section),
            style = SkeuoTypography.microLabel,
            color = colors.cyanText,
        )
        Spacer(Modifier.height(4.dp))
        VoiceToggleRow(
            label = stringResource(R.string.settings_tts),
            checked = settings.aiTtsReadoutEnabled,
        ) { enabled ->
            settingsStore.setAiTtsReadoutEnabled(enabled)
        }

        if (!settings.aiTtsReadoutEnabled) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.ai_voice_muted_hint),
                style = SkeuoTypography.microLabel,
                color = colors.amberText,
            )
        } else {
            when (backend) {
                AgentBackendType.OFFLINE_LOCAL -> {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.ai_voice_offline_note),
                        style = SkeuoTypography.microLabel,
                        color = colors.labelEngraved,
                    )
                    VoiceOfflineTtsSection(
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
                                selected = settings.geminiVoiceName == v,
                                accentColor = colors.ledEmeraldActive,
                                onClick = {
                                    settingsStore.setGeminiVoiceName(v)
                                    onReconnectNeeded()
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    VoiceConversationStyleSelector(
                        selected = convStyle,
                        onSelect = { settingsStore.setConversationStyle(it.name) },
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
                        selectedIndex = engineModes.indexOf(ttsMode).coerceAtLeast(0),
                        onSelect = { settingsStore.setTtsEngineMode(engineModes[it].name) },
                    )
                    if (ttsMode != TtsEngineMode.LOCAL_ANDROID) {
                        val hasGeminiKey = credentialStore.resolveEffectiveGeminiKey().isNotBlank()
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
                                    selected = settings.geminiTtsModel == m,
                                    accentColor = colors.accentCyan,
                                    onClick = { settingsStore.setGeminiTtsModel(m) },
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
                                    selected = settings.geminiVoiceName == v,
                                    accentColor = colors.ledEmeraldActive,
                                    onClick = { settingsStore.setGeminiVoiceName(v) },
                                )
                            }
                        }
                        if (!hasGeminiKey) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.ai_voice_neural_need_gemini_key),
                                style = SkeuoTypography.microLabel,
                                color = colors.amberText,
                            )
                        }
                    }
                    if (ttsMode == TtsEngineMode.LOCAL_ANDROID) {
                        VoiceOfflineTtsSection(
                            settings = settings,
                            settingsStore = settingsStore,
                            offlineTtsStatus = offlineTtsStatus,
                            offlineVoices = offlineVoices,
                            onTestOfflineVoice = onTestOfflineVoice,
                            onRefreshOfflineVoices = onRefreshOfflineVoices,
                        )
                    } else if (ttsMode == TtsEngineMode.AUTO_NEURAL) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showFallbackTts = !showFallbackTts },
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
                                text = stringResource(if (showFallbackTts) R.string.ai_hide_key else R.string.ai_show_key),
                                style = SkeuoTypography.microLabel,
                                color = colors.cyanText,
                            )
                        }
                        AnimatedVisibility(visible = showFallbackTts) {
                            VoiceOfflineTtsSection(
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
                    VoiceConversationStyleSelector(
                        selected = convStyle,
                        onSelect = { settingsStore.setConversationStyle(it.name) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceOfflineTtsSection(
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
            offlineTtsStatus.missingLanguageData -> Text(
                text = stringResource(R.string.offline_tts_missing_data),
                style = SkeuoTypography.microLabel,
                color = colors.amberText,
                modifier = Modifier.weight(1f),
            )
            offlineTtsStatus.activeVoiceName.isNotBlank() -> Text(
                text = stringResource(
                    R.string.offline_tts_active_fmt,
                    offlineTtsStatus.activeVoiceName,
                    offlineTtsStatus.offlineVoiceCount,
                ),
                style = SkeuoTypography.microLabel,
                color = colors.emeraldText,
                modifier = Modifier.weight(1f),
            )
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
    VoiceToggleRow(stringResource(R.string.offline_tts_emotion_prosody), settings.offlineTtsEmotionProsody) {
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
private fun VoiceConversationStyleSelector(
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
private fun VoiceToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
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
