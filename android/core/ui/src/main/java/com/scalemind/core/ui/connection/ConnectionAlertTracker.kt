package com.scalemind.core.ui.connection

enum class ConnectionAlertKind {
    NONE,
    NOT_CONNECTED,
    CONNECTING,
    RECONNECTING,
    CONNECTED,
    LINK_LOST,
    STREAM_STALE,
    ERROR_BT_OFF,
    ERROR_PERMISSION,
    ERROR_LOCATION,
    ERROR_OTHER,
}

enum class ConnectionSnapshotStatus {
    DISCONNECTED,
    CONNECTING,
    RECONNECTING,
    CONNECTED,
    ERROR,
}

data class ConnectionSnapshot(
    val status: ConnectionSnapshotStatus,
    val deviceName: String = "",
    val modeLabel: String = "",
    val stageLabel: String = "",
    val attempt: Int = 0,
    val nextDelaySeconds: Int = 0,
    val isStreamStale: Boolean = false,
    val errorCode: String = "",
)

data class ConnectionAlertEvent(
    val kind: ConnectionAlertKind,
    val deviceName: String = "",
    val modeLabel: String = "",
    val stageLabel: String = "",
    val attempt: Int = 0,
    val nextDelaySeconds: Int = 0,
    val errorCode: String = "",
    val autoDismissMs: Long? = null,
    val shouldBeepConnected: Boolean = false,
    val shouldBeepLinkLost: Boolean = false,
    val shouldBeepStale: Boolean = false,
    val shouldSpeak: Boolean = false,
)

/**
 * Pure-Kotlin state machine translating raw Bluetooth connection transitions into smart,
 * cooldown-protected alerts with zero spam across all scale scenarios.
 */
class ConnectionAlertTracker {
    private var lastStatus: ConnectionSnapshotStatus? = null
    private var lastStale: Boolean = false
    private var lastErrorCode: String = ""
    private var lastDeviceName: String = ""
    private var lastLinkLostMs: Long = -60_000L
    private var lastStaleAlertMs: Long = -60_000L
    private var lastConnectedAlertMs: Long = -60_000L
    private var manualDisconnectPending: Boolean = false

    fun markManualDisconnect() {
        manualDisconnectPending = true
    }

    fun reset() {
        lastStatus = null
        lastStale = false
        lastErrorCode = ""
        lastDeviceName = ""
        lastLinkLostMs = -60_000L
        lastStaleAlertMs = -60_000L
        lastConnectedAlertMs = -60_000L
        manualDisconnectPending = false
    }

