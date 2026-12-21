package com.scalemind.ai.ui.commerce

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.ai.R
import com.scalemind.core.ai.proactive.ContainerAndPriceMatcher
import com.scalemind.core.ai.proactive.ContainerProfileInfo
import com.scalemind.core.ai.proactive.ItemPriceInfo
import com.scalemind.core.ui.components.SkeuoIconButton
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.i18n.ScaleFormatting
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Human-in-the-loop Item Picker Bottom Sheet for Commerce (Niaga).
 * Shows every saved item with a live price preview computed from the current net weight,
 * keeping the last used item pinned at the top for fast repeat weighing without guessing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommerceItemPickerSheet(
    netWeightGrams: Float,
    vesselLabel: String?,
    itemPrices: List<ItemPriceInfo>,
    lastUsedItemName: String?,
    onPickItem: (ItemPriceInfo) -> Unit,
    onAddNewPrice: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    var search by rememberSaveable { mutableStateOf("") }

    val orderedItems = remember(itemPrices, search, lastUsedItemName) {
        val q = search.trim().lowercase(Locale.US)
        val filtered = if (q.isEmpty()) {
            itemPrices
        } else {
            itemPrices.filter {
                it.displayName.lowercase(Locale.US).contains(q) ||
                    it.aliases.any { a -> a.lowercase(Locale.US).contains(q) }
            }
        }
        val lastNorm = lastUsedItemName?.trim()?.lowercase(Locale.US).orEmpty()
        if (lastNorm.isEmpty()) {
            filtered
        } else {
            filtered.sortedByDescending { it.displayName.lowercase(Locale.US) == lastNorm }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.chassisBackground,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.com_picker_item_title),
                        style = SkeuoTypography.cardTitle.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold),
                        color = colors.lcdDigitPrimary,
                    )
                    val subtitle = buildString {
                        append(stringResource(R.string.com_picker_item_net, ScaleFormatting.formatCommerceWeight(netWeightGrams)))
                        if (!vesselLabel.isNullOrBlank()) append(" · $vesselLabel")
                    }
                    Text(
                        text = subtitle,
                        style = SkeuoTypography.chipLabel,
                        color = colors.cyanText,
                    )
                }
                SkeuoIconButton(
                    icon = SkeuoIcons.Close,
                    contentDescription = stringResource(R.string.settings_close),
                    onClick = onDismiss,
                    size = 38.dp,
                )
            }

            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text(stringResource(R.string.com_search_item)) },
                leadingIcon = { Icon(SkeuoIcons.Search, contentDescription = null, tint = colors.labelEngraved, modifier = Modifier.size(18.dp)) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.accentCyan,
                    unfocusedBorderColor = colors.dividerHairline,
                    focusedContainerColor = colors.surfaceElevated,
                    unfocusedContainerColor = colors.surfaceElevated,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            if (orderedItems.isEmpty()) {
                SkeuoSectionCard {
                    Text(
                        text = stringResource(com.scalemind.feature.assistant.R.string.price_empty),
                        style = SkeuoTypography.body,
                        color = colors.labelEngraved,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(orderedItems, key = { it.id }) { item ->
                        val est = remember(item, netWeightGrams) {
                            ContainerAndPriceMatcher.estimatePrice(netWeightGrams.coerceAtLeast(0f), item)
                        }
                        val isLastUsed = !lastUsedItemName.isNullOrBlank() &&
                            item.displayName.equals(lastUsedItemName, ignoreCase = true)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.surfaceElevated)
                                .border(
                                    width = if (isLastUsed) 1.5.dp else 1.dp,
                                    color = if (isLastUsed) colors.accentCyan.copy(alpha = 0.7f) else colors.dividerHairline,
                                    shape = RoundedCornerShape(14.dp),
                                )
                                .clickable {
                                    onPickItem(item)
                                    onDismiss()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = SkeuoIcons.Tag,
                                contentDescription = null,
                                tint = if (isLastUsed) colors.cyanText else colors.emeraldText,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = item.displayName,
                                        style = SkeuoTypography.cardTitle.copy(fontSize = 15.sp),
                                        color = colors.lcdDigitPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (isLastUsed) {
                                        Text(
                                            text = stringResource(R.string.com_picker_item_recent),
                                            style = SkeuoTypography.microLabel,
                                            color = colors.cyanText,
                                        )
                                    }
                                }
                                Text(
                                    text = "${ContainerAndPriceMatcher.formatCurrency(item.pricePerBaseUnit, item.currency)}/${item.baseUnitLabel}",
                                    style = SkeuoTypography.microLabel,
                                    color = colors.labelEngraved,
                                )
                            }
                            Text(
                                text = ContainerAndPriceMatcher.formatCurrency(est.estimatedTotal, item.currency),
                                style = SkeuoTypography.tactileLabel.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                                color = colors.emeraldText,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            SkeuoTactileButton(
                label = stringResource(R.string.com_add_price),
                icon = SkeuoIcons.Plus,
                accentColor = colors.accentCyan,
                onClick = {
                    onDismiss()
                    onAddNewPrice()
                },
                modifier = Modifier.fillMaxWidth(),
                height = 42.dp,
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}

/**
 * Smart Vessel / Tare Bottom Sheet for Commerce (Niaga).
 * Supports both:
 * 1) Physical Tare when an empty vessel sits on the scale, AND
 * 2) Virtual Deduction ("Potong Berat Wadah") when goods are ALREADY inside a saved vessel
 *    so cashiers never have to dump fruit out just to tare.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommerceVesselPickerSheet(
    isScaleConnected: Boolean,
    liveRawWeightGrams: Float,
    containers: List<ContainerProfileInfo>,
    virtualVessel: ContainerProfileInfo?,
    onApplyVirtualVessel: (ContainerProfileInfo) -> Unit,
    onClearVirtualVessel: () -> Unit,
    onTarePhysicalVessel: (ContainerProfileInfo) -> Unit,
    onManualTareZero: () -> Unit,
    onSaveLiveAsVessel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalSkeuoColors.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.chassisBackground,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.com_picker_vessel_title),
                        style = SkeuoTypography.cardTitle.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold),
                        color = colors.lcdDigitPrimary,
                    )
                    Text(
                        text = stringResource(
                            R.string.com_picker_vessel_gross,
                            if (isScaleConnected) ScaleFormatting.formatCommerceWeight(liveRawWeightGrams) else "--.- g",
                        ),
                        style = SkeuoTypography.chipLabel,
                        color = colors.amberText,
                    )
                }
                SkeuoIconButton(
                    icon = SkeuoIcons.Close,
                    contentDescription = stringResource(R.string.settings_close),
                    onClick = onDismiss,
                    size = 38.dp,
                )
            }

            // Quick Physical Tare & Save Live Vessel actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SkeuoTactileButton(
                    label = stringResource(R.string.com_picker_vessel_manual_tare),
                    icon = SkeuoIcons.Tare,
                    enabled = isScaleConnected,
                    accentColor = colors.ledEmeraldActive,
                    height = 40.dp,
                    horizontalPadding = 8.dp,
                    onClick = {
                        onManualTareZero()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                )
                if (isScaleConnected && liveRawWeightGrams >= 5.0f) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.com_picker_vessel_save_live, ScaleFormatting.formatCommerceWeight(liveRawWeightGrams)),
                        icon = SkeuoIcons.Vessel,
                        accentColor = colors.accentCyan,
                        height = 40.dp,
                        horizontalPadding = 8.dp,
                        onClick = {
                            onDismiss()
                            onSaveLiveAsVessel()
                        },
                        modifier = Modifier.weight(1.2f),
                    )
                }
            }

            if (virtualVessel != null) {
                SkeuoTactileButton(
                    label = "${stringResource(R.string.com_picker_vessel_clear_virtual)} (${virtualVessel.name})",
                    icon = SkeuoIcons.Close,
                    isDestructive = true,
                    height = 38.dp,
                    onClick = {
                        onClearVirtualVessel()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (containers.isEmpty()) {
                SkeuoSectionCard {
                    Text(
                        text = stringResource(com.scalemind.feature.assistant.R.string.container_empty),
                        style = SkeuoTypography.body,
                        color = colors.labelEngraved,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(containers, key = { it.id }) { vessel ->
                        val tol = max(vessel.toleranceGrams, ContainerAndPriceMatcher.computeToleranceGrams(vessel.tareWeightGrams))
                        val isNearEmptyMatch = isScaleConnected && abs(liveRawWeightGrams - vessel.tareWeightGrams) <= tol
                        val canDeductVirtual = isScaleConnected && liveRawWeightGrams > vessel.tareWeightGrams + 2.0f
                        val netAfterDeduct = (liveRawWeightGrams - vessel.tareWeightGrams).coerceAtLeast(0f)

                        SkeuoSectionCard {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = vessel.name,
                                            style = SkeuoTypography.cardTitle.copy(fontSize = 15.sp),
                                            color = colors.lcdDigitPrimary,
                                        )
                                        Text(
                                            text = ScaleFormatting.formatCommerceWeight(vessel.tareWeightGrams),
                                            style = SkeuoTypography.microLabel,
                                            color = colors.labelEngraved,
                                        )
                                    }
                                    if (isNearEmptyMatch) {
                                        SkeuoTactileButton(
                                            label = stringResource(R.string.com_picker_vessel_tare_empty),
                                            icon = SkeuoIcons.Tare,
                                            selected = true,
                                            accentColor = colors.ledEmeraldActive,
                                            height = 36.dp,
                                            horizontalPadding = 10.dp,
                                            onClick = {
                                                onTarePhysicalVessel(vessel)
                                                onDismiss()
                                            },
                                        )
                                    }
                                }
                                if (canDeductVirtual) {
                                    SkeuoTactileButton(
                                        label = stringResource(
                                            R.string.com_picker_vessel_deduct,
                                            ScaleFormatting.formatCommerceWeight(vessel.tareWeightGrams),
                                            ScaleFormatting.formatCommerceWeight(netAfterDeduct),
                                        ),
                                        icon = SkeuoIcons.Vessel,
                                        selected = virtualVessel?.id == vessel.id,
                                        accentColor = colors.accentCyan,
                                        height = 38.dp,
                                        onClick = {
                                            onApplyVirtualVessel(vessel)
                                            onDismiss()
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else if (!isNearEmptyMatch) {
                                    SkeuoTactileButton(
                                        label = "${stringResource(R.string.com_tare_now)} ${vessel.name}",
                                        icon = SkeuoIcons.Tare,
                                        enabled = isScaleConnected,
                                        accentColor = colors.accentCyan,
                                        height = 36.dp,
                                        onClick = {
                                            onTarePhysicalVessel(vessel)
                                            onDismiss()
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
