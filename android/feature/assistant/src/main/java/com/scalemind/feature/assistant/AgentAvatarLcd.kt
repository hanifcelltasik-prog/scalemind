package com.scalemind.feature.assistant

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ai.contract.AgentEmotion
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ui.components.RecessedBezelBox
import com.scalemind.core.ui.components.SkeuoLedDot
import com.scalemind.core.ui.components.foregroundForAccent
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Bespoke ScaleMind AI Precision OLED Avatar (Teenage Engineering x XiaoZhi x Lab Instrument DNA).
 * Responsive across narrow phones (320dp), standard phones (360-414dp), tablets, and portrait/landscape:
 * - Header row: Status LED + state label (left)  |  Backend agent pill (top-right corner).
 * - Portrait body: Enlarged OLED visor (left)  |  Side-by-side Weight | Temperature bay (right).
 * - Landscape verticalMode: Full-width hero OLED visor on top  |  Side-by-side Weight | Temperature below.
 * 100% deterministic Compose Canvas (zero RenderEffect blur, 60 FPS on API 23-35+).
 */
@Composable
fun AgentAvatarLcd(
    state: AgentState,
    emotion: AgentEmotion,
    audioLevel: Float,
    statusText: String,
    backendLabel: String,
    modifier: Modifier = Modifier,
    faceHeight: Dp = 88.dp,
    formattedWeight: String? = null,
    formattedTemp: String? = null,
    weightLabel: String = stringResource(R.string.quick_weight),
    tempLabel: String = stringResource(R.string.quick_temp),
    activeContainerName: String? = null,
    verticalMode: Boolean = false,
    onClearContainer: (() -> Unit)? = null,
) {
    val colors = LocalSkeuoColors.current
    val transition = rememberInfiniteTransition(label = "agentFace")
    val phaseState = transition.animateFloat(
        initialValue = 0f,
        targetValue = 6.283185f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    val blinkState = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart),
        label = "blink",
    )
    val happyPath = remember { Path() }
    val density = LocalDensity.current
    val happyStroke = remember(density) { Stroke(width = with(density) { 2.8.dp.toPx() }, cap = StrokeCap.Round) }
    val browStroke = remember(density) { Stroke(width = with(density) { 2.0.dp.toPx() }, cap = StrokeCap.Round) }

    val eyeAccent = when (state) {
        AgentState.ALERT, AgentState.ERROR -> colors.ledCrimsonAlert
        AgentState.THINKING -> colors.ledAmberThermal
        AgentState.SPEAKING -> colors.ledEmeraldActive
        AgentState.LISTENING -> colors.accentCyan
        AgentState.DISCONNECTED -> colors.labelEngraved
        else -> colors.ledEmeraldActive
    }
    val statusTextColor = colors.foregroundForAccent(eyeAccent)

    val visorContent: @Composable (Modifier, Dp) -> Unit = { visorModifier, h ->
        Box(
            modifier = visorModifier
                .height(h)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    Brush.verticalGradient(
                        if (colors.isDark) {
                            listOf(Color(0xFF060A09), Color(0xFF0D1513))
                        } else {
                            listOf(Color(0xFF1A2520), Color(0xFF0E1612))
                        },
                    ),
                ),
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val phase = phaseState.value
                val blinkCycle = blinkState.value
                val w = size.width
                val ch = size.height
                val cx = w / 2f
                val breathY = sin(phase) * (ch * 0.025f)
                val cy = ch * 0.42f + breathY

                // 1. Subtle scanline texture
                val scanColor = eyeAccent.copy(alpha = 0.06f)
                var gy = 4.dp.toPx()
                val stepY = 5.dp.toPx()
                while (gy < ch) {
                    drawLine(scanColor, Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
                    gy += stepY
                }

                // 2. Corner reticle ticks
                val tick = (ch * 0.11f).coerceIn(6.dp.toPx(), 10.dp.toPx())
                val pad = 5.dp.toPx()
                val retColor = eyeAccent.copy(alpha = if (state == AgentState.DISCONNECTED) 0.28f else 0.65f)
                val retStroke = 1.5.dp.toPx()
                drawLine(retColor, Offset(pad, pad), Offset(pad + tick, pad), retStroke, StrokeCap.Round)
                drawLine(retColor, Offset(pad, pad), Offset(pad, pad + tick), retStroke, StrokeCap.Round)
                drawLine(retColor, Offset(w - pad, pad), Offset(w - pad - tick, pad), retStroke, StrokeCap.Round)
                drawLine(retColor, Offset(w - pad, pad), Offset(w - pad, pad + tick), retStroke, StrokeCap.Round)
                drawLine(retColor, Offset(pad, ch - pad), Offset(pad + tick, ch - pad), retStroke, StrokeCap.Round)
                drawLine(retColor, Offset(pad, ch - pad), Offset(pad, ch - pad - tick), retStroke, StrokeCap.Round)
                drawLine(retColor, Offset(w - pad, ch - pad), Offset(w - pad - tick, ch - pad), retStroke, StrokeCap.Round)
                drawLine(retColor, Offset(w - pad, ch - pad), Offset(w - pad, ch - pad - tick), retStroke, StrokeCap.Round)

                // 3. Acoustic / thinking orbital arc
                if (state == AgentState.THINKING || state == AgentState.LISTENING || state == AgentState.SPEAKING) {
                    val arcPad = 3.5.dp.toPx()
                    val sweepDeg = when (state) {
                        AgentState.LISTENING -> 90f + audioLevel * 120f
                        AgentState.SPEAKING -> 110f + audioLevel * 130f
                        else -> 72f
                    }
                    val startDeg = Math.toDegrees(phase.toDouble()).toFloat()
                    drawArc(
                        color = eyeAccent.copy(alpha = 0.30f),
                        startAngle = startDeg,
                        sweepAngle = sweepDeg,
                        useCenter = false,
                        topLeft = Offset(arcPad, arcPad),
                        size = Size(w - arcPad * 2f, ch - arcPad * 2f),
                        style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round),
                    )
                }

                // 4. Expressive capsule eyes with specular gleam + emotion brows
                val isBlinking = state != AgentState.ALERT && (blinkCycle in 0.94f..0.985f)
                val eyeSpacing = (w * 0.21f).coerceIn(18.dp.toPx(), 38.dp.toPx())
                val eyeW = (ch * 0.22f).coerceIn(13.dp.toPx(), 23.dp.toPx())
                val baseEyeH = when {
                    isBlinking -> 2.8.dp.toPx()
                    emotion == AgentEmotion.SLEEPY -> eyeW * 0.30f
                    emotion == AgentEmotion.HAPPY -> eyeW * 0.68f
                    emotion == AgentEmotion.SURPRISED || state == AgentState.LISTENING -> eyeW * 1.18f
                    else -> eyeW * 1.02f
                }
                val gazeX = when (state) {
                    AgentState.THINKING -> sin(phase * 1.4f) * (w * 0.05f)
                    AgentState.LISTENING -> sin(phase * 0.8f) * (w * 0.02f)
                    else -> cos(phase * 0.5f) * (w * 0.012f)
                }
                val gazeY = if (state == AgentState.THINKING) -(ch * 0.04f) else 0f
                val glowPad = 3.2.dp.toPx()
                val glowColor = eyeAccent.copy(alpha = if (state == AgentState.DISCONNECTED) 0.12f else 0.26f)

                for (side in -1..1 step 2) {
                    val ex = cx + side * eyeSpacing + gazeX
                    val ey = cy + gazeY

                    if (!isBlinking && (emotion == AgentEmotion.THINKING || emotion == AgentEmotion.ALERT || emotion == AgentEmotion.ANGRY || state == AgentState.ALERT)) {
                        val browY = ey - baseEyeH * 0.78f
                        val tilt = if (emotion == AgentEmotion.ANGRY || state == AgentState.ALERT) {
                            side * -3.dp.toPx()
                        } else {
                            if (side == -1) -1.dp.toPx() else 2.2.dp.toPx()
                        }
                        drawLine(
                            color = eyeAccent.copy(alpha = 0.85f),
                            start = Offset(ex - eyeW * 0.55f, browY + tilt * 0.4f),
                            end = Offset(ex + eyeW * 0.55f, browY - tilt * 0.4f),
                            strokeWidth = browStroke.width,
                            cap = StrokeCap.Round,
                        )
                    }

                    if (emotion == AgentEmotion.HAPPY && !isBlinking) {
                        happyPath.reset()
                        happyPath.moveTo(ex - eyeW * 0.55f, ey + baseEyeH * 0.18f)
                        happyPath.quadraticTo(ex, ey - baseEyeH * 0.72f, ex + eyeW * 0.55f, ey + baseEyeH * 0.18f)
                        drawPath(happyPath, color = eyeAccent, style = happyStroke)
                    } else {
                        drawRoundRect(
                            color = glowColor,
                            topLeft = Offset(ex - eyeW / 2f - glowPad, ey - baseEyeH / 2f - glowPad),
                            size = Size(eyeW + glowPad * 2f, baseEyeH + glowPad * 2f),
                            cornerRadius = CornerRadius(eyeW * 0.55f, eyeW * 0.55f),
                        )
                        drawRoundRect(
                            color = eyeAccent,
                            topLeft = Offset(ex - eyeW / 2f, ey - baseEyeH / 2f),
                            size = Size(eyeW, baseEyeH),
                            cornerRadius = CornerRadius(eyeW * 0.45f, eyeW * 0.45f),
                        )
                        if (!isBlinking && baseEyeH > 6.dp.toPx()) {
                            drawCircle(
                                color = Color.White.copy(alpha = 0.80f),
                                radius = (eyeW * 0.17f).coerceAtLeast(1.8.dp.toPx()),
                                center = Offset(ex - eyeW * 0.18f, ey - baseEyeH * 0.22f),
                            )
                        }
                    }
                }

                // 5. Equalizer mouth (7 proportional bars)
                val barCount = 7
                val barW = (w * 0.040f).coerceIn(2.8.dp.toPx(), 4.8.dp.toPx())
                val barGap = (w * 0.036f).coerceIn(2.6.dp.toPx(), 5.5.dp.toPx())
                val totalBarW = barCount * barW + (barCount - 1) * barGap
                val startX = cx - totalBarW / 2f
                val baseY = ch * 0.78f + breathY * 0.35f
                val activeAmp = when (state) {
                    AgentState.SPEAKING -> (0.48f + audioLevel * 1.4f).coerceIn(0.35f, 1.0f)
                    AgentState.LISTENING -> (0.30f + audioLevel * 1.9f).coerceIn(0.25f, 1.0f)
                    AgentState.THINKING -> 0.30f
                    AgentState.ALERT -> 0.65f
                    else -> 0.12f
                }
                val maxBarDelta = ch * 0.17f
                for (i in 0 until barCount) {
                    val centerWeight = 1f - abs(i - (barCount - 1) / 2f) / (barCount * 0.7f)
                    val wave = if (state == AgentState.SPEAKING || state == AgentState.LISTENING || state == AgentState.THINKING) {
                        0.30f + 0.70f * abs(sin(phase * 2.8f + i * 0.75f))
                    } else {
                        centerWeight
                    }
                    val barH = (2.4.dp.toPx() + wave * activeAmp * maxBarDelta).coerceAtLeast(2.2.dp.toPx())
                    drawRoundRect(
                        color = eyeAccent.copy(alpha = if (state == AgentState.DISCONNECTED) 0.35f else 0.92f),
                        topLeft = Offset(startX + i * (barW + barGap), baseY - barH / 2f),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                    )
                }
            }
        }
    }

    RecessedBezelBox(modifier = modifier.fillMaxWidth(), cornerRadius = 16.dp) {
        // Header Row: Status (left)  |  Agent Backend Type (top-right corner!)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.weight(1f),
            ) {
                SkeuoLedDot(color = eyeAccent, active = state != AgentState.DISCONNECTED, size = 7.dp)
                Text(
                    text = statusText.uppercase(),
                    style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Bold),
                    color = statusTextColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = backendLabel,
                style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.SemiBold),
                color = colors.cyanText,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.accentCyan.copy(alpha = if (colors.isDark) 0.14f else 0.10f))
                    .border(1.dp, colors.accentCyan.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }

        Spacer(Modifier.height(8.dp))

        // Responsive Body: vertical stacked (landscape left pane) vs horizontal panoramic (portrait)
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val isNarrow = maxWidth < 310.dp
            val weightText = formattedWeight ?: "--.-- g"
            val tempText = formattedTemp ?: "--.- °C"
            val hasTemp = formattedTemp != null

            if (verticalMode) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    visorContent(Modifier.fillMaxWidth(), faceHeight.coerceIn(96.dp, 132.dp))
                    SideBySideTelemetry(
                        weightLabel = weightLabel,
                        weightText = weightText,
                        tempLabel = tempLabel,
                        tempText = tempText,
                        hasTemp = hasTemp,
                        compact = false,
                    )
                    if (activeContainerName != null) {
                        VesselBadgeRow(activeContainerName, onClearContainer)
                    }
                }
            } else {
                val targetVisorH = if (isNarrow) (faceHeight * 0.82f).coerceAtLeast(66.dp) else faceHeight
                val targetVisorW = (targetVisorH * 1.42f).coerceAtMost(maxWidth * 0.44f)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    visorContent(Modifier.width(targetVisorW), targetVisorH)

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SideBySideTelemetry(
                            weightLabel = weightLabel,
                            weightText = weightText,
                            tempLabel = tempLabel,
                            tempText = tempText,
                            hasTemp = hasTemp,
                            compact = isNarrow,
                        )
                        if (activeContainerName != null) {
                            VesselBadgeRow(activeContainerName, onClearContainer)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SideBySideTelemetry(
    weightLabel: String,
    weightText: String,
    tempLabel: String,
    tempText: String,
    hasTemp: Boolean,
    compact: Boolean,
) {
    val colors = LocalSkeuoColors.current
    val valueSize = if (compact) 15.sp else 17.sp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceElevated.copy(alpha = if (colors.isDark) 0.55f else 0.72f))
            .border(1.dp, colors.dividerHairline, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Weight column
        Column(modifier = Modifier.weight(1.1f)) {
            Text(
                text = weightLabel.uppercase(),
                style = SkeuoTypography.microLabel,
                color = colors.labelEngraved,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = weightText,
                style = SkeuoTypography.readoutSecondary.copy(fontSize = valueSize, fontWeight = FontWeight.Bold),
                color = colors.lcdDigitPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Hairline divider
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(30.dp)
                .background(colors.dividerHairline),
        )

        // Temperature column (ALWAYS right beside Weight!)
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    imageVector = SkeuoIcons.Flame,
                    contentDescription = null,
                    tint = if (hasTemp) colors.amberText else colors.labelEngraved,
                    modifier = Modifier.size(11.dp),
                )
                Text(
                    text = tempLabel.uppercase(),
                    style = SkeuoTypography.microLabel,
                    color = colors.labelEngraved,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Spacer(Modifier.height(1.dp))
            Text(
                text = tempText,
                style = SkeuoTypography.readoutSecondary.copy(fontSize = valueSize, fontWeight = FontWeight.Bold),
                color = if (hasTemp) colors.amberText else colors.labelEngraved.copy(alpha = 0.7f),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun VesselBadgeRow(
    activeContainerName: String,
    onClearContainer: (() -> Unit)?,
) {
    val colors = LocalSkeuoColors.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.10f))
            .clickable(enabled = onClearContainer != null) { onClearContainer?.invoke() }
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = SkeuoIcons.Vessel,
            contentDescription = null,
            tint = colors.cyanText,
            modifier = Modifier.size(12.dp),
        )
        Text(
            text = activeContainerName,
            style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.SemiBold),
            color = colors.cyanText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun MiniAgentFaceBadge(
    state: AgentState,
    modifier: Modifier = Modifier,
    sizeDp: Dp = 36.dp,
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
        val r = 9.dp.toPx()
        drawRoundRect(
            color = if (colors.isDark) Color(0xFF090E0C) else Color(0xFF16201B),
            cornerRadius = CornerRadius(r, r),
        )
        drawRoundRect(
            color = eyeColor.copy(alpha = 0.72f),
            cornerRadius = CornerRadius(r, r),
            style = Stroke(width = 1.4.dp.toPx()),
        )
        val ey = size.height * 0.42f
        val eyeW = size.width * 0.16f
        val eyeH = size.height * 0.20f
        for (xFrac in listOf(0.32f, 0.68f)) {
            val ex = size.width * xFrac
            drawRoundRect(
                color = eyeColor,
                topLeft = Offset(ex - eyeW / 2f, ey - eyeH / 2f),
                size = Size(eyeW, eyeH),
                cornerRadius = CornerRadius(eyeW / 2f, eyeW / 2f),
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.75f),
                radius = 1.1.dp.toPx(),
                center = Offset(ex - eyeW * 0.18f, ey - eyeH * 0.2f),
            )
        }
        drawLine(
            eyeColor,
            start = Offset(size.width * 0.34f, size.height * 0.73f),
            end = Offset(size.width * 0.66f, size.height * 0.73f),
            strokeWidth = 1.8.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}
