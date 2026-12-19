package com.scalemind.feature.assistant

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.scalemind.core.ai.contract.AgentEmotion
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ui.components.RecessedBezelBox
import com.scalemind.core.ui.components.SkeuoLedDot
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import kotlin.math.sin

/**
 * XiaoZhi-inspired expressive OLED face rendered 100% with deterministic Compose Canvas
 * inside a Skeuomorphic recessed bezel (zero RenderEffect blur, 60 FPS on API 23-35+).
 */
@Composable
fun AgentAvatarLcd(
    state: AgentState,
    emotion: AgentEmotion,
    audioLevel: Float,
    statusText: String,
    backendLabel: String,
    modifier: Modifier = Modifier,
    faceHeight: Dp = 148.dp,
) {
    val colors = LocalSkeuoColors.current
    val transition = rememberInfiniteTransition(label = "agentFace")
    // Read animated State.value ONLY inside Canvas draw lambda so the composable tree does NOT recompose 60x/s.
    val phaseState = transition.animateFloat(
        initialValue = 0f,
        targetValue = 6.28318f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    val blinkState = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3800, easing = LinearEasing), RepeatMode.Restart),
        label = "blink",
    )
    val happyPath = remember { Path() }
    val density = LocalDensity.current
    val happyStroke = remember(density) { Stroke(width = with(density) { 6.dp.toPx() }, cap = StrokeCap.Round) }

    val eyeColor = when (state) {
        AgentState.ALERT, AgentState.ERROR -> colors.ledCrimsonAlert
        AgentState.THINKING -> colors.ledAmberThermal
        AgentState.SPEAKING -> colors.ledEmeraldActive
        AgentState.LISTENING -> colors.accentCyan
        else -> if (colors.isDark) colors.ledEmeraldActive else colors.lcdDigitPrimary
    }

    RecessedBezelBox(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SkeuoLedDot(color = eyeColor, active = state != AgentState.DISCONNECTED, size = 7.dp)
                Spacer(Modifier.width(4.dp))
                Text(
                    text = statusText.uppercase(),
                    style = SkeuoTypography.microLabel,
                    color = eyeColor,
                )
            }
            Text(
                text = backendLabel.uppercase(),
                style = SkeuoTypography.microLabel,
                color = colors.labelEngraved,
            )
        }
        Spacer(Modifier.height(4.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(faceHeight),
        ) {
            val phase = phaseState.value
            val blinkCycle = blinkState.value
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h * 0.44f

            val isBlinking = blinkCycle > 0.94f && state != AgentState.ALERT
            val eyeSpacing = (w * 0.16f).coerceIn(36.dp.toPx(), 72.dp.toPx())
            val eyeW = (h * 0.24f).coerceIn(20.dp.toPx(), 36.dp.toPx())
            val baseEyeH = when {
                isBlinking -> 4.dp.toPx()
                emotion == AgentEmotion.SLEEPY -> eyeW * 0.28f
                emotion == AgentEmotion.HAPPY -> eyeW * 0.72f
                emotion == AgentEmotion.SURPRISED || state == AgentState.LISTENING -> eyeW * 1.18f
                else -> eyeW * 0.92f
            }
            val gazeX = if (state == AgentState.THINKING) sin(phase) * 8.dp.toPx() else 0f
            val gazeY = if (state == AgentState.THINKING) -5.dp.toPx() else 0f

            // Subtle OLED scanline dots
            val gridColor = eyeColor.copy(alpha = 0.05f)
            val stepY = 10.dp.toPx()
            var gy = 8.dp.toPx()
            while (gy < h) {
                drawLine(gridColor, Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
                gy += stepY
            }

            // Avoid per-frame listOf() allocation
            val glowPad = 4.dp.toPx()
            val glowCorner = CornerRadius(eyeW * 0.45f, eyeW * 0.45f)
            val eyeCorner = CornerRadius(eyeW * 0.35f, eyeW * 0.35f)
            val glowColor = eyeColor.copy(alpha = 0.2f)
            for (side in -1..1 step 2) {
                val ex = cx + side * eyeSpacing + gazeX
                val ey = cy + gazeY
                if (emotion == AgentEmotion.HAPPY && !isBlinking) {
                    happyPath.reset()
                    happyPath.moveTo(ex - eyeW / 2f, ey + baseEyeH * 0.2f)
                    happyPath.quadraticTo(ex, ey - baseEyeH * 0.7f, ex + eyeW / 2f, ey + baseEyeH * 0.2f)
                    drawPath(happyPath, color = eyeColor, style = happyStroke)
                } else {
                    drawRoundRect(
                        color = glowColor,
                        topLeft = Offset(ex - eyeW / 2f - glowPad, ey - baseEyeH / 2f - glowPad),
                        size = Size(eyeW + glowPad * 2f, baseEyeH + glowPad * 2f),
                        cornerRadius = glowCorner,
                    )
                    drawRoundRect(
                        color = eyeColor,
                        topLeft = Offset(ex - eyeW / 2f, ey - baseEyeH / 2f),
                        size = Size(eyeW, baseEyeH),
                        cornerRadius = eyeCorner,
                    )
                }
            }

            // Expressive mouth / live waveform bars
            val barCount = 11
            val barGap = 6.dp.toPx()
            val barW = 5.dp.toPx()
            val totalBarW = barCount * barW + (barCount - 1) * barGap
            val startX = cx - totalBarW / 2f
            val baseY = h * 0.80f
            val activeAmp = when (state) {
                AgentState.SPEAKING -> (0.45f + audioLevel * 1.4f).coerceIn(0.35f, 1.0f)
                AgentState.LISTENING -> (0.28f + audioLevel * 2.0f).coerceIn(0.25f, 1.0f)
                AgentState.THINKING -> 0.28f
                AgentState.ALERT -> 0.65f
                else -> 0.12f
            }
            for (i in 0 until barCount) {
                val wave = if (state == AgentState.SPEAKING || state == AgentState.LISTENING || state == AgentState.THINKING) {
                    (0.35f + 0.65f * kotlin.math.abs(sin(phase * 2.4f + i * 0.6f)))
                } else {
                    1f - kotlin.math.abs(i - barCount / 2) / (barCount / 1.4f)
                }
                val barH = (4.dp.toPx() + wave * activeAmp * 20.dp.toPx()).coerceAtLeast(3.dp.toPx())
                drawRoundRect(
                    color = eyeColor.copy(alpha = if (state == AgentState.DISCONNECTED) 0.3f else 0.92f),
                    topLeft = Offset(startX + i * (barW + barGap), baseY - barH / 2f),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                )
            }
        }
    }
}

