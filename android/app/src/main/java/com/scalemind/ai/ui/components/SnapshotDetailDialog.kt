package com.scalemind.ai.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.scalemind.ai.R
import com.scalemind.core.ai.snapshot.SnapshotMetadata
import com.scalemind.core.ai.snapshot.SnapshotMetadataCodec
import com.scalemind.core.data.entity.MeasurementLogEntity
import com.scalemind.core.ui.components.SkeuoChip
import com.scalemind.core.ui.components.SkeuoIconButton
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.i18n.ScaleFormatting
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Clean proportional Skeuomorphic popup showing full details of a Cockpit snapshot:
 * sequential number, full local timestamp, 2x2 metric grid (Weight, Temp, Timer, Flow),
 * optional vessel/unit/note, Copy Detail, Ask AI, and 2-tap safe Delete.
 */
@Composable
fun SnapshotDetailDialog(
    log: MeasurementLogEntity,
    seqNumber: Int,
    onCopyDetail: (MeasurementLogEntity, Int, SnapshotMetadata) -> Unit,
    onAskAi: ((MeasurementLogEntity, Int, SnapshotMetadata) -> Unit)? = null,
    onDelete: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    val meta = remember(log.note) { SnapshotMetadataCodec.decode(log.note) }
    var armedDelete by remember { mutableStateOf(false) }

    LaunchedEffect(armedDelete) {
        if (armedDelete) {
            delay(3_000L)
            armedDelete = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(colors.chassisBackground)
                .border(1.dp, colors.dividerHairline, RoundedCornerShape(18.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.snap_detail_title, seqNumber),
                        style = SkeuoTypography.cardTitle.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
                        color = colors.lcdDigitPrimary,
                    )
                    Text(
                        text = HistoryFormatters.formatTimestamp(log.loggedAtMs),
                        style = SkeuoTypography.chipLabel,
                        color = colors.cyanText,
                    )
                }
                SkeuoIconButton(
                    icon = SkeuoIcons.Close,
                    contentDescription = stringResource(R.string.settings_close),
                    onClick = onDismiss,
                    size = 38.dp,
                )
            }

            // 2x2 Recessed Metric Grid
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SnapshotMetricTile(
                        label = stringResource(R.string.snap_metric_weight),
                        value = String.format(Locale.US, "%.2f g", log.weightGrams),
                        valueColor = colors.emeraldText,
                        icon = SkeuoIcons.Gauge,
                        modifier = Modifier.weight(1f),
                    )
                    SnapshotMetricTile(
                        label = stringResource(R.string.snap_metric_temp),
                        value = log.tempCelsius?.let { String.format(Locale.US, "%.1f °C", it) } ?: "--.- °C",
                        valueColor = if (log.tempCelsius != null) colors.amberText else colors.labelEngraved,
                        icon = SkeuoIcons.Flame,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SnapshotMetricTile(
                        label = stringResource(R.string.snap_metric_timer),
                        value = meta.timerFormatted ?: "--:--.-",
                        valueColor = if (meta.timerFormatted != null) colors.cyanText else colors.labelEngraved,
                        icon = SkeuoIcons.History,
                        modifier = Modifier.weight(1f),
                    )
                    SnapshotMetricTile(
                        label = stringResource(R.string.snap_metric_flow),
                        value = meta.flowRateGs?.let { String.format(Locale.US, "%+.2f g/s", it) } ?: "--",
                        valueColor = if (meta.flowRateGs != null) colors.lcdDigitPrimary else colors.labelEngraved,
                        icon = SkeuoIcons.UnitSwap,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Optional metadata details (vessel, unit, note)
            if (!meta.vesselName.isNullOrBlank() || !meta.unitSymbol.isNullOrBlank() || meta.plainNote.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.dividerHairline, RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (!meta.vesselName.isNullOrBlank()) {
                        DetailInfoRow(stringResource(R.string.snap_metric_vessel), meta.vesselName!!)
                    }
                    if (!meta.unitSymbol.isNullOrBlank()) {
                        val unitDisplay = ScaleFormatting.formatUnitConversionHint(log.weightGrams, meta.unitSymbol)
                            ?: meta.unitSymbol!!.uppercase(Locale.US)
                        DetailInfoRow(stringResource(R.string.snap_metric_unit), unitDisplay)
                    }
                    if (meta.plainNote.isNotBlank()) {
                        DetailInfoRow(stringResource(R.string.snap_metric_note), meta.plainNote)
                    }
                }
            }

            Spacer(Modifier.height(2.dp))

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SkeuoTactileButton(
                    label = stringResource(R.string.snap_copy_detail),
                    icon = SkeuoIcons.Copy,
                    accentColor = colors.accentCyan,
                    height = 42.dp,
                    horizontalPadding = 10.dp,
                    onClick = { onCopyDetail(log, seqNumber, meta) },
                    modifier = Modifier.weight(1f),
                )
                if (onAskAi != null) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.snap_ask_ai),
                        icon = SkeuoIcons.Assistant,
                        selected = true,
                        accentColor = colors.ledEmeraldActive,
                        height = 42.dp,
                        horizontalPadding = 10.dp,
                        onClick = {
                            onDismiss()
                            onAskAi(log, seqNumber, meta)
                        },
                        modifier = Modifier.weight(1.1f),
                    )
                }
                if (armedDelete) {
                    SkeuoChip(
                        label = stringResource(R.string.confirm_tap_delete),
                        selected = true,
                        accentColor = colors.ledCrimsonAlert,
                        onClick = {
                            armedDelete = false
                            onDelete(log.id)
                            onDismiss()
                        },
                    )
                } else {
                    SkeuoIconButton(
                        icon = SkeuoIcons.Trash,
                        contentDescription = stringResource(com.scalemind.feature.assistant.R.string.common_delete),
                        onClick = { armedDelete = true },
                        isDestructive = true,
                        size = 42.dp,
                    )
                }
            }
        }
    }
}

@Composable
private fun SnapshotMetricTile(
    label: String,
    value: String,
    valueColor: Color,
    icon: ImageVector,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.dividerHairline, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.labelEngraved,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label.uppercase(Locale.US),
                style = SkeuoTypography.microLabel,
                color = colors.labelEngraved,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = value,
            style = SkeuoTypography.readoutSecondary.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DetailInfoRow(label: String, value: String) {
    val colors = LocalSkeuoColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = SkeuoTypography.microLabel,
            color = colors.labelEngraved,
        )
        Text(
            text = value,
            style = SkeuoTypography.chipLabel.copy(fontWeight = FontWeight.SemiBold),
            color = colors.lcdDigitPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
