package com.scalemind.ai.ui.commerce

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.ai.R
import com.scalemind.core.ai.proactive.ContainerAndPriceMatcher
import com.scalemind.core.ai.proactive.ContainerProfileInfo
import com.scalemind.core.ai.proactive.ItemPriceInfo
import com.scalemind.core.ui.components.SkeuoChip
import com.scalemind.core.ui.components.SkeuoIconButton
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoSectionHeader
import com.scalemind.core.ui.components.SkeuoSegmentedBar
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import java.util.Locale

data class CommerceCartItem(
    val id: Long,
    val itemName: String,
    val weightGrams: Float,
    val totalAmount: Long,
    val currency: String = "IDR",
)

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun CommerceScreen(
    isScaleConnected: Boolean,
    liveNetWeightGrams: Float,
    unitSymbol: String,
    activeContainer: ContainerProfileInfo?,
    itemPrices: List<ItemPriceInfo>,
    containers: List<ContainerProfileInfo>,
    cartItems: List<CommerceCartItem>,
    onAddCartItem: (itemName: String, weightGrams: Float, totalAmount: Long, currency: String) -> Unit,
    onRemoveCartItem: (Long) -> Unit,
    onClearCart: () -> Unit,
    onCommitCartToLog: () -> Unit,
    onSaveItemPrice: (displayName: String, price: Long, baseUnitLabel: String) -> Unit,
    onDeleteItemPrice: (Long) -> Unit,
    onSaveContainer: (name: String) -> Unit,
    onTareWithContainer: (ContainerProfileInfo) -> Unit,
    onClearActiveContainer: () -> Unit,
    onToggleContainerAutoTare: (Long, Boolean) -> Unit,
    onDeleteContainer: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    var subTab by rememberSaveable { mutableIntStateOf(0) }
    var showAddPriceSheet by rememberSaveable { mutableStateOf(false) }
    var showAddVesselSheet by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SkeuoSegmentedBar(
            items = listOf(
                stringResource(R.string.com_tab_pos),
                stringResource(R.string.com_tab_prices),
                stringResource(R.string.com_tab_vessels),
            ),
            selectedIndex = subTab,
            onSelect = { subTab = it },
        )

        when (subTab) {
            0 -> LivePosView(
                isScaleConnected = isScaleConnected,
                liveNetWeightGrams = liveNetWeightGrams,
                unitSymbol = unitSymbol,
                activeContainer = activeContainer,
                itemPrices = itemPrices,
                cartItems = cartItems,
                onAddCartItem = onAddCartItem,
                onRemoveCartItem = onRemoveCartItem,
                onClearCart = onClearCart,
                onCommitCartToLog = onCommitCartToLog,
                onClearActiveContainer = onClearActiveContainer,
                onQuickAddPrice = { showAddPriceSheet = true },
                modifier = Modifier.weight(1f),
            )
            1 -> PricesListView(
                itemPrices = itemPrices,
                onOpenAdd = { showAddPriceSheet = true },
                onDelete = onDeleteItemPrice,
                modifier = Modifier.weight(1f),
            )
            2 -> VesselsListView(
                isScaleConnected = isScaleConnected,
                liveWeightGrams = liveNetWeightGrams,
                containers = containers,
                onOpenAdd = { showAddVesselSheet = true },
                onTareNow = onTareWithContainer,
                onToggleAutoTare = onToggleContainerAutoTare,
                onDelete = onDeleteContainer,
                modifier = Modifier.weight(1f),
            )
        }
    }

    if (showAddPriceSheet) {
        var name by rememberSaveable { mutableStateOf("") }
        var amount by rememberSaveable { mutableStateOf("") }
        var unit by rememberSaveable { mutableStateOf("kg") }

        ModalBottomSheet(
            onDismissRequest = { showAddPriceSheet = false },
            containerColor = colors.chassisBackground,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(R.string.com_add_price), style = SkeuoTypography.cardTitle, color = colors.lcdDigitPrimary)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(com.scalemind.feature.assistant.R.string.price_name_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it.filter { ch -> ch.isDigit() } },
                    label = { Text(stringResource(com.scalemind.feature.assistant.R.string.price_amount_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("kg", "ons", "100g", "g").forEach { u ->
                        SkeuoChip(
                            label = if (u == "ons") "/ons (100g)" else "/$u",
                            selected = unit == u,
                            accentColor = colors.ledEmeraldActive,
                            onClick = { unit = u },
                        )
                    }
                }
                SkeuoTactileButton(
                    label = stringResource(com.scalemind.feature.assistant.R.string.price_btn_save),
                    icon = SkeuoIcons.Check,
                    selected = true,
                    accentColor = colors.ledEmeraldActive,
                    onClick = {
                        val amt = amount.toLongOrNull() ?: 0L
                        if (name.isNotBlank() && amt > 0L) {
                            onSaveItemPrice(name.trim(), amt, unit)
                            showAddPriceSheet = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showAddVesselSheet) {
        var vesselName by rememberSaveable { mutableStateOf("") }
        ModalBottomSheet(
            onDismissRequest = { showAddVesselSheet = false },
            containerColor = colors.chassisBackground,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "${stringResource(R.string.com_save_vessel)} (${String.format(Locale.US, "%.1f g", liveNetWeightGrams)})",
                    style = SkeuoTypography.cardTitle,
                    color = colors.lcdDigitPrimary,
                )
                OutlinedTextField(
                    value = vesselName,
                    onValueChange = { vesselName = it },
                    label = { Text(stringResource(com.scalemind.feature.assistant.R.string.container_name_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                SkeuoTactileButton(
                    label = stringResource(com.scalemind.feature.assistant.R.string.container_btn_save),
                    icon = SkeuoIcons.Vessel,
                    selected = true,
                    enabled = isScaleConnected && liveNetWeightGrams >= 5.0f,
                    accentColor = colors.accentCyan,
                    onClick = {
                        if (vesselName.isNotBlank()) {
                            onSaveContainer(vesselName.trim())
                            showAddVesselSheet = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LivePosView(
    isScaleConnected: Boolean,
    liveNetWeightGrams: Float,
    unitSymbol: String,
    activeContainer: ContainerProfileInfo?,
    itemPrices: List<ItemPriceInfo>,
    cartItems: List<CommerceCartItem>,
    onAddCartItem: (String, Float, Long, String) -> Unit,
    onRemoveCartItem: (Long) -> Unit,
    onClearCart: () -> Unit,
    onCommitCartToLog: () -> Unit,
    onClearActiveContainer: () -> Unit,
    onQuickAddPrice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    var search by rememberSaveable { mutableStateOf("") }
    var selectedItemId by rememberSaveable { mutableStateOf(0L) }

    val selectedItem = remember(itemPrices, selectedItemId) {
        itemPrices.firstOrNull { it.id == selectedItemId } ?: itemPrices.firstOrNull()
    }
    val estimate = remember(selectedItem, liveNetWeightGrams) {
        selectedItem?.let { ContainerAndPriceMatcher.estimatePrice(liveNetWeightGrams.coerceAtLeast(0f), it) }
    }
    val filteredItems = remember(itemPrices, search) {
        val q = search.trim().lowercase(Locale.US)
        if (q.isEmpty()) itemPrices else itemPrices.filter { it.displayName.lowercase(Locale.US).contains(q) }
    }
    val cartSubtotal = remember(cartItems) { cartItems.sumOf { it.totalAmount } }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Live Total Calculator Card
        item {
            SkeuoSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = if (isScaleConnected) String.format(Locale.US, "%.1f g", liveNetWeightGrams) else "--.- g",
                            style = SkeuoTypography.readoutSecondary,
                            color = colors.lcdDigitPrimary,
                        )
                        if (activeContainer != null) {
                            Text(
                                text = activeContainer.name,
                                style = SkeuoTypography.microLabel,
                                color = colors.cyanText,
                            )
                        }
                    }
                    Text(
                        text = estimate?.let { ContainerAndPriceMatcher.formatCurrency(it.estimatedTotal, it.item.currency) } ?: "Rp 0",
                        style = SkeuoTypography.readoutSecondary.copy(fontSize = 26.sp, fontWeight = FontWeight.Bold),
                        color = colors.emeraldText,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (selectedItem != null) {
                        "${selectedItem.displayName} · ${ContainerAndPriceMatcher.formatCurrency(selectedItem.pricePerBaseUnit, selectedItem.currency)}/${selectedItem.baseUnitLabel}"
                    } else {
                        stringResource(R.string.com_select_item_hint)
                    },
                    style = SkeuoTypography.body.copy(fontSize = 13.sp),
                    color = colors.labelEngraved,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (activeContainer != null) {
                        SkeuoIconButton(
                            icon = SkeuoIcons.Close,
                            contentDescription = stringResource(com.scalemind.core.ui.R.string.common_cancel),
                            onClick = onClearActiveContainer,
                            size = 44.dp,
                        )
                    }
                    SkeuoTactileButton(
                        label = stringResource(R.string.com_add_to_cart),
                        icon = SkeuoIcons.Plus,
                        selected = true,
                        enabled = selectedItem != null && liveNetWeightGrams > 0.5f && estimate != null,
                        accentColor = colors.ledEmeraldActive,
                        onClick = {
                            if (selectedItem != null && estimate != null) {
                                onAddCartItem(selectedItem.displayName, liveNetWeightGrams, estimate.estimatedTotal, selectedItem.currency)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Quick Item Picker
        item {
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
        }

        item {
            if (filteredItems.isEmpty()) {
                SkeuoTactileButton(
                    label = stringResource(R.string.com_add_price),
                    icon = SkeuoIcons.Plus,
                    onClick = onQuickAddPrice,
                    accentColor = colors.accentCyan,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    filteredItems.forEach { item ->
                        SkeuoChip(
                            label = item.displayName,
                            icon = SkeuoIcons.Tag,
                            selected = selectedItem?.id == item.id,
                            accentColor = colors.ledEmeraldActive,
                            onClick = { selectedItemId = item.id },
                        )
                    }
                }
            }
        }

        // Session Cart Summary
        if (cartItems.isNotEmpty()) {
            item {
                SkeuoSectionHeader(
                    title = "${stringResource(R.string.com_cart_title)} (${cartItems.size})",
                    trailing = {
                        Text(
                            text = ContainerAndPriceMatcher.formatCurrency(cartSubtotal, "IDR"),
                            style = SkeuoTypography.cardTitle,
                            color = colors.emeraldText,
                        )
                    },
                )
            }
            items(cartItems, key = { it.id }) { row ->
                SkeuoSectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(row.itemName, style = SkeuoTypography.cardTitle.copy(fontSize = 14.sp), color = colors.lcdDigitPrimary)
                            Text(
                                text = String.format(Locale.US, "%.1f g", row.weightGrams),
                                style = SkeuoTypography.microLabel,
                                color = colors.labelEngraved,
                            )
                        }
                        Text(
                            text = ContainerAndPriceMatcher.formatCurrency(row.totalAmount, row.currency),
                            style = SkeuoTypography.tactileLabel,
                            color = colors.emeraldText,
                        )
                        SkeuoIconButton(
                            icon = SkeuoIcons.Trash,
                            contentDescription = stringResource(com.scalemind.feature.assistant.R.string.common_delete),
                            onClick = { onRemoveCartItem(row.id) },
                            isDestructive = true,
                            size = 36.dp,
                        )
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.com_cart_clear),
                        icon = SkeuoIcons.Reset,
                        isDestructive = true,
                        onClick = onClearCart,
                        height = 42.dp,
                        modifier = Modifier.weight(1f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.com_cart_save_all),
                        icon = SkeuoIcons.Save,
                        selected = true,
                        accentColor = colors.ledEmeraldActive,
                        onClick = onCommitCartToLog,
                        height = 42.dp,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun PricesListView(
    itemPrices: List<ItemPriceInfo>,
    onOpenAdd: () -> Unit,
    onDelete: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val now = System.currentTimeMillis()
    LazyColumn(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SkeuoTactileButton(
                label = stringResource(R.string.com_add_price),
                icon = SkeuoIcons.Plus,
                selected = true,
                accentColor = colors.ledEmeraldActive,
                onClick = onOpenAdd,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (itemPrices.isEmpty()) {
            item {
                SkeuoSectionCard {
                    Text(
                        stringResource(com.scalemind.feature.assistant.R.string.price_empty),
                        style = SkeuoTypography.body,
                        color = colors.labelEngraved,
                    )
                }
            }
        } else {
            items(itemPrices, key = { it.id }) { p ->
                val ageDays = if (p.updatedAtMs > 0L && now > p.updatedAtMs) ((now - p.updatedAtMs) / ContainerAndPriceMatcher.MILLIS_PER_DAY).toInt() else 0
                val isStale = ageDays > ContainerAndPriceMatcher.STALE_PRICE_DAYS
                SkeuoSectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(p.displayName, style = SkeuoTypography.cardTitle, color = colors.lcdDigitPrimary)
                            Text(
                                text = buildString {
                                    append("${ContainerAndPriceMatcher.formatCurrency(p.pricePerBaseUnit, p.currency)}/${p.baseUnitLabel}")
                                    if (isStale) append(" · ${stringResource(R.string.com_stale_badge, ageDays)}")
                                },
                                style = SkeuoTypography.microLabel,
                                color = if (isStale) colors.amberText else colors.emeraldText,
                            )
                        }
                        SkeuoIconButton(
                            icon = SkeuoIcons.Trash,
                            contentDescription = stringResource(com.scalemind.feature.assistant.R.string.common_delete),
                            onClick = { onDelete(p.id) },
                            isDestructive = true,
                            size = 40.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VesselsListView(
    isScaleConnected: Boolean,
    liveWeightGrams: Float,
    containers: List<ContainerProfileInfo>,
    onOpenAdd: () -> Unit,
    onTareNow: (ContainerProfileInfo) -> Unit,
    onToggleAutoTare: (Long, Boolean) -> Unit,
    onDelete: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    LazyColumn(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SkeuoTactileButton(
                label = if (isScaleConnected) {
                    "${stringResource(R.string.com_save_vessel)} (${String.format(Locale.US, "%.1fg", liveWeightGrams)})"
                } else {
                    stringResource(R.string.com_save_vessel)
                },
                icon = SkeuoIcons.Vessel,
                selected = isScaleConnected && liveWeightGrams >= 5.0f,
                accentColor = colors.accentCyan,
                onClick = onOpenAdd,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (containers.isEmpty()) {
            item {
                SkeuoSectionCard {
                    Text(
                        stringResource(com.scalemind.feature.assistant.R.string.container_empty),
                        style = SkeuoTypography.body,
                        color = colors.labelEngraved,
                    )
                }
            }
        } else {
            items(containers, key = { it.id }) { c ->
                SkeuoSectionCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(c.name, style = SkeuoTypography.cardTitle, color = colors.lcdDigitPrimary)
                                Text(
                                    text = String.format(Locale.US, "%.1f g ±%.1f g · %dx", c.tareWeightGrams, c.toleranceGrams, c.useCount),
                                    style = SkeuoTypography.microLabel,
                                    color = colors.labelEngraved,
                                )
                            }
                            SkeuoTactileButton(
                                label = stringResource(R.string.com_tare_now),
                                icon = SkeuoIcons.Tare,
                                accentColor = colors.accentCyan,
                                height = 36.dp,
                                horizontalPadding = 10.dp,
                                onClick = { onTareNow(c) },
                            )
                            SkeuoIconButton(
                                icon = SkeuoIcons.Trash,
                                contentDescription = stringResource(com.scalemind.feature.assistant.R.string.common_delete),
                                onClick = { onDelete(c.id) },
                                isDestructive = true,
                                size = 36.dp,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(com.scalemind.feature.assistant.R.string.container_auto_tare),
                                style = SkeuoTypography.chipLabel,
                                color = colors.labelEngraved,
                            )
                            Switch(
                                checked = c.autoTareEnabled,
                                onCheckedChange = { onToggleAutoTare(c.id, it) },
                            )
                        }
                    }
                }
            }
        }
    }
}
