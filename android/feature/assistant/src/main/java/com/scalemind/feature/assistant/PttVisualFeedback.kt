package com.scalemind.feature.assistant

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

enum class PttHudPhase {
    HIDDEN,
    LISTENING,
    STOPPED,
    DENIED,
}

/**
 * Animated concentric sonar halo drawn strictly via Compose Canvas around the PTT button
 * when the microphone is actively capturing (60 FPS, API 23+ safe, zero RenderEffect blur).
 */
@Composable
fun PttButtonHalo(
    active: Boolean,
    accentColor: Color,
    buttonSize: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier.size(buttonSize + 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (active) {
            val transition = rememberInfiniteTransition(label = "ptt_halo")
            val pulse by transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1_100, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "ptt_halo_pulse",
            )
            Canvas(modifier = Modifier.matchParentSize()) {
                val baseRadius = buttonSize.toPx() * 0.44f
                val maxExpand = 6.dp.toPx()
                val r1 = baseRadius + maxExpand * pulse
                drawCircle(
                    color = accentColor.copy(alpha = (1f - pulse) * 0.65f),
                    radius = r1,
                    style = Stroke(width = 2.dp.toPx()),
                )
                val p2 = (pulse + 0.5f) % 1f
                val r2 = baseRadius + maxExpand * p2
                drawCircle(
                    color = accentColor.copy(alpha = (1f - p2) * 0.45f),
                    radius = r2,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
        }
        content()
    }
}

/**
 * Floating laboratory OLED-style PTT feedback pill shown whenever PTT is toggled
 * (from either the on-screen Mic button or the physical ESP32 GPIO 27 button).
 */
@Composable
fun PttPulseRingOverlay(
    phase: PttHudPhase,
    label: String,
    audioLevel: Float,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val visible = phase != PttHudPhase.HIDDEN
    val accent = when (phase) {
        PttHudPhase.LISTENING -> colors.ledEmeraldActive
        PttHudPhase.STOPPED -> colors.ledAmberThermal
        PttHudPhase.DENIED -> colors.ledCrimsonAlert
        PttHudPhase.HIDDEN -> colors.accentCyan
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(120)) + scaleIn(tween(160), initialScale = 0.90f),
        exit = fadeOut(tween(220)) + scaleOut(tween(220), targetScale = 0.92f),
        modifier = modifier,
    ) {
        val transition = rememberInfiniteTransition(label = "ptt_hud")
        val wavePhase by transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "ptt_wave",
        )
        val shape = RoundedCornerShape(999.dp)
        Row(
            modifier = Modifier
                .clip(shape)
                .background(colors.lcdScreenBackground.copy(alpha = 0.96f))
                .border(1.5.dp, accent.copy(alpha = 0.85f), shape)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Live sonar ring / status indicator dot
            Canvas(modifier = Modifier.size(22.dp)) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val pulse = ((sin(wavePhase) + 1f) * 0.5f)
                if (phase == PttHudPhase.LISTENING) {
                    drawCircle(
                        color = accent.copy(alpha = 0.25f + 0.35f * (1f - pulse)),
                        radius = size.minDimension * (0.32f + 0.18f * pulse),
                        center = center,
                    )
                }
                drawCircle(
                    color = accent,
                    radius = size.minDimension * 0.24f,
                    center = center,
                )
            }

            Text(
                text = label,
                style = SkeuoTypography.microLabel.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.6.sp,
                ),
                color = colors.lcdDigitPrimary,
            )

            // 5-bar Canvas equalizer reacting to live audio level during LISTENING
            Canvas(
                modifier = Modifier
                    .width(28.dp)
                    .height(18.dp),
            ) {
                val bars = 5
                val gap = 2.dp.toPx()
                val barW = (size.width - gap * (bars - 1)) / bars
                val level = audioLevel.coerceIn(0f, 1f)
                for (i in 0 until bars) {
                    val norm = when (phase) {
                        PttHudPhase.LISTENING -> {
                            val osc = abs(sin(wavePhase + i * 0.85f))
                            (0.24f + osc * (0.36f + 0.40f * level)).coerceIn(0.22f, 1f)
                        }
                        PttHudPhase.STOPPED -> 0.28f + 0.18f * abs(sin(i * 1.1f))
                        PttHudPhase.DENIED -> if (i % 2 == 0) 0.72f else 0.24f
                        PttHudPhase.HIDDEN -> 0.2f
                    }
                    val barH = size.height * norm
                    drawRoundRect(
                        color = accent.copy(alpha = if (phase == PttHudPhase.LISTENING) 1f else 0.75f),
                        topLeft = Offset(i * (barW + gap), (size.height - barH) / 2f),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                    )
                }
            }
        }
    }
}

/**
 * Inline OLED-style equalizer that replaces the text composer field while PTT is active
 * (56.dp height, RoundedCornerShape(14.dp) for zero layout shift and zero avatar overlap).
 * Zero allocations inside Canvas draw loop; animation runs only while composed.
 */
@Composable
fun PttComposerEqualizer(
    phase: PttHudPhase,
    label: String,
    audioLevel: Float,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val accent = when (phase) {
        PttHudPhase.LISTENING -> colors.ledEmeraldActive
        PttHudPhase.STOPPED -> colors.ledAmberThermal
        PttHudPhase.DENIED -> colors.ledCrimsonAlert
        PttHudPhase.HIDDEN -> colors.accentCyan
    }
    val transition = rememberInfiniteTransition(label = "ptt_composer_eq")
    val wavePhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ptt_composer_wave",
    )
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(shape)
            .background(colors.lcdScreenBackground)
            .border(1.5.dp, accent.copy(alpha = 0.85f), shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Sonar status indicator
        Canvas(modifier = Modifier.size(18.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val pulse = (sin(wavePhase) + 1f) * 0.5f
            if (phase == PttHudPhase.LISTENING) {
                drawCircle(
                    color = accent.copy(alpha = 0.20f + 0.35f * (1f - pulse)),
                    radius = size.minDimension * (0.30f + 0.20f * pulse),
                    center = center,
                )
            }
            drawCircle(
                color = accent,
                radius = size.minDimension * 0.24f,
                center = center,
            )
        }

        Text(
            text = label,
            style = SkeuoTypography.body.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = colors.lcdDigitPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        // 9-bar live Canvas equalizer reacting to mic inputLevel
        Canvas(
            modifier = Modifier
                .width(56.dp)
                .height(22.dp),
        ) {
            val bars = 9
            val gap = 2.dp.toPx()
            val barW = (size.width - gap * (bars - 1)) / bars
            val level = audioLevel.coerceIn(0f, 1f)
            for (i in 0 until bars) {
                val norm = when (phase) {
                    PttHudPhase.LISTENING -> {
                        val osc = abs(sin(wavePhase + i * 0.65f))
                        (0.20f + osc * (0.30f + 0.50f * level)).coerceIn(0.18f, 1f)
                    }
                    PttHudPhase.STOPPED -> 0.24f + 0.20f * abs(sin(i * 0.9f))
                    PttHudPhase.DENIED -> if (i % 2 == 0) 0.68f else 0.22f
                    PttHudPhase.HIDDEN -> 0.18f
                }
                val barH = size.height * norm
                drawRoundRect(
                    color = accent.copy(alpha = if (phase == PttHudPhase.LISTENING) 1f else 0.72f),
                    topLeft = Offset(i * (barW + gap), (size.height - barH) / 2f),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                )
            }
        }
    }
}
