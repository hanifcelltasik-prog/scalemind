package com.scalemind.ai.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.ai.R
import com.scalemind.core.ai.snapshot.SnapshotMetadata
import com.scalemind.core.ai.snapshot.SnapshotMetadataCodec
import com.scalemind.core.data.entity.MeasurementLogEntity
import com.scalemind.core.ui.components.SkeuoChip
import com.scalemind.core.ui.components.SkeuoIconButton
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Quick snapshot history bottom sheet triggered from Cockpit without leaving live telemetry.
 * Uses a proportional 2-line instrument card showing #seq, timestamp, weight, temp, timer,
 * and flow rate. Tapping any row opens [SnapshotDetailDialog].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnapshotHistorySheet(
    logs: List<MeasurementLogEntity>,
    totalCount: Int,
    onCopySummary: () -> Unit,
    onCopyDetail: (MeasurementLogEntity, Int, SnapshotMetadata) -> Unit,
    onAskAiSnapshot: ((MeasurementLogEntity, Int, SnapshotMetadata) -> Unit)? = null,
    onDeleteLog: (Long) -> Unit,
    onOpenFullLibrary: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    var armedDeleteId by remember { mutableLongStateOf(-1L) }
    var selectedSnapshot by remember { mutableStateOf<Pair<MeasurementLogEntity, Int>?>(null) }

    LaunchedEffect(armedDeleteId) {
        if (armedDeleteId > 0L) {
            delay(3_000L)
            armedDeleteId = -1L
        }
    }

    val effectiveTotal = maxOf(totalCount, logs.size)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.chassisBackground,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${stringResource(R.string.snap_sheet_title)} ($effectiveTotal)",
                        style = SkeuoTypography.cardTitle.copy(fontSize = 16.sp),
                        color = colors.lcdDigitPrimary,
                    )
                    if (logs.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.snap_tap_hint),
                            style = SkeuoTypography.microLabel,
                            color = colors.labelEngraved,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (logs.isNotEmpty()) {
                        SkeuoIconButton(
                            icon = SkeuoIcons.Copy,
                            contentDescription = stringResource(R.string.snap_copy_all),
                            onClick = onCopySummary,
                            accentColor = colors.accentCyan,
                            size = 38.dp,
                        )
                    }
                    SkeuoIconButton(
                        icon = SkeuoIcons.Close,
                        contentDescription = stringResource(R.string.settings_close),
                        onClick = onDismiss,
                        size = 38.dp,
                    )
                }
            }

            if (logs.isEmpty()) {
                SkeuoSectionCard {
                    Text(
                        text = stringResource(R.string.lib_no_snapshot),
                        style = SkeuoTypography.body,
                        color = colors.labelEngraved,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 390.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(logs, key = { _, item -> item.id }) { idx, log ->
                        val seq = (effectiveTotal - idx).coerceAtLeast(1)
                        val armed = armedDeleteId == log.id
                        SnapshotHistoryRowCard(
                            log = log,
                            seq = seq,
                            armedDelete = armed,
                            onClick = { selectedSnapshot = log to seq },
                            onArmDelete = { armedDeleteId = log.id },
                            onConfirmDelete = {
                                armedDeleteId = -1L
                                onDeleteLog(log.id)
                            },
                        )
                    }
                }
            }

            SkeuoTactileButton(
                label = stringResource(R.string.snap_open_library),
                icon = SkeuoIcons.Library,
                accentColor = colors.accentCyan,
                onClick = {
                    onDismiss()
                    onOpenFullLibrary()
                },
                modifier = Modifier.fillMaxWidth(),
                height = 42.dp,
            )
            Spacer(Modifier.height(12.dp))
        }
    }

    selectedSnapshot?.let { (log, seq) ->
        SnapshotDetailDialog(
            log = log,
            seqNumber = seq,
            onCopyDetail = onCopyDetail,
            onAskAi = onAskAiSnapshot?.let { cb ->
                { l, s, m ->
                    onDismiss()
                    cb(l, s, m)
                }
            },
            onDelete = onDeleteLog,
            onDismiss = { selectedSnapshot = null },
        )
    }
}

/**
 * Shared proportional 2-line card for Cockpit snapshots (used in both SnapshotHistorySheet
 * and Library -> History -> Snapshots).
 */
@Composable
fun SnapshotHistoryRowCard(
    log: MeasurementLogEntity,
    seq: Int,
    armedDelete: Boolean,
    onClick: () -> Unit,
    onArmDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val meta = remember(log.note) { SnapshotMetadataCodec.decode(log.note) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.dividerHairline, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Line 1: #seq badge + compact timestamp | bold Weight readout
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.12f))
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            ) {
                Text(
                    text = HistoryFormatters.formatShortNumber(seq),
                    style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Bold, fontSize = 11.sp),
                    color = colors.cyanText,
                )
            }
            Text(
                text = HistoryFormatters.formatTimestamp(log.loggedAtMs),
                style = SkeuoTypography.chipLabel.copy(fontSize = 12.sp),
                color = colors.labelEngraved,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = String.format(Locale.US, "%.2f g", log.weightGrams),
                style = SkeuoTypography.readoutSecondary.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold),
                color = colors.emeraldText,
                maxLines = 1,
            )
        }

        // Line 2: Temp / Timer / Flow / Vessel metadata chips + Delete button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                log.tempCelsius?.let { temp ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Icon(SkeuoIcons.Flame, contentDescription = null, tint = colors.amberText, modifier = Modifier.size(13.dp))
                        Text(
                            text = String.format(Locale.US, "%.1f°C", temp),
                            style = SkeuoTypography.chipLabel.copy(fontWeight = FontWeight.SemiBold, fontSize = 12.sp),
                            color = colors.amberText,
                            maxLines = 1,
                        )
                    }
                }
                meta.timerFormatted?.let { timer ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Icon(SkeuoIcons.History, contentDescription = null, tint = colors.cyanText, modifier = Modifier.size(13.dp))
                        Text(
                            text = timer,
                            style = SkeuoTypography.chipLabel.copy(fontWeight = FontWeight.SemiBold, fontSize = 12.sp),
                            color = colors.cyanText,
                            maxLines = 1,
                        )
                    }
                }
                if (!meta.vesselName.isNullOrBlank()) {
                    Text(
                        text = meta.vesselName!!,
                        style = SkeuoTypography.microLabel,
                        color = colors.lcdDigitPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else if (log.tempCelsius == null && meta.timerFormatted == null) {
                    Text(
                        text = log.label,
                        style = SkeuoTypography.microLabel,
                        color = colors.labelEngraved,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (armedDelete) {
                SkeuoChip(
                    label = stringResource(R.string.confirm_tap_delete),
                    selected = true,
                    accentColor = colors.ledCrimsonAlert,
                    onClick = onConfirmDelete,
                )
            } else {
                SkeuoIconButton(
                    icon = SkeuoIcons.Trash,
                    contentDescription = stringResource(com.scalemind.feature.assistant.R.string.common_delete),
                    onClick = onArmDelete,
                    isDestructive = true,
                    size = 30.dp,
                )
            }
        }
    }
}
