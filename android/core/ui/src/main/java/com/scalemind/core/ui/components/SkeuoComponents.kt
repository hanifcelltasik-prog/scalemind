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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ui.haptics.HapticClickEngine
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoColors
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

/**
 * Maps decorative/LED accent colors to WCAG AA-verified text/icon foreground colors.
 */
fun SkeuoColors.foregroundForAccent(accent: Color): Color = when (accent) {
    ledEmeraldActive -> emeraldText
    ledAmberThermal -> amberText
    ledCrimsonAlert -> crimsonText
    accentCyan -> cyanText
    else -> lcdDigitPrimary
}

@Composable
fun SkeuoTactileButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color? = null,
    icon: ImageVector? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    uppercase: Boolean = false,
    isDestructive: Boolean = false,
    height: Dp = 44.dp,
    horizontalPadding: Dp = 10.dp,
) {
    val colors = LocalSkeuoColors.current
    val context = LocalContext.current
    val haptic = remember(context) { HapticClickEngine(context) }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val offsetY by animateDpAsState(
        targetValue = if (pressed) 1.5.dp else 0.dp,
        animationSpec = tween(durationMillis = 60),
        label = "btnPress",
    )
    val accent = when {
        isDestructive -> colors.ledCrimsonAlert
        accentColor != null -> accentColor
        else -> colors.ledEmeraldActive
    }
    val fgColor = when {
        !enabled -> colors.labelEngraved.copy(alpha = 0.55f)
        isDestructive -> colors.crimsonText
        selected -> colors.foregroundForAccent(accent)
        else -> colors.lcdDigitPrimary
    }
    val corner = 12.dp

    Box(
        modifier = modifier
            .height(height)
            .offset(y = offsetY)
            .clip(RoundedCornerShape(corner))
            .semantics { role = Role.Button }
            .drawBehind {
                val r = corner.toPx()
                val topColor = when {
                    !enabled -> colors.bezelRecessed
                    selected -> accent.copy(alpha = if (colors.isDark) 0.24f else 0.16f)
                    isDestructive -> colors.ledCrimsonAlert.copy(alpha = if (colors.isDark) 0.12f else 0.07f)
                    else -> colors.surfaceElevated
                }
                val bottomColor = when {
                    !enabled -> colors.bezelRecessed.copy(alpha = 0.85f)
                    selected -> accent.copy(alpha = if (colors.isDark) 0.16f else 0.09f)
                    isDestructive -> colors.ledCrimsonAlert.copy(alpha = if (colors.isDark) 0.08f else 0.04f)
                    else -> colors.chassisBackground
                }
                if (!pressed && enabled) {
                    drawRoundRect(
                        color = colors.shadowBottomEdge.copy(alpha = if (colors.isDark) 0.75f else 0.42f),
                        topLeft = Offset(0f, 2.dp.toPx()),
                        size = Size(size.width, size.height - 1.dp.toPx()),
                        cornerRadius = CornerRadius(r, r),
                    )
                }
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(topColor, bottomColor)),
                    size = Size(size.width, size.height - if (pressed) 0f else 1.5.dp.toPx()),
                    cornerRadius = CornerRadius(r, r),
                )
                drawLine(
                    color = if (selected) accent.copy(alpha = 0.65f) else colors.highlightTopEdge.copy(alpha = 0.7f),
                    start = Offset(r * 0.6f, 0.8.dp.toPx()),
                    end = Offset(size.width - r * 0.6f, 0.8.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
                drawRoundRect(
                    color = when {
                        selected -> accent
                        isDestructive -> colors.ledCrimsonAlert.copy(alpha = 0.55f)
                        else -> colors.shadowBottomEdge.copy(alpha = 0.55f)
                    },
                    size = Size(size.width, size.height - if (pressed) 0f else 1.5.dp.toPx()),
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
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fgColor,
                    modifier = Modifier.size(16.dp),
                )
            }
            if (label.isNotEmpty()) {
                Text(
                    text = if (uppercase) label.uppercase() else label,
                    style = SkeuoTypography.tactileLabel,
                    color = fgColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Tactile 48x48dp accessible icon button with optional corner LED status indicator.
 */
@Composable
fun SkeuoIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    showBadgeDot: Boolean = false,
    badgeColor: Color? = null,
    isDestructive: Boolean = false,
    size: Dp = 44.dp,
) {
    val colors = LocalSkeuoColors.current
    val context = LocalContext.current
    val haptic = remember(context) { HapticClickEngine(context) }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val accent = when {
        isDestructive -> colors.ledCrimsonAlert
        accentColor != null -> accentColor
        else -> colors.accentCyan
    }
    val fg = when {
        !enabled -> colors.labelEngraved.copy(alpha = 0.45f)
        isDestructive -> colors.crimsonText
        selected -> colors.foregroundForAccent(accent)
        else -> colors.lcdDigitPrimary
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(12.dp))
            .semantics {
                this.role = Role.Button
                this.contentDescription = contentDescription
            }
            .drawBehind {
                val r = 12.dp.toPx()
                val bg = when {
                    !enabled -> colors.bezelRecessed
                    pressed -> colors.surfaceMuted
                    selected -> accent.copy(alpha = if (colors.isDark) 0.22f else 0.14f)
                    else -> colors.surfaceElevated
                }
                drawRoundRect(color = bg, cornerRadius = CornerRadius(r, r))
                drawRoundRect(
                    color = if (selected) accent else colors.shadowBottomEdge.copy(alpha = 0.5f),
                    cornerRadius = CornerRadius(r, r),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
            ) {
                haptic.tick(12L)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(20.dp),
        )
        if (showBadgeDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp),
            ) {
                Canvas(modifier = Modifier.size(7.dp)) {
                    drawCircle(color = badgeColor ?: colors.ledEmeraldActive)
                }
            }
        }
    }
}

/**
 * Compact wrap-friendly pill chip for FlowRow / LazyRow (never clips inside narrow rows).
 */
@Composable
fun SkeuoChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accentColor: Color? = null,
    selected: Boolean = false,
) {
    val colors = LocalSkeuoColors.current
    val context = LocalContext.current
    val haptic = remember(context) { HapticClickEngine(context) }
    val accent = accentColor ?: colors.accentCyan
    val fg = if (selected) colors.foregroundForAccent(accent) else colors.lcdDigitPrimary

    Row(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (selected) accent.copy(alpha = if (colors.isDark) 0.22f else 0.14f)
                else colors.surfaceElevated,
            )
            .drawBehind {
                drawRoundRect(
                    color = if (selected) accent else colors.shadowBottomEdge.copy(alpha = 0.55f),
                    cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
            .clickable {
                haptic.tick(10L)
                onClick()
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
        }
        Text(
            text = label,
            style = SkeuoTypography.chipLabel,
            color = fg,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * Clean recessed segmented switcher for sub-tabs inside each cluster.
 */
@Composable
fun SkeuoSegmentedBar(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceMuted)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        items.forEachIndexed { idx, label ->
            val active = idx == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (active) colors.surfaceElevated else Color.Transparent)
                    .drawBehind {
                        if (active) {
                            drawRoundRect(
                                color = colors.shadowBottomEdge.copy(alpha = if (colors.isDark) 0.55f else 0.45f),
                                cornerRadius = CornerRadius(9.dp.toPx(), 9.dp.toPx()),
                                style = Stroke(width = 1.dp.toPx()),
                            )
                        }
                    }
                    .clickable { onSelect(idx) }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = SkeuoTypography.chipLabel.copy(
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    ),
                    color = if (active) colors.cyanText else colors.labelEngraved,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

data class BottomNavItem(
    val id: String,
    val label: String,
    val icon: ImageVector,
)

/**
 * 4-cluster bottom navigation bar (64dp height, crisp vector icons, WCAG AA labels).
 */
@Composable
fun SkeuoBottomNavBar(
    items: List<BottomNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val colors = LocalSkeuoColors.current
    val context = LocalContext.current
    val haptic = remember(context) { HapticClickEngine(context) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(if (compact) 52.dp else 64.dp)
            .background(colors.surfaceElevated)
            .drawBehind {
                drawLine(
                    color = colors.dividerHairline,
                    start = Offset(0f, 0f),
                    end = Offset(size.width, 0f),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            .padding(horizontal = if (items.size >= 5) 4.dp else 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val denseBar = items.size >= 5
        items.forEachIndexed { idx, item ->
            val selected = idx == selectedIndex
            val fg = if (selected) colors.cyanText else colors.labelEngraved
            val indicatorColor = colors.accentCyan
            val slotModifier = Modifier
                .weight(1f)
                .height(if (compact) 42.dp else 54.dp)
                .clip(RoundedCornerShape(12.dp))
                .drawBehind {
                    if (selected) {
                        drawRoundRect(
                            color = indicatorColor.copy(alpha = if (colors.isDark) 0.16f else 0.11f),
                            cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                        )
                        drawLine(
                            color = indicatorColor,
                            start = Offset(size.width * 0.3f, 2.dp.toPx()),
                            end = Offset(size.width * 0.7f, 2.dp.toPx()),
                            strokeWidth = 2.5.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }
                .clickable {
                    if (!selected) {
                        haptic.tick(10L)
                        onSelect(idx)
                    }
                }

            val labelStyle = SkeuoTypography.navLabel.copy(
                fontSize = if (denseBar && compact) 9.sp else if (denseBar) 10.sp else SkeuoTypography.navLabel.fontSize,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                letterSpacing = if (denseBar) 0.sp else SkeuoTypography.navLabel.letterSpacing,
            )

            if (compact) {
                Row(
                    modifier = slotModifier.padding(horizontal = if (denseBar) 2.dp else 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (denseBar) 3.dp else 6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(imageVector = item.icon, contentDescription = item.label, tint = fg, modifier = Modifier.size(if (denseBar) 16.dp else 18.dp))
                    Text(
                        text = item.label,
                        style = labelStyle,
                        color = fg,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Column(
                    modifier = slotModifier.padding(horizontal = if (denseBar) 2.dp else 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(imageVector = item.icon, contentDescription = item.label, tint = fg, modifier = Modifier.size(if (denseBar) 20.dp else 22.dp))
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = item.label,
                        style = labelStyle,
                        color = fg,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Vertical 4-cluster navigation rail for landscape phones, foldables, and tablets.
 * Frees ~52-64dp of critical vertical height while sharing the exact Skeuomorphic Modern tokens.
 */
@Composable
fun SkeuoNavigationRail(
    items: List<BottomNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    railWidth: Dp = 68.dp,
) {
    val colors = LocalSkeuoColors.current
    val context = LocalContext.current
    val haptic = remember(context) { HapticClickEngine(context) }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(railWidth)
            .background(colors.surfaceElevated)
            .drawBehind {
                drawLine(
                    color = colors.dividerHairline,
                    start = Offset(size.width, 0f),
                    end = Offset(size.width, size.height),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items.forEachIndexed { idx, item ->
            val selected = idx == selectedIndex
            val fg = if (selected) colors.cyanText else colors.labelEngraved
            val indicatorColor = colors.accentCyan
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .drawBehind {
                        if (selected) {
                            drawRoundRect(
                                color = indicatorColor.copy(alpha = if (colors.isDark) 0.16f else 0.11f),
                                cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                            )
                            drawLine(
                                color = indicatorColor,
                                start = Offset(2.dp.toPx(), size.height * 0.25f),
                                end = Offset(2.dp.toPx(), size.height * 0.75f),
                                strokeWidth = 2.5.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                    .clickable {
                        if (!selected) {
                            haptic.tick(10L)
                            onSelect(idx)
                        }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = item.label,
                    tint = fg,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = item.label,
                    style = SkeuoTypography.navLabel.copy(
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    ),
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                )
            }
        }
    }
}

/**
 * Lightweight zero-allocation Canvas sparkline for real-time flow rate (dm/dt).
 */
@Composable
fun SkeuoFlowSparkline(
    samples: List<Float>,
    modifier: Modifier = Modifier,
    lineColor: Color? = null,
) {
    val colors = LocalSkeuoColors.current
    val strokeColor = lineColor ?: colors.accentCyan
    val gridColor = colors.dividerHairline
    val path = remember { Path() }
    val fillPath = remember { Path() }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp),
    ) {
        val midY = size.height / 2f
        drawLine(gridColor, Offset(0f, midY), Offset(size.width, midY), strokeWidth = 1.dp.toPx())
        if (samples.size < 2) return@Canvas

        val maxAbs = (samples.maxOfOrNull { kotlin.math.abs(it) } ?: 1f).coerceAtLeast(1.5f)
        val stepX = size.width / (samples.size - 1).coerceAtLeast(1)

        path.reset()
        fillPath.reset()
        samples.forEachIndexed { idx, v ->
            val x = idx * stepX
            val norm = (v / maxAbs).coerceIn(-1f, 1f)
            val y = midY - (norm * (size.height * 0.42f))
            if (idx == 0) {
                path.moveTo(x, y)
                fillPath.moveTo(x, midY)
                fillPath.lineTo(x, y)
            } else {
                path.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(size.width, midY)
        fillPath.close()

        drawPath(
            path = fillPath,
            color = strokeColor.copy(alpha = 0.14f),
        )
        drawPath(
            path = path,
            color = strokeColor,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
fun SkeuoSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = LocalSkeuoColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = SkeuoTypography.cardTitle,
            color = colors.lcdDigitPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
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
                style = SkeuoTypography.tactileLabel.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                color = colors.cyanText,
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
                        color = if (isAlert) colors.crimsonText else colors.labelEngraved,
                    )
                }
            }
            AnimatedVisibility(visible = connected) {
                Text(
                    text = formattedTemp ?: "",
                    style = SkeuoTypography.readoutSecondary.copy(fontWeight = FontWeight.Bold),
                    color = if (isAlert) colors.crimsonText else colors.amberText,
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
