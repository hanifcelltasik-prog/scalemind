package com.scalemind.feature.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ai.memory.MemoryItem
import com.scalemind.core.ai.memory.NoteItem
import com.scalemind.core.ai.memory.PatternItem
import com.scalemind.core.ai.offline.OfflineIntentTrainer
import com.scalemind.core.ai.offline.TrainerStats
import com.scalemind.core.ai.proactive.ContainerAndPriceMatcher
import com.scalemind.core.ai.proactive.ContainerProfileInfo
import com.scalemind.core.ai.proactive.ItemPriceInfo
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import java.util.Locale

@Composable
internal fun MemoryPanel(
    memories: List<MemoryItem>,
    patterns: List<PatternItem>,
    itemPrices: List<ItemPriceInfo> = emptyList(),
    containers: List<ContainerProfileInfo> = emptyList(),
    isScaleConnected: Boolean = false,
    liveWeightLabel: String = "",
    onAddMemory: (key: String, content: String, category: String) -> Unit,
    onTogglePinMemory: (Long, Boolean) -> Unit,
    onDeleteMemory: (Long) -> Unit,
    onRefreshContext: () -> Unit,
    onSaveItemPrice: (displayName: String, price: Long, baseUnitLabel: String) -> Unit = { _, _, _ -> },
    onDeleteItemPrice: (Long) -> Unit = {},
    onSaveContainer: (name: String) -> Unit = {},
    onToggleContainerAutoTare: (Long, Boolean) -> Unit = { _, _ -> },
    onDeleteContainer: (Long) -> Unit = {},
    trainerStats: TrainerStats = TrainerStats(0, 0, 0, 0, 0f),
    availableIntents: List<String> = emptyList(),
    onTeachOfflineAi: (phrase: String, intentName: String) -> Unit = { _, _ -> },
    onExportOfflineAi: () -> Unit = {},
    onImportOfflineAi: () -> Unit = {},
    onResetOfflineAi: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    var newKey by rememberSaveable { mutableStateOf("") }
    var newContent by rememberSaveable { mutableStateOf("") }
    var newCategory by rememberSaveable { mutableStateOf("PREFERENCE") }
    var priceName by rememberSaveable { mutableStateOf("") }
    var priceAmount by rememberSaveable { mutableStateOf("") }
    var priceUnit by rememberSaveable { mutableStateOf("kg") }
    var containerName by rememberSaveable { mutableStateOf("") }
    var teachPhrase by rememberSaveable { mutableStateOf("") }
    var teachIntent by rememberSaveable { mutableStateOf("scale_tare") }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            SkeuoSectionCard {
                Text(stringResource(R.string.mem_add_title), style = SkeuoTypography.microLabel, color = colors.accentCyan)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = newKey,
                    onValueChange = { newKey = it },
                    label = { Text(stringResource(R.string.mem_key_hint)) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accentCyan,
                        unfocusedBorderColor = colors.shadowBottomEdge,
                        focusedTextColor = colors.lcdDigitPrimary,
                        unfocusedTextColor = colors.lcdDigitPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = newContent,
                    onValueChange = { newContent = it },
                    label = { Text(stringResource(R.string.mem_content_hint)) },
                    maxLines = 2,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accentCyan,
                        unfocusedBorderColor = colors.shadowBottomEdge,
                        focusedTextColor = colors.lcdDigitPrimary,
                        unfocusedTextColor = colors.lcdDigitPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("PREFERENCE", "RECIPE", "HABIT", "CONTEXT").forEach { cat ->
                        SkeuoTactileButton(
                            label = cat.take(4),
                            onClick = { newCategory = cat },
                            selected = newCategory == cat,
                            accentColor = colors.accentCyan,
                            height = 30.dp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.mem_btn_save),
                        onClick = {
                            if (newKey.isNotBlank() && newContent.isNotBlank()) {
                                onAddMemory(newKey.trim(), newContent.trim(), newCategory)
                                newKey = ""
                                newContent = ""
                            }
                        },
                        selected = true,
                        accentColor = colors.ledEmeraldActive,
                        height = 38.dp,
                        modifier = Modifier.weight(1f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.mem_btn_sync),
                        onClick = onRefreshContext,
                        accentColor = colors.accentCyan,
                        height = 38.dp,
                    )
                }
            }
        }

        item {
            SkeuoSectionCard {
                Text(stringResource(R.string.price_add_title), style = SkeuoTypography.microLabel, color = colors.ledEmeraldActive)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = priceName,
                        onValueChange = { priceName = it },
                        label = { Text(stringResource(R.string.price_name_hint)) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accentCyan,
                            unfocusedBorderColor = colors.shadowBottomEdge,
                            focusedTextColor = colors.lcdDigitPrimary,
                            unfocusedTextColor = colors.lcdDigitPrimary,
                        ),
                        modifier = Modifier.weight(1.2f),
                    )
                    OutlinedTextField(
                        value = priceAmount,
                        onValueChange = { priceAmount = it.filter { ch -> ch.isDigit() } },
                        label = { Text(stringResource(R.string.price_amount_hint)) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accentCyan,
                            unfocusedBorderColor = colors.shadowBottomEdge,
                            focusedTextColor = colors.lcdDigitPrimary,
                            unfocusedTextColor = colors.lcdDigitPrimary,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("kg", "ons", "100g", "g").forEach { unit ->
                        SkeuoTactileButton(
                            label = "/$unit",
                            onClick = { priceUnit = unit },
                            selected = priceUnit == unit,
                            accentColor = colors.ledEmeraldActive,
                            height = 28.dp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                SkeuoTactileButton(
                    label = stringResource(R.string.price_btn_save),
                    onClick = {
                        val amt = priceAmount.toLongOrNull() ?: 0L
                        if (priceName.isNotBlank() && amt > 0L) {
                            onSaveItemPrice(priceName.trim(), amt, priceUnit)
                            priceName = ""
                            priceAmount = ""
                        }
                    },
                    selected = true,
                    accentColor = colors.ledEmeraldActive,
                    height = 36.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        item {
            Text(
                text = "${stringResource(R.string.price_section_title).uppercase()} (${itemPrices.size})",
                style = SkeuoTypography.microLabel,
                color = colors.ledEmeraldActive,
                modifier = Modifier.padding(top = 4.dp, start = 4.dp),
            )
        }

        if (itemPrices.isEmpty()) {
            item {
                SkeuoSectionCard {
                    Text(stringResource(R.string.price_empty), style = SkeuoTypography.body, color = colors.labelEngraved)
                }
            }
        } else {
            items(itemPrices, key = { "price-${it.id}" }) { p ->
                SkeuoSectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(p.displayName, style = SkeuoTypography.body.copy(fontWeight = FontWeight.Bold), color = colors.lcdDigitPrimary)
                            Text(
                                text = "${ContainerAndPriceMatcher.formatCurrency(p.pricePerBaseUnit, p.currency)}/${p.baseUnitLabel} • ${p.useCount}x",
                                style = SkeuoTypography.microLabel,
                                color = colors.ledEmeraldActive,
                            )
                        }
                        SkeuoTactileButton(
                            label = stringResource(R.string.common_delete),
                            onClick = { onDeleteItemPrice(p.id) },
                            accentColor = colors.ledCrimsonAlert,
                            height = 30.dp,
                        )
                    }
                }
            }
        }

        item {
            SkeuoSectionCard {
                Text(
                    text = if (isScaleConnected) "${stringResource(R.string.container_add_title)} ($liveWeightLabel)" else stringResource(R.string.container_add_title),
                    style = SkeuoTypography.microLabel,
                    color = colors.accentCyan,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = containerName,
                        onValueChange = { containerName = it },
                        label = { Text(stringResource(R.string.container_name_hint)) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accentCyan,
                            unfocusedBorderColor = colors.shadowBottomEdge,
                            focusedTextColor = colors.lcdDigitPrimary,
                            unfocusedTextColor = colors.lcdDigitPrimary,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.container_btn_save),
                        onClick = {
                            if (containerName.isNotBlank()) {
                                onSaveContainer(containerName.trim())
                                containerName = ""
                            }
                        },
                        selected = true,
                        accentColor = colors.accentCyan,
                        height = 44.dp,
                    )
                }
            }
        }

        item {
            Text(
                text = "${stringResource(R.string.container_section_title).uppercase()} (${containers.size})",
                style = SkeuoTypography.microLabel,
                color = colors.accentCyan,
                modifier = Modifier.padding(top = 4.dp, start = 4.dp),
            )
        }

        if (containers.isEmpty()) {
            item {
                SkeuoSectionCard {
                    Text(stringResource(R.string.container_empty), style = SkeuoTypography.body, color = colors.labelEngraved)
                }
            }
        } else {
            items(containers, key = { "cnt-${it.id}" }) { c ->
                SkeuoSectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(c.name, style = SkeuoTypography.body.copy(fontWeight = FontWeight.Bold), color = colors.lcdDigitPrimary)
                            Text(
                                text = String.format(Locale.US, "%.1fg ±%.1fg • %dx [%s]", c.tareWeightGrams, c.toleranceGrams, c.useCount, c.source),
                                style = SkeuoTypography.microLabel,
                                color = colors.labelEngraved,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            SkeuoTactileButton(
                                label = stringResource(R.string.container_auto_tare),
                                onClick = { onToggleContainerAutoTare(c.id, !c.autoTareEnabled) },
                                selected = c.autoTareEnabled,
                                accentColor = colors.ledAmberThermal,
                                height = 28.dp,
                            )
                            SkeuoTactileButton(
                                label = stringResource(R.string.common_delete),
                                onClick = { onDeleteContainer(c.id) },
                                accentColor = colors.ledCrimsonAlert,
                                height = 28.dp,
                            )
                        }
                    }
                }
            }
        }

        item {
            SkeuoSectionCard {
                Text(stringResource(R.string.brain_title), style = SkeuoTypography.microLabel, color = colors.ledAmberThermal)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        R.string.brain_stats_fmt,
                        trainerStats.seedCount,
                        trainerStats.userCount,
                        trainerStats.estimatedAccuracyPct,
                    ),
                    style = SkeuoTypography.microLabel,
                    color = colors.labelEngraved,
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = teachPhrase,
                    onValueChange = { teachPhrase = it },
                    label = { Text(stringResource(R.string.brain_phrase_hint)) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accentCyan,
                        unfocusedBorderColor = colors.shadowBottomEdge,
                        focusedTextColor = colors.lcdDigitPrimary,
                        unfocusedTextColor = colors.lcdDigitPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                val choices = availableIntents.ifEmpty {
                    listOf("scale_tare", "scale_get_status", "maker_get_thermal_risk", "price_calculate_live", "recipe_control")
                }.take(4)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                    choices.forEach { intent ->
                        SkeuoTactileButton(
                            label = OfflineIntentTrainer.friendlyIntentLabel(intent, isId = Locale.getDefault().language in listOf("id", "in")),
                            onClick = { teachIntent = intent },
                            selected = teachIntent == intent,
                            accentColor = colors.ledAmberThermal,
                            height = 28.dp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.brain_btn_teach),
                        onClick = {
                            if (teachPhrase.isNotBlank()) {
                                onTeachOfflineAi(teachPhrase.trim(), teachIntent)
                                teachPhrase = ""
                            }
                        },
                        selected = true,
                        accentColor = colors.ledEmeraldActive,
                        height = 34.dp,
                        modifier = Modifier.weight(1f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.brain_btn_export),
                        onClick = onExportOfflineAi,
                        accentColor = colors.accentCyan,
                        height = 34.dp,
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.brain_btn_import),
                        onClick = onImportOfflineAi,
                        height = 34.dp,
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.brain_btn_reset),
                        onClick = onResetOfflineAi,
                        accentColor = colors.ledCrimsonAlert,
                        height = 34.dp,
                    )
                }
            }
        }

        item {
            Text(
                text = stringResource(R.string.pat_section_title).uppercase(),
                style = SkeuoTypography.microLabel,
                color = colors.ledAmberThermal,
                modifier = Modifier.padding(top = 4.dp, start = 4.dp),
            )
        }

        if (patterns.isEmpty()) {
            item {
                SkeuoSectionCard {
                    Text(
                        text = stringResource(R.string.pat_empty),
                        style = SkeuoTypography.body,
                        color = colors.labelEngraved,
                    )
                }
            }
        } else {
            items(patterns, key = { "pat-${it.id}" }) { p ->
                SkeuoSectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = p.label,
                                style = SkeuoTypography.body.copy(fontWeight = FontWeight.Bold),
                                color = colors.lcdDigitPrimary,
                            )
                            val stats = buildList {
                                add(p.domain)
                                p.typicalWeightGrams?.let { add(String.format(Locale.US, "~%.1fg", it)) }
                                p.typicalTempC?.let { add(String.format(Locale.US, "~%.1f°C", it)) }
                                p.typicalUnit?.let { add(it) }
                            }.joinToString(" • ")
                            Text(stats, style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                        }
                        Text(
                            text = "${p.sampleCount}x",
                            style = SkeuoTypography.tactileLabel,
                            color = colors.ledAmberThermal,
                        )
                    }
                }
            }
        }

        item {
            Text(
                text = stringResource(R.string.mem_section_title).uppercase(),
                style = SkeuoTypography.microLabel,
                color = colors.accentCyan,
                modifier = Modifier.padding(top = 4.dp, start = 4.dp),
            )
        }

        if (memories.isEmpty()) {
            item {
                SkeuoSectionCard {
                    Text(
                        text = stringResource(R.string.mem_empty),
                        style = SkeuoTypography.body,
                        color = colors.labelEngraved,
                    )
                }
            }
        } else {
            items(memories, key = { "mem-${it.id}" }) { m ->
                SkeuoSectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${if (m.pinned) "★ " else ""}${m.key}  [${m.source}]",
                                style = SkeuoTypography.microLabel,
                                color = if (m.pinned) colors.ledAmberThermal else colors.accentCyan,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = m.content,
                                style = SkeuoTypography.body,
                                color = colors.lcdDigitPrimary,
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SkeuoTactileButton(
                            label = if (m.pinned) stringResource(R.string.common_unpin) else stringResource(R.string.common_pin),
                            onClick = { onTogglePinMemory(m.id, !m.pinned) },
                            selected = m.pinned,
                            accentColor = colors.ledAmberThermal,
                            height = 30.dp,
                        )
                        SkeuoTactileButton(
                            label = stringResource(R.string.common_delete),
                            onClick = { onDeleteMemory(m.id) },
                            accentColor = colors.ledCrimsonAlert,
                            height = 30.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun NotesPanel(
    notes: List<NoteItem>,
    isScaleConnected: Boolean,
    liveWeightLabel: String,
    liveTempLabel: String?,
    onSaveNote: (editId: Long?, title: String, body: String, category: String, attachLive: Boolean) -> Unit,
    onTogglePinNote: (Long, Boolean) -> Unit,
    onDeleteNote: (Long) -> Unit,
    onStartRecipe: (NoteItem) -> Unit = {},
    onAskAiAboutNote: (NoteItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    var search by rememberSaveable { mutableStateOf("") }
    var filterCat by rememberSaveable { mutableStateOf("ALL") }
    var editId by remember { mutableStateOf<Long?>(null) }
    var title by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    var noteCat by rememberSaveable { mutableStateOf("GENERAL") }
    var attachLive by rememberSaveable { mutableStateOf(true) }

    val filtered = remember(notes, search, filterCat) {
        val q = search.trim().lowercase(Locale.US)
        notes.filter { n ->
            val catOk = filterCat == "ALL" || n.category.equals(filterCat, ignoreCase = true)
            val qOk = q.isEmpty() || n.title.lowercase(Locale.US).contains(q) || n.body.lowercase(Locale.US).contains(q)
            catOk && qOk
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            SkeuoSectionCard {
                Text(
                    text = if (editId == null) stringResource(R.string.note_add_title) else stringResource(R.string.note_edit_title),
                    style = SkeuoTypography.microLabel,
                    color = colors.ledEmeraldActive,
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.note_title_hint)) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accentCyan,
                        unfocusedBorderColor = colors.shadowBottomEdge,
                        focusedTextColor = colors.lcdDigitPrimary,
                        unfocusedTextColor = colors.lcdDigitPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text(stringResource(R.string.note_body_hint)) },
                    maxLines = 3,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accentCyan,
                        unfocusedBorderColor = colors.shadowBottomEdge,
                        focusedTextColor = colors.lcdDigitPrimary,
                        unfocusedTextColor = colors.lcdDigitPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("GENERAL", "BARISTA", "CULINARY", "RESIN").forEach { cat ->
                        SkeuoTactileButton(
                            label = cat.take(4),
                            onClick = { noteCat = cat },
                            selected = noteCat == cat,
                            accentColor = colors.accentCyan,
                            height = 28.dp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (editId == null) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (isScaleConnected) {
                                "${stringResource(R.string.note_attach_live)} ($liveWeightLabel${liveTempLabel?.let { ", $it" } ?: ""})"
                            } else {
                                stringResource(R.string.note_attach_live)
                            },
                            style = SkeuoTypography.body.copy(fontSize = 12.sp),
                            color = colors.labelEngraved,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Switch(checked = attachLive, onCheckedChange = { attachLive = it })
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.note_btn_save),
                        onClick = {
                            if (title.isNotBlank() || body.isNotBlank()) {
                                val finalTitle = title.trim().ifEmpty { body.trim().take(36) }
                                val finalBody = body.trim().ifEmpty { finalTitle }
                                onSaveNote(editId, finalTitle, finalBody, noteCat, attachLive)
                                editId = null
                                title = ""
                                body = ""
                            }
                        },
                        selected = true,
                        accentColor = colors.ledEmeraldActive,
                        height = 38.dp,
                        modifier = Modifier.weight(1f),
                    )
                    if (editId != null) {
                        SkeuoTactileButton(
                            label = stringResource(com.scalemind.core.ui.R.string.common_cancel),
                            onClick = {
                                editId = null
                                title = ""
                                body = ""
                            },
                            height = 38.dp,
                        )
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text(stringResource(R.string.note_search_hint)) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.accentCyan,
                    unfocusedBorderColor = colors.shadowBottomEdge,
                    focusedTextColor = colors.lcdDigitPrimary,
                    unfocusedTextColor = colors.lcdDigitPrimary,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                listOf("ALL", "GENERAL", "BARISTA", "CULINARY", "RESIN").forEach { cat ->
                    SkeuoTactileButton(
                        label = if (cat == "ALL") stringResource(R.string.note_filter_all) else cat.take(4),
                        onClick = { filterCat = cat },
                        selected = filterCat == cat,
                        accentColor = colors.ledAmberThermal,
                        height = 28.dp,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                SkeuoSectionCard {
                    Text(stringResource(R.string.note_empty), style = SkeuoTypography.body, color = colors.labelEngraved)
                }
            }
        } else {
            items(filtered, key = { "note-${it.id}" }) { n ->
                SkeuoSectionCard {
                    val meta = buildList {
                        add(n.category)
                        n.weightGrams?.let { add(String.format(Locale.US, "%.2fg", it)) }
                        n.tempCelsius?.let { add(String.format(Locale.US, "%.1f°C", it)) }
                    }.joinToString(" • ")
                    Text(
                        text = "${if (n.pinned) "★ " else ""}${n.title}",
                        style = SkeuoTypography.body.copy(fontWeight = FontWeight.Bold),
                        color = colors.lcdDigitPrimary,
                    )
                    Text(meta, style = SkeuoTypography.microLabel, color = if (n.pinned) colors.ledAmberThermal else colors.accentCyan)
                    Spacer(Modifier.height(4.dp))
                    Text(n.body, style = SkeuoTypography.body, color = colors.lcdDigitPrimary)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SkeuoTactileButton(
                            label = stringResource(R.string.recipe_run_btn),
                            onClick = { onStartRecipe(n) },
                            selected = true,
                            accentColor = colors.ledEmeraldActive,
                            height = 30.dp,
                        )
                        SkeuoTactileButton(
                            label = stringResource(R.string.note_btn_ask_ai),
                            onClick = { onAskAiAboutNote(n) },
                            accentColor = colors.accentCyan,
                            height = 30.dp,
                        )
                        SkeuoTactileButton(
                            label = stringResource(R.string.common_edit),
                            onClick = {
                                editId = n.id
                                title = n.title
                                body = n.body
                                noteCat = n.category
                            },
                            height = 30.dp,
                        )
                        SkeuoTactileButton(
                            label = if (n.pinned) stringResource(R.string.common_unpin) else stringResource(R.string.common_pin),
                            onClick = { onTogglePinNote(n.id, !n.pinned) },
                            selected = n.pinned,
                            accentColor = colors.ledAmberThermal,
                            height = 30.dp,
                        )
                        SkeuoTactileButton(
                            label = stringResource(R.string.common_delete),
                            onClick = { onDeleteNote(n.id) },
                            accentColor = colors.ledCrimsonAlert,
                            height = 30.dp,
                        )
                    }
                }
            }
        }
    }
}
