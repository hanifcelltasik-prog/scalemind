package com.scalemind.core.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ui.haptics.HapticClickEngine
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography

/**
 * Deterministic Canvas-only recessed bezel container (API 23-35+, zero RenderEffect blur).
 */
@Composable
fun RecessedBezelBox(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
    innerColor: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalSkeuoColors.current
    val fill = innerColor ?: colors.lcdScreenBackground
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(colors.bezelRecessed)
            .drawBehind {
                val r = cornerRadius.toPx()
                drawRoundRect(
                    color = colors.shadowBottomEdge.copy(alpha = if (colors.isDark) 0.7f else 0.45f),
                    topLeft = Offset(0f, 0f),
                    size = size,
                    cornerRadius = CornerRadius(r, r),
                    style = Stroke(width = 3.dp.toPx()),
                )
                drawRoundRect(
                    color = colors.highlightTopEdge.copy(alpha = 0.55f),
                    topLeft = Offset(1.dp.toPx(), 1.dp.toPx()),
                    size = Size(size.width - 2.dp.toPx(), size.height - 2.dp.toPx()),
                    cornerRadius = CornerRadius(r - 1.dp.toPx(), r - 1.dp.toPx()),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
            .padding(4.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape((cornerRadius - 3.dp).coerceAtLeast(6.dp)))
                .background(fill)
                .padding(12.dp),
            content = content,
        )
    }
}

@Composable
fun SkeuoSectionCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 14.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalSkeuoColors.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .drawBehind {
                val r = cornerRadius.toPx()
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(
                            colors.surfaceElevated,
                            colors.surfaceElevated.copy(alpha = 0.94f),
                        ),
                    ),
                    cornerRadius = CornerRadius(r, r),
                )
                // Top 1dp bevel specular highlight
                drawLine(
                    color = colors.highlightTopEdge.copy(alpha = 0.8f),
                    start = Offset(r * 0.6f, 0.5.dp.toPx()),
                    end = Offset(size.width - r * 0.6f, 0.5.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
                drawRoundRect(
                    color = colors.shadowBottomEdge.copy(alpha = if (colors.isDark) 0.55f else 0.4f),
                    cornerRadius = CornerRadius(r, r),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
            .padding(12.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
fun SkeuoLedDot(
    color: Color,
    active: Boolean,
    size: Dp = 10.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size * 2f)) {
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val coreR = (size.toPx() / 2f)
        if (active) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(color.copy(alpha = 0.55f), Color.Transparent),
                    center = center,
                    radius = coreR * 2f,
                ),
                radius = coreR * 2f,
                center = center,
            )
            drawCircle(color = color, radius = coreR, center = center)
            drawCircle(
                color = Color.White.copy(alpha = 0.65f),
                radius = coreR * 0.35f,
                center = Offset(center.x - coreR * 0.25f, center.y - coreR * 0.25f),
            )
        } else {
            drawCircle(color = color.copy(alpha = 0.2f), radius = coreR, center = center)
        }
    }
}

