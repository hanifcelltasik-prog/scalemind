package com.scalemind.feature.barista.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.feature.barista.engine.RatioKind
import com.scalemind.feature.barista.ui.rememberBaristaAccents
import java.util.Locale

/**
 * Horizontal ratio progress bar modeled on Timemore's RatioProgressView:
 * Target marker is pinned at 80% (MARKER_POSITION_RATIO = 0.8f) so the right 20%
 * clearly visualizes overshoot/exceeded pours (100%-125% of target).
 */
@Composable
fun RatioProgressBar(
    currentWeightGrams: Float,
    targetWaterGrams: Float,
    ratioKind: RatioKind,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val accents = rememberBaristaAccents()

    val maxTrackGrams = (targetWaterGrams * 1.25f).coerceAtLeast(1f)
    val rawFill = if (targetWaterGrams > 0f) (currentWeightGrams / maxTrackGrams).coerceIn(0f, 1f) else 0f
    val animFill by animateFloatAsState(
        targetValue = rawFill,
        animationSpec = tween(durationMillis = 80),
        label = "ratioProgressFill",
    )
    val isOvershoot = targetWaterGrams > 0f && currentWeightGrams > targetWaterGrams * 1.03f
    val isNearOrHit = targetWaterGrams > 0f && currentWeightGrams >= targetWaterGrams * 0.90f && !isOvershoot
    val fillColor = when {
        isOvershoot -> colors.ledCrimsonAlert
        isNearOrHit -> colors.ledEmeraldActive
        else -> accents.massCurveCyan
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val label = if (ratioKind == RatioKind.POWDER_LIQUID) "YIELD" else "WATER"
            Text(
                text = String.format(Locale.US, "%s %.0f / %.0fg", label, currentWeightGrams, targetWaterGrams),
                style = SkeuoTypography.microLabel.copy(fontSize = 9.5.sp),
                color = colors.labelEngraved,
            )
            Text(
                text = if (isOvershoot) "+${(currentWeightGrams - targetWaterGrams).toInt()}g" else "100% @ 80%",
                style = SkeuoTypography.microLabel.copy(fontSize = 9.5.sp),
                color = when {
                    isOvershoot -> colors.crimsonText
                    isNearOrHit -> colors.emeraldText
                    else -> colors.labelEngraved
                },
            )
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp),
        ) {
            val r = CornerRadius(5.dp.toPx(), 5.dp.toPx())
            // Base track
            drawRoundRect(color = colors.bezelRecessed, cornerRadius = r)
            // Overshoot zone tint (80% -> 100%)
            val markerX = size.width * MARKER_POSITION_RATIO
            drawRect(
                color = colors.ledCrimsonAlert.copy(alpha = 0.14f),
                topLeft = Offset(markerX, 0f),
                size = Size(size.width - markerX, size.height),
            )
            // Active fill
            if (animFill > 0.005f) {
                drawRoundRect(
                    color = fillColor,
                    size = Size(size.width * animFill, size.height),
                    cornerRadius = r,
                )
            }
            // Fixed 80% target marker tick
            drawLine(
                color = colors.lcdDigitPrimary,
                start = Offset(markerX, -1.dp.toPx()),
                end = Offset(markerX, size.height + 1.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}

private const val MARKER_POSITION_RATIO = 0.8f
