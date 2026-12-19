package com.scalemind.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.security.AgentCredentialStore
import com.scalemind.core.scalelink.protocol.AckFrame
import com.scalemind.core.scalelink.protocol.ScaleCommand
import com.scalemind.core.scalelink.transport.DiscoveredScaleDevice
import com.scalemind.core.scalelink.transport.ScaleConnectionState
import com.scalemind.core.scalelink.transport.SimulationScenario
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.i18n.DynamicLocaleManager
import com.scalemind.core.ui.settings.ScaleMindSettings
import com.scalemind.core.ui.settings.ScaleSettingsStore
import com.scalemind.core.ui.theme.InstrumentThemeMode
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography

@Composable
fun BluetoothOverlayScreen(
    connectionState: ScaleConnectionState,
    devices: List<DiscoveredScaleDevice>,
    isScanning: Boolean,
    hasBtPermissions: Boolean,
    onRequestBtPermissions: () -> Unit,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnectSpp: (String) -> Unit,
    onConnectBle: (String) -> Unit,
    onStartSim: (SimulationScenario) -> Unit,
    onDisconnect: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.chassisBackground)
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.bt_sheet_title), style = SkeuoTypography.tactileLabel, color = colors.lcdDigitPrimary)
            SkeuoTactileButton(stringResource(R.string.settings_close), onClick = onClose, height = 34.dp)
        }
        Text(text = "Status: $connectionState", style = SkeuoTypography.body, color = colors.labelEngraved)

        if (!hasBtPermissions) {
            SkeuoSectionCard {
                Text(stringResource(R.string.bt_perm_needed), style = SkeuoTypography.body, color = colors.ledAmberThermal)
                Spacer(Modifier.height(6.dp))
                SkeuoTactileButton("Grant BT Permission", onClick = onRequestBtPermissions, accentColor = colors.ledAmberThermal)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            SkeuoTactileButton(
                label = if (isScanning) stringResource(R.string.bt_stop_scan) else stringResource(R.string.bt_start_scan),
                onClick = { if (isScanning) onStopScan() else onStartScan() },
                accentColor = colors.accentCyan,
                modifier = Modifier.weight(1f),
            )
            SkeuoTactileButton(
                label = stringResource(R.string.bt_disconnect),
                onClick = onDisconnect,
                accentColor = colors.ledCrimsonAlert,
                modifier = Modifier.weight(1f),
            )
        }

        SkeuoSectionCard {
            Text(stringResource(R.string.bt_sim_title), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SimulationScenario.entries.forEach { scenario ->
                    SkeuoTactileButton(
                        label = scenario.name.replace('_', ' '),
                        onClick = {
                            onStartSim(scenario)
                            onClose()
                        },
                        accentColor = if (scenario == SimulationScenario.THERMAL_RUNAWAY) colors.ledCrimsonAlert else colors.ledEmeraldActive,
                        modifier = Modifier.fillMaxWidth(),
                        height = 38.dp,
                    )
                }
            }
        }

        devices.forEach { dev ->
            SkeuoSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(dev.name, style = SkeuoTypography.body.copy(fontWeight = FontWeight.Bold), color = colors.lcdDigitPrimary)
                        Text(dev.address, style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SkeuoTactileButton("SPP", onClick = { onConnectSpp(dev.address); onClose() }, height = 34.dp)
                        SkeuoTactileButton("BLE", onClick = { onConnectBle(dev.address); onClose() }, height = 34.dp, accentColor = colors.accentCyan)
                    }
                }
            }
        }
    }
}

