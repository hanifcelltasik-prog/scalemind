package com.scalemind.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentErrorKind
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.LiveSessionDiagnostics
import com.scalemind.core.ai.contract.TokenUsageStats
import com.scalemind.core.ui.components.SkeuoLedDot
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import kotlinx.coroutines.delay
import java.util.Locale

private const val GEMINI_IDLE_LIMIT_SEC = 120L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GeminiLiveInfoSheet(
    agentState: AgentState,
    diagnostics: LiveSessionDiagnostics,
    tokenUsage: TokenUsageStats,
    onReconnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(diagnostics.isConnected, diagnostics.connectedAtMs) {
        while (diagnostics.isConnected && diagnostics.connectedAtMs > 0L) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.chassisBackground,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SkeuoLedDot(
                    color = if (diagnostics.isConnected) colors.ledEmeraldActive else colors.ledAmberThermal,
                    active = diagnostics.isConnected,
                    size = 10.dp,
                )
                Text(
                    text = stringResource(R.string.ai_live_info_title),
                    style = SkeuoTypography.cardTitle,
                    color = colors.lcdDigitPrimary,
                )
            }

            SkeuoSectionCard {
                InfoRow(
                    stringResource(R.string.ai_live_lbl_status),
                    agentState.name,
                    if (diagnostics.isConnected) colors.emeraldText else colors.amberText,
                )
                InfoRow(
                    stringResource(R.string.ai_live_lbl_uptime),
                    if (diagnostics.isConnected && diagnostics.connectedAtMs > 0L) {
                        formatDurationMmSs(((nowMs - diagnostics.connectedAtMs) / 1000L).coerceAtLeast(0L))
                    } else {
                        "--:--"
                    },
                )
                InfoRow(stringResource(R.string.ai_live_lbl_model), diagnostics.model.ifBlank { "-" })
                if (diagnostics.backendType == AgentBackendType.GEMINI_LIVE) {
                    InfoRow(stringResource(R.string.ai_live_lbl_voice), diagnostics.voiceName.ifBlank { "-" })
                }
                InfoRow(
                    stringResource(R.string.ai_live_lbl_cred),
                    when (diagnostics.credentialMode) {
                        "EPHEMERAL" -> stringResource(R.string.ai_live_cred_eph)
                        "AI_STUDIO_KEY" -> stringResource(R.string.ai_live_cred_key)
                        "PROVIDER_KEY" -> stringResource(R.string.ai_live_cred_provider)
                        else -> stringResource(R.string.ai_live_cred_local)
                    },
                )
                InfoRow(
                    stringResource(R.string.ai_live_lbl_latency),
                    if (diagnostics.lastLatencyMs > 0L) "${diagnostics.lastLatencyMs} ms" else "-",
                    colors.cyanText,
                )
                InfoRow(
                    stringResource(R.string.ai_live_lbl_turns),
                    "${diagnostics.turnCount} / ${diagnostics.toolCallCount}",
                )
                InfoRow(
                    stringResource(R.string.ai_live_lbl_scope),
                    "${diagnostics.activeToolCount} / ${diagnostics.totalToolCount}",
                )
                if (diagnostics.backendType == AgentBackendType.GEMINI_LIVE) {
                    InfoRow(
                        stringResource(R.string.ai_live_lbl_audio),
                        stringResource(R.string.ai_live_audio_fmt, if (diagnostics.hasHardwareAec) "ON" else "OFF"),
                    )
                    val idleRemaining = if (diagnostics.isConnected && diagnostics.lastActivityAtMs > 0L) {
                        val elapsed = ((nowMs - diagnostics.lastActivityAtMs) / 1000L).coerceAtLeast(0L)
                        (GEMINI_IDLE_LIMIT_SEC - elapsed).coerceAtLeast(0L)
                    } else {
                        null
                    }
                    InfoRow(
                        stringResource(R.string.ai_live_lbl_idle),
                        idleRemaining?.let { formatDurationMmSs(it) } ?: "-",
                        if (idleRemaining != null && idleRemaining < 30L) colors.amberText else colors.lcdDigitPrimary,
                    )
                    if (!diagnostics.goAwayTimeLeft.isNullOrBlank()) {
                        InfoRow(
                            stringResource(R.string.ai_live_lbl_goaway),
                            stringResource(R.string.ai_live_goaway_fmt, diagnostics.goAwayTimeLeft!!),
                            colors.amberText,
                        )
                    }
                }
                InfoRow(
                    stringResource(R.string.ai_status_title),
                    stringResource(
                        R.string.ai_status_usage,
                        tokenUsage.requestCount,
                        tokenUsage.totalTokens,
                        tokenUsage.offlineSavedCount,
                    ),
                    colors.cyanText,
                )
                if (diagnostics.lastErrorKind != AgentErrorKind.NONE && !diagnostics.lastErrorHint.isNullOrBlank()) {
                    InfoRow(
                        stringResource(R.string.ai_live_lbl_hint),
                        diagnostics.lastErrorHint!!,
                        colors.crimsonText,
                    )
                }
            }

            if (diagnostics.backendType == AgentBackendType.GEMINI_LIVE) {
                Text(
                    text = stringResource(R.string.ai_live_idle_warn),
                    style = SkeuoTypography.microLabel,
                    color = colors.labelEngraved,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SkeuoTactileButton(
                    label = stringResource(R.string.ai_live_close),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    height = 40.dp,
                )
                SkeuoTactileButton(
                    label = stringResource(R.string.ai_live_reconnect),
                    icon = SkeuoIcons.Reset,
                    accentColor = colors.ledEmeraldActive,
                    selected = true,
                    onClick = {
                        onReconnect()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    height = 40.dp,
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = LocalSkeuoColors.current.lcdDigitPrimary,
) {
    val colors = LocalSkeuoColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = SkeuoTypography.microLabel,
            color = colors.labelEngraved,
        )
        Text(
            text = value,
            style = SkeuoTypography.body.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            color = valueColor,
        )
    }
}

internal fun formatDurationMmSs(totalSeconds: Long): String {
    val mins = totalSeconds / 60L
    val secs = totalSeconds % 60L
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}
