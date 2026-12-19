package com.scalemind.core.scalelink.transport

import kotlin.math.min

sealed interface ScaleConnectionState {
    data object Disconnected : ScaleConnectionState
    data class Connecting(val address: String, val mode: TransportMode) : ScaleConnectionState
    data class Connected(val deviceName: String, val address: String, val mode: TransportMode) : ScaleConnectionState
    data class Reconnecting(val attempt: Int, val nextDelayMs: Long) : ScaleConnectionState
    data class Error(val message: String) : ScaleConnectionState
}

enum class TransportMode {
    SPP_CLASSIC,
    BLE_GATT,
    SIMULATED,
}

object ReconnectBackoffPolicy {
    fun delayForAttemptMs(
        attempt: Int,
        initialMs: Long = 1_000L,
        maxMs: Long = 30_000L,
    ): Long {
        if (attempt <= 1) return initialMs
        val shift = min(attempt - 1, 10)
        val raw = initialMs shl shift
        return min(raw, maxMs)
    }
}
