package com.scalemind.ai.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ai.proactive.ProactiveCard
import com.scalemind.core.ai.proactive.QuickActionChip
import com.scalemind.core.ui.components.SkeuoChip
import com.scalemind.core.ui.components.SkeuoIconButton
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography

/**
 * Floating cross-cluster proactive confirmation banner (Canvas/solid surface, zero RenderEffect blur).
 * Displayed on Kokpit, Niaga, and Pustaka so container detection, price verification, drift warnings,
 * and thermal alerts are ALWAYS actionable without switching back to Asisten.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GlobalProactiveBanner(
    card: ProactiveCard,
    onAction: (QuickActionChip) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val borderAccent = when {
        card.isCritical -> colors.ledCrimsonAlert
        card.kind == "CONTAINER" || card.kind == "LEARN_CONTAINER" -> colors.accentCyan
        card.kind == "PRICE" -> colors.ledEmeraldActive
        else -> colors.ledAmberThermal
    }
    val titleColor = when {
        card.isCritical -> colors.crimsonText
        card.kind == "CONTAINER" || card.kind == "LEARN_CONTAINER" -> colors.cyanText
        card.kind == "PRICE" -> colors.emeraldText
        else -> colors.amberText
    }
    val leadingIcon = when {
        card.isCritical -> SkeuoIcons.Flame
        card.kind == "CONTAINER" || card.kind == "LEARN_CONTAINER" -> SkeuoIcons.Vessel
        card.kind == "PRICE" -> SkeuoIcons.Tag
        else -> SkeuoIcons.Gauge
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceElevated)
            .border(1.5.dp, borderAccent.copy(alpha = 0.78f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = titleColor,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = card.title,
                style = SkeuoTypography.cardTitle.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            SkeuoIconButton(
                icon = SkeuoIcons.Close,
                contentDescription = stringResource(com.scalemind.feature.assistant.R.string.proactive_dismiss),
                onClick = { onAction(QuickActionChip("dismiss", "", "DISMISS")) },
                size = 30.dp,
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = card.body,
            style = SkeuoTypography.body.copy(fontSize = 13.sp),
            color = colors.lcdDigitPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val visibleChips = card.chips.filter { it.actionType != "DISMISS" }
        if (visibleChips.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                visibleChips.forEach { chip ->
                    SkeuoChip(
                        label = chip.label,
                        selected = chip.isPrimary,
                        accentColor = borderAccent,
                        onClick = { onAction(chip) },
                    )
                }
            }
        }
    }
}
