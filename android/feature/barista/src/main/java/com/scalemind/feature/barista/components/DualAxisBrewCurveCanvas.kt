package com.scalemind.feature.barista.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.feature.barista.engine.BaristaChartPoint
import com.scalemind.feature.barista.ui.rememberBaristaAccents
import java.util.Locale

@Composable
fun DualAxisBrewCurveCanvas(
    points: List<BaristaChartPoint>,
    modifier: Modifier = Modifier,
    ghostPoints: List<BaristaChartPoint> = emptyList(),
    targetMaxMassGrams: Float = 250f,
    targetFlowMinGs: Float = 3.0f,
    targetFlowMaxGs: Float = 4.5f,
    scrubFraction: Float? = null,
    onScrubFractionChange: ((Float) -> Unit)? = null,
) {
    val colors = LocalSkeuoColors.current
    val accents = rememberBaristaAccents()

    val maxMass = maxOf(
        targetMaxMassGrams.coerceAtLeast(40f),
        points.maxOfOrNull { it.massGrams } ?: 0f,
        ghostPoints.maxOfOrNull { it.massGrams } ?: 0f,
    )
    val maxFlow = maxOf(
        10f,
        points.maxOfOrNull { it.flowRateGs }?.let { it * 1.15f } ?: 0f,
    )
    val maxDurationMs = maxOf(
        30_000L,
        points.lastOrNull()?.timestampMs ?: 0L,
        ghostPoints.lastOrNull()?.timestampMs ?: 0L,
    )

    Column(
        modifier = modifier
            .drawBehind {
                val r = 16.dp.toPx()
                drawRoundRect(color = colors.bezelRecessed, cornerRadius = CornerRadius(r, r))
                drawRoundRect(
                    color = colors.lcdScreenBackground,
                    topLeft = Offset(3.dp.toPx(), 3.dp.toPx()),
                    size = Size(size.width - 6.dp.toPx(), size.height - 6.dp.toPx()),
                    cornerRadius = CornerRadius(r - 2.dp.toPx(), r - 2.dp.toPx()),
                )
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = String.format(Locale.US, "Y1: 0-%.0fg", maxMass),
                style = SkeuoTypography.microLabel.copy(fontSize = 10.sp),
                color = colors.cyanText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = String.format(Locale.US, "BAND %.1f-%.1f", targetFlowMinGs, targetFlowMaxGs),
                style = SkeuoTypography.microLabel.copy(fontSize = 10.sp),
                color = colors.emeraldText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = String.format(Locale.US, "Y2: 0-%.0fg/s", maxFlow),
                style = SkeuoTypography.microLabel.copy(fontSize = 10.sp),
                color = accents.flowCurveAmberText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(top = 6.dp)
                .then(
                    if (onScrubFractionChange != null) {
                        Modifier
                            .pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    if (size.width > 0) {
                                        onScrubFractionChange((offset.x / size.width).coerceIn(0f, 1f))
                                    }
                                }
                            }
                            .pointerInput(Unit) {
                                detectHorizontalDragGestures { change, _ ->
                                    change.consume()
                                    if (size.width > 0) {
                                        onScrubFractionChange((change.position.x / size.width).coerceIn(0f, 1f))
                                    }
                                }
                            }
                    } else {
                        Modifier
                    },
                ),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                for (i in 1..3) {
                    val y = size.height * (i / 4f)
                    drawLine(
                        color = colors.labelEngraved.copy(alpha = 0.2f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.dp.toPx(),
                    )
                }

                val bandTop = size.height - ((targetFlowMaxGs / maxFlow).coerceIn(0f, 1f) * size.height)
                val bandBottom = size.height - ((targetFlowMinGs / maxFlow).coerceIn(0f, 1f) * size.height)
                if (bandBottom > bandTop) {
                    drawRect(
                        color = accents.targetBandEmerald,
                        topLeft = Offset(0f, bandTop),
                        size = Size(size.width, bandBottom - bandTop),
                    )
                }

                fun buildCurves(series: List<BaristaChartPoint>): Pair<Path, Path> {
                    val massPath = Path()
                    val flowPath = Path()
                    series.forEachIndexed { idx, pt ->
                        val x = ((pt.timestampMs.toFloat() / maxDurationMs.toFloat()).coerceIn(0f, 1f)) * size.width
                        val yMass = size.height - ((pt.massGrams / maxMass).coerceIn(0f, 1f) * size.height)
                        val yFlow = size.height - ((pt.flowRateGs / maxFlow).coerceIn(0f, 1f) * size.height)
                        if (idx == 0) {
                            massPath.moveTo(x, yMass)
                            flowPath.moveTo(x, yFlow)
                        } else {
                            massPath.lineTo(x, yMass)
                            flowPath.lineTo(x, yFlow)
                        }
                    }
                    return massPath to flowPath
                }

                if (ghostPoints.size >= 2) {
                    val (ghostMass, ghostFlow) = buildCurves(ghostPoints)
                    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                    drawPath(
                        path = ghostMass,
                        color = accents.ghostCurveGrey,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, pathEffect = dashEffect),
                    )
                    drawPath(
                        path = ghostFlow,
                        color = accents.ghostCurveGrey.copy(alpha = 0.25f),
                        style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, pathEffect = dashEffect),
                    )
                }

                if (points.size >= 2) {
                    val (massPath, flowPath) = buildCurves(points)
                    drawPath(
                        path = massPath,
                        color = accents.massCurveCyan,
                        style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round),
                    )
                    drawPath(
                        path = flowPath,
                        color = accents.flowCurveAmber,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                    )
                }

                if (scrubFraction != null) {
                    val sx = scrubFraction.coerceIn(0f, 1f) * size.width
                    drawLine(
                        color = colors.lcdDigitPrimary.copy(alpha = 0.78f),
                        start = Offset(sx, 0f),
                        end = Offset(sx, size.height),
                        strokeWidth = 1.5.dp.toPx(),
                    )
                }
            }
        }

        val midSec = (maxDurationMs / 2000L).toInt()
        val endSec = (maxDurationMs / 1000L).toInt()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("00:00", style = SkeuoTypography.microLabel.copy(fontSize = 10.sp), color = colors.labelEngraved)
            Text(
                String.format(Locale.US, "%02d:%02d", midSec / 60, midSec % 60),
                style = SkeuoTypography.microLabel.copy(fontSize = 10.sp),
                color = colors.labelEngraved,
            )
            Text(
                String.format(Locale.US, "%02d:%02d", endSec / 60, endSec % 60),
                style = SkeuoTypography.microLabel.copy(fontSize = 10.sp),
                color = colors.labelEngraved,
            )
        }
    }
}
