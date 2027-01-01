package com.scalemind.feature.barista.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.feature.barista.R
import com.scalemind.feature.barista.ui.rememberBaristaAccents

/**
 * Lightweight 6-step interactive Canvas Brew Guide replacing Timemore's 6 binary GIF assets.
 */
@Composable
fun BaristaGuideCard(modifier: Modifier = Modifier) {
    val colors = LocalSkeuoColors.current
    val accents = rememberBaristaAccents()
    var stepIndex by rememberSaveable { mutableIntStateOf(0) }

    val titles = listOf(
        stringResource(R.string.barista_guide_s1_title),
        stringResource(R.string.barista_guide_s2_title),
        stringResource(R.string.barista_guide_s3_title),
        stringResource(R.string.barista_guide_s4_title),
        stringResource(R.string.barista_guide_s5_title),
        stringResource(R.string.barista_guide_s6_title),
    )
    val descriptions = listOf(
        stringResource(R.string.barista_guide_s1_desc),
        stringResource(R.string.barista_guide_s2_desc),
        stringResource(R.string.barista_guide_s3_desc),
        stringResource(R.string.barista_guide_s4_desc),
        stringResource(R.string.barista_guide_s5_desc),
        stringResource(R.string.barista_guide_s6_desc),
    )

    SkeuoSectionCard(modifier = modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.barista_guide_header, stepIndex + 1, titles.size),
                    style = SkeuoTypography.microLabel,
                    color = accents.peelAmberText,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (i in titles.indices) {
                        val active = i == stepIndex
                        Canvas(
                            modifier = Modifier
                                .height(6.dp)
                                .padding(horizontal = 1.dp)
                                .let { if (active) it.padding(horizontal = 2.dp) else it },
                        ) {
                            drawRoundRect(
                                color = if (active) accents.peelAmber else colors.dividerHairline,
                                size = Size(if (active) 16.dp.toPx() else 6.dp.toPx(), 6.dp.toPx()),
                                cornerRadius = CornerRadius(3.dp.toPx()),
                            )
                        }
                    }
                }
            }

            AnimatedContent(
                targetState = stepIndex,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "guideStep",
            ) { idx ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Canvas(
                        modifier = Modifier
                            .height(54.dp)
                            .padding(2.dp)
                            .weight(0.28f),
                    ) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                        val ink = colors.lcdDigitPrimary
                        val hi = accents.peelAmber
                        when (idx) {
                            0 -> { // Kettle heat
                                drawRoundRect(ink, Offset(cx - 14.dp.toPx(), cy - 10.dp.toPx()), Size(28.dp.toPx(), 24.dp.toPx()), CornerRadius(6.dp.toPx()), style = stroke)
                                drawLine(hi, Offset(cx + 14.dp.toPx(), cy - 4.dp.toPx()), Offset(cx + 22.dp.toPx(), cy - 12.dp.toPx()), strokeWidth = 2.2.dp.toPx(), cap = StrokeCap.Round)
                            }
                            1 -> { // Grinder dial
                                drawCircle(ink, radius = 16.dp.toPx(), center = Offset(cx, cy), style = stroke)
                                drawLine(hi, Offset(cx, cy), Offset(cx + 9.dp.toPx(), cy - 7.dp.toPx()), strokeWidth = 2.2.dp.toPx(), cap = StrokeCap.Round)
                            }
                            2 -> { // Weigh beans
                                drawLine(ink, Offset(cx - 18.dp.toPx(), cy + 12.dp.toPx()), Offset(cx + 18.dp.toPx(), cy + 12.dp.toPx()), strokeWidth = 2.4.dp.toPx(), cap = StrokeCap.Round)
                                drawCircle(hi, radius = 5.dp.toPx(), center = Offset(cx - 6.dp.toPx(), cy + 2.dp.toPx()))
                                drawCircle(hi, radius = 5.dp.toPx(), center = Offset(cx + 6.dp.toPx(), cy + 2.dp.toPx()))
                            }
                            3 -> { // Dripper + server
                                val cone = Path().apply {
                                    moveTo(cx - 16.dp.toPx(), cy - 16.dp.toPx())
                                    lineTo(cx + 16.dp.toPx(), cy - 16.dp.toPx())
                                    lineTo(cx + 4.dp.toPx(), cy - 2.dp.toPx())
                                    lineTo(cx - 4.dp.toPx(), cy - 2.dp.toPx())
                                    close()
                                }
                                drawPath(cone, hi, style = stroke)
                                drawRoundRect(ink, Offset(cx - 14.dp.toPx(), cy + 2.dp.toPx()), Size(28.dp.toPx(), 16.dp.toPx()), CornerRadius(4.dp.toPx()), style = stroke)
                            }
                            4 -> { // Rinse paper
                                val filter = Path().apply {
                                    moveTo(cx - 14.dp.toPx(), cy - 12.dp.toPx())
                                    lineTo(cx + 14.dp.toPx(), cy - 12.dp.toPx())
                                    lineTo(cx, cy + 14.dp.toPx())
                                    close()
                                }
                                drawPath(filter, colors.accentCyan, style = stroke)
                            }
                            else -> { // Grind & pour fresh
                                drawLine(hi, Offset(cx - 8.dp.toPx(), cy - 16.dp.toPx()), Offset(cx - 8.dp.toPx(), cy + 4.dp.toPx()), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                                drawLine(hi, Offset(cx + 8.dp.toPx(), cy - 12.dp.toPx()), Offset(cx + 8.dp.toPx(), cy + 8.dp.toPx()), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                                drawRoundRect(ink, Offset(cx - 16.dp.toPx(), cy + 10.dp.toPx()), Size(32.dp.toPx(), 8.dp.toPx()), CornerRadius(3.dp.toPx()), style = stroke)
                            }
                        }
                    }
                    Column(
                        modifier = Modifier.weight(0.72f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = titles[idx],
                            style = SkeuoTypography.body.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.lcdDigitPrimary,
                        )
                        Text(
                            text = descriptions[idx],
                            style = SkeuoTypography.microLabel.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Normal),
                            color = colors.labelEngraved,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SkeuoTactileButton(
                    label = stringResource(R.string.barista_guide_prev),
                    height = 36.dp,
                    enabled = stepIndex > 0,
                    onClick = { if (stepIndex > 0) stepIndex-- },
                    modifier = Modifier.weight(1f),
                )
                SkeuoTactileButton(
                    label = stringResource(R.string.barista_guide_next),
                    height = 36.dp,
                    enabled = stepIndex < titles.lastIndex,
                    accentColor = if (stepIndex < titles.lastIndex) accents.peelAmber else null,
                    onClick = { if (stepIndex < titles.lastIndex) stepIndex++ },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