@Composable
fun MiniAgentFaceBadge(
    state: AgentState,
    modifier: Modifier = Modifier,
    sizeDp: Dp = 32.dp,
) {
    val colors = LocalSkeuoColors.current
    val eyeColor = when (state) {
        AgentState.ALERT, AgentState.ERROR -> colors.ledCrimsonAlert
        AgentState.THINKING -> colors.ledAmberThermal
        AgentState.SPEAKING -> colors.ledEmeraldActive
        AgentState.LISTENING -> colors.accentCyan
        else -> colors.labelEngraved
    }
    Canvas(modifier = modifier.size(sizeDp)) {
        drawRoundRect(
            color = colors.lcdScreenBackground,
            cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
        )
        drawRoundRect(
            color = eyeColor.copy(alpha = 0.7f),
            cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
            style = Stroke(width = 1.5.dp.toPx()),
        )
        val ey = size.height * 0.44f
        drawCircle(eyeColor, radius = 3.dp.toPx(), center = Offset(size.width * 0.34f, ey))
        drawCircle(eyeColor, radius = 3.dp.toPx(), center = Offset(size.width * 0.66f, ey))
        drawLine(
            eyeColor,
            start = Offset(size.width * 0.32f, size.height * 0.72f),
            end = Offset(size.width * 0.68f, size.height * 0.72f),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}