@Composable
fun SkeuoTactileButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    height: Dp = 44.dp,
) {
    val colors = LocalSkeuoColors.current
    val context = LocalContext.current
    val haptic = remember(context) { HapticClickEngine(context) }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val offsetY by animateDpAsState(
        targetValue = if (pressed) 2.dp else 0.dp,
        animationSpec = tween(durationMillis = 60),
        label = "btnPress",
    )
    val accent = accentColor ?: colors.ledEmeraldActive
    val corner = 12.dp

    Box(
        modifier = modifier
            .height(height)
            .offset(y = offsetY)
            .clip(RoundedCornerShape(corner))
            .drawBehind {
                val r = corner.toPx()
                val topColor = when {
                    !enabled -> colors.bezelRecessed
                    selected -> accent.copy(alpha = if (colors.isDark) 0.28f else 0.18f)
                    else -> colors.surfaceElevated
                }
                val bottomColor = when {
                    !enabled -> colors.bezelRecessed.copy(alpha = 0.85f)
                    selected -> accent.copy(alpha = if (colors.isDark) 0.18f else 0.10f)
                    else -> colors.chassisBackground
                }
                if (!pressed && enabled) {
                    drawRoundRect(
                        color = colors.shadowBottomEdge.copy(alpha = if (colors.isDark) 0.85f else 0.5f),
                        topLeft = Offset(0f, 3.dp.toPx()),
                        size = Size(size.width, size.height - 1.dp.toPx()),
                        cornerRadius = CornerRadius(r, r),
                    )
                }
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(topColor, bottomColor)),
                    size = Size(size.width, size.height - if (pressed) 0f else 2.dp.toPx()),
                    cornerRadius = CornerRadius(r, r),
                )
                drawLine(
                    color = if (selected) accent.copy(alpha = 0.7f) else colors.highlightTopEdge.copy(alpha = 0.75f),
                    start = Offset(r * 0.6f, 0.8.dp.toPx()),
                    end = Offset(size.width - r * 0.6f, 0.8.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
                drawRoundRect(
                    color = if (selected) accent else colors.shadowBottomEdge.copy(alpha = 0.55f),
                    size = Size(size.width, size.height - if (pressed) 0f else 2.dp.toPx()),
                    cornerRadius = CornerRadius(r, r),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
            ) {
                haptic.tick(15L)
                onClick()
            }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label.uppercase(),
            style = SkeuoTypography.tactileLabel,
            color = when {
                !enabled -> colors.labelEngraved.copy(alpha = 0.45f)
                selected -> accent
                else -> colors.lcdDigitPrimary
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun RecessedDigitalReadout(
    formattedWeight: String,
    unitSymbol: String,
    isStable: Boolean,
    isConnected: Boolean,
    statusLabel: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    RecessedBezelBox(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SkeuoLedDot(
                    color = if (isConnected && isStable) colors.ledEmeraldActive else colors.ledAmberThermal,
                    active = isConnected,
                    size = 9.dp,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = statusLabel.uppercase(),
                    style = SkeuoTypography.microLabel,
                    color = colors.labelEngraved,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = unitSymbol,
                style = SkeuoTypography.tactileLabel.copy(fontSize = 14.sp),
                color = colors.accentCyan,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = formattedWeight,
            style = SkeuoTypography.weightPrimary,
            color = if (isConnected) colors.lcdDigitPrimary else colors.labelEngraved.copy(alpha = 0.45f),
            maxLines = 1,
            modifier = Modifier.align(Alignment.End),
        )
    }
}

@Composable
fun AdaptiveSensorBay(
    formattedTemp: String?,
    labelConnected: String,
    labelDisconnected: String,
    isAlert: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val connected = formattedTemp != null
    val ledColor = when {
        isAlert -> colors.ledCrimsonAlert
        connected -> colors.ledAmberThermal
        else -> colors.labelEngraved
    }
    SkeuoSectionCard(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SkeuoLedDot(color = ledColor, active = connected, size = 8.dp)
                Spacer(Modifier.width(6.dp))
                Column {
                    Text(
                        text = if (connected) labelConnected.uppercase() else labelDisconnected.uppercase(),
                        style = SkeuoTypography.microLabel,
                        color = if (isAlert) colors.ledCrimsonAlert else colors.labelEngraved,
                    )
                }
            }
            AnimatedVisibility(visible = connected) {
                Text(
                    text = formattedTemp ?: "",
                    style = SkeuoTypography.readoutSecondary.copy(fontWeight = FontWeight.Bold),
                    color = if (isAlert) colors.ledCrimsonAlert else colors.ledAmberThermal,
                )
            }
            if (!connected) {
                Text(
                    text = "--.- °C",
                    style = SkeuoTypography.readoutSecondary,
                    color = colors.labelEngraved.copy(alpha = 0.4f),
                )
            }
        }
    }
}
