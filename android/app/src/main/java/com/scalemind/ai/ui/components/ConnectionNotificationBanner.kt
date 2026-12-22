package com.scalemind.ai.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.ai.R
import com.scalemind.core.ui.components.SkeuoIconButton
import com.scalemind.core.ui.components.SkeuoLedDot
import com.scalemind.core.ui.connection.ConnectionAlertEvent
import com.scalemind.core.ui.connection.ConnectionAlertKind
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography

/**
 * Compact Skeuomorphic Modern top-edge notification banner for scale connection events.
 * Zero RenderEffect blur, proportional across portrait/landscape, actionable 1-tap controls.
 */
@Composable
fun ConnectionNotificationBanner(
    event: ConnectionAlertEvent,
    onOpenBluetooth: () -> Unit,
    onRetryConnect: () -> Unit,
    onCancelReconnect: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (event.kind == ConnectionAlertKind.NONE) return
    val colors = LocalSkeuoColors.current

    val accentColor = when (event.kind) {
        ConnectionAlertKind.CONNECTED -> colors.ledEmeraldActive
        ConnectionAlertKind.CONNECTING -> colors.accentCyan
        ConnectionAlertKind.RECONNECTING,
        ConnectionAlertKind.STREAM_STALE,
        ConnectionAlertKind.NOT_CONNECTED,
        ConnectionAlertKind.ERROR_LOCATION -> colors.ledAmberThermal
        ConnectionAlertKind.LINK_LOST,
        ConnectionAlertKind.ERROR_BT_OFF,
        ConnectionAlertKind.ERROR_PERMISSION,
        ConnectionAlertKind.ERROR_OTHER -> colors.ledCrimsonAlert
        ConnectionAlertKind.NONE -> colors.labelEngraved
    }
    val textColor = when (event.kind) {
        ConnectionAlertKind.CONNECTED -> colors.emeraldText
        ConnectionAlertKind.CONNECTING -> colors.cyanText
        ConnectionAlertKind.RECONNECTING,
        ConnectionAlertKind.STREAM_STALE,
        ConnectionAlertKind.NOT_CONNECTED,
        ConnectionAlertKind.ERROR_LOCATION -> colors.amberText
        ConnectionAlertKind.LINK_LOST,
        ConnectionAlertKind.ERROR_BT_OFF,
        ConnectionAlertKind.ERROR_PERMISSION,
        ConnectionAlertKind.ERROR_OTHER -> colors.crimsonText
        ConnectionAlertKind.NONE -> colors.lcdDigitPrimary
    }

    val devName = event.deviceName.ifBlank { "SmartScale-Pro" }
    val modeSuffix = if (event.modeLabel.isNotBlank()) " · ${event.modeLabel}" else ""
    val title = when (event.kind) {
        ConnectionAlertKind.NOT_CONNECTED -> stringResource(R.string.conn_alert_not_connected_title)
        ConnectionAlertKind.CONNECTING -> stringResource(R.string.conn_alert_connecting_title, devName)
        ConnectionAlertKind.RECONNECTING -> stringResource(R.string.conn_alert_reconnecting_title, event.attempt, event.nextDelaySeconds)
        ConnectionAlertKind.CONNECTED -> stringResource(R.string.conn_alert_connected_title, "$devName$modeSuffix")
        ConnectionAlertKind.LINK_LOST -> stringResource(R.string.conn_alert_link_lost_title)
        ConnectionAlertKind.STREAM_STALE -> stringResource(R.string.conn_alert_stale_title)
        ConnectionAlertKind.ERROR_BT_OFF -> stringResource(R.string.bt_off_title)
        ConnectionAlertKind.ERROR_PERMISSION -> stringResource(R.string.conn_alert_perm_title)
        ConnectionAlertKind.ERROR_LOCATION -> stringResource(R.string.bt_loc_title)
        ConnectionAlertKind.ERROR_OTHER -> stringResource(R.string.conn_alert_error_title)
        ConnectionAlertKind.NONE -> ""
    }
    val subtitle = when (event.kind) {
        ConnectionAlertKind.NOT_CONNECTED -> stringResource(R.string.conn_alert_not_connected_body)
        ConnectionAlertKind.CONNECTING -> event.stageLabel.ifBlank { stringResource(R.string.bt_stage_connecting_gatt) }
        ConnectionAlertKind.RECONNECTING -> stringResource(R.string.conn_alert_reconnecting_body, devName)
        ConnectionAlertKind.CONNECTED -> stringResource(R.string.conn_alert_connected_body)
        ConnectionAlertKind.LINK_LOST -> stringResource(R.string.conn_alert_link_lost_body, devName)
        ConnectionAlertKind.STREAM_STALE -> stringResource(R.string.bt_status_stream_stale)
        ConnectionAlertKind.ERROR_BT_OFF -> stringResource(R.string.bt_off_desc)
        ConnectionAlertKind.ERROR_PERMISSION -> stringResource(R.string.bt_perm_needed)
        ConnectionAlertKind.ERROR_LOCATION -> stringResource(R.string.bt_loc_desc)
        ConnectionAlertKind.ERROR_OTHER -> event.errorCode.ifBlank { stringResource(R.string.bt_err_conn_failed) }
        ConnectionAlertKind.NONE -> ""
    }

    val actionLabel = when (event.kind) {
        ConnectionAlertKind.NOT_CONNECTED,
        ConnectionAlertKind.ERROR_BT_OFF,
        ConnectionAlertKind.ERROR_PERMISSION,
        ConnectionAlertKind.ERROR_LOCATION,
        ConnectionAlertKind.ERROR_OTHER -> stringResource(R.string.conn_alert_action_open_bt)
        ConnectionAlertKind.RECONNECTING -> stringResource(R.string.bt_action_cancel)
        ConnectionAlertKind.LINK_LOST -> stringResource(R.string.bt_action_reconnect)
        ConnectionAlertKind.STREAM_STALE -> stringResource(R.string.conn_alert_action_open_bt)
        ConnectionAlertKind.CONNECTING,
        ConnectionAlertKind.CONNECTED,
        ConnectionAlertKind.NONE -> null
    }
    val onAction: (() -> Unit)? = when (event.kind) {
        ConnectionAlertKind.NOT_CONNECTED,
        ConnectionAlertKind.ERROR_BT_OFF,
        ConnectionAlertKind.ERROR_PERMISSION,
        ConnectionAlertKind.ERROR_LOCATION,
        ConnectionAlertKind.ERROR_OTHER,
        ConnectionAlertKind.STREAM_STALE -> onOpenBluetooth
        ConnectionAlertKind.RECONNECTING -> onCancelReconnect
        ConnectionAlertKind.LINK_LOST -> onRetryConnect
        else -> null
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceElevated)
            .border(1.2.dp, accentColor.copy(alpha = 0.72f), RoundedCornerShape(12.dp))
            .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SkeuoLedDot(color = accentColor, active = true, size = 8.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = SkeuoTypography.body.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = SkeuoTypography.microLabel.copy(fontSize = 10.5.sp),
                    color = colors.labelEngraved,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) {
                Text(
                    text = actionLabel,
                    style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Bold),
                    color = textColor,
                    maxLines = 1,
                )
            }
        }
        if (event.kind != ConnectionAlertKind.CONNECTING) {
            SkeuoIconButton(
                icon = SkeuoIcons.Close,
                contentDescription = stringResource(R.string.settings_close),
                onClick = onDismiss,
                size = 28.dp,
            )
        }
    }
}
