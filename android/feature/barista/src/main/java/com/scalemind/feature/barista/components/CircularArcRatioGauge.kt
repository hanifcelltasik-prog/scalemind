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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.feature.barista.R
import com.scalemind.feature.barista.engine.RatioKind
import com.scalemind.feature.barista.ui.rememberBaristaAccents
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Precision 270-degree ratio arc gauge modeled on Timemore Black Mirror's LandscapeRatioGaugeView:
 * - 6 major ticks, 18 mid ticks, 90 minor ticks across a 1.2x (120%) max progress scale.
 * - Target marker arrow pinned at 100% target (5/6 of full arc) so overshoot is immediately visible.
 * - Smooth color interpolation (amber -> emerald in zone -> crimson on overshoot).
 * - Rotating needle indicator + animated V60 / Espresso carafe liquid fill.
 */
@Composable
fun CircularArcRatioGauge(
    currentWeightGrams: Float,
    targetWaterGrams: Float,
    liveRatio: Float,
    targetRatio: Float,
    isEspressoMode: Boolean,
    isInTargetZone: Boolean,
    modifier: Modifier = Modifier,
    ratioKind: RatioKind = if (isEspressoMode) RatioKind.POWDER_LIQUID else RatioKind.POWDER_WATER,
    setupComplete: Boolean = targetWaterGrams > 0f && targetRatio > 0f,
) {
    val colors = LocalSkeuoColors.current
    val accents = rememberBaristaAccents()

    val maxScaleRatio = 1.2f
    val rawFraction = if (setupComplete && targetWaterGrams > 0f) {
        (currentWeightGrams / targetWaterGrams).coerceIn(0f, maxScaleRatio)
    } else {
        0f
    }
    val animatedRawFraction by animateFloatAsState(
        targetValue = rawFraction,
        animationSpec = tween(durationMillis = 80),
        label = "baristaArcFraction",
    )
    val arcProgress = (animatedRawFraction / maxScaleRatio).coerceIn(0f, 1f)
    val fillFraction = animatedRawFraction.coerceIn(0f, 1f)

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
            .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .sizeIn(minWidth = 148.dp, minHeight = 148.dp, maxWidth = 236.dp, maxHeight = 236.dp)
                .fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val minDim = size.minDimension
                val unit = minDim / 200f
                val strokePx = (minDim * 0.045f).coerceIn(6.dp.toPx(), 10.dp.toPx())
                val tickOuterR = (minDim / 2f) - 4f * unit
                val arcR = tickOuterR - 14f * unit
                val arcSize = Size(arcR * 2f, arcR * 2f)
                val arcTopLeft = Offset(cx - arcR, cy - arcR)

                val startAngle = 135f
                val sweepAngle = 270f

                // 90 minor / 18 mid / 6 major ticks matching Black Mirror precision dial
                val minorCount = 90
                for (i in 0..minorCount) {
                    val f = i.toFloat() / minorCount.toFloat()
                    val deg = startAngle + (sweepAngle * f)
                    val rad = deg * PI / 180.0
                    val isMajor = i % 15 == 0
                    val isMid = !isMajor && i % 5 == 0
                    val innerInset = when {
                        isMajor -> 11f * unit
                        isMid -> 7.5f * unit
                        else -> 4.5f * unit
                    }
                    val tickColor = when {
                        i == 75 -> colors.ledEmeraldActive // 100% target major tick (5/6 of 120%)
                        i > 75 -> colors.ledCrimsonAlert.copy(alpha = if (isMajor) 0.9f else 0.45f)
                        isMajor -> colors.lcdDigitPrimary.copy(alpha = 0.72f)
                        isMid -> colors.labelEngraved.copy(alpha = 0.65f)
                        else -> colors.labelEngraved.copy(alpha = 0.30f)
                    }
                    val tickWidth = when {
                        isMajor -> 2.1f * unit
                        isMid -> 1.3f * unit
                        else -> 0.8f * unit
                    }
                    val pOut = Offset(cx + (cos(rad) * tickOuterR).toFloat(), cy + (sin(rad) * tickOuterR).toFloat())
                    val pIn = Offset(
                        cx + (cos(rad) * (tickOuterR - innerInset)).toFloat(),
                        cy + (sin(rad) * (tickOuterR - innerInset)).toFloat(),
                    )
                    drawLine(color = tickColor, start = pOut, end = pIn, strokeWidth = tickWidth, cap = StrokeCap.Round)
                }

                // Recessed track arc
                drawArc(
                    color = colors.bezelRecessed,
                    startAngle = startAngle,
                    sweepAngle = sweepAngle,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )

                // Interpolated progress color: amber -> emerald (near/in target) -> crimson (overshoot > 105%)
                val arcColor = when {
                    !setupComplete -> colors.labelEngraved.copy(alpha = 0.4f)
                    isInTargetZone -> colors.ledEmeraldActive
                    animatedRawFraction > 1.05f -> {
                        val t = ((animatedRawFraction - 1.05f) / 0.15f).coerceIn(0f, 1f)
                        lerp(colors.ledEmeraldActive, colors.ledCrimsonAlert, t)
                    }
                    animatedRawFraction >= 0.85f -> {
                        val t = ((animatedRawFraction - 0.85f) / 0.15f).coerceIn(0f, 1f)
                        lerp(accents.peelAmber, colors.ledEmeraldActive, t)
                    }
                    else -> accents.peelAmber
                }

                drawArc(
                    color = arcColor,
                    startAngle = startAngle,
                    sweepAngle = sweepAngle * arcProgress,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )

                // Target marker arrow pinned at 100% (fraction 1.0 / 1.2 = 5/6)
                val targetAngleDeg = startAngle + (sweepAngle * (1.0f / maxScaleRatio))
                val targetRad = targetAngleDeg * PI / 180.0
                val arrowTip = Offset(cx + (cos(targetRad) * (arcR + 1.5f * unit)).toFloat(), cy + (sin(targetRad) * (arcR + 1.5f * unit)).toFloat())
                val arrowLeft = Offset(
                    cx + (cos(targetRad - 0.08) * (arcR + 9f * unit)).toFloat(),
                    cy + (sin(targetRad - 0.08) * (arcR + 9f * unit)).toFloat(),
                )
                val arrowRight = Offset(
                    cx + (cos(targetRad + 0.08) * (arcR + 9f * unit)).toFloat(),
                    cy + (sin(targetRad + 0.08) * (arcR + 9f * unit)).toFloat(),
                )
                val arrowPath = Path().apply {
                    moveTo(arrowTip.x, arrowTip.y)
                    lineTo(arrowLeft.x, arrowLeft.y)
                    lineTo(arrowRight.x, arrowRight.y)
                    close()
                }
                drawPath(path = arrowPath, color = colors.ledEmeraldActive)

                // Rotating needle tip indicating live ratio position
                val needleDeg = startAngle + (sweepAngle * arcProgress)
                val needleRad = needleDeg * PI / 180.0
                val nOut = Offset(cx + (cos(needleRad) * (arcR + 2f * unit)).toFloat(), cy + (sin(needleRad) * (arcR + 2f * unit)).toFloat())
                val nIn = Offset(cx + (cos(needleRad) * (arcR - 14f * unit)).toFloat(), cy + (sin(needleRad) * (arcR - 14f * unit)).toFloat())
                drawLine(
                    color = colors.lcdDigitPrimary,
                    start = nIn,
                    end = nOut,
                    strokeWidth = 2.6f * unit,
                    cap = StrokeCap.Round,
                )

                // Stylized V60 dripper + carafe (or Espresso demitasse) with animated liquid fill
                val vcy = cy - 6f * unit
                val vesselPath = Path().apply {
                    if (isEspressoMode) {
                        moveTo(cx - 23f * unit, vcy - 10f * unit)
                        lineTo(cx + 23f * unit, vcy - 10f * unit)
                        lineTo(cx + 16f * unit, vcy + 18f * unit)
                        lineTo(cx - 16f * unit, vcy + 18f * unit)
                        close()
                    } else {
                        moveTo(cx - 22f * unit, vcy - 26f * unit)
                        lineTo(cx + 22f * unit, vcy - 26f * unit)
                        lineTo(cx + 5f * unit, vcy - 4f * unit)
                        lineTo(cx - 5f * unit, vcy - 4f * unit)
                        close()

                        moveTo(cx - 16f * unit, vcy - 2f * unit)
                        lineTo(cx + 16f * unit, vcy - 2f * unit)
                        lineTo(cx + 24f * unit, vcy + 24f * unit)
                        lineTo(cx - 24f * unit, vcy + 24f * unit)
                        close()
                    }
                }
                val fillTop = if (isEspressoMode) vcy - 10f * unit else vcy - 2f * unit
                val fillBottom = if (isEspressoMode) vcy + 18f * unit else vcy + 24f * unit
                val liquidY = fillBottom - ((fillBottom - fillTop) * fillFraction)
                clipPath(vesselPath) {
                    drawRect(
                        color = accents.coffeeLiquid,
                        topLeft = Offset(cx - 30f * unit, liquidY),
                        size = Size(60f * unit, fillBottom - liquidY + 4f * unit),
                    )
                }
                drawPath(
                    path = vesselPath,
                    color = colors.labelEngraved.copy(alpha = 0.8f),
                    style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(1.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp),
            ) {
                Text(
                    text = if (setupComplete) String.format(Locale.US, "1:%.1f", liveRatio) else "-:-",
                    style = SkeuoTypography.readoutSecondary.copy(fontSize = 18.sp),
                    color = colors.lcdDigitPrimary,
                    maxLines = 1,
                )
                val targetTitle = if (ratioKind == RatioKind.POWDER_LIQUID) {
                    stringResource(R.string.barista_label_yield_ratio)
                } else {
                    stringResource(R.string.barista_label_target_ratio)
                }
                Text(
                    text = if (setupComplete) {
                        "$targetTitle 1:${String.format(Locale.US, "%.1f", targetRatio)}"
                    } else {
                        "$targetTitle -:-"
                    },
                    style = SkeuoTypography.microLabel.copy(fontSize = 9.5.sp),
                    color = colors.labelEngraved,
                    maxLines = 1,
                )
            }
        }
    }
}
