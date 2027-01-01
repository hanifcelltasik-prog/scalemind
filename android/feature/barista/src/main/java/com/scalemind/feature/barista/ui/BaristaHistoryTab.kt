package com.scalemind.feature.barista.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.data.entity.BaristaSessionEntity
import com.scalemind.core.data.entity.BaristaTelemetryPointEntity
import com.scalemind.core.ui.components.SkeuoSectionHeader
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.feature.barista.R
import com.scalemind.feature.barista.components.DualAxisBrewCurveCanvas
import com.scalemind.feature.barista.components.ScaRadarChartCanvas
import com.scalemind.feature.barista.engine.BaristaChartPoint
import com.scalemind.feature.barista.export.BaristaExportEngine
import com.scalemind.feature.barista.export.BaristaExportMetadata
import com.scalemind.feature.barista.export.BaristaFlavorCodec
import com.scalemind.feature.barista.export.BaristaShareCardRenderer
import com.scalemind.feature.barista.export.BaristaTelemetryDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun BaristaHistoryTab(
    sessions: List<BaristaSessionEntity>,
    loadTelemetry: suspend (String) -> List<BaristaTelemetryPointEntity>,
    onUseAsGhostCurve: (BaristaSessionEntity, List<BaristaChartPoint>) -> Unit,
    onReplaySession: (BaristaSessionEntity, List<BaristaChartPoint>) -> Unit,
    onAskAiReview: (BaristaSessionEntity) -> Unit,
    onDeleteSession: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val accents = rememberBaristaAccents()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedSession = sessions.firstOrNull { it.id == selectedSessionId } ?: sessions.firstOrNull()
    var telemetry by remember { mutableStateOf<List<BaristaTelemetryPointEntity>>(emptyList()) }
    var scrubFraction by remember { mutableFloatStateOf(0.5f) }
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(selectedSession?.id) {
        telemetry = if (selectedSession != null) {
            withContext(Dispatchers.IO) { loadTelemetry(selectedSession.id) }
        } else {
            emptyList()
        }
        scrubFraction = 0.5f
        confirmDeleteId = null
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SkeuoSectionHeader(title = stringResource(R.string.barista_history_title))

        if (sessions.isEmpty()) {
            Text(
                text = stringResource(R.string.barista_history_empty),
                style = SkeuoTypography.body,
                color = colors.labelEngraved,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            return@Column
        }

        if (selectedSession != null) {
            val chartPoints = remember(telemetry) {
                telemetry.map {
                    BaristaChartPoint(
                        timestampMs = it.timestampMs,
                        massGrams = it.weightGrams,
                        flowRateGs = it.flowRateGs,
                        temperatureCelsius = it.temperatureCelsius,
                    )
                }
            }
            val scrubbedPoint = remember(chartPoints, scrubFraction) {
                if (chartPoints.isEmpty()) null
                else {
                    val idx = ((chartPoints.size - 1) * scrubFraction).toInt().coerceIn(0, chartPoints.lastIndex)
                    chartPoints[idx]
                }
            }
            val isConfirmingDelete = confirmDeleteId == selectedSession.id
            val exportFailedFmt = stringResource(R.string.barista_export_failed)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        val r = 14.dp.toPx()
                        drawRoundRect(color = colors.surfaceElevated, cornerRadius = CornerRadius(r, r))
                        drawRoundRect(
                            color = colors.dividerHairline,
                            cornerRadius = CornerRadius(r, r),
                            style = Stroke(width = 1.dp.toPx()),
                        )
                    }
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "${selectedSession.beanName} | ${String.format(Locale.US, "%.1f / 5.0", selectedSession.overallRating)}",
                    style = SkeuoTypography.body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                    color = colors.lcdDigitPrimary,
                )
                Text(
                    text = String.format(
                        Locale.US,
                        "%s | %.1fg -> %.1fg (1:%.1f) | %02d:%02d | Peak %.1f g/s",
                        selectedSession.brewMode,
                        selectedSession.actualCoffeeGrams,
                        selectedSession.actualWaterGrams,
                        selectedSession.finalRatio,
                        selectedSession.durationSeconds / 60,
                        selectedSession.durationSeconds % 60,
                        selectedSession.peakFlowGs,
                    ),
                    style = SkeuoTypography.microLabel.copy(fontSize = 10.sp),
                    color = colors.labelEngraved,
                )

                DualAxisBrewCurveCanvas(
                    points = chartPoints,
                    targetMaxMassGrams = selectedSession.actualWaterGrams.coerceAtLeast(50f),
                    scrubFraction = if (chartPoints.isNotEmpty()) scrubFraction else null,
                    onScrubFractionChange = { scrubFraction = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(175.dp),
                )

                val scrubText = if (scrubbedPoint != null) {
                    val sec = (scrubbedPoint.timestampMs / 1000L).toInt()
                    val tempStr = scrubbedPoint.temperatureCelsius?.let { String.format(Locale.US, " | %.1f C", it) } ?: ""
                    String.format(
                        Locale.US,
                        "%02d:%02d | %.1fg | %.1f g/s%s",
                        sec / 60,
                        sec % 60,
                        scrubbedPoint.massGrams,
                        scrubbedPoint.flowRateGs,
                        tempStr,
                    )
                } else {
                    stringResource(R.string.barista_history_scrub_hint)
                }
                Text(
                    text = scrubText,
                    style = SkeuoTypography.microLabel,
                    color = colors.cyanText,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    ScaRadarChartCanvas(
                        acidity = selectedSession.ratingAcidity,
                        sweetness = selectedSession.ratingSweetness,
                        body = selectedSession.ratingBody,
                        bitterness = selectedSession.ratingBitterness,
                        clarity = selectedSession.ratingClarity,
                    )
                }

                val tags = remember(selectedSession.flavorTagsJson) {
                    BaristaFlavorCodec.decodeTagsJson(selectedSession.flavorTagsJson)
                }
                if (tags.isNotEmpty() || selectedSession.tastingNotes.isNotBlank()) {
                    Text(
                        text = (tags + listOfNotNull(selectedSession.tastingNotes.takeIf { it.isNotBlank() })).joinToString(" | "),
                        style = SkeuoTypography.body.copy(fontSize = 12.sp),
                        color = colors.lcdDigitPrimary.copy(alpha = 0.88f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.barista_history_use_ghost),
                        icon = SkeuoIcons.LineChart,
                        height = 40.dp,
                        horizontalPadding = 8.dp,
                        onClick = { onUseAsGhostCurve(selectedSession, chartPoints) },
                        accentColor = accents.massCurveCyan,
                        modifier = Modifier.weight(1.1f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.barista_replay_btn),
                        icon = SkeuoIcons.Play,
                        height = 40.dp,
                        horizontalPadding = 8.dp,
                        enabled = chartPoints.size >= 2,
                        onClick = { onReplaySession(selectedSession, chartPoints) },
                        accentColor = accents.peelAmber,
                        modifier = Modifier.weight(0.85f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.barista_btn_ask_ai_review),
                        icon = SkeuoIcons.Assistant,
                        height = 40.dp,
                        horizontalPadding = 8.dp,
                        onClick = { onAskAiReview(selectedSession) },
                        accentColor = colors.ledEmeraldActive,
                        modifier = Modifier.weight(1.05f),
                    )
                }

                val exportMeta = remember(selectedSession, tags) {
                    BaristaExportMetadata(
                        sessionId = selectedSession.id,
                        brewMode = selectedSession.brewMode,
                        beanName = selectedSession.beanName,
                        beanRoastLevel = selectedSession.beanRoastLevel,
                        grinderClicks = selectedSession.grinderClicks,
                        waterTempCelsius = selectedSession.waterTempCelsius,
                        actualCoffeeGrams = selectedSession.actualCoffeeGrams,
                        actualWaterGrams = selectedSession.actualWaterGrams,
                        durationSeconds = selectedSession.durationSeconds,
                        peakFlowGs = selectedSession.peakFlowGs,
                        finalRatio = selectedSession.finalRatio,
                        overallRating = selectedSession.overallRating,
                        ratingAcidity = selectedSession.ratingAcidity,
                        ratingSweetness = selectedSession.ratingSweetness,
                        ratingBody = selectedSession.ratingBody,
                        ratingBitterness = selectedSession.ratingBitterness,
                        ratingClarity = selectedSession.ratingClarity,
                        flavorTags = tags,
                        tastingNotes = selectedSession.tastingNotes,
                        brewedAtMs = selectedSession.brewedAtMs,
                    )
                }
                val dtoPoints = remember(telemetry) {
                    telemetry.map {
                        BaristaTelemetryDto(it.timestampMs, it.weightGrams, it.flowRateGs, it.temperatureCelsius)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.barista_history_export_csv),
                        icon = SkeuoIcons.FileExport,
                        height = 38.dp,
                        horizontalPadding = 8.dp,
                        onClick = {
                            scope.launch(Dispatchers.IO) {
                                val bytes = BaristaExportEngine.buildBrewSessionCsv(exportMeta, dtoPoints)
                                val res = BaristaShareCardRenderer.writeAndShareTextFile(
                                    context,
                                    "barista_${selectedSession.id.take(8)}.csv",
                                    "text/csv",
                                    bytes,
                                )
                                res.onFailure { err ->
                                    withContext(Dispatchers.Main) {
                                        Toast.makeText(
                                            context,
                                            String.format(Locale.getDefault(), exportFailedFmt, err.message ?: "error"),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.barista_history_export_json),
                        icon = SkeuoIcons.FileExport,
                        height = 38.dp,
                        horizontalPadding = 8.dp,
                        onClick = {
                            scope.launch(Dispatchers.IO) {
                                val json = BaristaExportEngine.buildBrewSessionJson(exportMeta, dtoPoints)
                                val res = BaristaShareCardRenderer.writeAndShareTextFile(
                                    context,
                                    "barista_${selectedSession.id.take(8)}.json",
                                    "application/json",
                                    json.toByteArray(Charsets.UTF_8),
                                )
                                res.onFailure { err ->
                                    withContext(Dispatchers.Main) {
                                        Toast.makeText(
                                            context,
                                            String.format(Locale.getDefault(), exportFailedFmt, err.message ?: "error"),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.barista_history_export_png),
                        icon = SkeuoIcons.Share,
                        height = 38.dp,
                        horizontalPadding = 8.dp,
                        onClick = {
                            val isDark = colors.isDark
                            val ptsCopy = telemetry.toList()
                            scope.launch(Dispatchers.IO) {
                                val res = BaristaShareCardRenderer.renderAndSharePng(
                                    context = context,
                                    session = selectedSession,
                                    points = ptsCopy,
                                    isDarkTheme = isDark,
                                )
                                res.onFailure { err ->
                                    withContext(Dispatchers.Main) {
                                        Toast.makeText(
                                            context,
                                            String.format(Locale.getDefault(), exportFailedFmt, err.message ?: "error"),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                            }
                        },
                        accentColor = accents.peelAmber,
                        modifier = Modifier.weight(1f),
                    )
                }

                SkeuoTactileButton(
                    label = if (isConfirmingDelete) {
                        stringResource(R.string.barista_history_delete_confirm)
                    } else {
                        stringResource(R.string.barista_history_delete)
                    },
                    icon = SkeuoIcons.Trash,
                    isDestructive = true,
                    height = 38.dp,
                    onClick = {
                        if (isConfirmingDelete) {
                            onDeleteSession(selectedSession.id)
                            confirmDeleteId = null
                        } else {
                            confirmDeleteId = selectedSession.id
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        sessions.forEach { session ->
            val active = session.id == selectedSession?.id
            SkeuoTactileButton(
                label = String.format(
                    Locale.US,
                    "%s | %.1fg (1:%.1f) | %.1f/5",
                    session.beanName,
                    session.actualWaterGrams,
                    session.finalRatio,
                    session.overallRating,
                ),
                selected = active,
                height = 42.dp,
                onClick = { selectedSessionId = session.id },
                accentColor = if (active) colors.ledEmeraldActive else null,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
