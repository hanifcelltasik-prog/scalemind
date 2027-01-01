package com.scalemind.feature.assistant

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import com.scalemind.core.ai.offline.TrainerStats
import com.scalemind.core.ai.proactive.ContainerAndPriceMatcher
import com.scalemind.core.ai.proactive.ContainerProfileInfo
import com.scalemind.core.ai.proactive.ItemPriceInfo
import com.scalemind.core.ai.proactive.ProactiveCard
import com.scalemind.core.ai.proactive.QuickActionChip
import com.scalemind.core.ai.recipe.RecipeSessionStatus
import com.scalemind.core.ai.recipe.RecipeUiState
import com.scalemind.core.ui.components.SkeuoChip
import com.scalemind.core.ui.components.SkeuoIconButton
import com.scalemind.core.ui.components.SkeuoLedDot
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Pure Agent Interaction Hub:
 * Spacious chat feed, adaptive OLED-style Avatar header, FlowRow proactive cards,
 * docked Recipe HUD (when running), and a slim composer with a [+] Command Sheet
 * so the agent can still control every domain without cluttering this screen.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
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
    proactiveCard: ProactiveCard? = null,
    activeContainer: ContainerProfileInfo? = null,
    recipeState: RecipeUiState = RecipeUiState(),
    onProactiveAction: (QuickActionChip) -> Unit = {},
    onClearActiveContainer: () -> Unit = {},
    onRecipeControl: (action: String, scaleFactor: Float?) -> Unit = { _, _ -> },
    onSaveReplyAsNote: (String) -> Unit = {},
    onSavePricesFromReply: ((String) -> Int)? = null,
    onToggleMic: () -> Unit,
    onAbort: () -> Unit,
    onSendText: (String) -> Unit,
    isDuplexActive: Boolean = false,
    bargeInEnabled: Boolean = true,
    onResolveConfirmation: (Boolean) -> Unit,
    onReconnectBackend: () -> Unit,
    onDismissError: () -> Unit,
    liveSessionInfo: String? = null,
    liveSessionWarning: Boolean = false,
    onOpenLiveInfo: (() -> Unit)? = null,
    pttHudPhase: PttHudPhase = PttHudPhase.HIDDEN,
    pttHudLabel: String = "",
    // Kept optional for backwards-compatible call sites during transition
    memories: List<MemoryItem> = emptyList(),
    notes: List<NoteItem> = emptyList(),
    patterns: List<PatternItem> = emptyList(),
    itemPrices: List<ItemPriceInfo> = emptyList(),
    containers: List<ContainerProfileInfo> = emptyList(),
    onAddMemory: (key: String, content: String, category: String) -> Unit = { _, _, _ -> },
    onTogglePinMemory: (Long, Boolean) -> Unit = { _, _ -> },
    onDeleteMemory: (Long) -> Unit = {},
    onRefreshContext: () -> Unit = onReconnectBackend,
    onSaveNote: (editId: Long?, title: String, body: String, category: String, attachLive: Boolean) -> Unit = { _, _, _, _, _ -> },
    onTogglePinNote: (Long, Boolean) -> Unit = { _, _ -> },
    onDeleteNote: (Long) -> Unit = {},
    onSaveItemPrice: (displayName: String, price: Long, baseUnitLabel: String) -> Unit = { _, _, _ -> },
    onDeleteItemPrice: (Long) -> Unit = {},
    onSaveContainer: (name: String) -> Unit = {},
    onToggleContainerAutoTare: (Long, Boolean) -> Unit = { _, _ -> },
    onDeleteContainer: (Long) -> Unit = {},
    onStartRecipeFromNote: (NoteItem) -> Unit = {},
    trainerStats: TrainerStats = TrainerStats(0, 0, 0, 0, 0f),
    availableIntents: List<String> = emptyList(),
    onTeachOfflineAi: (phrase: String, intentName: String) -> Unit = { _, _ -> },
    onExportOfflineAi: () -> Unit = {},
    onImportOfflineAi: () -> Unit = {},
    onResetOfflineAi: () -> Unit = {},
    visionPanelSlot: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var inputText by rememberSaveable { mutableStateOf("") }
    var showCommandSheet by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()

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
        AgentBackendType.OPENAI_COMPAT -> stringResource(R.string.backend_openai_compat)
        AgentBackendType.GEMINI_LIVE -> stringResource(R.string.backend_gemini)
    }
    val isBusyAudio = isMicCapturing || state == AgentState.SPEAKING || state == AgentState.LISTENING
    val weightStr = if (isScaleConnected) "$formattedWeight $unitSymbol" else "--.-- $unitSymbol"

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        val isLandscapeSplit = maxWidth >= 560.dp && maxWidth > maxHeight
        val avatarBlock: @Composable (Boolean, Dp) -> Unit = { vertical, heightDp ->
            AgentAvatarLcd(
                state = state,
                emotion = emotion,
                audioLevel = audioLevel,
                statusText = stateLabel,
                backendLabel = backendLabel,
                faceHeight = heightDp,
                formattedWeight = weightStr,
                formattedTemp = formattedTemp,
                activeContainerName = activeContainer?.name,
                verticalMode = vertical,
                onClearContainer = onClearActiveContainer,
            )
        }

        val chatRightPane: @Composable (Modifier) -> Unit = { paneMod ->
            Column(
                modifier = paneMod,
                verticalArrangement = Arrangement.spacedBy(if (isLandscapeSplit) 6.dp else 8.dp),
            ) {
                // Portrait keeps Vision panel above chat; Landscape moves it to the LEFT scrollable pane
                // so the transcript and composer bar NEVER get clipped or pushed off-screen.
                if (!isLandscapeSplit) {
                    visionPanelSlot?.invoke()
                } else if (!liveSessionInfo.isNullOrBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (liveSessionWarning) colors.ledAmberThermal.copy(alpha = if (colors.isDark) 0.16f else 0.12f)
                                else colors.surfaceElevated,
                            )
                            .border(
                                width = 1.dp,
                                color = if (liveSessionWarning) colors.ledAmberThermal else colors.dividerHairline,
                                shape = RoundedCornerShape(10.dp),
                            )
                            .clickable(enabled = onOpenLiveInfo != null) { onOpenLiveInfo?.invoke() }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = liveSessionInfo,
                            style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Medium),
                            color = if (liveSessionWarning) colors.amberText else colors.cyanText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // Error Banner
                if (lastError != null) {
                    SkeuoSectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = lastError,
                                style = SkeuoTypography.body.copy(fontSize = 12.sp),
                                color = colors.crimsonText,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            SkeuoTactileButton(
                                label = stringResource(R.string.agent_btn_retry),
                                icon = SkeuoIcons.Reset,
                                onClick = {
                                    onDismissError()
                                    onReconnectBackend()
                                },
                                height = 36.dp,
                                accentColor = colors.ledAmberThermal,
                            )
                        }
                    }
                }

                // Tool Confirmation Card
                if (pendingConfirmation != null) {
                    SkeuoSectionCard {
                        Text(
                            text = stringResource(R.string.agent_confirm_title),
                            style = SkeuoTypography.tactileLabel,
                            color = colors.amberText,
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
                                icon = SkeuoIcons.Close,
                                onClick = { onResolveConfirmation(false) },
                                isDestructive = true,
                                modifier = Modifier.weight(1f),
                                height = 42.dp,
                            )
                            SkeuoTactileButton(
                                label = stringResource(com.scalemind.core.ui.R.string.common_confirm),
                                icon = SkeuoIcons.Check,
                                onClick = { onResolveConfirmation(true) },
                                accentColor = colors.ledEmeraldActive,
                                selected = true,
                                modifier = Modifier.weight(1f),
                                height = 42.dp,
                            )
                        }
                    }
                }

                // Docked Recipe HUD (portrait only; in landscape it sits in left pane!)
                if (!isLandscapeSplit && recipeState.status != RecipeSessionStatus.IDLE && recipeState.steps.isNotEmpty()) {
                    RecipeHudCard(recipeState = recipeState, onRecipeControl = onRecipeControl)
                }

                // Proactive Action Card (FlowRow chips -> NEVER clipped!)
                if (proactiveCard != null) {
                    SkeuoSectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = proactiveCard.title,
                                style = SkeuoTypography.cardTitle,
                                color = if (proactiveCard.isCritical) colors.crimsonText else colors.cyanText,
                                modifier = Modifier.weight(1f),
                            )
                            SkeuoIconButton(
                                icon = SkeuoIcons.Close,
                                contentDescription = stringResource(R.string.proactive_dismiss),
                                onClick = { onProactiveAction(QuickActionChip("dismiss", "", "DISMISS")) },
                                size = 32.dp,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = proactiveCard.body,
                            style = SkeuoTypography.body.copy(fontSize = 13.sp),
                            color = colors.lcdDigitPrimary,
                        )
                        val visibleChips = proactiveCard.chips.filter { it.actionType != "DISMISS" }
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
                                        accentColor = if (proactiveCard.isCritical) colors.ledCrimsonAlert else colors.ledEmeraldActive,
                                        onClick = { onProactiveAction(chip) },
                                    )
                                }
                            }
                        }
                    }
                }

                // Spacious Chat Transcript Feed
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (transcript.isEmpty()) {
                            item {
                                SkeuoSectionCard(modifier = Modifier.padding(top = 8.dp)) {
                                    Text(
                                        text = stringResource(R.string.agent_empty_hint),
                                        style = SkeuoTypography.body,
                                        color = colors.labelEngraved,
                                    )
                                }
                            }
                        }
                        items(transcript, key = { it.id }) { entry ->
                            when (entry.role) {
                                TranscriptEntry.Role.TOOL -> ToolPillRow(text = entry.text)
                                TranscriptEntry.Role.SYSTEM -> SystemNoticeRow(text = entry.text)
                                TranscriptEntry.Role.USER -> UserBubbleRow(text = entry.text)
                                TranscriptEntry.Role.ASSISTANT -> AssistantBubbleRow(
                                    text = entry.text,
                                    onCopy = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("ScaleMind", entry.text))
                                        Toast.makeText(context, context.getString(R.string.chat_copied), Toast.LENGTH_SHORT).show()
                                    },
                                    onSaveAsNote = {
                                        onSaveReplyAsNote(entry.text)
                                        val title = entry.text.trim().split(Regex("\\s+")).take(5).joinToString(" ").take(42)
                                        onSaveNote(null, title.ifEmpty { "AI Note" }, entry.text.trim(), "GENERAL", false)
                                    },
                                    onSaveAsPrices = onSavePricesFromReply?.let { saver ->
                                        {
                                            val count = saver(entry.text)
                                            if (count > 0) {
                                                Toast.makeText(
                                                    context,
                                                    context.getString(R.string.chat_saved_prices_toast, count),
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }

                    if (transcript.isNotEmpty() && !isNearBottom) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(6.dp),
                        ) {
                            SkeuoChip(
                                label = stringResource(R.string.chat_jump_latest),
                                selected = state == AgentState.SPEAKING || state == AgentState.THINKING,
                                accentColor = colors.accentCyan,
                                onClick = { scope.launch { listState.animateScrollToItem(transcript.lastIndex) } },
                            )
                        }
                    }
                }

                // Slim Contextual Composer Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SkeuoIconButton(
                        icon = SkeuoIcons.Plus,
                        contentDescription = stringResource(R.string.cmd_sheet_title),
                        onClick = { showCommandSheet = true },
                        accentColor = colors.accentCyan,
                        size = 48.dp,
                    )
                    Crossfade(
                        targetState = pttHudPhase != PttHudPhase.HIDDEN,
                        animationSpec = tween(durationMillis = 160),
                        label = "composer_ptt_swap",
                        modifier = Modifier.weight(1f),
                    ) { showPttBar ->
                        if (showPttBar) {
                            PttComposerEqualizer(
                                phase = pttHudPhase,
                                label = pttHudLabel,
                                audioLevel = audioLevel,
                            )
                        } else {
                            OutlinedTextField(
                                value = inputText,
                                onValueChange = { inputText = it },
                                placeholder = {
                                    Text(
                                        stringResource(R.string.agent_input_hint),
                                        style = SkeuoTypography.body,
                                        color = colors.labelEngraved,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = colors.accentCyan,
                                    unfocusedBorderColor = colors.dividerHairline,
                                    focusedTextColor = colors.lcdDigitPrimary,
                                    unfocusedTextColor = colors.lcdDigitPrimary,
                                    focusedContainerColor = colors.surfaceElevated,
                                    unfocusedContainerColor = colors.surfaceElevated,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    when {
                        pttHudPhase == PttHudPhase.LISTENING || isMicCapturing || isDuplexActive -> PttButtonHalo(
                            active = isMicCapturing || pttHudPhase == PttHudPhase.LISTENING,
                            accentColor = if (isDuplexActive) colors.ledEmeraldActive else colors.accentCyan,
                            buttonSize = 48.dp,
                        ) {
                            SkeuoIconButton(
                                icon = SkeuoIcons.Stop,
                                contentDescription = stringResource(R.string.agent_btn_stop),
                                onClick = onAbort,
                                isDestructive = true,
                                size = 48.dp,
                            )
                        }
                        state == AgentState.SPEAKING && inputText.isBlank() && bargeInEnabled -> PttButtonHalo(
                            active = true,
                            accentColor = colors.ledAmberThermal,
                            buttonSize = 48.dp,
                        ) {
                            SkeuoIconButton(
                                icon = SkeuoIcons.Mic,
                                contentDescription = stringResource(R.string.agent_btn_talk),
                                onClick = onToggleMic,
                                selected = true,
                                accentColor = colors.ledAmberThermal,
                                size = 48.dp,
                            )
                        }
                        state == AgentState.SPEAKING -> PttButtonHalo(
                            active = false,
                            accentColor = colors.ledCrimsonAlert,
                            buttonSize = 48.dp,
                        ) {
                            SkeuoIconButton(
                                icon = SkeuoIcons.Stop,
                                contentDescription = stringResource(R.string.agent_btn_stop),
                                onClick = onAbort,
                                isDestructive = true,
                                size = 48.dp,
                            )
                        }
                        inputText.isNotBlank() -> SkeuoIconButton(
                            icon = SkeuoIcons.Send,
                            contentDescription = stringResource(R.string.agent_btn_send),
                            onClick = {
                                val t = inputText.trim()
                                if (t.isNotEmpty()) {
                                    onSendText(t)
                                    inputText = ""
                                }
                            },
                            selected = true,
                            accentColor = colors.accentCyan,
                            size = 48.dp,
                        )
                        else -> PttButtonHalo(
                            active = false,
                            accentColor = colors.ledEmeraldActive,
                            buttonSize = 48.dp,
                        ) {
                            SkeuoIconButton(
                                icon = SkeuoIcons.Mic,
                                contentDescription = stringResource(R.string.agent_btn_talk),
                                onClick = onToggleMic,
                                selected = true,
                                accentColor = colors.ledEmeraldActive,
                                size = 48.dp,
                            )
                        }
                    }
                }
            }
        }

        if (isLandscapeSplit) {
            // Dual-pane Landscape / Tablet Layout:
            // Left pane (scrollable) holds Avatar + optional Vision + active Recipe HUD.
            // Right pane is 100% dedicated to Transcript + always-visible Composer & Mic.
            val hasVision = visionPanelSlot != null
            val leftWidth = if (hasVision) {
                (maxWidth * 0.43f).coerceIn(250.dp, 360.dp)
            } else {
                (maxWidth * 0.34f).coerceIn(210.dp, 290.dp)
            }
            val avatarH = when {
                hasVision && maxHeight < 360.dp -> 64.dp
                hasVision && maxHeight < 420.dp -> 74.dp
                maxHeight < 380.dp -> 84.dp
                else -> 112.dp
            }
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    modifier = Modifier
                        .width(leftWidth)
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    avatarBlock(true, avatarH)
                    visionPanelSlot?.invoke()
                    if (recipeState.status != RecipeSessionStatus.IDLE && recipeState.steps.isNotEmpty()) {
                        RecipeHudCard(recipeState = recipeState, onRecipeControl = onRecipeControl)
                    }
                }
                chatRightPane(Modifier.weight(1f).fillMaxSize())
            }
        } else {
            // Balanced Portrait Layout (enlarged avatar + side-by-side Weight | Temp)
            val portraitVisorH = if (maxHeight < 580.dp) 74.dp else 88.dp
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                avatarBlock(false, portraitVisorH)
                if (!liveSessionInfo.isNullOrBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (liveSessionWarning) colors.ledAmberThermal.copy(alpha = if (colors.isDark) 0.16f else 0.12f)
                                else colors.surfaceElevated,
                            )
                            .border(
                                width = 1.dp,
                                color = if (liveSessionWarning) colors.ledAmberThermal else colors.dividerHairline,
                                shape = RoundedCornerShape(10.dp),
                            )
                            .clickable(enabled = onOpenLiveInfo != null) { onOpenLiveInfo?.invoke() }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = liveSessionInfo,
                            style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Medium),
                            color = if (liveSessionWarning) colors.amberText else colors.cyanText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                chatRightPane(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }

    // [+] Command Sheet — keeps full cross-domain control right inside Asisten!
    if (showCommandSheet) {
        ModalBottomSheet(
            onDismissRequest = { showCommandSheet = false },
            containerColor = colors.chassisBackground,
        ) {
            val weightCmd = stringResource(R.string.quick_weight_cmd)
            val tempCmd = stringResource(R.string.quick_temp_cmd)
            val sendCmd: (String) -> Unit = { cmd ->
                showCommandSheet = false
                onSendText(cmd)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.cmd_sheet_title),
                    style = SkeuoTypography.cardTitle,
                    color = colors.lcdDigitPrimary,
                )

                Text(stringResource(R.string.cmd_group_scale), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SkeuoChip(stringResource(R.string.quick_tare), icon = SkeuoIcons.Tare, accentColor = colors.ledEmeraldActive, onClick = { sendCmd("tare") })
                    SkeuoChip(stringResource(R.string.quick_weight), icon = SkeuoIcons.Gauge, onClick = { sendCmd(weightCmd) })
                    SkeuoChip(stringResource(R.string.quick_temp), icon = SkeuoIcons.Flame, accentColor = colors.ledAmberThermal, onClick = { sendCmd(tempCmd) })
                }

                Text(stringResource(R.string.cmd_group_calc), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SkeuoChip(stringResource(R.string.cmd_bakers), onClick = { sendCmd("roti 68") })
                    SkeuoChip(stringResource(R.string.cmd_resin), onClick = { sendCmd("rasio resin 2:1") })
                }

                Text(stringResource(R.string.cmd_group_data), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SkeuoChip(stringResource(R.string.cmd_list_prices), icon = SkeuoIcons.Tag, onClick = { sendCmd("daftar harga") })
                    SkeuoChip(stringResource(R.string.cmd_list_vessels), icon = SkeuoIcons.Vessel, onClick = { sendCmd("daftar wadah") })
                    SkeuoChip(stringResource(R.string.cmd_list_notes), icon = SkeuoIcons.Note, onClick = { sendCmd("lihat catatan") })
                    SkeuoChip(stringResource(R.string.cmd_list_memories), icon = SkeuoIcons.Brain, onClick = { sendCmd("lihat memori") })
                    SkeuoChip(stringResource(R.string.cmd_save_log), icon = SkeuoIcons.Save, onClick = { sendCmd("simpan log") })
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecipeHudCard(
    recipeState: RecipeUiState,
    onRecipeControl: (action: String, scaleFactor: Float?) -> Unit,
) {
    val colors = LocalSkeuoColors.current
    SkeuoSectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${recipeState.title} (${recipeState.currentStepIndex + 1}/${recipeState.steps.size})",
                style = SkeuoTypography.cardTitle.copy(fontSize = 14.sp),
                color = colors.emeraldText,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${(recipeState.progressRatio * 100f).toInt()}%",
                style = SkeuoTypography.tactileLabel,
                color = if (recipeState.targetMet) colors.emeraldText else colors.amberText,
            )
            Spacer(Modifier.width(4.dp))
            SkeuoIconButton(
                icon = SkeuoIcons.Close,
                contentDescription = stringResource(R.string.recipe_stop),
                onClick = { onRecipeControl("cancel", null) },
                isDestructive = true,
                size = 32.dp,
            )
        }
        Spacer(Modifier.height(6.dp))
        val trackColor = colors.surfaceMuted
        val fillColor = if (recipeState.targetMet) colors.ledEmeraldActive else colors.accentCyan
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp),
        ) {
            drawRoundRect(color = trackColor, cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()))
            val ratio = recipeState.progressRatio.coerceIn(0f, 1f)
            if (ratio > 0f) {
                drawRoundRect(
                    color = fillColor,
                    size = Size(size.width * ratio, size.height),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = recipeState.feedbackText,
            style = SkeuoTypography.body.copy(fontSize = 13.sp),
            color = colors.lcdDigitPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SkeuoTactileButton(
                label = stringResource(R.string.recipe_prev),
                icon = SkeuoIcons.Reset,
                onClick = { onRecipeControl("prev", null) },
                height = 38.dp,
                horizontalPadding = 8.dp,
                modifier = Modifier.weight(1f),
            )
            if (recipeState.status != RecipeSessionStatus.COMPLETED) {
                SkeuoIconButton(
                    icon = if (recipeState.status == RecipeSessionStatus.PAUSED) SkeuoIcons.Play else SkeuoIcons.Pause,
                    contentDescription = stringResource(R.string.recipe_pause),
                    onClick = { onRecipeControl("toggle", null) },
                    accentColor = colors.ledAmberThermal,
                    size = 38.dp,
                )
                SkeuoTactileButton(
                    label = if (recipeState.currentStepIndex >= recipeState.steps.lastIndex) stringResource(R.string.recipe_done) else stringResource(R.string.recipe_next),
                    icon = SkeuoIcons.Check,
                    onClick = { onRecipeControl("next", null) },
                    selected = recipeState.targetMet,
                    accentColor = colors.ledEmeraldActive,
                    height = 38.dp,
                    horizontalPadding = 8.dp,
                    modifier = Modifier.weight(1f),
                )
            } else {
                SkeuoTactileButton(
                    label = stringResource(R.string.recipe_update_note),
                    icon = SkeuoIcons.Save,
                    onClick = { onRecipeControl("complete", null) },
                    selected = true,
                    accentColor = colors.ledEmeraldActive,
                    height = 38.dp,
                    modifier = Modifier.weight(2f),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(0.5f, 1.0f, 1.5f, 2.0f).forEach { sf ->
                val label = if (sf == sf.toInt().toFloat()) "${sf.toInt()}x" else String.format(Locale.US, "%.1fx", sf)
                SkeuoChip(
                    label = label,
                    selected = kotlin.math.abs(recipeState.scaleFactor - sf) < 0.05f,
                    onClick = { onRecipeControl("scale", sf) },
                )
            }
        }
    }
}

@Composable
private fun UserBubbleRow(text: String) {
    val colors = LocalSkeuoColors.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Box(
            modifier = Modifier
                .widthIn(max = 290.dp)
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 4.dp, bottomStart = 16.dp, bottomEnd = 16.dp))
                .background(colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f))
                .border(
                    width = 1.dp,
                    color = colors.accentCyan.copy(alpha = 0.4f),
                    shape = RoundedCornerShape(topStart = 16.dp, topEnd = 4.dp, bottomStart = 16.dp, bottomEnd = 16.dp),
                )
                .padding(horizontal = 13.dp, vertical = 9.dp),
        ) {
            Text(text = text, style = SkeuoTypography.body, color = colors.lcdDigitPrimary)
        }
    }
}

