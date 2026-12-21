package com.scalemind.feature.cockpit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.data.entity.MeasurementLogEntity
import com.scalemind.core.ui.components.AdaptiveSensorBay
import com.scalemind.core.ui.components.RecessedDigitalReadout
import com.scalemind.core.ui.components.SkeuoFlowSparkline
import com.scalemind.core.ui.components.SkeuoIconButton
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import java.util.Locale

/**
 * Pure real-time metrology instrument console:
 * Weight LCD, Tare/Hold/Unit controls, DS18B20 thermal probe, Flow Rate (dm/dt) + Canvas sparkline, and Stopwatch/Timer.
 * Notes, commerce pricing, AI skills, and historical logs live in dedicated clusters (Niaga / Pustaka / Asisten).
 */
@Composable
fun CockpitScreen(
    formattedWeight: String,
    unitSymbol: String,
    liveWeightGrams: Float,
    formattedTemp: String?,
    isThermalAlert: Boolean,
    flowRateGs: Float,
    flowSamples: List<Float> = emptyList(),
    isStable: Boolean,
    isConnected: Boolean,
    isHeld: Boolean,
    timerFormatted: String,
    timerRunning: Boolean,
    activeContainerLabel: String? = null,
    onClearActiveContainer: () -> Unit = {},
    snapshotCount: Int = 0,
    snapshotFeedback: String? = null,
    snapshotFeedbackIsError: Boolean = false,
    onOpenHistorySheet: () -> Unit = {},
    recentLogs: List<MeasurementLogEntity> = emptyList(), // kept for API compatibility
    onTare: () -> Unit,
    onToggleHold: () -> Unit,
    onNextUnit: () -> Unit,
    onToggleTimer: () -> Unit,
    onResetTimer: () -> Unit,
    onSaveLog: (String) -> Unit,
    onAskAiSkill: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val statusLabel = when {
        !isConnected -> stringResource(com.scalemind.core.ui.R.string.common_disconnected)
        isHeld -> stringResource(R.string.cockpit_hold)
        isStable -> stringResource(com.scalemind.core.ui.R.string.common_stable)
        else -> stringResource(com.scalemind.core.ui.R.string.common_measuring)
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isLandscapeSplit = maxWidth >= 560.dp && maxWidth > maxHeight
        val primaryPane: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                RecessedDigitalReadout(
                    formattedWeight = if (isConnected) formattedWeight else "--.--",
                    unitSymbol = unitSymbol,
                    isStable = isStable,
                    isConnected = isConnected,
                    statusLabel = statusLabel,
                )
                if (activeContainerLabel != null) {
                    SkeuoSectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = SkeuoIcons.Vessel,
                                contentDescription = null,
                                tint = colors.cyanText,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = activeContainerLabel,
                                style = SkeuoTypography.body.copy(fontWeight = FontWeight.Medium),
                                color = colors.lcdDigitPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            SkeuoIconButton(
                                icon = SkeuoIcons.Close,
                                contentDescription = stringResource(com.scalemind.core.ui.R.string.common_cancel),
                                onClick = onClearActiveContainer,
                                size = 36.dp,
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.cockpit_tare),
                        icon = SkeuoIcons.Tare,
                        onClick = onTare,
                        accentColor = colors.ledEmeraldActive,
                        height = 50.dp,
                        horizontalPadding = 8.dp,
                        modifier = Modifier.weight(1f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.cockpit_hold),
                        icon = SkeuoIcons.Hold,
                        onClick = onToggleHold,
                        selected = isHeld,
                        accentColor = colors.ledAmberThermal,
                        height = 50.dp,
                        horizontalPadding = 8.dp,
                        modifier = Modifier.weight(1f),
                    )
                    SkeuoTactileButton(
                        label = unitSymbol.uppercase(Locale.US),
                        icon = SkeuoIcons.UnitSwap,
                        onClick = onNextUnit,
                        accentColor = colors.accentCyan,
                        height = 50.dp,
                        horizontalPadding = 8.dp,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (snapshotFeedback != null) {
                    Text(
                        text = snapshotFeedback,
                        style = SkeuoTypography.chipLabel.copy(fontWeight = FontWeight.SemiBold),
                        color = if (snapshotFeedbackIsError) colors.crimsonText else colors.emeraldText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.cockpit_save_snapshot),
                        icon = SkeuoIcons.Save,
                        onClick = { onSaveLog("GENERAL") },
                        selected = isConnected,
                        enabled = isConnected,
                        accentColor = colors.ledEmeraldActive,
                        height = 46.dp,
                        horizontalPadding = 8.dp,
                        modifier = Modifier.weight(1.35f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.cockpit_view_history, snapshotCount),
                        icon = SkeuoIcons.History,
                        onClick = onOpenHistorySheet,
                        accentColor = colors.accentCyan,
                        height = 46.dp,
                        horizontalPadding = 8.dp,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        val telemetryPane: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AdaptiveSensorBay(
                    formattedTemp = formattedTemp,
                    labelConnected = stringResource(com.scalemind.core.ui.R.string.common_probe_active),
                    labelDisconnected = stringResource(com.scalemind.core.ui.R.string.common_probe_detached),
                    isAlert = isThermalAlert,
                )
                SkeuoSectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.cockpit_flow).uppercase(Locale.US),
                            style = SkeuoTypography.microLabel,
                            color = colors.labelEngraved,
                        )
                        Text(
                            text = String.format(Locale.US, "%+.2f g/s", flowRateGs),
                            style = SkeuoTypography.readoutSecondary.copy(fontSize = 20.sp),
                            color = colors.cyanText,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    SkeuoFlowSparkline(samples = flowSamples)
                }
                SkeuoSectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.cockpit_timer).uppercase(Locale.US),
                                style = SkeuoTypography.microLabel,
                                color = colors.labelEngraved,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = timerFormatted,
                                style = SkeuoTypography.readoutSecondary.copy(fontSize = 28.sp, fontWeight = FontWeight.Bold),
                                color = if (timerRunning) colors.emeraldText else colors.lcdDigitPrimary,
                                maxLines = 1,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SkeuoIconButton(
                                icon = if (timerRunning) SkeuoIcons.Pause else SkeuoIcons.Play,
                                contentDescription = stringResource(R.string.cockpit_timer),
                                onClick = onToggleTimer,
                                selected = timerRunning,
                                accentColor = colors.ledEmeraldActive,
                                size = 46.dp,
                            )
                            SkeuoIconButton(
                                icon = SkeuoIcons.Reset,
                                contentDescription = stringResource(R.string.cockpit_timer_reset),
                                onClick = onResetTimer,
                                accentColor = colors.accentCyan,
                                size = 46.dp,
                            )
                        }
                    }
                }
            }
        }

        if (isLandscapeSplit) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1.05f)) { primaryPane() }
                Column(modifier = Modifier.weight(1f)) { telemetryPane() }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                primaryPane()
                telemetryPane()
            }
        }
    }
}
