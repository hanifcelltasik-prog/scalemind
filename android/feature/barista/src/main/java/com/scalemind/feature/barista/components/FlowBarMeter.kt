package com.scalemind.feature.barista.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.feature.barista.ui.rememberBaristaAccents
import java.util.Locale
import kotlin.math.ceil

/**
 * 10-segment LED flow-rate bar meter modeled on Timemore LandscapeFlowBarView.
 * Highlights the optimal pour zone (3-5 g/s for Pour-Over, 1-3 g/s for Espresso).
 */
@Composable
fun FlowBarMeter(
    flowRateGs: Float,
    isEspressoMode: Boolean,
    modifier: Modifier = Modifier,
    maxFlowGs: Float = if (isEspressoMode) 5.0f else 10.0f,
) {
    val colors = LocalSkeuoColors.current
    val accents = rememberBaristaAccents()
    val segments = 10
    val activeCount = ceil((flowRateGs.coerceAtLeast(0f) / maxFlowGs) * segments).toInt().coerceIn(0, segments)
    val optimalRange = if (isEspressoMode) 2..6 else 3..5

    Column(
        modifier = modifier
            .width(34.dp)
            .drawBehind {
                drawRoundRect(
                    color = colors.bezelRecessed,
                    cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                )
            }
            .padding(horizontal = 5.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = String.format(Locale.US, "%.1f", flowRateGs),
            style = SkeuoTypography.microLabel.copy(fontSize = 8.5.sp),
            color = accents.flowCurveAmberText,
            maxLines = 1,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.Bottom),
        ) {
            for (seg in segments downTo 1) {
                val lit = seg <= activeCount
                val targetColor = when {
                    !lit -> colors.surfaceMuted.copy(alpha = 0.55f)
                    seg >= 9 -> colors.ledCrimsonAlert
                    seg in optimalRange -> colors.ledEmeraldActive
                    else -> accents.flowCurveAmber
                }
                val animColor by animateColorAsState(
                    targetValue = targetColor,
                    animationSpec = tween(durationMillis = 90),
                    label = "flowSeg_$seg",
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(3.dp))
                        .background(animColor),
                )
            }
        }
        Text(
            text = "g/s",
            style = SkeuoTypography.microLabel.copy(fontSize = 7.5.sp),
            color = colors.labelEngraved,
            maxLines = 1,
        )
    }
}
