package com.scalemind.feature.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentEmotion
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.PendingToolConfirmation
import com.scalemind.core.ai.contract.TranscriptEntry
import com.scalemind.core.ai.memory.MemoryItem
import com.scalemind.core.ai.memory.NoteItem
import com.scalemind.core.ai.memory.PatternItem
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import kotlinx.coroutines.launch

private enum class AssistantSubTab { CHAT, MEMORY, NOTES }

@Composable
fun AssistantScreen(
    state: AgentState,
    emotion: AgentEmotion,
    backendType: AgentBackendType,
    audioLevel: Float,
    isMicCapturing: Boolean,
    transcript: List<TranscriptEntry>,
    pendingConfirmation: PendingToolConfirmation?,
    lastError: String?,
    formattedWeight: String,
    unitSymbol: String,
    formattedTemp: String?,
    isScaleConnected: Boolean,
    memories: List<MemoryItem> = emptyList(),
    notes: List<NoteItem> = emptyList(),
    patterns: List<PatternItem> = emptyList(),
    onToggleMic: () -> Unit,
    onAbort: () -> Unit,
    onSendText: (String) -> Unit,
    onResolveConfirmation: (Boolean) -> Unit,
    onReconnectBackend: () -> Unit,
    onDismissError: () -> Unit,
    onAddMemory: (key: String, content: String, category: String) -> Unit = { _, _, _ -> },
    onTogglePinMemory: (Long, Boolean) -> Unit = { _, _ -> },
    onDeleteMemory: (Long) -> Unit = {},
    onRefreshContext: () -> Unit = onReconnectBackend,
    onSaveNote: (editId: Long?, title: String, body: String, category: String, attachLive: Boolean) -> Unit = { _, _, _, _, _ -> },
    onTogglePinNote: (Long, Boolean) -> Unit = { _, _ -> },
    onDeleteNote: (Long) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    var subTab by rememberSaveable { mutableStateOf(AssistantSubTab.CHAT) }

    Column(modifier = modifier.fillMaxSize()) {
        // Segmented Sub-Navigation: CHAT | MEMORI | CATATAN
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SkeuoTactileButton(
                label = stringResource(R.string.subtab_chat),
                onClick = { subTab = AssistantSubTab.CHAT },
                selected = subTab == AssistantSubTab.CHAT,
                accentColor = colors.accentCyan,
                height = 32.dp,
                modifier = Modifier.weight(1f),
            )
            SkeuoTactileButton(
                label = "${stringResource(R.string.subtab_memory)} (${memories.size})",
                onClick = { subTab = AssistantSubTab.MEMORY },
                selected = subTab == AssistantSubTab.MEMORY,
                accentColor = colors.ledAmberThermal,
                height = 32.dp,
                modifier = Modifier.weight(1f),
            )
            SkeuoTactileButton(
                label = "${stringResource(R.string.subtab_notes)} (${notes.size})",
                onClick = { subTab = AssistantSubTab.NOTES },
                selected = subTab == AssistantSubTab.NOTES,
                accentColor = colors.ledEmeraldActive,
                height = 32.dp,
                modifier = Modifier.weight(1f),
            )
        }

        when (subTab) {
            AssistantSubTab.CHAT -> ChatPanel(
                state = state,
                emotion = emotion,
                backendType = backendType,
                audioLevel = audioLevel,
                isMicCapturing = isMicCapturing,
                transcript = transcript,
                pendingConfirmation = pendingConfirmation,
                lastError = lastError,
                formattedWeight = formattedWeight,
                unitSymbol = unitSymbol,
                formattedTemp = formattedTemp,
                isScaleConnected = isScaleConnected,
                onToggleMic = onToggleMic,
                onAbort = onAbort,
                onSendText = onSendText,
                onResolveConfirmation = onResolveConfirmation,
                onReconnectBackend = onReconnectBackend,
                onDismissError = onDismissError,
                onSaveReplyAsNote = { reply ->
                    val title = reply.trim().split(Regex("\\s+")).take(5).joinToString(" ").take(42)
                    onSaveNote(null, title.ifEmpty { "AI Note" }, reply.trim(), "GENERAL", true)
                    subTab = AssistantSubTab.NOTES
                },
                onQuickNote = { subTab = AssistantSubTab.NOTES },
                modifier = Modifier.weight(1f),
            )
            AssistantSubTab.MEMORY -> MemoryPanel(
                memories = memories,
                patterns = patterns,
                onAddMemory = onAddMemory,
                onTogglePinMemory = onTogglePinMemory,
                onDeleteMemory = onDeleteMemory,
                onRefreshContext = onRefreshContext,
                modifier = Modifier.weight(1f),
            )
            AssistantSubTab.NOTES -> NotesPanel(
                notes = notes,
                isScaleConnected = isScaleConnected,
                liveWeightLabel = "$formattedWeight $unitSymbol",
                liveTempLabel = formattedTemp,
                onSaveNote = onSaveNote,
                onTogglePinNote = onTogglePinNote,
                onDeleteNote = onDeleteNote,
                onAskAiAboutNote = { note ->
                    val meta = buildList {
                        note.weightGrams?.let { add("%.2fg".format(it)) }
                        note.tempCelsius?.let { add("%.1f°C".format(it)) }
                    }.joinToString(", ")
                    val prompt = if (meta.isNotEmpty()) {
                        "Berdasarkan catatan '${note.title}' ($meta): ${note.body}"
                    } else {
                        "Berdasarkan catatan '${note.title}': ${note.body}"
                    }
                    subTab = AssistantSubTab.CHAT
                    onSendText(prompt)
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ChatPanel(
    state: AgentState,
    emotion: AgentEmotion,
    backendType: AgentBackendType,
    audioLevel: Float,
    isMicCapturing: Boolean,
    transcript: List<TranscriptEntry>,
    pendingConfirmation: PendingToolConfirmation?,
    lastError: String?,
    formattedWeight: String,
    unitSymbol: String,
    formattedTemp: String?,
    isScaleConnected: Boolean,
    onToggleMic: () -> Unit,
    onAbort: () -> Unit,
    onSendText: (String) -> Unit,
    onResolveConfirmation: (Boolean) -> Unit,
    onReconnectBackend: () -> Unit,
    onDismissError: () -> Unit,
    onSaveReplyAsNote: (String) -> Unit,
    onQuickNote: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val scope = rememberCoroutineScope()
    var inputText by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    // Smart auto-scroll: tracks BOTH message count and streaming text growth of the last item,
    // while respecting the user if they scrolled up to inspect earlier messages.
    val lastTextLen = transcript.lastOrNull()?.text?.length ?: 0
    val isNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount <= 1 || lastVisible >= info.totalItemsCount - 2
        }
    }
    LaunchedEffect(transcript.size, lastTextLen) {
        if (transcript.isNotEmpty() && isNearBottom) {
            listState.scrollToItem(transcript.lastIndex)
        }
    }

    val stateLabel = when (state) {
        AgentState.DISCONNECTED -> stringResource(R.string.agent_state_disconnected)
        AgentState.IDLE -> stringResource(R.string.agent_state_idle)
        AgentState.LISTENING -> stringResource(R.string.agent_state_listening)
        AgentState.THINKING -> stringResource(R.string.agent_state_thinking)
        AgentState.SPEAKING -> stringResource(R.string.agent_state_speaking)
        AgentState.ALERT -> stringResource(R.string.agent_state_alert)
        AgentState.ERROR -> stringResource(R.string.agent_state_error)
    }
    val backendLabel = when (backendType) {
        AgentBackendType.OFFLINE_LOCAL -> stringResource(R.string.backend_offline)
        AgentBackendType.XIAOZHI_WS -> stringResource(R.string.backend_xiaozhi)
        AgentBackendType.GEMINI_LIVE -> stringResource(R.string.backend_gemini)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AgentAvatarLcd(
            state = state,
            emotion = emotion,
            audioLevel = audioLevel,
            statusText = stateLabel,
            backendLabel = backendLabel,
            faceHeight = 124.dp,
        )

        // Compact live sensor strip
        SkeuoSectionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isScaleConnected) "$formattedWeight $unitSymbol" else "--.-- $unitSymbol",
                    style = SkeuoTypography.readoutSecondary.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
                    color = if (isScaleConnected) colors.lcdDigitPrimary else colors.labelEngraved,
                )
                Text(
                    text = formattedTemp ?: "--.- °C",
                    style = SkeuoTypography.tactileLabel.copy(fontSize = 13.sp),
                    color = if (formattedTemp != null) colors.ledAmberThermal else colors.labelEngraved,
                )
            }
        }

        if (lastError != null) {
            SkeuoSectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = lastError,
                        style = SkeuoTypography.body.copy(fontSize = 12.sp),
                        color = colors.ledCrimsonAlert,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    SkeuoTactileButton(
                        label = stringResource(R.string.agent_btn_retry),
                        onClick = {
                            onDismissError()
                            onReconnectBackend()
                        },
                        height = 34.dp,
                        accentColor = colors.ledAmberThermal,
                    )
                }
            }
        }

        if (pendingConfirmation != null) {
            SkeuoSectionCard {
                Text(
                    text = stringResource(R.string.agent_confirm_title),
                    style = SkeuoTypography.tactileLabel,
                    color = colors.ledAmberThermal,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = pendingConfirmation.summary,
                    style = SkeuoTypography.body,
                    color = colors.lcdDigitPrimary,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    SkeuoTactileButton(
                        label = stringResource(com.scalemind.core.ui.R.string.common_cancel),
                        onClick = { onResolveConfirmation(false) },
                        modifier = Modifier.weight(1f),
                        accentColor = colors.ledCrimsonAlert,
                        height = 38.dp,
                    )
                    SkeuoTactileButton(
                        label = stringResource(com.scalemind.core.ui.R.string.common_confirm),
                        onClick = { onResolveConfirmation(true) },
                        modifier = Modifier.weight(1f),
                        accentColor = colors.ledEmeraldActive,
                        selected = true,
                        height = 38.dp,
                    )
                }
            }
        }

        // Transcript feed + floating "↓ Latest" pill when scrolled up
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (transcript.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.agent_empty_hint),
                            style = SkeuoTypography.body,
                            color = colors.labelEngraved,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
                items(transcript, key = { it.id }) { entry ->
                    val isUser = entry.role == TranscriptEntry.Role.USER
                    val bg = when (entry.role) {
                        TranscriptEntry.Role.USER -> colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f)
                        TranscriptEntry.Role.TOOL -> colors.ledAmberThermal.copy(alpha = 0.14f)
                        TranscriptEntry.Role.SYSTEM -> colors.ledCrimsonAlert.copy(alpha = 0.18f)
                        TranscriptEntry.Role.ASSISTANT -> colors.surfaceElevated
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(0.86f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(bg)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = entry.role.name,
                                    style = SkeuoTypography.microLabel,
                                    color = colors.labelEngraved,
                                )
                                if (entry.role == TranscriptEntry.Role.ASSISTANT && entry.text.length >= 6) {
                                    Text(
                                        text = "+ ${stringResource(R.string.chat_save_note)}",
                                        style = SkeuoTypography.microLabel,
                                        color = colors.accentCyan,
                                        modifier = Modifier.clickable { onSaveReplyAsNote(entry.text) },
                                    )
                                }
                            }
                            Text(
                                text = entry.text,
                                style = SkeuoTypography.body,
                                color = colors.lcdDigitPrimary,
                            )
                        }
                    }
                }
            }

            if (transcript.isNotEmpty() && !isNearBottom) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp),
                ) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.chat_jump_latest),
                        onClick = {
                            scope.launch { listState.animateScrollToItem(transcript.lastIndex) }
                        },
                        selected = state == AgentState.SPEAKING || state == AgentState.THINKING,
                        accentColor = colors.accentCyan,
                        height = 30.dp,
                    )
                }
            }
        }

        // Quick command chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val weightCmd = stringResource(R.string.quick_weight_cmd)
            val tempCmd = stringResource(R.string.quick_temp_cmd)
            SkeuoTactileButton(
                label = stringResource(R.string.quick_tare),
                onClick = { onSendText("tare") },
                modifier = Modifier.weight(1f),
                height = 32.dp,
            )
            SkeuoTactileButton(
                label = stringResource(R.string.quick_weight),
                onClick = { onSendText(weightCmd) },
                modifier = Modifier.weight(1f),
                height = 32.dp,
            )
            SkeuoTactileButton(
                label = stringResource(R.string.quick_temp),
                onClick = { onSendText(tempCmd) },
                modifier = Modifier.weight(1f),
                height = 32.dp,
            )
            SkeuoTactileButton(
                label = stringResource(R.string.quick_note),
                onClick = onQuickNote,
                accentColor = colors.ledEmeraldActive,
                modifier = Modifier.weight(1f),
                height = 32.dp,
            )
        }

        // Text composer
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                placeholder = {
                    Text(
                        stringResource(R.string.agent_input_hint),
                        style = SkeuoTypography.body,
                        color = colors.labelEngraved,
                    )
                },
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
                label = stringResource(R.string.agent_btn_send),
                onClick = {
                    val t = inputText.trim()
                    if (t.isNotEmpty()) {
                        onSendText(t)
                        inputText = ""
                        if (transcript.isNotEmpty()) {
                            scope.launch { listState.scrollToItem(transcript.lastIndex) }
                        }
                    }
                },
                accentColor = colors.accentCyan,
                height = 48.dp,
            )
        }

        // Main tactile Voice Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SkeuoTactileButton(
                label = if (isMicCapturing) stringResource(R.string.agent_btn_listening) else stringResource(R.string.agent_btn_talk),
                onClick = onToggleMic,
                selected = isMicCapturing,
                accentColor = if (isMicCapturing) colors.accentCyan else colors.ledEmeraldActive,
                modifier = Modifier.weight(1f),
                height = 46.dp,
            )
            SkeuoTactileButton(
                label = stringResource(R.string.agent_btn_stop),
                onClick = onAbort,
                accentColor = colors.ledCrimsonAlert,
                height = 46.dp,
            )
        }
    }
}

@Composable
fun FloatingAgentMiniDock(
    state: AgentState,
    isMicCapturing: Boolean,
    lastSnippet: String?,
    onOpenAssistant: () -> Unit,
    onToggleMic: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    SkeuoSectionCard(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onOpenAssistant() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MiniAgentFaceBadge(state = state)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "SCALEMIND AI",
                    style = SkeuoTypography.microLabel,
                    color = colors.accentCyan,
                )
                Text(
                    text = lastSnippet ?: stringResource(R.string.agent_dock_hint),
                    style = SkeuoTypography.body.copy(fontSize = 12.sp),
                    color = colors.lcdDigitPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            SkeuoTactileButton(
                label = if (isMicCapturing) "ON" else "MIC",
                onClick = onToggleMic,
                selected = isMicCapturing,
                accentColor = if (isMicCapturing) colors.accentCyan else colors.ledEmeraldActive,
                height = 36.dp,
            )
        }
    }
}
