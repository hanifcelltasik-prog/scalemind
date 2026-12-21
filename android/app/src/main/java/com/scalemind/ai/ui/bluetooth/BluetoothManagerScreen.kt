package com.scalemind.ai.ui.bluetooth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.scalemind.ai.R
import com.scalemind.core.scalelink.transport.ConnectionStage
import com.scalemind.core.scalelink.transport.DiscoveredScaleDevice
import com.scalemind.core.scalelink.transport.LastConnectedScale
import com.scalemind.core.scalelink.transport.LinkDiagnostics
import com.scalemind.core.scalelink.transport.ScaleConnectionState
import com.scalemind.core.scalelink.transport.ScaleErrorReason
import com.scalemind.core.scalelink.transport.SignalLevel
import com.scalemind.core.scalelink.transport.TransportMode
import com.scalemind.core.ui.components.RecessedBezelBox
import com.scalemind.core.ui.components.SkeuoIconButton
import com.scalemind.core.ui.components.SkeuoLedDot
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoSegmentedBar
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import kotlin.math.ceil

private const val MODE_AUTO = 0
private const val MODE_SPP = 1
private const val MODE_BLE = 2

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BluetoothManagerScreen(
    connectionState: ScaleConnectionState,
    devices: List<DiscoveredScaleDevice>,
    isScanning: Boolean,
    isBtAvailable: Boolean,
    isBtEnabled: Boolean,
    hasBtPermissions: Boolean,
    isPermPermanentlyDenied: Boolean,
    isLocationReady: Boolean,
    diagnostics: LinkDiagnostics,
    scanError: ScaleErrorReason?,
    lastConnectedScale: LastConnectedScale?,
    autoConnectLastScale: Boolean,
    onRefreshSystemState: () -> Unit,
    onRequestBtPermissions: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onEnableBluetooth: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    onStartScan: (includeClassicImmediately: Boolean) -> Unit,
    onStopScan: () -> Unit,
    onConnectSmart: (DiscoveredScaleDevice) -> Unit,
    onConnectSpp: (String, String?) -> Unit,
    onConnectBle: (String, String?) -> Unit,
    onRetryLast: () -> Unit,
    onForgetLast: () -> Unit,
    onAutoConnectToggle: (Boolean) -> Unit,
    onDisconnect: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Refresh permissions, adapter, and location state automatically when returning from Android Settings.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                onRefreshSystemState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var filterScaleOnly by rememberSaveable { mutableStateOf(false) }
    var preferredModeIndex by rememberSaveable { mutableIntStateOf(MODE_AUTO) }

    val highlightedDevices = devices.filter { it.isSmartScaleCandidate }
    val otherDevices = if (filterScaleOnly) emptyList() else devices.filterNot { it.isSmartScaleCandidate }

    val canScan = isBtAvailable && isBtEnabled && hasBtPermissions && isLocationReady
    val activeAddress = when (connectionState) {
        is ScaleConnectionState.Connected -> connectionState.address
        is ScaleConnectionState.Connecting -> connectionState.address
        is ScaleConnectionState.Reconnecting -> connectionState.address
        else -> null
    }

    val connectDevice: (DiscoveredScaleDevice) -> Unit = { dev ->
        when (preferredModeIndex) {
            MODE_SPP -> {
                if (dev.supportsClassic) onConnectSpp(dev.address, dev.name)
                else onConnectSmart(dev)
            }
            MODE_BLE -> {
                if (dev.supportsBle) onConnectBle(dev.address, dev.name)
                else onConnectSmart(dev)
            }
            else -> onConnectSmart(dev)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.chassisBackground)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = SkeuoIcons.Bluetooth,
                    contentDescription = null,
                    tint = when (connectionState) {
                        is ScaleConnectionState.Connected -> colors.emeraldText
                        is ScaleConnectionState.Connecting, is ScaleConnectionState.Reconnecting -> colors.cyanText
                        is ScaleConnectionState.Error -> colors.crimsonText
                        ScaleConnectionState.Disconnected -> colors.labelEngraved
                    },
                    modifier = Modifier.size(22.dp),
                )
                Text(
                    text = stringResource(R.string.bt_sheet_title),
                    style = SkeuoTypography.cardTitle.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
                    color = colors.lcdDigitPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            SkeuoIconButton(
                icon = SkeuoIcons.Close,
                contentDescription = stringResource(R.string.settings_close),
                onClick = onClose,
                size = 44.dp,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 1. Primary Connection Status Bezel (One Thing Leads)
            ConnectionHeroStatusCard(
                connectionState = connectionState,
                diagnostics = diagnostics,
                lastConnectedScale = lastConnectedScale,
                canConnect = isBtAvailable && isBtEnabled && hasBtPermissions,
                onDisconnect = onDisconnect,
                onReconnectLast = onRetryLast,
                onForgetLast = onForgetLast,
            )

            // 2. Prerequisite Action Banners (API 23-35+ Safe)
            if (!isBtAvailable) {
                PrerequisiteBanner(
                    title = stringResource(R.string.bt_hw_unavailable),
                    description = null,
                    accentColor = colors.ledCrimsonAlert,
                    textColor = colors.crimsonText,
                    icon = SkeuoIcons.AlertTriangle,
                    actionLabel = null,
                    onAction = null,
                )
            } else {
                if (!hasBtPermissions) {
                    PrerequisiteBanner(
                        title = stringResource(R.string.bt_perm_needed),
                        description = if (isPermPermanentlyDenied) stringResource(R.string.bt_perm_permanent) else null,
                        accentColor = colors.ledAmberThermal,
                        textColor = colors.amberText,
                        icon = SkeuoIcons.AlertTriangle,
                        actionLabel = if (isPermPermanentlyDenied) {
                            stringResource(R.string.bt_open_settings)
                        } else {
                            stringResource(R.string.bt_grant_perm)
                        },
                        onAction = if (isPermPermanentlyDenied) onOpenAppSettings else onRequestBtPermissions,
                    )
                }
                if (!isBtEnabled) {
                    PrerequisiteBanner(
                        title = stringResource(R.string.bt_off_title),
                        description = stringResource(R.string.bt_off_desc),
                        accentColor = colors.ledAmberThermal,
                        textColor = colors.amberText,
                        icon = SkeuoIcons.Bluetooth,
                        actionLabel = stringResource(R.string.bt_enable_bt),
                        onAction = onEnableBluetooth,
                    )
                }
                if (hasBtPermissions && isBtEnabled && !isLocationReady) {
                    PrerequisiteBanner(
                        title = stringResource(R.string.bt_loc_title),
                        description = stringResource(R.string.bt_loc_desc),
                        accentColor = colors.ledAmberThermal,
                        textColor = colors.amberText,
                        icon = SkeuoIcons.LocationPin,
                        actionLabel = stringResource(R.string.bt_enable_loc),
                        onAction = onOpenLocationSettings,
                    )
                }
                if (scanError != null && scanError != ScaleErrorReason.BT_DISABLED &&
                    scanError != ScaleErrorReason.PERMISSION_DENIED &&
                    scanError != ScaleErrorReason.LOCATION_DISABLED
                ) {
                    PrerequisiteBanner(
                        title = localizedErrorText(scanError),
                        description = null,
                        accentColor = colors.ledCrimsonAlert,
                        textColor = colors.crimsonText,
                        icon = SkeuoIcons.AlertTriangle,
                        actionLabel = null,
                        onAction = null,
                    )
                }
            }

            // 3. Scan Controls & Smart Preferences
            SkeuoSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SkeuoTactileButton(
                        label = if (isScanning) stringResource(R.string.bt_stop_scan) else stringResource(R.string.bt_start_scan),
                        icon = if (isScanning) SkeuoIcons.Stop else SkeuoIcons.Search,
                        onClick = { if (isScanning) onStopScan() else onStartScan(!filterScaleOnly) },
                        enabled = canScan || isScanning,
                        selected = !isScanning && canScan,
                        accentColor = if (isScanning) colors.ledAmberThermal else colors.accentCyan,
                        height = 46.dp,
                        modifier = Modifier.weight(1f),
                    )
                    SkeuoTactileButton(
                        label = if (filterScaleOnly) {
                            stringResource(R.string.bt_filter_scale_only)
                        } else {
                            stringResource(R.string.bt_filter_show_all)
                        },
                        onClick = { filterScaleOnly = !filterScaleOnly },
                        selected = filterScaleOnly,
                        accentColor = colors.ledEmeraldActive,
                        height = 46.dp,
                        horizontalPadding = 12.dp,
                    )
                }

                AnimatedVisibility(visible = isScanning) {
                    Column(modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                        ScanSweepBar(color = colors.accentCyan, trackColor = colors.surfaceMuted)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.bt_scanning_progress, devices.size),
                            style = SkeuoTypography.microLabel,
                            color = colors.cyanText,
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.bt_mode_label).uppercase(),
                    style = SkeuoTypography.microLabel,
                    color = colors.labelEngraved,
                )
                Spacer(Modifier.height(6.dp))
                SkeuoSegmentedBar(
                    items = listOf(
                        stringResource(R.string.bt_mode_auto),
                        stringResource(R.string.bt_mode_spp),
                        stringResource(R.string.bt_mode_ble),
                    ),
                    selectedIndex = preferredModeIndex,
                    onSelect = { preferredModeIndex = it },
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when (preferredModeIndex) {
                        MODE_SPP -> stringResource(R.string.bt_mode_spp_hint)
                        MODE_BLE -> stringResource(R.string.bt_mode_ble_hint)
                        else -> stringResource(R.string.bt_mode_auto_hint)
                    },
                    style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Normal),
                    color = colors.labelEngraved,
                )

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onAutoConnectToggle(!autoConnectLastScale) }
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.bt_auto_connect_last),
                        style = SkeuoTypography.body.copy(fontSize = 13.sp),
                        color = colors.lcdDigitPrimary,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Switch(
                        checked = autoConnectLastScale,
                        onCheckedChange = onAutoConnectToggle,
                    )
                }
            }

            // 4. Highlighted SmartScale-Pro Section (Pinned on Top)
            if (highlightedDevices.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.bt_section_highlighted).uppercase(),
                    style = SkeuoTypography.microLabel,
                    color = colors.cyanText,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
                highlightedDevices.forEach { dev ->
                    val isThisActive = activeAddress != null && activeAddress.equals(dev.address, ignoreCase = true)
                    val isThisConnected = isThisActive && connectionState is ScaleConnectionState.Connected
                    val isThisBusy = isThisActive && (
                        connectionState is ScaleConnectionState.Connecting ||
                            connectionState is ScaleConnectionState.Reconnecting
                        )
                    val isLastUsed = lastConnectedScale?.address?.equals(dev.address, ignoreCase = true) == true
                    val resolvedMode = resolvePreferredMode(dev, preferredModeIndex)

                    HighlightedScaleCard(
                        device = dev,
                        resolvedMode = resolvedMode,
                        isConnected = isThisConnected,
                        isBusy = isThisBusy,
                        isLastUsed = isLastUsed,
                        canInteract = isBtAvailable && isBtEnabled && hasBtPermissions,
                        onPrimaryAction = {
                            if (isThisConnected || isThisBusy) {
                                onDisconnect()
                            } else {
                                connectDevice(dev)
                            }
                        },
                        onExplicitSpp = { onConnectSpp(dev.address, dev.name) },
                        onExplicitBle = { onConnectBle(dev.address, dev.name) },
                    )
                }
            } else {
                // Clean empty state when SmartScale-Pro hasn't appeared yet
                SkeuoSectionCard {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = SkeuoIcons.Bluetooth,
                            contentDescription = null,
                            tint = colors.labelEngraved.copy(alpha = 0.6f),
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = stringResource(R.string.bt_empty_title),
                            style = SkeuoTypography.cardTitle,
                            color = colors.lcdDigitPrimary,
                        )
                        Text(
                            text = if (filterScaleOnly && devices.isNotEmpty()) {
                                stringResource(R.string.bt_empty_filtered_hint)
                            } else {
                                stringResource(R.string.bt_empty_desc)
                            },
                            style = SkeuoTypography.body.copy(fontSize = 12.sp),
                            color = colors.labelEngraved,
                        )
                    }
                }
            }

            // 5. Secondary Devices List
            if (otherDevices.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.bt_section_others).uppercase(),
                    style = SkeuoTypography.microLabel,
                    color = colors.labelEngraved,
                    modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 4.dp),
                )
                otherDevices.forEach { dev ->
                    val isThisActive = activeAddress != null && activeAddress.equals(dev.address, ignoreCase = true)
                    val isThisConnected = isThisActive && connectionState is ScaleConnectionState.Connected
                    val isThisBusy = isThisActive && (
                        connectionState is ScaleConnectionState.Connecting ||
                            connectionState is ScaleConnectionState.Reconnecting
                        )
                    val resolvedMode = resolvePreferredMode(dev, preferredModeIndex)

                    SecondaryDeviceRow(
                        device = dev,
                        resolvedMode = resolvedMode,
                        isConnected = isThisConnected,
                        isBusy = isThisBusy,
                        canInteract = isBtAvailable && isBtEnabled && hasBtPermissions,
                        onAction = {
                            if (isThisConnected || isThisBusy) {
                                onDisconnect()
                            } else {
                                connectDevice(dev)
                            }
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectionHeroStatusCard(
    connectionState: ScaleConnectionState,
    diagnostics: LinkDiagnostics,
    lastConnectedScale: LastConnectedScale?,
    canConnect: Boolean,
    onDisconnect: () -> Unit,
    onReconnectLast: () -> Unit,
    onForgetLast: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    val ledColor = when (connectionState) {
        is ScaleConnectionState.Connected -> if (diagnostics.isStreamStale) colors.ledAmberThermal else colors.ledEmeraldActive
        is ScaleConnectionState.Connecting, is ScaleConnectionState.Reconnecting -> colors.accentCyan
        is ScaleConnectionState.Error -> colors.ledCrimsonAlert
        ScaleConnectionState.Disconnected -> colors.labelEngraved
    }
    val statusTextColor = when (connectionState) {
        is ScaleConnectionState.Connected -> if (diagnostics.isStreamStale) colors.amberText else colors.emeraldText
        is ScaleConnectionState.Connecting, is ScaleConnectionState.Reconnecting -> colors.cyanText
        is ScaleConnectionState.Error -> colors.crimsonText
        ScaleConnectionState.Disconnected -> colors.lcdDigitPrimary
    }

    val headline = when (connectionState) {
        is ScaleConnectionState.Connected -> stringResource(R.string.bt_status_connected, connectionState.deviceName)
        is ScaleConnectionState.Connecting -> stringResource(
            R.string.bt_status_connecting,
            connectionState.deviceName ?: DiscoveredScaleDevice.TARGET_HARDWARE_NAME,
        )
        is ScaleConnectionState.Reconnecting -> {
            val secs = ceil(connectionState.nextDelayMs / 1000.0).toInt().coerceAtLeast(1)
            stringResource(R.string.bt_status_reconnecting, connectionState.attempt, secs)
        }
        is ScaleConnectionState.Error -> localizedErrorText(connectionState.reason)
        ScaleConnectionState.Disconnected -> stringResource(R.string.bt_status_disconnected)
    }

    val subtitle = when (connectionState) {
        is ScaleConnectionState.Connected -> {
            if (diagnostics.isStreamStale) {
                stringResource(R.string.bt_status_stream_stale)
            } else {
                val modeStr = localizedModeName(connectionState.mode)
                "$modeStr  |  ${connectionState.address}"
            }
        }
        is ScaleConnectionState.Connecting -> localizedStageText(connectionState.stage)
        is ScaleConnectionState.Reconnecting -> connectionState.address ?: ""
        is ScaleConnectionState.Error -> connectionState.detail?.takeIf { it != connectionState.reason.name }
        ScaleConnectionState.Disconnected -> {
            if (lastConnectedScale != null) {
                stringResource(R.string.bt_last_scale_label, lastConnectedScale.name)
            } else {
                stringResource(R.string.bt_status_disconnected_hint)
            }
        }
    }

    RecessedBezelBox(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SkeuoLedDot(
                color = ledColor,
                active = connectionState !is ScaleConnectionState.Disconnected,
                size = 10.dp,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = headline,
                    style = SkeuoTypography.cardTitle.copy(fontWeight = FontWeight.Bold),
                    color = statusTextColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Normal),
                        color = colors.labelEngraved,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (connectionState is ScaleConnectionState.Connected) {
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                MetricBadge(
                    label = stringResource(R.string.bt_diag_rate, diagnostics.packetsPerSecond),
                    color = if (diagnostics.isStreamStale) colors.amberText else colors.emeraldText,
                    bg = (if (diagnostics.isStreamStale) colors.ledAmberThermal else colors.ledEmeraldActive)
                        .copy(alpha = if (colors.isDark) 0.16f else 0.12f),
                )
                val mtuVal = diagnostics.negotiatedMtu ?: connectionState.mtu
                if (mtuVal != null && connectionState.mode == TransportMode.BLE_GATT) {
                    MetricBadge(
                        label = stringResource(R.string.bt_diag_mtu, mtuVal),
                        color = colors.cyanText,
                        bg = colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.12f),
                    )
                }
                if (diagnostics.droppedFrames > 0L) {
                    MetricBadge(
                        label = stringResource(R.string.bt_diag_dropped, diagnostics.droppedFrames),
                        color = colors.amberText,
                        bg = colors.ledAmberThermal.copy(alpha = if (colors.isDark) 0.16f else 0.12f),
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        when (connectionState) {
            is ScaleConnectionState.Connected -> {
                SkeuoTactileButton(
                    label = stringResource(R.string.bt_disconnect),
                    icon = SkeuoIcons.Close,
                    onClick = onDisconnect,
                    isDestructive = true,
                    height = 44.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            is ScaleConnectionState.Connecting, is ScaleConnectionState.Reconnecting -> {
                SkeuoTactileButton(
                    label = stringResource(R.string.bt_action_cancel),
                    icon = SkeuoIcons.Stop,
                    onClick = onDisconnect,
                    isDestructive = true,
                    height = 44.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            is ScaleConnectionState.Error -> {
                if (lastConnectedScale != null && canConnect) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        SkeuoTactileButton(
                            label = stringResource(R.string.bt_action_retry),
                            icon = SkeuoIcons.Link,
                            onClick = onReconnectLast,
                            selected = true,
                            accentColor = colors.accentCyan,
                            height = 44.dp,
                            modifier = Modifier.weight(1f),
                        )
                        SkeuoTactileButton(
                            label = stringResource(R.string.bt_action_cancel),
                            onClick = onDisconnect,
                            height = 44.dp,
                        )
                    }
                }
            }
            ScaleConnectionState.Disconnected -> {
                if (lastConnectedScale != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        SkeuoTactileButton(
                            label = stringResource(R.string.bt_action_reconnect),
                            icon = SkeuoIcons.Link,
                            onClick = onReconnectLast,
                            enabled = canConnect,
                            selected = canConnect,
                            accentColor = colors.ledEmeraldActive,
                            height = 44.dp,
                            modifier = Modifier.weight(1f),
                        )
                        SkeuoTactileButton(
                            label = stringResource(R.string.bt_action_forget),
                            onClick = onForgetLast,
                            height = 44.dp,
                            horizontalPadding = 12.dp,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HighlightedScaleCard(
    device: DiscoveredScaleDevice,
    resolvedMode: TransportMode,
    isConnected: Boolean,
    isBusy: Boolean,
    isLastUsed: Boolean,
    canInteract: Boolean,
    onPrimaryAction: () -> Unit,
    onExplicitSpp: () -> Unit,
    onExplicitBle: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    val highlightAccent = if (isConnected) colors.ledEmeraldActive else colors.accentCyan
    val corner = 16.dp

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(corner))
            .drawBehind {
                val r = corner.toPx()
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(
                            highlightAccent.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                            colors.surfaceElevated,
                        ),
                    ),
                    cornerRadius = CornerRadius(r, r),
                )
                drawRoundRect(
                    color = highlightAccent,
                    cornerRadius = CornerRadius(r, r),
                    style = Stroke(width = 1.6.dp.toPx()),
                )
                drawLine(
                    color = colors.highlightTopEdge.copy(alpha = 0.65f),
                    start = Offset(r * 0.6f, 1.dp.toPx()),
                    end = Offset(size.width - r * 0.6f, 1.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            .padding(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            // Badges Row
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                MetricBadge(
                    label = if (isConnected) {
                        stringResource(R.string.bt_badge_connected)
                    } else {
                        stringResource(R.string.bt_badge_recommended)
                    },
                    color = if (isConnected) colors.emeraldText else colors.cyanText,
                    bg = highlightAccent.copy(alpha = if (colors.isDark) 0.22f else 0.16f),
                )
                if (device.isPaired) {
                    MetricBadge(
                        label = stringResource(R.string.bt_badge_paired),
                        color = colors.emeraldText,
                        bg = colors.ledEmeraldActive.copy(alpha = if (colors.isDark) 0.16f else 0.12f),
                    )
                }
                if (isLastUsed && !isConnected) {
                    MetricBadge(
                        label = stringResource(R.string.bt_badge_last_used),
                        color = colors.amberText,
                        bg = colors.ledAmberThermal.copy(alpha = if (colors.isDark) 0.16f else 0.12f),
                    )
                }
            }

            // Device identity + Signal Meter
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = device.name,
                        style = SkeuoTypography.cardTitle.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold),
                        color = colors.lcdDigitPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = device.address,
                        style = SkeuoTypography.microLabel.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = colors.labelEngraved,
                    )
                }
                RssiSignalMeter(signalLevel = device.signalLevel, rssi = device.rssi)
            }

            // 1-Tap Smart Connect Primary Action
            SkeuoTactileButton(
                label = when {
                    isConnected -> stringResource(R.string.bt_disconnect)
                    isBusy -> stringResource(R.string.bt_action_cancel)
                    else -> stringResource(R.string.bt_tap_to_connect_mode, localizedShortMode(resolvedMode))
                },
                icon = when {
                    isConnected -> SkeuoIcons.Close
                    isBusy -> SkeuoIcons.Stop
                    else -> SkeuoIcons.Link
                },
                onClick = onPrimaryAction,
                enabled = isConnected || isBusy || canInteract,
                selected = !isConnected && !isBusy && canInteract,
                isDestructive = isConnected || isBusy,
                accentColor = if (isConnected || isBusy) colors.ledCrimsonAlert else colors.ledEmeraldActive,
                height = 46.dp,
                modifier = Modifier.fillMaxWidth(),
            )

            // Secondary explicit transport override when both transports are available
            if (!isConnected && !isBusy && device.supportsClassic && device.supportsBle) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.bt_mode_spp),
                        onClick = onExplicitSpp,
                        enabled = canInteract,
                        accentColor = colors.accentCyan,
                        height = 38.dp,
                        modifier = Modifier.weight(1f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.bt_mode_ble),
                        onClick = onExplicitBle,
                        enabled = canInteract,
                        accentColor = colors.accentCyan,
                        height = 38.dp,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun SecondaryDeviceRow(
    device: DiscoveredScaleDevice,
    resolvedMode: TransportMode,
    isConnected: Boolean,
    isBusy: Boolean,
    canInteract: Boolean,
    onAction: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    SkeuoSectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = device.name,
                    style = SkeuoTypography.body.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.lcdDigitPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = device.address,
                        style = SkeuoTypography.microLabel.copy(fontFamily = FontFamily.Monospace),
                        color = colors.labelEngraved,
                    )
                    if (device.isPaired) {
                        Text(
                            text = stringResource(R.string.bt_badge_paired),
                            style = SkeuoTypography.microLabel,
                            color = colors.emeraldText,
                        )
                    }
                    Text(
                        text = localizedShortMode(resolvedMode),
                        style = SkeuoTypography.microLabel,
                        color = colors.cyanText,
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (device.rssi != null) {
                    RssiSignalMeter(signalLevel = device.signalLevel, rssi = device.rssi, compact = true)
                }
                SkeuoTactileButton(
                    label = when {
                        isConnected -> stringResource(R.string.bt_disconnect)
                        isBusy -> stringResource(R.string.bt_action_cancel)
                        else -> stringResource(R.string.bt_action_connect)
                    },
                    onClick = onAction,
                    enabled = isConnected || isBusy || canInteract,
                    isDestructive = isConnected || isBusy,
                    accentColor = colors.accentCyan,
                    height = 40.dp,
                    horizontalPadding = 12.dp,
                )
            }
        }
    }
}

@Composable
private fun PrerequisiteBanner(
    title: String,
    description: String?,
    accentColor: Color,
    textColor: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    actionLabel: String?,
    onAction: (() -> Unit)?,
) {
    val colors = LocalSkeuoColors.current
    val corner = 12.dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(corner))
            .background(accentColor.copy(alpha = if (colors.isDark) 0.14f else 0.10f))
            .drawBehind {
                drawRoundRect(
                    color = accentColor.copy(alpha = 0.65f),
                    cornerRadius = CornerRadius(corner.toPx(), corner.toPx()),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = textColor,
                modifier = Modifier.size(18.dp).padding(top = 1.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = SkeuoTypography.tactileLabel,
                    color = textColor,
                )
                if (!description.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = description,
                        style = SkeuoTypography.body.copy(fontSize = 12.sp),
                        color = colors.lcdDigitPrimary,
                    )
                }
            }
        }
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            SkeuoTactileButton(
                label = actionLabel,
                onClick = onAction,
                accentColor = accentColor,
                selected = true,
                height = 42.dp,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun MetricBadge(
    label: String,
    color: Color,
    bg: Color,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            style = SkeuoTypography.microLabel,
            color = color,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun RssiSignalMeter(
    signalLevel: SignalLevel,
    rssi: Int?,
    compact: Boolean = false,
) {
    val colors = LocalSkeuoColors.current
    val activeBars = when (signalLevel) {
        SignalLevel.EXCELLENT -> 4
        SignalLevel.GOOD -> 3
        SignalLevel.FAIR -> 2
        SignalLevel.WEAK -> 1
        SignalLevel.UNKNOWN -> 0
    }
    val barColor = when (signalLevel) {
        SignalLevel.EXCELLENT, SignalLevel.GOOD -> colors.ledEmeraldActive
        SignalLevel.FAIR -> colors.ledAmberThermal
        SignalLevel.WEAK -> colors.ledCrimsonAlert
        SignalLevel.UNKNOWN -> colors.labelEngraved.copy(alpha = 0.35f)
    }
    val label = when (signalLevel) {
        SignalLevel.EXCELLENT -> stringResource(R.string.bt_signal_excellent)
        SignalLevel.GOOD -> stringResource(R.string.bt_signal_good)
        SignalLevel.FAIR -> stringResource(R.string.bt_signal_fair)
        SignalLevel.WEAK -> stringResource(R.string.bt_signal_weak)
        SignalLevel.UNKNOWN -> stringResource(R.string.bt_signal_unknown)
    }
    val textDesc = if (rssi != null) "$label ($rssi dBm)" else label

    Column(
        horizontalAlignment = Alignment.End,
        modifier = Modifier.semantics {
            role = Role.Image
            contentDescription = textDesc
        },
    ) {
        Canvas(modifier = Modifier.width(22.dp).height(14.dp)) {
            val barW = 3.5.dp.toPx()
            val gap = (size.width - barW * 4f) / 3f
            for (i in 0 until 4) {
                val frac = (i + 1) / 4f
                val h = size.height * (0.3f + 0.7f * frac)
                val x = i * (barW + gap)
                val y = size.height - h
                drawRoundRect(
                    color = if (i < activeBars) barColor else colors.dividerHairline,
                    topLeft = Offset(x, y),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
                )
            }
        }
        if (!compact) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (rssi != null) "$label · $rssi dBm" else label,
                style = SkeuoTypography.microLabel.copy(fontSize = 9.sp),
                color = colors.labelEngraved,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ScanSweepBar(color: Color, trackColor: Color) {
    val transition = rememberInfiniteTransition(label = "btScanSweep")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "sweepPos",
    )
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(RoundedCornerShape(999.dp)),
    ) {
        drawRect(color = trackColor)
        val segW = size.width * 0.34f
        val startX = -segW + (size.width + segW) * progress
        drawRoundRect(
            color = color,
            topLeft = Offset(startX, 0f),
            size = Size(segW, size.height),
            cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
        )
    }
}

private fun resolvePreferredMode(device: DiscoveredScaleDevice, modeIndex: Int): TransportMode =
    when (modeIndex) {
        MODE_SPP -> if (device.supportsClassic) TransportMode.SPP_CLASSIC else device.recommendedMode
        MODE_BLE -> if (device.supportsBle) TransportMode.BLE_GATT else device.recommendedMode
        else -> device.recommendedMode
    }

@Composable
private fun localizedModeName(mode: TransportMode): String = when (mode) {
    TransportMode.SPP_CLASSIC -> stringResource(R.string.bt_mode_spp)
    TransportMode.BLE_GATT -> stringResource(R.string.bt_mode_ble)
}

@Composable
private fun localizedShortMode(mode: TransportMode): String = when (mode) {
    TransportMode.SPP_CLASSIC -> stringResource(R.string.bt_mode_spp_short)
    TransportMode.BLE_GATT -> stringResource(R.string.bt_mode_ble_short)
}

@Composable
private fun localizedStageText(stage: ConnectionStage): String = when (stage) {
    ConnectionStage.OPENING_SOCKET -> stringResource(R.string.bt_stage_opening_socket)
    ConnectionStage.CONNECTING_GATT -> stringResource(R.string.bt_stage_connecting_gatt)
    ConnectionStage.NEGOTIATING_MTU -> stringResource(R.string.bt_stage_negotiating_mtu)
    ConnectionStage.DISCOVERING_SERVICES -> stringResource(R.string.bt_stage_discovering_services)
    ConnectionStage.ENABLING_NOTIFICATIONS -> stringResource(R.string.bt_stage_enabling_notifications)
}

@Composable
private fun localizedErrorText(reason: ScaleErrorReason): String = when (reason) {
    ScaleErrorReason.BT_UNAVAILABLE -> stringResource(R.string.bt_err_bt_unavailable)
    ScaleErrorReason.BT_DISABLED -> stringResource(R.string.bt_err_bt_disabled)
    ScaleErrorReason.PERMISSION_DENIED -> stringResource(R.string.bt_err_perm_denied)
    ScaleErrorReason.LOCATION_DISABLED -> stringResource(R.string.bt_err_loc_disabled)
    ScaleErrorReason.INVALID_ADDRESS -> stringResource(R.string.bt_err_invalid_addr)
    ScaleErrorReason.SERVICE_NOT_FOUND -> stringResource(R.string.bt_err_service_not_found)
    ScaleErrorReason.SCAN_THROTTLED -> stringResource(R.string.bt_err_scan_throttled)
    ScaleErrorReason.SCAN_FAILED -> stringResource(R.string.bt_err_scan_failed)
    ScaleErrorReason.CONNECTION_LOST -> stringResource(R.string.bt_err_conn_lost)
    ScaleErrorReason.CONNECT_FAILED -> stringResource(R.string.bt_err_conn_failed)
}