    fun onSnapshot(
        snapshot: ConnectionSnapshot,
        nowMs: Long,
    ): ConnectionAlertEvent? {
        val prevStatus = lastStatus
        val prevStale = lastStale
        val prevError = lastErrorCode
        val prevDevice = lastDeviceName

        lastStatus = snapshot.status
        lastStale = snapshot.isStreamStale
        lastErrorCode = snapshot.errorCode
        if (snapshot.deviceName.isNotBlank()) {
            lastDeviceName = snapshot.deviceName
        }

        // First observation on app startup: stay quiet unless there is an explicit error
        if (prevStatus == null) {
            return when (snapshot.status) {
                ConnectionSnapshotStatus.ERROR -> buildErrorEvent(snapshot)
                ConnectionSnapshotStatus.CONNECTED -> null
                ConnectionSnapshotStatus.CONNECTING -> ConnectionAlertEvent(
                    kind = ConnectionAlertKind.CONNECTING,
                    deviceName = snapshot.deviceName,
                    modeLabel = snapshot.modeLabel,
                    stageLabel = snapshot.stageLabel,
                )
                ConnectionSnapshotStatus.RECONNECTING -> ConnectionAlertEvent(
                    kind = ConnectionAlertKind.RECONNECTING,
                    deviceName = snapshot.deviceName.ifBlank { prevDevice },
                    modeLabel = snapshot.modeLabel,
                    attempt = snapshot.attempt,
                    nextDelaySeconds = snapshot.nextDelaySeconds,
                )
                ConnectionSnapshotStatus.DISCONNECTED -> null
            }
        }

        // Connected transition (or recovered from stale stream)
        if (snapshot.status == ConnectionSnapshotStatus.CONNECTED) {
            manualDisconnectPending = false
            if (prevStatus != ConnectionSnapshotStatus.CONNECTED) {
                val beepAllowed = nowMs - lastConnectedAlertMs >= CONNECTED_COOLDOWN_MS
                if (beepAllowed) lastConnectedAlertMs = nowMs
                return ConnectionAlertEvent(
                    kind = ConnectionAlertKind.CONNECTED,
                    deviceName = snapshot.deviceName.ifBlank { lastDeviceName },
                    modeLabel = snapshot.modeLabel,
                    autoDismissMs = CONNECTED_AUTO_DISMISS_MS,
                    shouldBeepConnected = beepAllowed,
                    shouldSpeak = beepAllowed,
                )
            }
            if (snapshot.isStreamStale && !prevStale) {
                val beepAllowed = nowMs - lastStaleAlertMs >= STALE_COOLDOWN_MS
                if (beepAllowed) lastStaleAlertMs = nowMs
                return ConnectionAlertEvent(
                    kind = ConnectionAlertKind.STREAM_STALE,
                    deviceName = snapshot.deviceName.ifBlank { lastDeviceName },
                    modeLabel = snapshot.modeLabel,
                    shouldBeepStale = beepAllowed,
                )
            }
            if (!snapshot.isStreamStale && prevStale) {
                // Silent recovery when packets resume
                return ConnectionAlertEvent(kind = ConnectionAlertKind.NONE)
            }
            return null
        }

        // Connecting stage updates
        if (snapshot.status == ConnectionSnapshotStatus.CONNECTING) {
            return ConnectionAlertEvent(
                kind = ConnectionAlertKind.CONNECTING,
                deviceName = snapshot.deviceName.ifBlank { lastDeviceName },
                modeLabel = snapshot.modeLabel,
                stageLabel = snapshot.stageLabel,
            )
        }

        // Reconnecting (unexpected drop while retrying)
        if (snapshot.status == ConnectionSnapshotStatus.RECONNECTING) {
            val droppedNow = prevStatus == ConnectionSnapshotStatus.CONNECTED
            val beepLost = droppedNow && nowMs - lastLinkLostMs >= LINK_LOST_COOLDOWN_MS
            if (beepLost) lastLinkLostMs = nowMs
            return ConnectionAlertEvent(
                kind = ConnectionAlertKind.RECONNECTING,
                deviceName = snapshot.deviceName.ifBlank { lastDeviceName },
                modeLabel = snapshot.modeLabel,
                attempt = snapshot.attempt,
                nextDelaySeconds = snapshot.nextDelaySeconds,
                shouldBeepLinkLost = beepLost,
                shouldSpeak = beepLost,
            )
        }

        // Error states
        if (snapshot.status == ConnectionSnapshotStatus.ERROR) {
            if (prevStatus == ConnectionSnapshotStatus.ERROR && prevError == snapshot.errorCode) {
                return null
            }
            val wasConnected = prevStatus == ConnectionSnapshotStatus.CONNECTED
            val isLinkLost = snapshot.errorCode == "CONNECTION_LOST" || wasConnected
            val beepLost = isLinkLost && nowMs - lastLinkLostMs >= LINK_LOST_COOLDOWN_MS
            if (beepLost) lastLinkLostMs = nowMs
            return if (snapshot.errorCode == "CONNECTION_LOST") {
                ConnectionAlertEvent(
                    kind = ConnectionAlertKind.LINK_LOST,
                    deviceName = lastDeviceName,
                    errorCode = snapshot.errorCode,
                    shouldBeepLinkLost = beepLost,
                    shouldSpeak = beepLost,
                )
            } else {
                buildErrorEvent(snapshot).copy(
                    shouldBeepLinkLost = beepLost,
                    shouldSpeak = beepLost,
                )
            }
        }

        // Disconnected
        if (snapshot.status == ConnectionSnapshotStatus.DISCONNECTED) {
            if (prevStatus == ConnectionSnapshotStatus.CONNECTED || prevStatus == ConnectionSnapshotStatus.RECONNECTING) {
                if (manualDisconnectPending) {
                    manualDisconnectPending = false
                    return ConnectionAlertEvent(kind = ConnectionAlertKind.NONE)
                }
                val beepAllowed = nowMs - lastLinkLostMs >= LINK_LOST_COOLDOWN_MS
                if (beepAllowed) lastLinkLostMs = nowMs
                return ConnectionAlertEvent(
                    kind = ConnectionAlertKind.LINK_LOST,
                    deviceName = lastDeviceName,
                    shouldBeepLinkLost = beepAllowed,
                    shouldSpeak = beepAllowed,
                )
            }
            return null
        }

        return null
    }

    private fun buildErrorEvent(snapshot: ConnectionSnapshot): ConnectionAlertEvent {
        val kind = when (snapshot.errorCode) {
            "BT_DISABLED" -> ConnectionAlertKind.ERROR_BT_OFF
            "PERMISSION_DENIED" -> ConnectionAlertKind.ERROR_PERMISSION
            "LOCATION_DISABLED" -> ConnectionAlertKind.ERROR_LOCATION
            "CONNECTION_LOST" -> ConnectionAlertKind.LINK_LOST
            else -> ConnectionAlertKind.ERROR_OTHER
        }
        return ConnectionAlertEvent(
            kind = kind,
            deviceName = snapshot.deviceName.ifBlank { lastDeviceName },
            errorCode = snapshot.errorCode,
        )
    }

    companion object {
        const val CONNECTED_AUTO_DISMISS_MS = 3_500L
        const val CONNECTED_COOLDOWN_MS = 2_000L
        const val LINK_LOST_COOLDOWN_MS = 3_000L
        const val STALE_COOLDOWN_MS = 15_000L
    }
}
