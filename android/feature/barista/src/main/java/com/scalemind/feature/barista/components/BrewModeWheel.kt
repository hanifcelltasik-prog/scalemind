package com.scalemind.feature.barista.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ui.haptics.HapticClickEngine
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.feature.barista.R
import com.scalemind.feature.barista.engine.BaristaBrewMode
import com.scalemind.feature.barista.ui.rememberBaristaAccents
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Tactile horizontal mode wheel inspired by Timemore's BrewModeWheelView.
 * Supports tap or horizontal swipe with a 160ms snap animation, haptic tick,
 * and full TalkBack semantics. Always visible on the Brew screen for wet-hand usability.
 */
@Composable
fun BrewModeWheel(
    selectedMode: BaristaBrewMode,
    onSelectMode: (BaristaBrewMode) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = LocalSkeuoColors.current
    val accents = rememberBaristaAccents()
    val context = LocalContext.current
    val haptic = remember(context) { HapticClickEngine(context) }
    val scope = rememberCoroutineScope()

    val modes = listOf(
        BaristaBrewMode.MANUAL to stringResource(R.string.barista_mode_manual),
        BaristaBrewMode.POUR_OVER to stringResource(R.string.barista_mode_pour_over),
        BaristaBrewMode.ESPRESSO to stringResource(R.string.barista_mode_espresso),
    )
    val targetIdx = modes.indexOfFirst { it.first == selectedMode }.coerceAtLeast(0).toFloat()
    val indicatorPos = remember { Animatable(targetIdx) }

    LaunchedEffect(targetIdx) {
        indicatorPos.animateTo(targetIdx, animationSpec = tween(durationMillis = 160))
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.bezelRecessed)
            .drawBehind {
                drawRoundRect(
                    color = colors.dividerHairline,
                    cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
            .padding(3.dp)
            .pointerInput(enabled, modes.size) {
                if (!enabled) return@pointerInput
                var accumX = 0f
                detectHorizontalDragGestures(
                    onDragStart = { accumX = 0f },
                    onDragEnd = {
                        val snapped = indicatorPos.value.roundToInt().coerceIn(0, modes.lastIndex)
                        val picked = modes[snapped].first
                        if (picked != selectedMode) {
                            haptic.tick(12L)
                            onSelectMode(picked)
                        } else {
                            scope.launch {
                                indicatorPos.animateTo(targetIdx, animationSpec = tween(160))
                            }
                        }
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        accumX += dragAmount
                        val slotW = (size.width / modes.size.toFloat()).coerceAtLeast(1f)
                        val next = (targetIdx + accumX / slotW).coerceIn(0f, modes.lastIndex.toFloat())
                        scope.launch { indicatorPos.snapTo(next) }
                    },
                )
            },
    ) {
        val slotWidth = maxWidth / modes.size
        // Animated active thumb
        Box(
            modifier = Modifier
                .offset { IntOffset((indicatorPos.value * slotWidth.toPx()).roundToInt(), 0) }
                .width(slotWidth)
                .fillMaxHeight()
                .clip(RoundedCornerShape(9.dp))
                .background(colors.surfaceElevated)
                .drawBehind {
                    drawLine(
                        color = accents.peelAmber,
                        start = Offset(size.width * 0.28f, size.height - 2.dp.toPx()),
                        end = Offset(size.width * 0.72f, size.height - 2.dp.toPx()),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                },
        )

        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            modes.forEach { (mode, label) ->
                val isSelected = mode == selectedMode
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(9.dp))
                        .semantics {
                            role = Role.Tab
                            selected = isSelected
                        }
                        .clickable(enabled = enabled) {
                            if (!isSelected) {
                                haptic.tick(10L)
                                onSelectMode(mode)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = SkeuoTypography.microLabel.copy(
                            fontSize = 11.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        ),
                        color = when {
                            !enabled -> colors.labelEngraved.copy(alpha = 0.45f)
                            isSelected -> accents.peelAmberText
                            else -> colors.labelEngraved
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
