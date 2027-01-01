package com.scalemind.feature.barista.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.feature.barista.R
import com.scalemind.feature.barista.ui.rememberBaristaAccents
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ScaRadarChartCanvas(
    acidity: Float,
    sweetness: Float,
    body: Float,
    bitterness: Float,
    clarity: Float,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val accents = rememberBaristaAccents()
    val values = listOf(acidity, sweetness, body, bitterness, clarity).map { (it / 5f).coerceIn(0f, 1f) }
    val labels = listOf(
        stringResource(R.string.barista_sensory_acidity),
        stringResource(R.string.barista_sensory_sweetness),
        stringResource(R.string.barista_sensory_body),
        stringResource(R.string.barista_sensory_bitterness),
        stringResource(R.string.barista_sensory_clarity),
    )

    Box(
        modifier = modifier
            .size(220.dp)
            .drawBehind {
                val r = 14.dp.toPx()
                drawRoundRect(color = colors.bezelRecessed, cornerRadius = CornerRadius(r, r))
                drawRoundRect(
                    color = colors.lcdScreenBackground,
                    topLeft = Offset(3.dp.toPx(), 3.dp.toPx()),
                    size = Size(size.width - 6.dp.toPx(), size.height - 6.dp.toPx()),
                    cornerRadius = CornerRadius(r - 2.dp.toPx(), r - 2.dp.toPx()),
                )
            }
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val maxR = (size.minDimension / 2f) * 0.88f

            fun vertex(axisIdx: Int, fraction: Float): Offset {
                val angle = (-PI / 2.0) + (axisIdx * 2.0 * PI / 5.0)
                return Offset(
                    x = cx + (cos(angle) * maxR * fraction).toFloat(),
                    y = cy + (sin(angle) * maxR * fraction).toFloat(),
                )
            }

            for (ring in 1..5) {
                val frac = ring / 5f
                val ringPath = Path().apply {
                    for (i in 0 until 5) {
                        val p = vertex(i, frac)
                        if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
                    }
                    close()
                }
                drawPath(
                    path = ringPath,
                    color = colors.labelEngraved.copy(alpha = 0.25f),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }

            for (i in 0 until 5) {
                drawLine(
                    color = colors.labelEngraved.copy(alpha = 0.25f),
                    start = Offset(cx, cy),
                    end = vertex(i, 1f),
                    strokeWidth = 1.dp.toPx(),
                )
            }

            val dataPath = Path().apply {
                values.forEachIndexed { idx, v ->
                    val p = vertex(idx, v.coerceAtLeast(0.08f))
                    if (idx == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
                }
                close()
            }
            drawPath(
                path = dataPath,
                color = accents.peelAmber.copy(alpha = 0.28f),
            )
            drawPath(
                path = dataPath,
                color = accents.peelAmber,
                style = Stroke(width = 2.dp.toPx()),
            )
        }

        Text(
            text = labels[0],
            style = SkeuoTypography.microLabel.copy(fontSize = 9.sp),
            color = colors.lcdDigitPrimary,
            modifier = Modifier.align(Alignment.TopCenter),
        )
        Text(
            text = labels[1],
            style = SkeuoTypography.microLabel.copy(fontSize = 9.sp),
            color = colors.lcdDigitPrimary,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(bottom = 34.dp),
        )
        Text(
            text = labels[2],
            style = SkeuoTypography.microLabel.copy(fontSize = 9.sp),
            color = colors.lcdDigitPrimary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 10.dp),
        )
        Text(
            text = labels[3],
            style = SkeuoTypography.microLabel.copy(fontSize = 9.sp),
            color = colors.lcdDigitPrimary,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 10.dp),
        )
        Text(
            text = labels[4],
            style = SkeuoTypography.microLabel.copy(fontSize = 9.sp),
            color = colors.lcdDigitPrimary,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(bottom = 34.dp),
        )
    }
}