@Composable
fun CalibrationOverlayScreen(
    lastAck: AckFrame?,
    onSendCommand: (ScaleCommand) -> Unit,
    onClose: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.chassisBackground)
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.cal_title), style = SkeuoTypography.tactileLabel, color = colors.lcdDigitPrimary)
            SkeuoTactileButton(stringResource(R.string.settings_close), onClick = onClose, height = 34.dp)
        }
        SkeuoSectionCard {
            Text(stringResource(R.string.cal_safety_note), style = SkeuoTypography.body, color = colors.ledAmberThermal)
        }
        SkeuoTactileButton(stringResource(R.string.cal_zero_btn), onClick = { onSendCommand(ScaleCommand.CalibrateZero) }, modifier = Modifier.fillMaxWidth())
        SkeuoTactileButton(stringResource(R.string.cal_span_btn), onClick = { onSendCommand(ScaleCommand.Calibrate(500f)) }, modifier = Modifier.fillMaxWidth())
        SkeuoTactileButton(stringResource(R.string.cal_sysinfo_btn), onClick = { onSendCommand(ScaleCommand.SysInfo) }, accentColor = colors.accentCyan, modifier = Modifier.fillMaxWidth())
        SkeuoTactileButton(stringResource(R.string.cal_ping_btn), onClick = { onSendCommand(ScaleCommand.Ping) }, accentColor = colors.ledEmeraldActive, modifier = Modifier.fillMaxWidth())
        SkeuoTactileButton(stringResource(R.string.cal_reset_btn), onClick = { onSendCommand(ScaleCommand.FactoryReset) }, accentColor = colors.ledCrimsonAlert, modifier = Modifier.fillMaxWidth())
        if (lastAck != null) {
            SkeuoSectionCard {
                Text("LAST ACK", style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                val extras = buildList {
                    lastAck.firmwareVersion?.let { add("fw=$it") }
                    lastAck.calibrated?.let { add("cal=$it") }
                    lastAck.hx711Ready?.let { add("hx711=$it") }
                    lastAck.tempOk?.let { add("temp_ok=$it") }
                    lastAck.rateHz?.let { add("rate=${it}Hz") }
                    lastAck.heapFreeBytes?.let { add("heap=${it / 1024}KB") }
                    lastAck.uptimeSeconds?.let { add("up=${it}s") }
                    lastAck.error?.let { add("err=$it") }
                }.joinToString(" ")
                Text(
                    "cmd=${lastAck.command} ok=${lastAck.ok} $extras".trim(),
                    style = SkeuoTypography.body,
                    color = if (lastAck.ok) colors.ledEmeraldActive else colors.ledCrimsonAlert,
                )
            }
        }
    }
}

