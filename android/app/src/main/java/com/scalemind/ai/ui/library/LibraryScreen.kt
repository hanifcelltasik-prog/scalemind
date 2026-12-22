package com.scalemind.ai.ui.library

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.ai.R
import com.scalemind.ai.ui.components.HistoryFormatters
import com.scalemind.ai.ui.components.SnapshotDetailDialog
import com.scalemind.ai.ui.components.SnapshotHistoryRowCard
import com.scalemind.core.ai.snapshot.SnapshotMetadata
import kotlinx.coroutines.delay
import com.scalemind.core.ai.memory.MemoryItem
import com.scalemind.core.ai.memory.NoteItem
import com.scalemind.core.ai.memory.PatternItem
import com.scalemind.core.ai.offline.IntentDiagnostic
import com.scalemind.core.ai.offline.OfflineIntentTrainer
import com.scalemind.core.ai.offline.OfflineSlotExtractor
import com.scalemind.core.ai.offline.PredictionDecision
import com.scalemind.core.ai.offline.TrainerStats
import com.scalemind.core.data.entity.MeasurementLogEntity
import com.scalemind.core.data.entity.OfflineTrainingExampleEntity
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

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    notes: List<NoteItem>,
    memories: List<MemoryItem>,
    patterns: List<PatternItem>,
    logs: List<MeasurementLogEntity>,
    totalLogCount: Int = logs.size,
    snapshotLogs: List<MeasurementLogEntity> = logs.filter { it.category.equals("GENERAL", ignoreCase = true) },
    snapshotTotalCount: Int = snapshotLogs.size,
    priceLogs: List<MeasurementLogEntity> = logs.filter { it.category.equals("PRICE", ignoreCase = true) },
    priceTotalCount: Int = priceLogs.size,
    otherLogs: List<MeasurementLogEntity> = logs.filter { !it.category.equals("PRICE", ignoreCase = true) && !it.category.equals("GENERAL", ignoreCase = true) },
    otherTotalCount: Int = otherLogs.size,
    initialSubTab: Int = 0,
    initialHistoryFilter: Int = 0,
    isScaleConnected: Boolean,
    liveWeightLabel: String,
    liveTempLabel: String?,
    trainerStats: TrainerStats,
    availableIntents: List<String>,
    learnedExamples: List<OfflineTrainingExampleEntity> = emptyList(),
    onSaveNote: (editId: Long?, title: String, body: String, category: String, attachLive: Boolean) -> Unit,
    onTogglePinNote: (Long, Boolean) -> Unit,
    onDeleteNote: (Long) -> Unit,
    onStartRecipe: (NoteItem) -> Unit,
    onAskAiAboutNote: (NoteItem) -> Unit,
    onAddMemory: (key: String, content: String, category: String) -> Unit,
    onTogglePinMemory: (Long, Boolean) -> Unit,
    onDeleteMemory: (Long) -> Unit,
    onDeleteLog: (Long) -> Unit,
    onCopySnapshotDetail: (MeasurementLogEntity, Int, SnapshotMetadata) -> Unit = { _, _, _ -> },
    onAskAiAboutSnapshot: ((MeasurementLogEntity, Int, SnapshotMetadata) -> Unit)? = null,
    onTeachOfflineAi: (phrase: String, intentName: String) -> Unit,
    onUpdateOfflineExample: (existing: OfflineTrainingExampleEntity, newPhrase: String, newIntent: String) -> Unit = { _, _, _ -> },
    onDeleteOfflineExample: (OfflineTrainingExampleEntity) -> Unit = {},
    onDiagnoseOfflinePhrase: ((String) -> IntentDiagnostic)? = null,
    onExportOfflineAi: () -> Unit,
    onImportOfflineAi: () -> Unit,
    onResetOfflineAi: () -> Unit,
    visionTrainingSlot: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    var subTab by rememberSaveable { mutableIntStateOf(initialSubTab) }
    LaunchedEffect(initialSubTab) {
        if (initialSubTab in 0..3) subTab = initialSubTab
    }
    var editingNote by remember { mutableStateOf<NoteItem?>(null) }
    var showNoteSheet by rememberSaveable { mutableStateOf(false) }
    var showMemorySheet by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SkeuoSegmentedBar(
            items = listOf(
                stringResource(R.string.lib_tab_notes),
                stringResource(R.string.lib_tab_memory),
                stringResource(R.string.lib_tab_history),
                stringResource(R.string.lib_tab_brain),
            ),
            selectedIndex = subTab,
            onSelect = { subTab = it },
        )

        when (subTab) {
            0 -> NotesClusterView(
                notes = notes,
                onCreate = {
                    editingNote = null
                    showNoteSheet = true
                },
                onEdit = {
                    editingNote = it
                    showNoteSheet = true
                },
                onTogglePin = onTogglePinNote,
                onDelete = onDeleteNote,
                onRunRecipe = onStartRecipe,
                onAskAi = onAskAiAboutNote,
                modifier = Modifier.weight(1f),
            )
            1 -> MemoryClusterView(
                memories = memories,
                patterns = patterns,
                onOpenAdd = { showMemorySheet = true },
                onTogglePin = onTogglePinMemory,
                onDelete = onDeleteMemory,
                modifier = Modifier.weight(1f),
            )
            2 -> HistoryClusterView(
                snapshotLogs = snapshotLogs,
                snapshotTotalCount = snapshotTotalCount,
                priceLogs = priceLogs,
                priceTotalCount = priceTotalCount,
                otherLogs = otherLogs,
                otherTotalCount = otherTotalCount,
                initialFilter = initialHistoryFilter,
                onCopySnapshotDetail = onCopySnapshotDetail,
                onAskAiAboutSnapshot = onAskAiAboutSnapshot,
                onDelete = onDeleteLog,
                modifier = Modifier.weight(1f),
            )
            3 -> BrainClusterView(
                stats = trainerStats,
                availableIntents = availableIntents,
                learnedExamples = learnedExamples,
                onTeach = onTeachOfflineAi,
                onUpdateExample = onUpdateOfflineExample,
                onDeleteExample = onDeleteOfflineExample,
                onDiagnose = onDiagnoseOfflinePhrase,
                visionTrainingSlot = visionTrainingSlot,
                onExport = onExportOfflineAi,
                onImport = onImportOfflineAi,
                onReset = onResetOfflineAi,
                modifier = Modifier.weight(1f),
            )
        }
    }

    if (showNoteSheet) {
        val initial = editingNote
        var title by rememberSaveable(initial?.id) { mutableStateOf(initial?.title.orEmpty()) }
        var body by rememberSaveable(initial?.id) { mutableStateOf(initial?.body.orEmpty()) }
        var cat by rememberSaveable(initial?.id) { mutableStateOf(initial?.category ?: "GENERAL") }
        var attachLive by rememberSaveable { mutableStateOf(true) }

        ModalBottomSheet(
            onDismissRequest = { showNoteSheet = false },
            containerColor = colors.chassisBackground,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = if (initial == null) stringResource(R.string.lib_new_note) else stringResource(com.scalemind.feature.assistant.R.string.note_edit_title),
                    style = SkeuoTypography.cardTitle,
                    color = colors.lcdDigitPrimary,
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(com.scalemind.feature.assistant.R.string.note_title_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text(stringResource(com.scalemind.feature.assistant.R.string.note_body_hint)) },
                    minLines = 3,
                    maxLines = 6,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("GENERAL", "BARISTA", "CULINARY", "RESIN").forEach { c ->
                        SkeuoChip(label = c, selected = cat == c, onClick = { cat = c })
                    }
                }
                if (initial == null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (isScaleConnected) {
                                "${stringResource(com.scalemind.feature.assistant.R.string.note_attach_live)} ($liveWeightLabel${liveTempLabel?.let { ", $it" } ?: ""})"
                            } else {
                                stringResource(com.scalemind.feature.assistant.R.string.note_attach_live)
                            },
                            style = SkeuoTypography.chipLabel,
                            color = colors.labelEngraved,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(checked = attachLive, onCheckedChange = { attachLive = it })
                    }
                }
                SkeuoTactileButton(
                    label = stringResource(com.scalemind.feature.assistant.R.string.note_btn_save),
                    icon = SkeuoIcons.Check,
                    selected = true,
                    accentColor = colors.ledEmeraldActive,
                    onClick = {
                        if (title.isNotBlank() || body.isNotBlank()) {
                            onSaveNote(
                                initial?.id,
                                title.trim().ifEmpty { body.trim().take(36) },
                                body.trim().ifEmpty { title.trim() },
                                cat,
                                attachLive,
                            )
                            showNoteSheet = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showMemorySheet) {
        var key by rememberSaveable { mutableStateOf("") }
        var content by rememberSaveable { mutableStateOf("") }
        var cat by rememberSaveable { mutableStateOf("PREFERENCE") }

        ModalBottomSheet(
            onDismissRequest = { showMemorySheet = false },
            containerColor = colors.chassisBackground,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(R.string.lib_new_memory), style = SkeuoTypography.cardTitle, color = colors.lcdDigitPrimary)
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text(stringResource(com.scalemind.feature.assistant.R.string.mem_key_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text(stringResource(com.scalemind.feature.assistant.R.string.mem_content_hint)) },
                    maxLines = 3,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("PREFERENCE", "RECIPE", "HABIT", "CONTEXT").forEach { c ->
                        SkeuoChip(label = c, selected = cat == c, accentColor = colors.ledAmberThermal, onClick = { cat = c })
                    }
                }
                SkeuoTactileButton(
                    label = stringResource(com.scalemind.feature.assistant.R.string.mem_btn_save),
                    icon = SkeuoIcons.Check,
                    selected = true,
                    accentColor = colors.ledEmeraldActive,
                    onClick = {
                        if (key.isNotBlank() && content.isNotBlank()) {
                            onAddMemory(key.trim(), content.trim(), cat)
                            showMemorySheet = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun NotesClusterView(
    notes: List<NoteItem>,
    onCreate: () -> Unit,
    onEdit: (NoteItem) -> Unit,
    onTogglePin: (Long, Boolean) -> Unit,
    onDelete: (Long) -> Unit,
    onRunRecipe: (NoteItem) -> Unit,
    onAskAi: (NoteItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    var search by rememberSaveable { mutableStateOf("") }
    var filterCat by rememberSaveable { mutableStateOf("ALL") }
    var armedDeleteNoteId by remember { mutableLongStateOf(-1L) }

    LaunchedEffect(armedDeleteNoteId) {
        if (armedDeleteNoteId > 0L) {
            delay(3_000L)
            armedDeleteNoteId = -1L
        }
    }

    val filtered = remember(notes, search, filterCat) {
        val q = search.trim().lowercase(Locale.US)
        notes.filter { n ->
            (filterCat == "ALL" || n.category.equals(filterCat, ignoreCase = true)) &&
                (q.isEmpty() || n.title.lowercase(Locale.US).contains(q) || n.body.lowercase(Locale.US).contains(q))
        }
    }

    LazyColumn(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SkeuoTactileButton(
                label = stringResource(R.string.lib_new_note),
                icon = SkeuoIcons.Plus,
                selected = true,
                accentColor = colors.ledEmeraldActive,
                onClick = onCreate,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text(stringResource(com.scalemind.feature.assistant.R.string.note_search_hint)) },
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
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf("ALL", "GENERAL", "BARISTA", "CULINARY", "RESIN")) { cat ->
                    SkeuoChip(
                        label = if (cat == "ALL") stringResource(com.scalemind.feature.assistant.R.string.note_filter_all) else cat,
                        selected = filterCat == cat,
                        accentColor = colors.ledAmberThermal,
                        onClick = { filterCat = cat },
                    )
                }
            }
        }
        if (filtered.isEmpty()) {
            item {
                SkeuoSectionCard {
                    Text(stringResource(com.scalemind.feature.assistant.R.string.note_empty), style = SkeuoTypography.body, color = colors.labelEngraved)
                }
            }
        } else {
            items(filtered, key = { it.id }) { n ->
                SkeuoSectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (n.pinned) {
                            Icon(SkeuoIcons.Pin, contentDescription = null, tint = colors.amberText, modifier = Modifier.size(14.dp))
                        }
                        Text(
                            text = n.title,
                            style = SkeuoTypography.cardTitle,
                            color = colors.lcdDigitPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    val meta = buildList {
                        add(n.category)
                        n.weightGrams?.let { add(String.format(Locale.US, "%.1fg", it)) }
                        n.tempCelsius?.let { add(String.format(Locale.US, "%.1f°C", it)) }
                    }.joinToString(" · ")
                    Text(meta, style = SkeuoTypography.microLabel, color = if (n.pinned) colors.amberText else colors.cyanText)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = n.body,
                        style = SkeuoTypography.body,
                        color = colors.lcdDigitPrimary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SkeuoTactileButton(
                            label = stringResource(R.string.lib_run_recipe),
                            icon = SkeuoIcons.Play,
                            selected = true,
                            accentColor = colors.ledEmeraldActive,
                            height = 36.dp,
                            horizontalPadding = 10.dp,
                            onClick = { onRunRecipe(n) },
                        )
                        Spacer(Modifier.weight(1f))
                        SkeuoIconButton(SkeuoIcons.Assistant, stringResource(com.scalemind.feature.assistant.R.string.note_btn_ask_ai), { onAskAi(n) }, size = 36.dp)
                        SkeuoIconButton(SkeuoIcons.Edit, stringResource(com.scalemind.feature.assistant.R.string.common_edit), { onEdit(n) }, size = 36.dp)
                        SkeuoIconButton(
                            SkeuoIcons.Pin,
                            stringResource(com.scalemind.feature.assistant.R.string.common_pin),
                            { onTogglePin(n.id, !n.pinned) },
                            selected = n.pinned,
                            accentColor = colors.ledAmberThermal,
                            size = 36.dp,
                        )
                        if (armedDeleteNoteId == n.id) {
                            SkeuoChip(
                                label = stringResource(R.string.confirm_tap_delete),
                                selected = true,
                                accentColor = colors.ledCrimsonAlert,
                                onClick = {
                                    armedDeleteNoteId = -1L
                                    onDelete(n.id)
                                },
                            )
                        } else {
                            SkeuoIconButton(
                                SkeuoIcons.Trash,
                                stringResource(com.scalemind.feature.assistant.R.string.common_delete),
                                { armedDeleteNoteId = n.id },
                                isDestructive = true,
                                size = 36.dp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryClusterView(
    memories: List<MemoryItem>,
    patterns: List<PatternItem>,
    onOpenAdd: () -> Unit,
    onTogglePin: (Long, Boolean) -> Unit,
    onDelete: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    var armedDeleteMemoryId by remember { mutableLongStateOf(-1L) }

    LaunchedEffect(armedDeleteMemoryId) {
        if (armedDeleteMemoryId > 0L) {
            delay(3_000L)
            armedDeleteMemoryId = -1L
        }
    }
    LazyColumn(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SkeuoTactileButton(
                label = stringResource(R.string.lib_new_memory),
                icon = SkeuoIcons.Plus,
                selected = true,
                accentColor = colors.accentCyan,
                onClick = onOpenAdd,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            SkeuoSectionHeader("${stringResource(com.scalemind.feature.assistant.R.string.mem_section_title)} (${memories.size})")
        }
        if (memories.isEmpty()) {
            item {
                SkeuoSectionCard {
                    Text(stringResource(com.scalemind.feature.assistant.R.string.mem_empty), style = SkeuoTypography.body, color = colors.labelEngraved)
                }
            }
        } else {
            items(memories, key = { "m-${it.id}" }) { m ->
                SkeuoSectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (m.pinned) Icon(SkeuoIcons.Pin, contentDescription = null, tint = colors.amberText, modifier = Modifier.size(13.dp))
                                Text(
                                    text = "${m.key} · ${m.source}",
                                    style = SkeuoTypography.microLabel,
                                    color = if (m.pinned) colors.amberText else colors.cyanText,
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(m.content, style = SkeuoTypography.body, color = colors.lcdDigitPrimary)
                        }
                        SkeuoIconButton(
                            SkeuoIcons.Pin,
                            stringResource(com.scalemind.feature.assistant.R.string.common_pin),
                            { onTogglePin(m.id, !m.pinned) },
                            selected = m.pinned,
                            accentColor = colors.ledAmberThermal,
                            size = 36.dp,
                        )
                        if (armedDeleteMemoryId == m.id) {
                            SkeuoChip(
                                label = stringResource(R.string.confirm_tap_delete),
                                selected = true,
                                accentColor = colors.ledCrimsonAlert,
                                onClick = {
                                    armedDeleteMemoryId = -1L
                                    onDelete(m.id)
                                },
                            )
                        } else {
                            SkeuoIconButton(
                                SkeuoIcons.Trash,
                                stringResource(com.scalemind.feature.assistant.R.string.common_delete),
                                { armedDeleteMemoryId = m.id },
                                isDestructive = true,
                                size = 36.dp,
                            )
                        }
                    }
                }
            }
        }

        if (patterns.isNotEmpty()) {
            item {
                SkeuoSectionHeader("${stringResource(com.scalemind.feature.assistant.R.string.pat_section_title)} (${patterns.size})")
            }
            items(patterns, key = { "p-${it.id}" }) { p ->
                SkeuoSectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(p.label, style = SkeuoTypography.cardTitle.copy(fontSize = 14.sp), color = colors.lcdDigitPrimary)
                            val stats = buildList {
                                add(p.domain)
                                p.typicalWeightGrams?.let { add(String.format(Locale.US, "~%.1fg", it)) }
                                p.typicalTempC?.let { add(String.format(Locale.US, "~%.1f°C", it)) }
                            }.joinToString(" · ")
                            Text(stats, style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                        }
                        Text("${p.sampleCount}x", style = SkeuoTypography.tactileLabel, color = colors.amberText)
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryClusterView(
    snapshotLogs: List<MeasurementLogEntity>,
    snapshotTotalCount: Int,
    priceLogs: List<MeasurementLogEntity>,
    priceTotalCount: Int,
    otherLogs: List<MeasurementLogEntity>,
    otherTotalCount: Int,
    initialFilter: Int = 0,
    onCopySnapshotDetail: (MeasurementLogEntity, Int, SnapshotMetadata) -> Unit,
    onAskAiAboutSnapshot: ((MeasurementLogEntity, Int, SnapshotMetadata) -> Unit)?,
    onDelete: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    var filterIdx by rememberSaveable { mutableIntStateOf(initialFilter.coerceIn(0, 2)) }
    LaunchedEffect(initialFilter) {
        if (initialFilter in 0..2) filterIdx = initialFilter
    }
    var armedDeleteId by remember { mutableLongStateOf(-1L) }
    var selectedSnapshot by remember { mutableStateOf<Pair<MeasurementLogEntity, Int>?>(null) }

    LaunchedEffect(armedDeleteId) {
        if (armedDeleteId > 0L) {
            delay(3_000L)
            armedDeleteId = -1L
        }
    }

    val effSnapTotal = maxOf(snapshotTotalCount, snapshotLogs.size)
    val effPriceTotal = maxOf(priceTotalCount, priceLogs.size)
    val effOtherTotal = maxOf(otherTotalCount, otherLogs.size)

    val (activeLogs, effectiveTotal, emptyRes) = when (filterIdx) {
        1 -> Triple(priceLogs, effPriceTotal, R.string.com_no_history)
        2 -> Triple(otherLogs, effOtherTotal, R.string.lib_no_other_history)
        else -> Triple(snapshotLogs, effSnapTotal, R.string.lib_no_snapshot)
    }

    Column(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                SkeuoChip(
                    label = "${stringResource(R.string.lib_hist_snapshot)} ($effSnapTotal)",
                    selected = filterIdx == 0,
                    accentColor = colors.accentCyan,
                    onClick = { filterIdx = 0 },
                )
            }
            item {
                SkeuoChip(
                    label = "${stringResource(R.string.lib_hist_commerce)} ($effPriceTotal)",
                    selected = filterIdx == 1,
                    accentColor = colors.ledAmberThermal,
                    onClick = { filterIdx = 1 },
                )
            }
            item {
                SkeuoChip(
                    label = "${stringResource(R.string.lib_hist_other)} ($effOtherTotal)",
                    selected = filterIdx == 2,
                    accentColor = colors.ledEmeraldActive,
                    onClick = { filterIdx = 2 },
                )
            }
        }
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (activeLogs.isEmpty()) {
                item {
                    SkeuoSectionCard {
                        Text(stringResource(emptyRes), style = SkeuoTypography.body, color = colors.labelEngraved)
                    }
                }
            } else {
                itemsIndexed(activeLogs, key = { _, it -> it.id }) { idx, log ->
                    val seqNum = (effectiveTotal - idx).coerceAtLeast(1)
                    val armed = armedDeleteId == log.id
                    if (filterIdx == 0) {
                        SnapshotHistoryRowCard(
                            log = log,
                            seq = seqNum,
                            armedDelete = armed,
                            onClick = { selectedSnapshot = log to seqNum },
                            onArmDelete = { armedDeleteId = log.id },
                            onConfirmDelete = {
                                armedDeleteId = -1L
                                onDelete(log.id)
                            },
                        )
                    } else {
                        SkeuoSectionCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = HistoryFormatters.formatShortNumber(seqNum),
                                    style = SkeuoTypography.tactileLabel.copy(fontWeight = FontWeight.Bold),
                                    color = if (filterIdx == 1) colors.amberText else colors.emeraldText,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(log.label, style = SkeuoTypography.cardTitle.copy(fontSize = 14.sp), color = colors.lcdDigitPrimary)
                                    Text(
                                        text = buildString {
                                            append(HistoryFormatters.formatTimestamp(log.loggedAtMs))
                                            if (filterIdx == 2) append(" · ${log.category}")
                                            log.tempCelsius?.let { append(String.format(Locale.US, " · %.1f°C", it)) }
                                            if (log.note.isNotBlank()) append(" · ${log.note.take(40)}")
                                        },
                                        style = SkeuoTypography.microLabel,
                                        color = colors.labelEngraved,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = String.format(Locale.US, "%.2f g", log.weightGrams),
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
                                            onDelete(log.id)
                                        },
                                    )
                                } else {
                                    SkeuoIconButton(
                                        icon = SkeuoIcons.Trash,
                                        contentDescription = stringResource(com.scalemind.feature.assistant.R.string.common_delete),
                                        onClick = { armedDeleteId = log.id },
                                        isDestructive = true,
                                        size = 36.dp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selectedSnapshot?.let { (log, seq) ->
        SnapshotDetailDialog(
            log = log,
            seqNumber = seq,
            onCopyDetail = onCopySnapshotDetail,
            onAskAi = onAskAiAboutSnapshot,
            onDelete = onDelete,
            onDismiss = { selectedSnapshot = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BrainClusterView(
    stats: TrainerStats,
    availableIntents: List<String>,
    learnedExamples: List<OfflineTrainingExampleEntity>,
    onTeach: (String, String) -> Unit,
    onUpdateExample: (OfflineTrainingExampleEntity, String, String) -> Unit,
    onDeleteExample: (OfflineTrainingExampleEntity) -> Unit,
    onDiagnose: ((String) -> IntentDiagnostic)?,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onReset: () -> Unit,
    visionTrainingSlot: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val isId = Locale.getDefault().language in listOf("id", "in")
    var phrase by rememberSaveable { mutableStateOf("") }
    var chosenIntent by rememberSaveable { mutableStateOf("scale_tare") }
    var editingEntity by remember { mutableStateOf<OfflineTrainingExampleEntity?>(null) }
    var sandboxQuery by rememberSaveable { mutableStateOf("") }
    var lastDiagnostic by remember { mutableStateOf<IntentDiagnostic?>(null) }
    var learnedFilter by rememberSaveable { mutableStateOf("") }
    var armedDeleteId by remember { mutableLongStateOf(-1L) }
    var armedReset by remember { mutableStateOf(false) }

    LaunchedEffect(armedDeleteId) {
        if (armedDeleteId > 0L) {
            delay(3_000L)
            armedDeleteId = -1L
        }
    }
    LaunchedEffect(armedReset) {
        if (armedReset) {
            delay(3_000L)
            armedReset = false
        }
    }

    val filteredLearned = remember(learnedExamples, learnedFilter) {
        val q = learnedFilter.trim().lowercase(Locale.US)
        if (q.isEmpty()) {
            learnedExamples
        } else {
            learnedExamples.filter {
                it.text.lowercase(Locale.US).contains(q) ||
                    it.intentName.lowercase(Locale.US).contains(q)
            }
        }
    }

    LazyColumn(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 0. Optional Hybrid Vision Offline Training (fruits/objects + custom .tflite import)
        if (visionTrainingSlot != null) {
            item {
                visionTrainingSlot()
            }
        }
        // 1. Health & Accuracy Overview
        item {
            SkeuoSectionCard {
                Text(stringResource(com.scalemind.feature.assistant.R.string.brain_title), style = SkeuoTypography.cardTitle, color = colors.lcdDigitPrimary)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(
                        R.string.brain_vocab_fmt,
                        stats.seedCount,
                        stats.userCount,
                        stats.totalClasses,
                        stats.vocabularySize,
                        stats.estimatedAccuracyPct,
                    ),
                    style = SkeuoTypography.microLabel,
                    color = colors.amberText,
                )
                Spacer(Modifier.height(8.dp))
                val track = colors.surfaceMuted
                val fill = if (stats.estimatedAccuracyPct >= 75f) colors.ledEmeraldActive else colors.ledAmberThermal
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp),
                ) {
                    drawRoundRect(color = track, cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()))
                    val r = (stats.estimatedAccuracyPct / 100f).coerceIn(0f, 1f)
                    if (r > 0f) {
                        drawRoundRect(
                            color = fill,
                            size = Size(size.width * r, size.height),
                            cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
                        )
                    }
                }
            }
        }

        // 2. Live Test Sandbox
        if (onDiagnose != null) {
            item {
                SkeuoSectionCard {
                    Text(stringResource(R.string.brain_sandbox_title), style = SkeuoTypography.microLabel, color = colors.cyanText)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = sandboxQuery,
                            onValueChange = {
                                sandboxQuery = it
                                if (it.isBlank()) lastDiagnostic = null
                            },
                            label = { Text(stringResource(R.string.brain_sandbox_hint)) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        )
                        SkeuoTactileButton(
                            label = stringResource(R.string.brain_sandbox_btn_test),
                            icon = SkeuoIcons.Search,
                            accentColor = colors.accentCyan,
                            height = 48.dp,
                            onClick = {
                                if (sandboxQuery.isNotBlank()) {
                                    lastDiagnostic = onDiagnose(sandboxQuery.trim())
                                }
                            },
                        )
                    }
                    lastDiagnostic?.let { diag ->
                        Spacer(Modifier.height(8.dp))
                        when {
                            diag.blocked -> {
                                Text(
                                    text = stringResource(R.string.brain_sandbox_blocked),
                                    style = SkeuoTypography.chipLabel,
                                    color = colors.crimsonText,
                                )
                            }
                            diag.prediction == null -> {
                                Text(
                                    text = stringResource(R.string.brain_sandbox_no_match),
                                    style = SkeuoTypography.chipLabel,
                                    color = colors.amberText,
                                )
                            }
                            else -> {
                                val pred = diag.prediction ?: return@SkeuoSectionCard
                                val decisionLabel = when (pred.decision) {
                                    PredictionDecision.EXECUTE -> stringResource(R.string.brain_decision_execute)
                                    PredictionDecision.DISAMBIGUATE -> stringResource(R.string.brain_decision_ask)
                                    PredictionDecision.UNKNOWN -> stringResource(R.string.brain_decision_unknown)
                                }
                                val decisionColor = when (pred.decision) {
                                    PredictionDecision.EXECUTE -> colors.emeraldText
                                    PredictionDecision.DISAMBIGUATE -> colors.amberText
                                    PredictionDecision.UNKNOWN -> colors.crimsonText
                                }
                                val slotPreview = remember(pred.topIntent, diag.input) {
                                    OfflineSlotExtractor.extract(pred.topIntent, diag.input, if (isId) "id" else "en")
                                }
                                Text(
                                    text = "[$decisionLabel] ${OfflineIntentTrainer.friendlyIntentLabel(pred.topIntent, isId)} (${(pred.confidence * 100f).toInt()}%)",
                                    style = SkeuoTypography.chipLabel.copy(fontWeight = FontWeight.Bold),
                                    color = decisionColor,
                                )
                                Text(
                                    text = "norm: \"${diag.normalizedText}\" | args: $slotPreview",
                                    style = SkeuoTypography.microLabel,
                                    color = colors.labelEngraved,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (pred.topCandidates.size > 1) {
                                    Spacer(Modifier.height(4.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        pred.topCandidates.forEach { cand ->
                                            SkeuoChip(
                                                label = "${OfflineIntentTrainer.friendlyIntentLabel(cand.intentName, isId)} ${(cand.probability * 100f).toInt()}%",
                                                selected = cand.intentName == pred.topIntent,
                                                onClick = {
                                                    phrase = diag.input
                                                    chosenIntent = cand.intentName
                                                },
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                SkeuoTactileButton(
                                    label = stringResource(R.string.brain_sandbox_btn_use_teach),
                                    icon = SkeuoIcons.Brain,
                                    height = 34.dp,
                                    accentColor = colors.ledAmberThermal,
                                    onClick = {
                                        phrase = diag.input
                                        chosenIntent = pred.topIntent
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Train / Edit Phrase Card
        item {
            SkeuoSectionCard {
                Text(
                    text = if (editingEntity == null) stringResource(R.string.brain_teach_title) else stringResource(R.string.brain_edit_title),
                    style = SkeuoTypography.microLabel,
                    color = colors.emeraldText,
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = phrase,
                    onValueChange = { phrase = it },
                    label = { Text(stringResource(com.scalemind.feature.assistant.R.string.brain_phrase_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    availableIntents.forEach { intent ->
                        SkeuoChip(
                            label = OfflineIntentTrainer.friendlyIntentLabel(intent, isId),
                            selected = chosenIntent == intent,
                            accentColor = colors.ledAmberThermal,
                            onClick = { chosenIntent = intent },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (editingEntity != null) {
                        SkeuoTactileButton(
                            label = stringResource(com.scalemind.core.ui.R.string.common_cancel),
                            isDestructive = true,
                            onClick = {
                                editingEntity = null
                                phrase = ""
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    SkeuoTactileButton(
                        label = if (editingEntity == null) {
                            stringResource(com.scalemind.feature.assistant.R.string.brain_btn_teach)
                        } else {
                            stringResource(R.string.brain_btn_save_edit)
                        },
                        icon = SkeuoIcons.Brain,
                        selected = true,
                        accentColor = colors.ledEmeraldActive,
                        onClick = {
                            val clean = phrase.trim()
                            if (clean.isNotEmpty()) {
                                val target = editingEntity
                                if (target != null) {
                                    onUpdateExample(target, clean, chosenIntent)
                                    editingEntity = null
                                } else {
                                    onTeach(clean, chosenIntent)
                                }
                                phrase = ""
                            }
                        },
                        modifier = Modifier.weight(1.4f),
                    )
                }
            }
        }

        // 4. Backup & 2-Tap Reset
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SkeuoTactileButton(stringResource(com.scalemind.feature.assistant.R.string.brain_btn_export), icon = SkeuoIcons.Copy, accentColor = colors.accentCyan, onClick = onExport, height = 40.dp)
                SkeuoTactileButton(stringResource(com.scalemind.feature.assistant.R.string.brain_btn_import), icon = SkeuoIcons.Note, onClick = onImport, height = 40.dp)
                SkeuoTactileButton(
                    label = if (armedReset) {
                        stringResource(R.string.brain_reset_confirm)
                    } else {
                        stringResource(com.scalemind.feature.assistant.R.string.brain_btn_reset)
                    },
                    icon = SkeuoIcons.Reset,
                    isDestructive = true,
                    selected = armedReset,
                    onClick = {
                        if (armedReset) {
                            armedReset = false
                            editingEntity = null
                            onReset()
                        } else {
                            armedReset = true
                        }
                    },
                    height = 40.dp,
                )
            }
        }

        // 5. Learned Examples Manager
        item {
            SkeuoSectionHeader(
                title = stringResource(R.string.brain_learned_title, learnedExamples.size),
            )
            if (learnedExamples.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = learnedFilter,
                    onValueChange = { learnedFilter = it },
                    placeholder = { Text(stringResource(R.string.brain_learned_search)) },
                    leadingIcon = { Icon(SkeuoIcons.Search, contentDescription = null, tint = colors.labelEngraved, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (filteredLearned.isEmpty()) {
            item {
                SkeuoSectionCard {
                    Text(
                        text = stringResource(R.string.brain_learned_empty),
                        style = SkeuoTypography.body,
                        color = colors.labelEngraved,
                    )
                }
            }
        } else {
            items(filteredLearned, key = { "ex-${it.id}" }) { ex ->
                val isArmed = armedDeleteId == ex.id
                SkeuoSectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "\"${ex.text}\"",
                                style = SkeuoTypography.body.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
                                color = colors.lcdDigitPrimary,
                            )
                            Text(
                                text = "${OfflineIntentTrainer.friendlyIntentLabel(ex.intentName, isId)} · ${ex.languageTag.uppercase(Locale.US)} · ${ex.source}",
                                style = SkeuoTypography.microLabel,
                                color = colors.amberText,
                            )
                        }
                        SkeuoIconButton(
                            icon = SkeuoIcons.Edit,
                            contentDescription = stringResource(com.scalemind.feature.assistant.R.string.common_edit),
                            accentColor = colors.accentCyan,
                            size = 36.dp,
                            onClick = {
                                editingEntity = ex
                                phrase = ex.text
                                chosenIntent = ex.intentName
                            },
                        )
                        if (isArmed) {
                            SkeuoChip(
                                label = stringResource(R.string.confirm_tap_delete),
                                selected = true,
                                accentColor = colors.ledCrimsonAlert,
                                onClick = {
                                    armedDeleteId = -1L
                                    onDeleteExample(ex)
                                },
                            )
                        } else {
                            SkeuoIconButton(
                                icon = SkeuoIcons.Trash,
                                contentDescription = stringResource(com.scalemind.feature.assistant.R.string.common_delete),
                                isDestructive = true,
                                size = 36.dp,
                                onClick = { armedDeleteId = ex.id },
                            )
                        }
                    }
                }
            }
        }
    }
}
