package com.scalemind.core.ui.vision

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.scalemind.core.ui.theme.LocalSkeuoColors
import java.util.Locale

enum class OverlayBoxRole {
    GENERAL,
    MATCHED,
    BORDERLINE,
}

data class VisionOverlayBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val label: String,
    val confidence: Float,
    val sourceTag: String? = null,
    val role: OverlayBoxRole = OverlayBoxRole.GENERAL,
)

/**
 * Lightweight Canvas-only bounding box overlay aligned with Skeuomorphic Modern tokens.
 * Uses zero RenderEffect blur for stable performance on API 23-35.
 */
@Composable
fun VisionBoundingBoxOverlay(
    boxes: List<VisionOverlayBox>,
    modifier: Modifier = Modifier,
) {
    if (boxes.isEmpty()) return
    val colors = LocalSkeuoColors.current
    val generalStroke = colors.accentCyan
    val matchedStroke = colors.ledEmeraldActive
    val borderlineStroke = colors.amberText
    val labelBgArgb = colors.surfaceElevated.toArgb()
    val labelTextArgb = colors.lcdDigitPrimary.toArgb()

    val textPaint = remember(labelTextArgb) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = labelTextArgb
            textSize = 26f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
    }
    val bgPaint = remember(labelBgArgb) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = labelBgArgb
            alpha = 225
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        for (box in boxes) {
            val l = box.left.coerceIn(0f, 1f) * w
            val t = box.top.coerceIn(0f, 1f) * h
            val r = box.right.coerceIn(box.left.coerceIn(0f, 1f), 1f) * w
            val b = box.bottom.coerceIn(box.top.coerceIn(0f, 1f), 1f) * h
            val bw = (r - l).coerceAtLeast(1f)
            val bh = (b - t).coerceAtLeast(1f)

            val strokeColor = when (box.role) {
                OverlayBoxRole.MATCHED -> matchedStroke
                OverlayBoxRole.BORDERLINE -> borderlineStroke
                OverlayBoxRole.GENERAL -> generalStroke
            }

            drawRoundRect(
                color = strokeColor,
                topLeft = Offset(l, t),
                size = Size(bw, bh),
                cornerRadius = CornerRadius(8f, 8f),
                style = Stroke(width = 3.5f),
            )

            val pct = (box.confidence.coerceIn(0f, 1f) * 100f).toInt()
            val caption = if (!box.sourceTag.isNullOrBlank()) {
                "${box.sourceTag} ${box.label} $pct%"
            } else {
                "${box.label} $pct%"
            }
            val textW = textPaint.measureText(caption)
            val padH = 10f
            val pillH = 36f
            val pillTop = (t - pillH).coerceAtLeast(0f)
            val pillRight = (l + textW + padH * 2f).coerceAtMost(w)
            val native = drawContext.canvas.nativeCanvas
            native.drawRoundRect(l, pillTop, pillRight, pillTop + pillH, 6f, 6f, bgPaint)
            native.drawText(
                caption,
                l + padH,
                pillTop + 26f,
                textPaint,
            )
        }
    }
}
