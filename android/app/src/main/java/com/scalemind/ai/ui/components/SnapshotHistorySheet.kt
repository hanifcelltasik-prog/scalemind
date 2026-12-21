package com.scalemind.ai.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.ai.R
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
 * Displays sequential numbering (#N..#1), formatted local timestamp, weight, temp, and 2-tap safe delete.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnapshotHistorySheet(
    logs: List<MeasurementLogEntity>,
    totalCount: Int,
    onCopySummary: () -> Unit,
    onDeleteLog: (Long) -> Unit,
    onOpenFullLibrary: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    var armedDeleteId by remember { mutableLongStateOf(-1L) }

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
                Text(
                    text = "${stringResource(R.string.snap_sheet_title)} ($effectiveTotal)",
                    style = SkeuoTypography.cardTitle,
                    color = colors.lcdDigitPrimary,
                )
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
                        text = stringResource(R.string.lib_no_history),
                        style = SkeuoTypography.body,
                        color = colors.labelEngraved,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(logs, key = { _, item -> item.id }) { idx, log ->
                        val seq = (effectiveTotal - idx).coerceAtLeast(1)
                        val armed = armedDeleteId == log.id
                        SkeuoSectionCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = HistoryFormatters.formatShortNumber(seq),
                                    style = SkeuoTypography.tactileLabel.copy(fontWeight = FontWeight.Bold),
                                    color = colors.cyanText,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = log.label,
                                        style = SkeuoTypography.cardTitle.copy(fontSize = 14.sp),
                                        color = colors.lcdDigitPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = buildString {
                                            append(HistoryFormatters.formatTimestamp(log.loggedAtMs))
                                            append(" · ${log.category}")
                                            log.tempCelsius?.let { append(String.format(Locale.US, " · %.1f°C", it)) }
                                        },
                                        style = SkeuoTypography.microLabel,
                                        color = colors.labelEngraved,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = String.format(Locale.US, "%.2f g", log.weightGrams),
                                    style = SkeuoTypography.tactileLabel.copy(fontWeight = FontWeight.Bold),
                                    color = colors.emeraldText,
                                    maxLines = 1,
                                )
                                if (armed) {
                                    SkeuoChip(
                                        label = stringResource(R.string.confirm_tap_delete),
                                        selected = true,
                                        accentColor = colors.ledCrimsonAlert,
                                        onClick = {
                                            armedDeleteId = -1L
                                            onDeleteLog(log.id)
                                        },
                                    )
                                } else {
                                    SkeuoIconButton(
                                        icon = SkeuoIcons.Trash,
                                        contentDescription = stringResource(com.scalemind.feature.assistant.R.string.common_delete),
                                        onClick = { armedDeleteId = log.id },
                                        isDestructive = true,
                                        size = 34.dp,
                                    )
                                }
                            }
                        }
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
}
