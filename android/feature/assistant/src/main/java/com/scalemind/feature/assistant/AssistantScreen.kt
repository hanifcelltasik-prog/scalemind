package com.scalemind.feature.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography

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
    onToggleMic: () -> Unit,
    onAbort: () -> Unit,
    onSendText: (String) -> Unit,
    onResolveConfirmation: (Boolean) -> Unit,
    onReconnectBackend: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    var inputText by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(transcript.size) {
        if (transcript.isNotEmpty()) {
            listState.animateScrollToItem(transcript.lastIndex)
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
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AgentAvatarLcd(
            state = state,
            emotion = emotion,
            audioLevel = audioLevel,
            statusText = stateLabel,
            backendLabel = backendLabel,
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

        // Transcript feed
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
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
                        Text(
                            text = entry.role.name,
                            style = SkeuoTypography.microLabel,
                            color = colors.labelEngraved,
                        )
                        Text(
                            text = entry.text,
                            style = SkeuoTypography.body,
                            color = colors.lcdDigitPrimary,
                        )
                    }
                }
            }
        }

        // Quick command chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                stringResource(R.string.quick_tare) to "tare",
                stringResource(R.string.quick_weight) to stringResource(R.string.quick_weight_cmd),
                stringResource(R.string.quick_temp) to stringResource(R.string.quick_temp_cmd),
            ).forEach { (label, cmd) ->
                SkeuoTactileButton(
                    label = label,
                    onClick = { onSendText(cmd) },
                    modifier = Modifier.weight(1f),
                    height = 34.dp,
                )
            }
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
                    }
                },
                accentColor = colors.accentCyan,
                height = 50.dp,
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
                height = 48.dp,
            )
            SkeuoTactileButton(
                label = stringResource(R.string.agent_btn_stop),
                onClick = onAbort,
                accentColor = colors.ledCrimsonAlert,
                height = 48.dp,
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
