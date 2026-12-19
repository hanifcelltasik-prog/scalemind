package com.scalemind.feature.cockpit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.scalemind.core.data.entity.MeasurementLogEntity
import com.scalemind.core.ui.components.AdaptiveSensorBay
import com.scalemind.core.ui.components.RecessedDigitalReadout
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import java.util.Locale

@Composable
fun CockpitScreen(
    formattedWeight: String,
    unitSymbol: String,
    liveWeightGrams: Float,
    formattedTemp: String?,
    isThermalAlert: Boolean,
    flowRateGs: Float,
    isStable: Boolean,
    isConnected: Boolean,
    isHeld: Boolean,
    timerFormatted: String,
    timerRunning: Boolean,
    recentLogs: List<MeasurementLogEntity>,
    onTare: () -> Unit,
    onToggleHold: () -> Unit,
    onNextUnit: () -> Unit,
    onToggleTimer: () -> Unit,
    onResetTimer: () -> Unit,
    onSaveLog: (String) -> Unit,
    onAskAiSkill: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val statusLabel = when {
        !isConnected -> stringResource(com.scalemind.core.ui.R.string.common_disconnected)
        isHeld -> stringResource(R.string.cockpit_hold)
        isStable -> stringResource(com.scalemind.core.ui.R.string.common_stable)
        else -> stringResource(com.scalemind.core.ui.R.string.common_measuring)
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            RecessedDigitalReadout(
                formattedWeight = if (isConnected) formattedWeight else "--.--",
                unitSymbol = unitSymbol,
                isStable = isStable,
                isConnected = isConnected,
                statusLabel = statusLabel,
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SkeuoTactileButton(
                    label = stringResource(R.string.cockpit_tare),
                    onClick = onTare,
                    accentColor = colors.ledEmeraldActive,
                    modifier = Modifier.weight(1f),
                )
                SkeuoTactileButton(
                    label = stringResource(R.string.cockpit_hold),
                    onClick = onToggleHold,
                    selected = isHeld,
                    accentColor = colors.ledAmberThermal,
                    modifier = Modifier.weight(1f),
                )
                SkeuoTactileButton(
                    label = unitSymbol.uppercase(),
                    onClick = onNextUnit,
                    accentColor = colors.accentCyan,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        item {
            AdaptiveSensorBay(
                formattedTemp = formattedTemp,
                labelConnected = stringResource(com.scalemind.core.ui.R.string.common_probe_active),
                labelDisconnected = stringResource(com.scalemind.core.ui.R.string.common_probe_detached),
                isAlert = isThermalAlert,
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SkeuoSectionCard(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.cockpit_flow), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = String.format(Locale.US, "%.2f g/s", flowRateGs),
                        style = SkeuoTypography.readoutSecondary,
                        color = colors.accentCyan,
                    )
                }
                SkeuoSectionCard(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.cockpit_timer), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = timerFormatted,
                        style = SkeuoTypography.readoutSecondary,
                        color = if (timerRunning) colors.ledEmeraldActive else colors.lcdDigitPrimary,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        SkeuoTactileButton(
                            label = if (timerRunning) "II" else "GO",
                            onClick = onToggleTimer,
                            selected = timerRunning,
                            height = 30.dp,
                            modifier = Modifier.weight(1f),
                        )
                        SkeuoTactileButton(
                            label = "RST",
                            onClick = onResetTimer,
                            height = 30.dp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        item {
            SkeuoSectionCard {
                Text(stringResource(R.string.cockpit_skills_title), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.skill_bakers),
                        onClick = { onAskAiSkill("roti 68") },
                        height = 36.dp,
                        modifier = Modifier.weight(1f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.skill_resin),
                        onClick = { onAskAiSkill("rasio resin 2:1") },
                        height = 36.dp,
                        modifier = Modifier.weight(1f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.skill_log),
                        onClick = { onSaveLog("GENERAL") },
                        accentColor = colors.ledEmeraldActive,
                        enabled = isConnected,
                        height = 36.dp,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (isConnected && liveWeightGrams > 0f) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = String.format(
                            Locale.US,
                            "V60 1:15 ≈ %.0f ml  |  Resin 2:1 Part B ≈ %.1f g",
                            liveWeightGrams * 15f,
                            liveWeightGrams * 0.5f,
                        ),
                        style = SkeuoTypography.body,
                        color = colors.labelEngraved,
                    )
                }
            }
        }

        item {
            Text(
                text = pluralStringResource(R.plurals.cockpit_log_count, recentLogs.size, recentLogs.size).uppercase(),
                style = SkeuoTypography.microLabel,
                color = colors.labelEngraved,
                modifier = Modifier.padding(top = 4.dp, start = 4.dp),
            )
        }

        items(recentLogs, key = { it.id }) { log ->
            SkeuoSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(log.label, style = SkeuoTypography.body.copy(fontWeight = FontWeight.SemiBold), color = colors.lcdDigitPrimary)
                        Text(log.category, style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                    }
                    Text(
                        text = String.format(Locale.US, "%.2f g", log.weightGrams),
                        style = SkeuoTypography.tactileLabel,
                        color = colors.accentCyan,
                    )
                }
            }
        }
    }
}
