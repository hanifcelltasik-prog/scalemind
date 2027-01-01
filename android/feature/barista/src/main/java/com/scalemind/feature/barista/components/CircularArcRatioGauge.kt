package com.scalemind.feature.barista.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.feature.barista.R
import com.scalemind.feature.barista.ui.rememberBaristaAccents
import java.util.Locale

@Composable
fun CircularArcRatioGauge(
    currentWeightGrams: Float,
    targetWaterGrams: Float,
    liveRatio: Float,
    targetRatio: Float,
    isEspressoMode: Boolean,
    isInTargetZone: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val accents = rememberBaristaAccents()
    val rawProgress = if (targetWaterGrams > 0f) {
        (currentWeightGrams / targetWaterGrams).coerceIn(0f, 1.25f)
    } else {
        0f
    }
    val animatedFill by animateFloatAsState(
        targetValue = rawProgress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 80),
        label = "baristaArcFill",
    )

    Box(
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
            .padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .sizeIn(minWidth = 148.dp, minHeight = 148.dp, maxWidth = 228.dp, maxHeight = 228.dp)
                .fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokePx = (size.minDimension * 0.06f).coerceIn(7.dp.toPx(), 13.dp.toPx())
                val arcSize = Size(size.width - strokePx * 2, size.height - strokePx * 2)
                val arcTopLeft = Offset(strokePx, strokePx)

                drawArc(
                    color = colors.bezelRecessed,
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )

                val arcColor = when {
                    isInTargetZone -> colors.ledEmeraldActive
                    rawProgress > 1.05f -> colors.ledCrimsonAlert
                    else -> accents.peelAmber
                }
                drawArc(
                    color = arcColor,
                    startAngle = 135f,
                    sweepAngle = 270f * animatedFill,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )

                // Stylized V60 dripper + carafe (or Espresso demitasse) with animated liquid level
                val unit = size.minDimension / 200f
                val cx = size.width / 2f
                val cy = size.height / 2f - 10f * unit
                val vesselPath = Path().apply {
                    if (isEspressoMode) {
                        moveTo(cx - 26f * unit, cy - 10f * unit)
                        lineTo(cx + 26f * unit, cy - 10f * unit)
                        lineTo(cx + 18f * unit, cy + 20f * unit)
                        lineTo(cx - 18f * unit, cy + 20f * unit)
                        close()
                    } else {
                        moveTo(cx - 26f * unit, cy - 28f * unit)
                        lineTo(cx + 26f * unit, cy - 28f * unit)
                        lineTo(cx + 6f * unit, cy - 4f * unit)
                        lineTo(cx - 6f * unit, cy - 4f * unit)
                        close()

                        moveTo(cx - 18f * unit, cy - 2f * unit)
                        lineTo(cx + 18f * unit, cy - 2f * unit)
                        lineTo(cx + 28f * unit, cy + 26f * unit)
                        lineTo(cx - 28f * unit, cy + 26f * unit)
                        close()
                    }
                }

                val fillTop = if (isEspressoMode) cy - 10f * unit else cy - 2f * unit
                val fillBottom = if (isEspressoMode) cy + 20f * unit else cy + 26f * unit
                val liquidY = fillBottom - ((fillBottom - fillTop) * animatedFill)
                clipPath(vesselPath) {
                    drawRect(
                        color = accents.coffeeLiquid,
                        topLeft = Offset(cx - 34f * unit, liquidY),
                        size = Size(68f * unit, fillBottom - liquidY + 4f * unit),
                    )
                }
                drawPath(
                    path = vesselPath,
                    color = colors.labelEngraved.copy(alpha = 0.8f),
                    style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round),
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(1.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp),
            ) {
                Text(
                    text = String.format(Locale.US, "1:%.1f", liveRatio),
                    style = SkeuoTypography.readoutSecondary.copy(fontSize = 18.sp),
                    color = colors.lcdDigitPrimary,
                    maxLines = 1,
                )
                Text(
                    text = "${stringResource(R.string.barista_label_target_ratio)} 1:${String.format(Locale.US, "%.1f", targetRatio)}",
                    style = SkeuoTypography.microLabel.copy(fontSize = 10.sp),
                    color = colors.labelEngraved,
                    maxLines = 1,
                )
            }
        }
    }
}
