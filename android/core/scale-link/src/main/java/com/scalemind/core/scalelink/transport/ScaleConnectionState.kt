package com.scalemind.core.scalelink.transport

import kotlin.math.min

sealed interface ScaleConnectionState {
    data object Disconnected : ScaleConnectionState
    data class Connecting(
        val address: String,
        val mode: TransportMode,
        val stage: ConnectionStage = when (mode) {
            TransportMode.SPP_CLASSIC -> ConnectionStage.OPENING_SOCKET
            TransportMode.BLE_GATT -> ConnectionStage.CONNECTING_GATT
        },
        val deviceName: String? = null,
    ) : ScaleConnectionState

    data class Connected(
        val deviceName: String,
        val address: String,
        val mode: TransportMode,
        val mtu: Int? = null,
    ) : ScaleConnectionState

    data class Reconnecting(
        val attempt: Int,
        val nextDelayMs: Long,
        val address: String? = null,
        val mode: TransportMode? = null,
        val deviceName: String? = null,
    ) : ScaleConnectionState

    data class Error(
        val reason: ScaleErrorReason,
        val detail: String? = null,
    ) : ScaleConnectionState {
        val message: String get() = detail ?: reason.name
    }
}

enum class ConnectionStage {
    OPENING_SOCKET,
    CONNECTING_GATT,
    NEGOTIATING_MTU,
    DISCOVERING_SERVICES,
    ENABLING_NOTIFICATIONS,
}

enum class ScaleErrorReason {
    BT_UNAVAILABLE,
    BT_DISABLED,
    PERMISSION_DENIED,
    LOCATION_DISABLED,
    INVALID_ADDRESS,
    SERVICE_NOT_FOUND,
    SCAN_THROTTLED,
    SCAN_FAILED,
    CONNECTION_LOST,
    CONNECT_FAILED,
}

enum class TransportMode {
    SPP_CLASSIC,
    BLE_GATT,
}

data class LastConnectedScale(
    val address: String,
    val name: String,
    val mode: TransportMode,
)

data class LinkDiagnostics(
    val negotiatedMtu: Int? = null,
    val packetsPerSecond: Int = 0,
    val lastFrameAtMs: Long = 0L,
    val isStreamStale: Boolean = false,
    val droppedFrames: Long = 0L,
)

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

/**
 * Pure-Kotlin BLE ATT payload chunker ensuring outgoing commands fit inside negotiated MTU - 3 bytes
 * (defaulting to the guaranteed 20-byte ATT minimum when MTU is 23 or unknown).
 */
object BlePacketChunker {
    const val DEFAULT_ATT_MTU = 23
    const val ATT_HEADER_BYTES = 3

    fun maxPayloadBytes(negotiatedMtu: Int): Int =
        (negotiatedMtu.coerceAtLeast(DEFAULT_ATT_MTU) - ATT_HEADER_BYTES).coerceAtLeast(20)

    fun chunk(payload: ByteArray, negotiatedMtu: Int): List<ByteArray> {
        if (payload.isEmpty()) return emptyList()
        val maxChunk = maxPayloadBytes(negotiatedMtu)
        if (payload.size <= maxChunk) return listOf(payload)
        val chunks = ArrayList<ByteArray>((payload.size + maxChunk - 1) / maxChunk)
        var offset = 0
        while (offset < payload.size) {
            val end = min(offset + maxChunk, payload.size)
            chunks.add(payload.copyOfRange(offset, end))
            offset = end
        }
        return chunks
    }
}
