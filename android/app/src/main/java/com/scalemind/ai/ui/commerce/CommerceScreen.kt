package com.scalemind.ai.ui.commerce

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import com.scalemind.ai.ui.components.HistoryFormatters
import com.scalemind.core.data.entity.MeasurementLogEntity
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.scalemind.core.ui.i18n.ScaleFormatting
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import kotlinx.coroutines.delay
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
    liveRawWeightGrams: Float = liveNetWeightGrams,
    unitSymbol: String,
    activeContainer: ContainerProfileInfo?,
    virtualVessel: ContainerProfileInfo? = null,
    unlockedContainerHint: ContainerProfileInfo? = null,
    selectedItemId: Long = 0L,
    lastUsedItemName: String? = null,
    showItemPickerSheet: Boolean = false,
    showVesselPickerSheet: Boolean = false,
    itemPrices: List<ItemPriceInfo>,
    containers: List<ContainerProfileInfo>,
    cartItems: List<CommerceCartItem>,
    priceLogs: List<MeasurementLogEntity> = emptyList(),
    priceLogTotalCount: Int = priceLogs.size,
    onSelectItem: (ItemPriceInfo?) -> Unit = {},
    onSelectVirtualVessel: (ContainerProfileInfo?) -> Unit = {},
    onSetItemPickerVisible: (Boolean) -> Unit = {},
    onSetVesselPickerVisible: (Boolean) -> Unit = {},
    onAddCartItem: (itemName: String, weightGrams: Float, totalAmount: Long, currency: String) -> Unit,
    onRemoveCartItem: (Long) -> Unit,
    onClearCart: () -> Unit,
    onCopyCartReceipt: () -> Unit = {},
    onCommitCartToLog: () -> Unit,
    onCopyPriceHistory: () -> Unit = {},
    onDeletePriceLog: (Long) -> Unit = {},
    onSaveItemPrice: (editId: Long?, displayName: String, price: Long, baseUnitLabel: String) -> Unit,
    onDeleteItemPrice: (Long) -> Unit,
    onSaveContainer: (editId: Long?, name: String, tareGrams: Float?, autoTareEnabled: Boolean?) -> Unit,
    onManualTare: () -> Unit = {},
    onTareWithContainer: (ContainerProfileInfo) -> Unit,
    onClearActiveContainer: () -> Unit,
    onToggleContainerAutoTare: (Long, Boolean) -> Unit,
    onDeleteContainer: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    var subTab by rememberSaveable { mutableIntStateOf(0) }
    var editingPrice by remember { mutableStateOf<ItemPriceInfo?>(null) }
    var showPriceSheet by rememberSaveable { mutableStateOf(false) }
    var editingVessel by remember { mutableStateOf<ContainerProfileInfo?>(null) }
    var showVesselSheet by rememberSaveable { mutableStateOf(false) }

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
                stringResource(R.string.com_tab_history),
            ),
            selectedIndex = subTab,
            onSelect = { subTab = it },
        )

        when (subTab) {
            0 -> LivePosView(
                isScaleConnected = isScaleConnected,
                liveNetWeightGrams = liveNetWeightGrams,
                liveRawWeightGrams = liveRawWeightGrams,
                activeContainer = activeContainer,
                virtualVessel = virtualVessel,
                unlockedContainerHint = unlockedContainerHint,
                selectedItemId = selectedItemId,
                lastUsedItemName = lastUsedItemName,
                itemPrices = itemPrices,
                cartItems = cartItems,
                onSelectItem = onSelectItem,
                onClearVirtualVessel = { onSelectVirtualVessel(null) },
                onOpenVesselPicker = { onSetVesselPickerVisible(true) },
                onOpenItemPicker = { onSetItemPickerVisible(true) },
                onManualTare = onManualTare,
                onTareWithContainer = onTareWithContainer,
                onAddCartItem = onAddCartItem,
                onRemoveCartItem = onRemoveCartItem,
                onClearCart = onClearCart,
                onCopyCartReceipt = onCopyCartReceipt,
                onCommitCartToLog = onCommitCartToLog,
                onClearActiveContainer = onClearActiveContainer,
                onQuickAddPrice = {
                    editingPrice = null
                    showPriceSheet = true
                },
                modifier = Modifier.weight(1f),
            )
            1 -> PricesListView(
                itemPrices = itemPrices,
                onOpenAdd = {
                    editingPrice = null
                    showPriceSheet = true
                },
                onEdit = {
                    editingPrice = it
                    showPriceSheet = true
                },
                onDelete = onDeleteItemPrice,
                modifier = Modifier.weight(1f),
            )
            2 -> VesselsListView(
                isScaleConnected = isScaleConnected,
                liveWeightGrams = liveRawWeightGrams,
                containers = containers,
                onOpenAdd = {
                    editingVessel = null
                    showVesselSheet = true
                },
                onEdit = {
                    editingVessel = it
                    showVesselSheet = true
                },
                onTareNow = onTareWithContainer,
                onToggleAutoTare = onToggleContainerAutoTare,
                onDelete = onDeleteContainer,
                modifier = Modifier.weight(1f),
            )
            3 -> CommerceHistoryView(
                logs = priceLogs,
                totalCount = priceLogTotalCount,
                onCopySummary = onCopyPriceHistory,
                onDeleteLog = onDeletePriceLog,
                modifier = Modifier.weight(1f),
            )
        }
    }

    if (showPriceSheet) {
        val initial = editingPrice
        var name by rememberSaveable(initial?.id) { mutableStateOf(initial?.displayName.orEmpty()) }
        var amount by rememberSaveable(initial?.id) { mutableStateOf(initial?.pricePerBaseUnit?.toString().orEmpty()) }
        var unit by rememberSaveable(initial?.id) { mutableStateOf(initial?.baseUnitLabel ?: "kg") }

        ModalBottomSheet(
            onDismissRequest = { showPriceSheet = false },
            containerColor = colors.chassisBackground,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = if (initial == null) stringResource(R.string.com_add_price) else stringResource(R.string.com_edit_price),
                    style = SkeuoTypography.cardTitle,
                    color = colors.lcdDigitPrimary,
                )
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
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                    enabled = name.isNotBlank() && (amount.toLongOrNull() ?: 0L) > 0L,
                    accentColor = colors.ledEmeraldActive,
                    onClick = {
                        val amt = amount.toLongOrNull() ?: 0L
                        if (name.isNotBlank() && amt > 0L) {
                            onSaveItemPrice(initial?.id, name.trim(), amt, unit)
                            showPriceSheet = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showVesselSheet) {
        val initial = editingVessel
        var vesselName by rememberSaveable(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
        var tareText by rememberSaveable(initial?.id) {
            mutableStateOf(
                initial?.tareWeightGrams?.let { String.format(Locale.US, "%.1f", it) }
                    ?: String.format(Locale.US, "%.1f", liveRawWeightGrams.coerceAtLeast(0f)),
            )
        }
        var autoTare by rememberSaveable(initial?.id) { mutableStateOf(initial?.autoTareEnabled ?: false) }

        ModalBottomSheet(
            onDismissRequest = { showVesselSheet = false },
            containerColor = colors.chassisBackground,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = if (initial == null) {
                        "${stringResource(R.string.com_save_vessel)} (${ScaleFormatting.formatCommerceWeight(liveRawWeightGrams)})"
                    } else {
                        stringResource(R.string.com_edit_vessel)
                    },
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
                if (initial != null) {
                    OutlinedTextField(
                        value = tareText,
                        onValueChange = { tareText = it },
                        label = { Text("Tare (g)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(com.scalemind.feature.assistant.R.string.container_auto_tare),
                        style = SkeuoTypography.body,
                        color = colors.lcdDigitPrimary,
                    )
                    Switch(checked = autoTare, onCheckedChange = { autoTare = it })
                }
                SkeuoTactileButton(
                    label = stringResource(com.scalemind.feature.assistant.R.string.container_btn_save),
                    icon = SkeuoIcons.Vessel,
                    selected = true,
                    accentColor = colors.accentCyan,
                    onClick = {
                        if (vesselName.isNotBlank()) {
                            val manualTare = if (initial != null) tareText.replace(',', '.').toFloatOrNull() else null
                            onSaveContainer(initial?.id, vesselName.trim(), manualTare, autoTare)
                            showVesselSheet = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showItemPickerSheet) {
        CommerceItemPickerSheet(
            netWeightGrams = liveNetWeightGrams,
            vesselLabel = activeContainer?.name ?: virtualVessel?.name,
            itemPrices = itemPrices,
            lastUsedItemName = lastUsedItemName,
            onPickItem = { picked -> onSelectItem(picked) },
            onAddNewPrice = {
                editingPrice = null
                showPriceSheet = true
            },
            onDismiss = { onSetItemPickerVisible(false) },
        )
    }

    if (showVesselPickerSheet) {
        CommerceVesselPickerSheet(
            isScaleConnected = isScaleConnected,
            liveRawWeightGrams = liveRawWeightGrams,
            containers = containers,
            virtualVessel = virtualVessel,
            onApplyVirtualVessel = { vessel ->
                onSelectVirtualVessel(vessel)
                if (selectedItemId <= 0L) {
                    onSetItemPickerVisible(true)
                }
            },
            onClearVirtualVessel = { onSelectVirtualVessel(null) },
            onTarePhysicalVessel = onTareWithContainer,
            onManualTareZero = onManualTare,
            onSaveLiveAsVessel = {
                editingVessel = null
                showVesselSheet = true
            },
            onDismiss = { onSetVesselPickerVisible(false) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LivePosView(
    isScaleConnected: Boolean,
    liveNetWeightGrams: Float,
    liveRawWeightGrams: Float,
    activeContainer: ContainerProfileInfo?,
    virtualVessel: ContainerProfileInfo?,
    unlockedContainerHint: ContainerProfileInfo?,
    selectedItemId: Long,
    lastUsedItemName: String?,
    itemPrices: List<ItemPriceInfo>,
    cartItems: List<CommerceCartItem>,
    onSelectItem: (ItemPriceInfo?) -> Unit,
    onClearVirtualVessel: () -> Unit,
    onOpenVesselPicker: () -> Unit,
    onOpenItemPicker: () -> Unit,
    onManualTare: () -> Unit,
    onTareWithContainer: (ContainerProfileInfo) -> Unit,
    onAddCartItem: (String, Float, Long, String) -> Unit,
    onRemoveCartItem: (Long) -> Unit,
    onClearCart: () -> Unit,
    onCopyCartReceipt: () -> Unit,
    onCommitCartToLog: () -> Unit,
    onClearActiveContainer: () -> Unit,
    onQuickAddPrice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    var search by rememberSaveable { mutableStateOf("") }
    var armedCartDeleteId by remember { mutableLongStateOf(-1L) }

    LaunchedEffect(armedCartDeleteId) {
        if (armedCartDeleteId > 0L) {
            delay(3_000L)
            armedCartDeleteId = -1L
        }
    }

    // Never silently auto-select the first item (e.g., Jeruk)! Wait for explicit user selection.
    val selectedItem = remember(itemPrices, selectedItemId) {
        if (selectedItemId <= 0L) null else itemPrices.firstOrNull { it.id == selectedItemId }
    }
    val estimate = remember(selectedItem, liveNetWeightGrams) {
        selectedItem?.let { ContainerAndPriceMatcher.estimatePrice(liveNetWeightGrams.coerceAtLeast(0f), it) }
    }
    val filteredItems = remember(itemPrices, search, lastUsedItemName) {
        val q = search.trim().lowercase(Locale.US)
        val list = if (q.isEmpty()) itemPrices else itemPrices.filter { it.displayName.lowercase(Locale.US).contains(q) }
        val lastNorm = lastUsedItemName?.trim()?.lowercase(Locale.US).orEmpty()
        if (lastNorm.isEmpty()) list else list.sortedByDescending { it.displayName.lowercase(Locale.US) == lastNorm }
    }
    val cartSubtotal = remember(cartItems) { cartItems.sumOf { it.totalAmount } }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Inline smart warning if a saved vessel is sitting UN-TARED on the scale!
        if (isScaleConnected && activeContainer == null && virtualVessel == null && unlockedContainerHint != null) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.ledAmberThermal.copy(alpha = if (colors.isDark) 0.14f else 0.12f))
                        .border(1.dp, colors.ledAmberThermal.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(SkeuoIcons.Vessel, contentDescription = null, tint = colors.amberText, modifier = Modifier.size(16.dp))
                        Text(
                            text = stringResource(R.string.com_vessel_warning, unlockedContainerHint.name, unlockedContainerHint.tareWeightGrams),
                            style = SkeuoTypography.chipLabel.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.amberText,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SkeuoTactileButton(
                            label = "${stringResource(R.string.com_tare_now)} ${unlockedContainerHint.name}",
                            icon = SkeuoIcons.Tare,
                            selected = true,
                            accentColor = colors.ledAmberThermal,
                            height = 36.dp,
                            horizontalPadding = 8.dp,
                            onClick = { onTareWithContainer(unlockedContainerHint) },
                            modifier = Modifier.weight(1.2f),
                        )
                        SkeuoTactileButton(
                            label = stringResource(R.string.com_btn_it_is_item),
                            icon = SkeuoIcons.Tag,
                            accentColor = colors.accentCyan,
                            height = 36.dp,
                            horizontalPadding = 8.dp,
                            onClick = onOpenItemPicker,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // Live Total Calculator Card
        item {
            SkeuoSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Column {
                            Text(
                                text = if (isScaleConnected) ScaleFormatting.formatCommerceWeight(liveNetWeightGrams) else "--.- g",
                                style = SkeuoTypography.readoutSecondary.copy(fontSize = 20.sp),
                                color = colors.lcdDigitPrimary,
                                maxLines = 1,
                            )
                            if (activeContainer != null) {
                                Text(
                                    text = "${activeContainer.name} (net)",
                                    style = SkeuoTypography.microLabel,
                                    color = colors.cyanText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            } else if (virtualVessel != null) {
                                Text(
                                    text = stringResource(
                                        R.string.com_virtual_vessel_badge,
                                        virtualVessel.name,
                                        ScaleFormatting.formatCommerceWeight(virtualVessel.tareWeightGrams),
                                        ScaleFormatting.formatCommerceWeight(liveRawWeightGrams),
                                    ),
                                    style = SkeuoTypography.microLabel,
                                    color = colors.cyanText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (isScaleConnected) {
                            SkeuoIconButton(
                                icon = SkeuoIcons.Tare,
                                contentDescription = stringResource(R.string.com_tare_now),
                                onClick = onManualTare,
                                accentColor = colors.ledEmeraldActive,
                                size = 34.dp,
                            )
                            SkeuoIconButton(
                                icon = SkeuoIcons.Vessel,
                                contentDescription = stringResource(R.string.com_btn_vessel),
                                onClick = onOpenVesselPicker,
                                selected = virtualVessel != null || activeContainer != null,
                                accentColor = colors.accentCyan,
                                size = 34.dp,
                            )
                        }
                    }
                    Text(
                        text = estimate?.let { ContainerAndPriceMatcher.formatCurrency(it.estimatedTotal, it.item.currency) } ?: "Rp 0",
                        style = SkeuoTypography.readoutSecondary.copy(fontSize = 24.sp, fontWeight = FontWeight.Bold),
                        color = if (selectedItem != null) colors.emeraldText else colors.labelEngraved,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (selectedItem != null) {
                        "${selectedItem.displayName} · ${ContainerAndPriceMatcher.formatCurrency(selectedItem.pricePerBaseUnit, selectedItem.currency)}/${selectedItem.baseUnitLabel}"
                    } else {
                        stringResource(R.string.com_unselected_prompt)
                    },
                    style = SkeuoTypography.body.copy(fontSize = 13.sp),
                    color = if (selectedItem != null) colors.labelEngraved else colors.amberText,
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
                    } else if (virtualVessel != null) {
                        SkeuoIconButton(
                            icon = SkeuoIcons.Close,
                            contentDescription = stringResource(R.string.com_picker_vessel_clear_virtual),
                            onClick = onClearVirtualVessel,
                            size = 44.dp,
                        )
                    }
                    SkeuoTactileButton(
                        label = if (selectedItem != null) stringResource(R.string.com_add_to_cart) else stringResource(R.string.com_btn_it_is_item),
                        icon = if (selectedItem != null) SkeuoIcons.Plus else SkeuoIcons.Tag,
                        selected = true,
                        enabled = if (selectedItem != null) {
                            isScaleConnected && liveNetWeightGrams > 0.5f && estimate != null
                        } else {
                            true
                        },
                        accentColor = if (selectedItem != null) colors.ledEmeraldActive else colors.accentCyan,
                        onClick = {
                            if (selectedItem != null && estimate != null) {
                                onAddCartItem(selectedItem.displayName, liveNetWeightGrams, estimate.estimatedTotal, selectedItem.currency)
                            } else {
                                onOpenItemPicker()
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
                        val isSelected = selectedItem?.id == item.id
                        SkeuoChip(
                            label = item.displayName,
                            icon = SkeuoIcons.Tag,
                            selected = isSelected,
                            accentColor = colors.ledEmeraldActive,
                            onClick = {
                                if (isSelected) onSelectItem(null) else onSelectItem(item)
                            },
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
                val armed = armedCartDeleteId == row.id
                SkeuoSectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(row.itemName, style = SkeuoTypography.cardTitle.copy(fontSize = 14.sp), color = colors.lcdDigitPrimary)
                            Text(
                                text = ScaleFormatting.formatCommerceWeight(row.weightGrams),
                                style = SkeuoTypography.microLabel,
                                color = colors.labelEngraved,
                            )
                        }
                        Text(
                            text = ContainerAndPriceMatcher.formatCurrency(row.totalAmount, row.currency),
                            style = SkeuoTypography.tactileLabel,
                            color = colors.emeraldText,
                        )
                        if (armed) {
                            SkeuoChip(
                                label = stringResource(R.string.confirm_tap_delete),
                                selected = true,
                                accentColor = colors.ledCrimsonAlert,
                                onClick = {
                                    armedCartDeleteId = -1L
                                    onRemoveCartItem(row.id)
                                },
                            )
                        } else {
                            SkeuoIconButton(
                                icon = SkeuoIcons.Trash,
                                contentDescription = stringResource(com.scalemind.feature.assistant.R.string.common_delete),
                                onClick = { armedCartDeleteId = row.id },
                                isDestructive = true,
                                size = 36.dp,
                            )
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    SkeuoIconButton(
                        icon = SkeuoIcons.Copy,
                        contentDescription = stringResource(R.string.com_copy_receipt),
                        onClick = onCopyCartReceipt,
                        accentColor = colors.accentCyan,
                        size = 42.dp,
                    )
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
                        modifier = Modifier.weight(1.2f),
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
    onEdit: (ItemPriceInfo) -> Unit,
    onDelete: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val now = System.currentTimeMillis()
    var armedDeleteId by remember { mutableLongStateOf(-1L) }

    LaunchedEffect(armedDeleteId) {
        if (armedDeleteId > 0L) {
            delay(3_000L)
            armedDeleteId = -1L
        }
    }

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
                val armed = armedDeleteId == p.id
                SkeuoSectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                            icon = SkeuoIcons.Edit,
                            contentDescription = stringResource(R.string.com_edit_price),
                            onClick = { onEdit(p) },
                            accentColor = colors.accentCyan,
                            size = 38.dp,
                        )
                        if (armed) {
                            SkeuoChip(
                                label = stringResource(R.string.confirm_tap_delete),
                                selected = true,
                                accentColor = colors.ledCrimsonAlert,
                                onClick = {
                                    armedDeleteId = -1L
                                    onDelete(p.id)
                                },
                            )
                        } else {
                            SkeuoIconButton(
                                icon = SkeuoIcons.Trash,
                                contentDescription = stringResource(com.scalemind.feature.assistant.R.string.common_delete),
                                onClick = { armedDeleteId = p.id },
                                isDestructive = true,
                                size = 38.dp,
                            )
                        }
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
    onEdit: (ContainerProfileInfo) -> Unit,
    onTareNow: (ContainerProfileInfo) -> Unit,
    onToggleAutoTare: (Long, Boolean) -> Unit,
    onDelete: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    var armedDeleteId by remember { mutableLongStateOf(-1L) }

    LaunchedEffect(armedDeleteId) {
        if (armedDeleteId > 0L) {
            delay(3_000L)
            armedDeleteId = -1L
        }
    }

    LazyColumn(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SkeuoTactileButton(
                label = if (isScaleConnected) {
                    "${stringResource(R.string.com_save_vessel)} (${ScaleFormatting.formatCommerceWeight(liveWeightGrams)})"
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
                val armed = armedDeleteId == c.id
                SkeuoSectionCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                                horizontalPadding = 8.dp,
                                onClick = { onTareNow(c) },
                            )
                            SkeuoIconButton(
                                icon = SkeuoIcons.Edit,
                                contentDescription = stringResource(R.string.com_edit_vessel),
                                onClick = { onEdit(c) },
                                size = 36.dp,
                            )
                            if (armed) {
                                SkeuoChip(
                                    label = stringResource(R.string.confirm_tap_delete),
                                    selected = true,
                                    accentColor = colors.ledCrimsonAlert,
                                    onClick = {
                                        armedDeleteId = -1L
                                        onDelete(c.id)
                                    },
                                )
                            } else {
                                SkeuoIconButton(
                                    icon = SkeuoIcons.Trash,
                                    contentDescription = stringResource(com.scalemind.feature.assistant.R.string.common_delete),
                                    onClick = { armedDeleteId = c.id },
                                    isDestructive = true,
                                    size = 36.dp,
                                )
                            }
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

@Composable
private fun CommerceHistoryView(
    logs: List<MeasurementLogEntity>,
    totalCount: Int,
    onCopySummary: () -> Unit,
    onDeleteLog: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    var armedDeleteId by remember { mutableLongStateOf(-1L) }

    LaunchedEffect(armedDeleteId) {
        if (armedDeleteId > 0L) {
            delay(3_000L)
            armedDeleteId = -1L
        }
    }

    val effectiveTotal = maxOf(totalCount, logs.size)

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            SkeuoSectionHeader(
                title = stringResource(R.string.com_history_count, effectiveTotal),
                trailing = {
                    if (logs.isNotEmpty()) {
                        SkeuoIconButton(
                            icon = SkeuoIcons.Copy,
                            contentDescription = stringResource(R.string.com_copy_history),
                            onClick = onCopySummary,
                            accentColor = colors.accentCyan,
                            size = 34.dp,
                        )
                    }
                },
            )
        }
        if (logs.isEmpty()) {
            item {
                SkeuoSectionCard {
                    Text(
                        text = stringResource(R.string.com_no_history),
                        style = SkeuoTypography.body,
                        color = colors.labelEngraved,
                    )
                }
            }
        } else {
            itemsIndexed(logs, key = { _, it -> it.id }) { idx, log ->
                val seqNum = (effectiveTotal - idx).coerceAtLeast(1)
                val armed = armedDeleteId == log.id
                SkeuoSectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = HistoryFormatters.formatShortNumber(seqNum),
                            style = SkeuoTypography.tactileLabel.copy(fontWeight = FontWeight.Bold),
                            color = colors.amberText,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = log.label,
                                style = SkeuoTypography.cardTitle.copy(fontSize = 14.sp),
                                color = colors.lcdDigitPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = buildString {
                                    append(HistoryFormatters.formatTimestamp(log.loggedAtMs))
                                    if (log.note.isNotBlank()) append(" · ${log.note.take(36)}")
                                },
                                style = SkeuoTypography.microLabel,
                                color = colors.labelEngraved,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = ScaleFormatting.formatCommerceWeight(log.weightGrams),
                            style = SkeuoTypography.tactileLabel.copy(fontWeight = FontWeight.Bold),
                            color = colors.emeraldText,
                        )
                        if (armed) {
                            SkeuoChip(
                                label = stringResource(R.string.confirm_tap_delete),
                                selected = true,
                                accentColor = colors.ledCrimsonAlert,
                                onClick = {
                                    armedDeleteId = -1L
                                    onDeleteLog(log.id)
                                },
                            )
                        } else {
                            SkeuoIconButton(
                                icon = SkeuoIcons.Trash,
                                contentDescription = stringResource(com.scalemind.feature.assistant.R.string.common_delete),
                                onClick = { armedDeleteId = log.id },
                                isDestructive = true,
                                size = 34.dp,
                            )
                        }
                    }
                }
            }
        }
    }
}
