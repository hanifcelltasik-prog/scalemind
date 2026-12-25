package com.scalemind.ai

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ai.audio.OfflineVoiceOption
import com.scalemind.core.ai.audio.TtsAvailabilityStatus
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentConfig
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.ConnectionTestResult
import com.scalemind.core.ai.contract.LiveSessionDiagnostics
import com.scalemind.core.ai.contract.TokenUsageStats
import com.scalemind.core.ai.security.AgentCredentialStore
import com.scalemind.core.ai.vendor.ModelCatalogCache
import com.scalemind.core.scalelink.protocol.ScaleCommand
import com.scalemind.core.ui.components.SkeuoChip
import com.scalemind.core.ui.components.SkeuoIconButton
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoSegmentedBar
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.i18n.DynamicLocaleManager
import com.scalemind.core.ui.settings.ScaleMindSettings
import com.scalemind.core.ui.settings.ScaleSettingsStore
import com.scalemind.core.ui.theme.InstrumentThemeMode
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.core.ui.time.AppTimeConfig
import com.scalemind.core.ui.time.AppTimeManager
import com.scalemind.core.ui.time.HeaderClockMode
import com.scalemind.core.ui.time.TimeZoneMode
import kotlinx.coroutines.delay
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsOverlayScreen(
    settings: ScaleMindSettings,
    settingsStore: ScaleSettingsStore,
    credentialStore: AgentCredentialStore,
    catalogCache: ModelCatalogCache,
    agentState: AgentState,
    agentLastError: String?,
    tokenUsage: TokenUsageStats,
    diagnostics: LiveSessionDiagnostics,
    onTestAgentConnection: suspend (AgentConfig) -> ConnectionTestResult,
    onDisconnectAgent: () -> Unit,
    onResetTokenUsage: () -> Unit,
    onReconnectAgent: () -> Unit,
    onSendScaleCommand: (ScaleCommand) -> Unit,
    onLanguageChanged: () -> Unit,
    onTestBeep: () -> Unit = {},
    onClearChat: () -> Unit,
    offlineTtsStatus: TtsAvailabilityStatus = TtsAvailabilityStatus(),
    offlineVoices: List<OfflineVoiceOption> = emptyList(),
    onTestOfflineVoice: () -> Unit = {},
    onRefreshOfflineVoices: () -> Unit = {},
    onOpenVisionStudio: () -> Unit = {},
    onClose: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    val scope = rememberCoroutineScope()
    var settingsTab by rememberSaveable { mutableIntStateOf(0) }
    var showUnsavedBanner by remember { mutableStateOf(false) }

    // Hoisted across tab switches so AI key/model/URL drafts never reset when visiting General or Proactive.
    val aiDraft = rememberAiSettingsDraftState(
        settings = settings,
        settingsStore = settingsStore,
        credentialStore = credentialStore,
        catalogCache = catalogCache,
    )
    val hasDirtyAiDrafts = aiDraft.hasUnsavedChanges(settings)

    val attemptClose: () -> Unit = {
        if (hasDirtyAiDrafts) {
            showUnsavedBanner = true
        } else {
            onClose()
        }
    }

    BackHandler(enabled = true) {
        attemptClose()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.chassisBackground)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.settings_title), style = SkeuoTypography.cardTitle, color = colors.lcdDigitPrimary)
                if (hasDirtyAiDrafts) {
                    Text(
                        text = stringResource(R.string.ai_unsaved_badge),
                        style = SkeuoTypography.microLabel,
                        color = colors.amberText,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.ledAmberThermal.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            SkeuoIconButton(
                icon = SkeuoIcons.Close,
                contentDescription = stringResource(R.string.settings_close),
                onClick = attemptClose,
                size = 40.dp,
            )
        }

        if (showUnsavedBanner && hasDirtyAiDrafts) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.ledAmberThermal.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.ai_unsaved_close_msg),
                    style = SkeuoTypography.body.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                    color = colors.amberText,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.ai_unsaved_discard),
                        isDestructive = true,
                        height = 36.dp,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showUnsavedBanner = false
                            onClose()
                        },
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.ai_unsaved_save_close),
                        icon = SkeuoIcons.Check,
                        selected = true,
                        accentColor = colors.ledEmeraldActive,
                        height = 36.dp,
                        modifier = Modifier.weight(1.3f),
                        onClick = {
                            aiDraft.persistAll()
                            onReconnectAgent()
                            showUnsavedBanner = false
                            onClose()
                        },
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                stringResource(R.string.set_tab_general),
                stringResource(R.string.set_tab_ai),
                stringResource(R.string.set_tab_voice),
                stringResource(R.string.set_tab_vision),
                stringResource(R.string.set_tab_scale),
            ).forEachIndexed { idx, label ->
                SkeuoChip(
                    label = label,
                    selected = settingsTab == idx,
                    accentColor = colors.accentCyan,
                    onClick = { settingsTab = idx },
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (settingsTab) {
                0 -> {
                    SkeuoSectionCard {
                        Text(stringResource(R.string.settings_theme), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            SkeuoTactileButton(
                                "Silver",
                                onClick = { settingsStore.setThemeMode(InstrumentThemeMode.DAYLIGHT_SILVER) },
                                selected = settings.themeMode == InstrumentThemeMode.DAYLIGHT_SILVER,
                                modifier = Modifier.weight(1f),
                                height = 40.dp,
                            )
                            SkeuoTactileButton(
                                "Carbon",
                                onClick = { settingsStore.setThemeMode(InstrumentThemeMode.DARKROOM_CARBON) },
                                selected = settings.themeMode == InstrumentThemeMode.DARKROOM_CARBON,
                                modifier = Modifier.weight(1f),
                                height = 40.dp,
                            )
                        }
                    }

                    SkeuoSectionCard {
                        Text(stringResource(R.string.settings_lang), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            SkeuoTactileButton(
                                "Indonesia",
                                onClick = {
                                    DynamicLocaleManager.setLanguage("in")
                                    onLanguageChanged()
                                },
                                selected = DynamicLocaleManager.isIndonesian(),
                                modifier = Modifier.weight(1f),
                                height = 40.dp,
                            )
                            SkeuoTactileButton(
                                "English",
                                onClick = {
                                    DynamicLocaleManager.setLanguage("en")
                                    onLanguageChanged()
                                },
                                selected = !DynamicLocaleManager.isIndonesian(),
                                modifier = Modifier.weight(1f),
                                height = 40.dp,
                            )
                        }
                    }

                    SkeuoSectionCard {
                        ToggleRow(stringResource(R.string.settings_overlay), settings.aiOverlayEnabled) { settingsStore.setAiOverlayEnabled(it) }
                        ToggleRow(stringResource(R.string.settings_keep_on), settings.keepScreenOn) { settingsStore.setKeepScreenOn(it) }
                        ToggleRow(stringResource(R.string.settings_led_sync), settings.ledPulseSyncEnabled) { settingsStore.setLedPulseSyncEnabled(it) }
                    }

                    // Time, Timezone & Minimal Header Clock Settings
                    SkeuoSectionCard {
                        val activeTimeConfig = AppTimeConfig(
                            timeZoneMode = TimeZoneMode.fromName(settings.timeZoneMode),
                            manualOffsetMinutes = settings.timeManualOffsetMinutes,
                            use24Hour = settings.timeUse24Hour,
                            showSeconds = settings.timeShowSeconds,
                            headerClockMode = HeaderClockMode.fromName(settings.headerClockMode),
                        )
                        var previewNowMs by remember { mutableStateOf(System.currentTimeMillis()) }
                        LaunchedEffect(settings.timeShowSeconds) {
                            while (true) {
                                previewNowMs = System.currentTimeMillis()
                                delay(AppTimeManager.nextDelayToTickMs(previewNowMs, settings.timeShowSeconds))
                            }
                        }
                        val previewLocale = if (DynamicLocaleManager.isIndonesian()) Locale("id", "ID") else Locale.US
                        Text(
                            text = stringResource(R.string.settings_time_section),
                            style = SkeuoTypography.microLabel,
                            color = colors.cyanText,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(
                                R.string.settings_time_preview_fmt,
                                AppTimeManager.formatAiTimeAnchor(previewNowMs, previewLocale, activeTimeConfig),
                            ),
                            style = SkeuoTypography.body.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                            color = colors.emeraldText,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.settings_time_zone_label),
                            style = SkeuoTypography.microLabel,
                            color = colors.labelEngraved,
                        )
                        Spacer(Modifier.height(4.dp))
                        val zoneOptions = listOf(
                            TimeZoneMode.AUTO_DEVICE to stringResource(R.string.settings_time_auto),
                            TimeZoneMode.WIB to "WIB (+7)",
                            TimeZoneMode.WITA to "WITA (+8)",
                            TimeZoneMode.WIT to "WIT (+9)",
                            TimeZoneMode.UTC to "UTC (+0)",
                            TimeZoneMode.MANUAL_OFFSET to stringResource(R.string.settings_time_manual),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            zoneOptions.forEach { (mode, label) ->
                                SkeuoChip(
                                    label = label,
                                    selected = activeTimeConfig.timeZoneMode == mode,
                                    accentColor = if (mode == TimeZoneMode.AUTO_DEVICE) colors.ledEmeraldActive else colors.accentCyan,
                                    onClick = { settingsStore.setTimeZoneMode(mode.name) },
                                )
                            }
                        }
                        if (activeTimeConfig.timeZoneMode == TimeZoneMode.MANUAL_OFFSET) {
                            val offsetTz = AppTimeManager.resolveTimeZone(TimeZoneMode.MANUAL_OFFSET, settings.timeManualOffsetMinutes)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = stringResource(
                                    R.string.settings_time_offset_fmt,
                                    AppTimeManager.formatOffsetLabel(offsetTz, previewNowMs),
                                ),
                                style = SkeuoTypography.microLabel,
                                color = colors.labelEngraved,
                            )
                            Slider(
                                value = (settings.timeManualOffsetMinutes / 60).toFloat().coerceIn(-12f, 14f),
                                onValueChange = { h -> settingsStore.setTimeManualOffsetMinutes(kotlin.math.round(h).toInt() * 60) },
                                valueRange = -12f..14f,
                                steps = 25,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        ToggleRow(stringResource(R.string.settings_time_24h), settings.timeUse24Hour) {
                            settingsStore.setTimeUse24Hour(it)
                        }
                        ToggleRow(stringResource(R.string.settings_time_seconds), settings.timeShowSeconds) {
                            settingsStore.setTimeShowSeconds(it)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.settings_time_header_label),
                            style = SkeuoTypography.microLabel,
                            color = colors.labelEngraved,
                        )
                        Spacer(Modifier.height(4.dp))
                        val headerModes = listOf(HeaderClockMode.OFF, HeaderClockMode.TIME_ONLY, HeaderClockMode.DATE_TIME)
                        SkeuoSegmentedBar(
                            items = listOf(
                                stringResource(R.string.settings_time_header_off),
                                stringResource(R.string.settings_time_header_time),
                                stringResource(R.string.settings_time_header_datetime),
                            ),
                            selectedIndex = headerModes.indexOf(activeTimeConfig.headerClockMode).coerceAtLeast(0),
                            onSelect = { settingsStore.setHeaderClockMode(headerModes[it].name) },
                        )
                    }

                    SkeuoSectionCard {
                        Text(
                            text = stringResource(R.string.about_section_title),
                            style = SkeuoTypography.microLabel,
                            color = colors.cyanText,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = BuildConfig.APP_BRAND_NAME,
                            style = SkeuoTypography.cardTitle.copy(fontWeight = FontWeight.Bold),
                            color = colors.lcdDigitPrimary,
                        )
                        Spacer(Modifier.height(6.dp))
                        AboutMetaRow(
                            label = stringResource(R.string.about_developer_label),
                            value = BuildConfig.DEVELOPER_NAME,
                        )
                        AboutMetaRow(
                            label = stringResource(R.string.about_version_label),
                            value = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        )
                        AboutMetaRow(
                            label = stringResource(R.string.about_build_label),
                            value = BuildConfig.GIT_COMMIT,
                        )
                        AboutMetaRow(
                            label = stringResource(R.string.about_package_label),
                            value = BuildConfig.APPLICATION_ID,
                        )
                    }
                }

                1 -> {
                    AiSettingsTab(
                        draft = aiDraft,
                        settings = settings,
                        settingsStore = settingsStore,
                        credentialStore = credentialStore,
                        catalogCache = catalogCache,
                        agentState = agentState,
                        agentLastError = agentLastError,
                        tokenUsage = tokenUsage,
                        diagnostics = diagnostics,
                        onTestConnection = onTestAgentConnection,
                        onDisconnectAgent = onDisconnectAgent,
                        onResetTokenUsage = onResetTokenUsage,
                        onReconnectAgent = onReconnectAgent,
                        onClearChat = onClearChat,
                        offlineTtsStatus = offlineTtsStatus,
                        offlineVoices = offlineVoices,
                        onTestOfflineVoice = onTestOfflineVoice,
                        onRefreshOfflineVoices = onRefreshOfflineVoices,
                    )
                }

                2 -> {
                    VoiceSettingsTab(
                        settings = settings,
                        settingsStore = settingsStore,
                        credentialStore = credentialStore,
                        offlineTtsStatus = offlineTtsStatus,
                        offlineVoices = offlineVoices,
                        onTestOfflineVoice = onTestOfflineVoice,
                        onRefreshOfflineVoices = onRefreshOfflineVoices,
                        onReconnectNeeded = onReconnectAgent,
                    )
                }

                3 -> {
                    VisionSettingsSection(
                        settings = settings,
                        settingsStore = settingsStore,
                        onVisionToggled = { onReconnectAgent() },
                        onOpenVisionStudio = {
                            onClose()
                            onOpenVisionStudio()
                        },
                    )
                    if (settings.visionEnabled) {
                        SkeuoSectionCard {
                            Text(
                                text = "VISION STUDIO DEFAULTS",
                                style = SkeuoTypography.microLabel,
                                color = colors.cyanText,
                            )
                            Spacer(Modifier.height(4.dp))
                            ToggleRow("EMA Stabilizer (Tab Uji)", settings.visionTemporalSmoothing) {
                                settingsStore.setVisionTemporalSmoothing(it)
                            }
                            ToggleRow("Fokus Reticle Tengah (Latih = Uji)", settings.visionUseCenterReticleOnly) {
                                settingsStore.setVisionUseCenterReticleOnly(it)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Jumlah Auto-Burst Capture",
                                style = SkeuoTypography.microLabel,
                                color = colors.labelEngraved,
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                listOf(3, 5, 8).forEach { cnt ->
                                    SkeuoTactileButton(
                                        label = "${cnt}x",
                                        onClick = { settingsStore.setVisionAutoBurstCount(cnt) },
                                        selected = settings.visionAutoBurstCount == cnt,
                                        accentColor = colors.accentCyan,
                                        modifier = Modifier.weight(1f),
                                        height = 36.dp,
                                    )
                                }
                            }
                        }
                    }
                }

                4 -> {
                    // Hardware ESP32 Bluetooth telemetry rate
                    SkeuoSectionCard {
                        Text(stringResource(R.string.settings_stream_rate), style = SkeuoTypography.microLabel, color = colors.cyanText)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.settings_hardware_rate_note),
                            style = SkeuoTypography.microLabel,
                            color = colors.labelEngraved,
                        )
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

                    SkeuoSectionCard {
                        Text(stringResource(R.string.settings_beep_section), style = SkeuoTypography.microLabel, color = colors.cyanText)
                        Spacer(Modifier.height(4.dp))
                        ToggleRow(stringResource(R.string.settings_beep_enabled), settings.beepEnabled) {
                            settingsStore.setBeepEnabled(it)
                        }
                        if (settings.beepEnabled) {
                            ToggleRow(stringResource(R.string.settings_beep_stable), settings.beepOnStable) {
                                settingsStore.setBeepOnStable(it)
                            }
                            ToggleRow(stringResource(R.string.settings_beep_change), settings.beepOnWeightChange) {
                                settingsStore.setBeepOnWeightChange(it)
                            }
                        }
                        Text(
                            text = stringResource(R.string.settings_beep_note),
                            style = SkeuoTypography.microLabel,
                            color = colors.labelEngraved,
                        )
                        Spacer(Modifier.height(6.dp))
                        SkeuoTactileButton(
                            label = stringResource(R.string.settings_beep_test),
                            icon = SkeuoIcons.Volume,
                            enabled = settings.beepEnabled,
                            accentColor = colors.accentCyan,
                            height = 38.dp,
                            onClick = onTestBeep,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    // Smart Connection Alert Settings
                    SkeuoSectionCard {
                        Text(
                            text = stringResource(R.string.settings_conn_alerts_section),
                            style = SkeuoTypography.microLabel,
                            color = colors.cyanText,
                        )
                        Spacer(Modifier.height(4.dp))
                        ToggleRow(stringResource(R.string.settings_conn_alerts_enabled), settings.connectionAlertsEnabled) {
                            settingsStore.setConnectionAlertsEnabled(it)
                        }
                        ToggleRow(stringResource(R.string.settings_conn_alerts_tts), settings.connectionAlertsTtsEnabled) {
                            settingsStore.setConnectionAlertsTtsEnabled(it)
                        }
                    }

                    SkeuoSectionCard {
                        Text(stringResource(R.string.settings_proactive_section), style = SkeuoTypography.microLabel, color = colors.emeraldText)
                        Spacer(Modifier.height(4.dp))
                        ToggleRow(stringResource(R.string.settings_proactive_auto), settings.proactiveAutoRespondEnabled) {
                            settingsStore.setProactiveAutoRespondEnabled(it)
                        }
                        ToggleRow(stringResource(R.string.settings_quiet_mode), settings.quietModeEnabled) {
                            settingsStore.setQuietModeEnabled(it)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.settings_proactive_tts), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf(
                                "MANUAL" to stringResource(R.string.settings_tts_manual),
                                "AUTO" to stringResource(R.string.settings_tts_auto),
                            ).forEach { (mode, lbl) ->
                                SkeuoTactileButton(
                                    lbl,
                                    onClick = { settingsStore.setProactiveTtsMode(mode) },
                                    selected = settings.proactiveTtsMode.equals(mode, ignoreCase = true),
                                    accentColor = colors.accentCyan,
                                    modifier = Modifier.weight(1f),
                                    height = 38.dp,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(stringResource(R.string.settings_auto_tare_mode), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf(
                                "OFF" to stringResource(R.string.settings_tare_off),
                                "CONFIRM" to stringResource(R.string.settings_tare_confirm),
                                "AUTO" to stringResource(R.string.settings_tare_auto),
                            ).forEach { (mode, lbl) ->
                                SkeuoTactileButton(
                                    lbl,
                                    onClick = { settingsStore.setAutoTareMode(mode) },
                                    selected = settings.autoTareMode.equals(mode, ignoreCase = true),
                                    accentColor = colors.ledAmberThermal,
                                    modifier = Modifier.weight(1f),
                                    height = 38.dp,
                                    horizontalPadding = 6.dp,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Sticky Footer Bar for AI tab so Test & Sync + Save & Connect are always reachable.
        if (settingsTab == 1) {
            HorizontalDivider(color = colors.dividerHairline)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                aiDraft.testResult?.let { tr ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surfaceElevated)
                            .border(
                                width = 1.dp,
                                color = when {
                                    !tr.ok -> colors.ledCrimsonAlert.copy(alpha = 0.6f)
                                    tr.selectedModelFound == false -> colors.ledAmberThermal.copy(alpha = 0.6f)
                                    else -> colors.ledEmeraldActive.copy(alpha = 0.6f)
                                },
                                shape = RoundedCornerShape(10.dp),
                            )
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = tr.message,
                            style = SkeuoTypography.microLabel,
                            color = when {
                                !tr.ok -> colors.crimsonText
                                tr.selectedModelFound == false -> colors.amberText
                                else -> colors.emeraldText
                            },
                            modifier = Modifier.weight(1f),
                        )
                        val snap = tr.catalogSnapshot
                        if (tr.ok && snap != null && aiDraft.selectedBackend != AgentBackendType.OFFLINE_LOCAL) {
                            val count = if (aiDraft.selectedBackend == AgentBackendType.GEMINI_LIVE) {
                                snap.liveModels().size
                            } else {
                                snap.chatModels().size
                            }
                            if (count > 0) {
                                TextButton(onClick = { aiDraft.showModelPicker = true }) {
                                    Text(
                                        text = stringResource(R.string.ai_btn_pick_models, count),
                                        style = SkeuoTypography.microLabel,
                                        color = colors.cyanText,
                                    )
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (aiDraft.selectedBackend != AgentBackendType.OFFLINE_LOCAL) {
                        SkeuoTactileButton(
                            label = stringResource(if (aiDraft.isTesting) R.string.ai_btn_testing else R.string.ai_btn_test),
                            icon = SkeuoIcons.Link,
                            enabled = !aiDraft.isTesting,
                            accentColor = colors.accentCyan,
                            modifier = Modifier.weight(1f),
                            onClick = { aiDraft.runSyncAndTest(scope, onTestAgentConnection) },
                        )
                    }
                    SkeuoTactileButton(
                        label = stringResource(R.string.settings_save_connect),
                        icon = SkeuoIcons.Check,
                        selected = true,
                        accentColor = if (hasDirtyAiDrafts) colors.ledAmberThermal else colors.ledEmeraldActive,
                        modifier = Modifier.weight(1.25f),
                        onClick = {
                            aiDraft.persistAll()
                            onReconnectAgent()
                            showUnsavedBanner = false
                            onClose()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val colors = LocalSkeuoColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = SkeuoTypography.body,
            color = colors.lcdDigitPrimary,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun AboutMetaRow(label: String, value: String) {
    val colors = LocalSkeuoColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = SkeuoTypography.microLabel, color = colors.labelEngraved)
        Text(
            value,
            style = SkeuoTypography.body.copy(fontWeight = FontWeight.Medium),
            color = colors.lcdDigitPrimary,
        )
    }
}