@Composable
private fun AssistantBubbleRow(
    text: String,
    onCopy: () -> Unit,
    onSaveAsNote: () -> Unit,
    onSaveAsPrices: (() -> Unit)? = null,
) {
    val colors = LocalSkeuoColors.current
    val hasDetectedPrices = remember(text, onSaveAsPrices) {
        onSaveAsPrices != null && ContainerAndPriceMatcher.extractPriceEntriesFromText(text).isNotEmpty()
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Column(
            modifier = Modifier
                .widthIn(max = 310.dp)
                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 16.dp))
                .background(colors.surfaceElevated)
                .border(
                    width = 1.dp,
                    color = colors.dividerHairline,
                    shape = RoundedCornerShape(topStart = 4.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 16.dp),
                )
                .padding(horizontal = 13.dp, vertical = 9.dp),
        ) {
            Text(text = text, style = SkeuoTypography.body, color = colors.lcdDigitPrimary)
            if (text.length >= 6) {
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        modifier = Modifier.clickable { onCopy() },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(SkeuoIcons.Copy, contentDescription = null, tint = colors.labelEngraved, modifier = Modifier.size(13.dp))
                        Text(stringResource(R.string.chat_copy), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                    }
                    Row(
                        modifier = Modifier.clickable { onSaveAsNote() },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(SkeuoIcons.Note, contentDescription = null, tint = colors.cyanText, modifier = Modifier.size(13.dp))
                        Text(stringResource(R.string.chat_save_note), style = SkeuoTypography.microLabel, color = colors.cyanText)
                    }
                    if (hasDetectedPrices && onSaveAsPrices != null) {
                        Row(
                            modifier = Modifier.clickable { onSaveAsPrices() },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(SkeuoIcons.Tag, contentDescription = null, tint = colors.emeraldText, modifier = Modifier.size(13.dp))
                            Text(stringResource(R.string.chat_save_prices), style = SkeuoTypography.microLabel, color = colors.emeraldText)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolPillRow(text: String) {
    val colors = LocalSkeuoColors.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        Text(
            text = text,
            style = SkeuoTypography.microLabel,
            color = colors.amberText,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(colors.ledAmberThermal.copy(alpha = if (colors.isDark) 0.14f else 0.10f))
                .padding(horizontal = 10.dp, vertical = 3.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SystemNoticeRow(text: String) {
    val colors = LocalSkeuoColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = SkeuoTypography.microLabel,
            color = colors.labelEngraved,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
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
                    text = "SCALEMIND",
                    style = SkeuoTypography.microLabel,
                    color = colors.cyanText,
                )
                Text(
                    text = lastSnippet ?: stringResource(R.string.agent_dock_hint),
                    style = SkeuoTypography.body.copy(fontSize = 12.sp),
                    color = colors.lcdDigitPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            PttButtonHalo(
                active = isMicCapturing,
                accentColor = if (isMicCapturing) colors.accentCyan else colors.ledEmeraldActive,
                buttonSize = 40.dp,
            ) {
                SkeuoIconButton(
                    icon = SkeuoIcons.Mic,
                    contentDescription = stringResource(R.string.agent_btn_talk),
                    onClick = onToggleMic,
                    selected = isMicCapturing,
                    accentColor = if (isMicCapturing) colors.accentCyan else colors.ledEmeraldActive,
                    size = 40.dp,
                )
            }
        }
    }
}