@Composable
fun SettingsOverlayScreen(
    settings: ScaleMindSettings,
    settingsStore: ScaleSettingsStore,
    credentialStore: AgentCredentialStore,
    onReconnectAgent: () -> Unit,
    onSendScaleCommand: (ScaleCommand) -> Unit,
    onLanguageChanged: () -> Unit,
    onClearChat: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    var xzUrl by remember(settings.xiaozhiServerUrl) { mutableStateOf(settings.xiaozhiServerUrl) }
    var xzToken by remember { mutableStateOf(credentialStore.getXiaozhiBearerToken()) }
    var geminiKey by remember { mutableStateOf(credentialStore.getGeminiApiKey()) }
    var geminiModel by remember(settings.geminiModel) { mutableStateOf(settings.geminiModel) }
    val selectedBackend = AgentBackendType.fromName(settings.aiBackendName)
    val hasGeminiKey = geminiKey.trim().isNotEmpty()
    val secureStorageOk = credentialStore.isPersistentSecureStorageAvailable

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.chassisBackground)
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.settings_title), style = SkeuoTypography.tactileLabel, color = colors.lcdDigitPrimary)
            SkeuoTactileButton(stringResource(R.string.settings_close), onClick = onClose, height = 34.dp)
        }

        SkeuoSectionCard {
            Text(stringResource(R.string.settings_theme), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SkeuoTactileButton(
                    "Silver",
                    onClick = { settingsStore.setThemeMode(InstrumentThemeMode.DAYLIGHT_SILVER) },
                    selected = settings.themeMode == InstrumentThemeMode.DAYLIGHT_SILVER,
                    modifier = Modifier.weight(1f),
                    height = 36.dp,
                )
                SkeuoTactileButton(
                    "Carbon",
                    onClick = { settingsStore.setThemeMode(InstrumentThemeMode.DARKROOM_CARBON) },
                    selected = settings.themeMode == InstrumentThemeMode.DARKROOM_CARBON,
                    modifier = Modifier.weight(1f),
                    height = 36.dp,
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
                    height = 36.dp,
                )
                SkeuoTactileButton(
                    "English",
                    onClick = {
                        DynamicLocaleManager.setLanguage("en")
                        onLanguageChanged()
                    },
                    selected = !DynamicLocaleManager.isIndonesian(),
                    modifier = Modifier.weight(1f),
                    height = 36.dp,
                )
            }
        }

        SkeuoSectionCard {
            Text(stringResource(R.string.settings_ai_section), style = SkeuoTypography.microLabel, color = colors.accentCyan)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(
                    AgentBackendType.OFFLINE_LOCAL to "OFFLINE",
                    AgentBackendType.XIAOZHI_WS to "XIAOZHI",
                    AgentBackendType.GEMINI_LIVE to "GEMINI",
                ).forEach { (type, lbl) ->
                    SkeuoTactileButton(
                        lbl,
                        onClick = { settingsStore.setAiBackendName(type.name) },
                        selected = selectedBackend == type,
                        accentColor = colors.accentCyan,
                        modifier = Modifier.weight(1f),
                        height = 36.dp,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = xzUrl,
                onValueChange = { xzUrl = it },
                label = { Text(stringResource(R.string.settings_xz_url)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = xzToken,
                onValueChange = { xzToken = it },
                label = { Text(stringResource(R.string.settings_xz_token)) },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = geminiKey,
                onValueChange = { geminiKey = it },
                label = { Text(stringResource(R.string.settings_gemini_key)) },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = geminiModel,
                onValueChange = { geminiModel = it },
                label = { Text(stringResource(R.string.settings_gemini_model)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (hasGeminiKey) {
                    if (secureStorageOk) stringResource(R.string.settings_key_status_saved)
                    else stringResource(R.string.settings_key_status_memory)
                } else {
                    stringResource(R.string.settings_key_status_empty)
                },
                style = SkeuoTypography.microLabel,
                color = if (hasGeminiKey) colors.ledEmeraldActive else colors.ledAmberThermal,
            )
            Spacer(Modifier.height(8.dp))
            SkeuoTactileButton(
                label = stringResource(R.string.settings_save_connect),
                onClick = {
                    settingsStore.setXiaozhiServerUrl(xzUrl)
                    settingsStore.setGeminiModel(geminiModel)
                    credentialStore.setXiaozhiBearerToken(xzToken)
                    credentialStore.setGeminiApiKey(geminiKey)
                    onReconnectAgent()
                    onClose()
                },
                selected = true,
                accentColor = colors.ledEmeraldActive,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SkeuoSectionCard {
            ToggleRow(stringResource(R.string.settings_tts), settings.aiTtsReadoutEnabled) { settingsStore.setAiTtsReadoutEnabled(it) }
            ToggleRow(stringResource(R.string.settings_barge_in), settings.aiBargeInEnabled) { settingsStore.setAiBargeInEnabled(it) }
            ToggleRow(stringResource(R.string.settings_overlay), settings.aiOverlayEnabled) { settingsStore.setAiOverlayEnabled(it) }
            ToggleRow(stringResource(R.string.settings_led_sync), settings.ledPulseSyncEnabled) { settingsStore.setLedPulseSyncEnabled(it) }
            ToggleRow(stringResource(R.string.settings_keep_on), settings.keepScreenOn) { settingsStore.setKeepScreenOn(it) }
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.settings_stream_rate), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(5, 10, 20).forEach { hz ->
                    SkeuoTactileButton(
                        "$hz Hz",
                        onClick = { onSendScaleCommand(ScaleCommand.StreamRate(hz)) },
                        accentColor = colors.accentCyan,
                        modifier = Modifier.weight(1f),
                        height = 34.dp,
                    )
                }
            }
        }

        SkeuoTactileButton(
            label = stringResource(R.string.settings_clear_chat),
            onClick = onClearChat,
            accentColor = colors.ledCrimsonAlert,
            modifier = Modifier.fillMaxWidth(),
        )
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
        Text(label, style = SkeuoTypography.body, color = colors.lcdDigitPrimary)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
