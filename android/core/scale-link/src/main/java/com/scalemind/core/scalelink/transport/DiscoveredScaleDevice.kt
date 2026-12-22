package com.scalemind.core.scalelink.transport

import java.util.Locale

enum class SignalLevel {
    EXCELLENT,
    GOOD,
    FAIR,
    WEAK,
    UNKNOWN,
}

data class DiscoveredScaleDevice(
    val name: String,
    val address: String,
    val isPaired: Boolean,
    val rssi: Int? = null,
    val supportsBle: Boolean = false,
    val supportsClassic: Boolean = false,
    val hasScaleServiceUuid: Boolean = false,
    val lastSeenMs: Long = 0L,
) {
    val isExactSmartScalePro: Boolean
        get() = name.equals(TARGET_HARDWARE_NAME, ignoreCase = true) ||
            name.equals(LEGACY_HARDWARE_NAME, ignoreCase = true)

    val isSmartScaleCandidate: Boolean
        get() = isExactSmartScalePro ||
            hasScaleServiceUuid ||
            name.contains("SamHL32D", ignoreCase = true) ||
            name.contains("SmartScale", ignoreCase = true)

    val signalLevel: SignalLevel
        get() = when {
            rssi == null -> SignalLevel.UNKNOWN
            rssi >= -60 -> SignalLevel.EXCELLENT
            rssi >= -72 -> SignalLevel.GOOD
            rssi >= -84 -> SignalLevel.FAIR
            else -> SignalLevel.WEAK
        }

    /**
     * Picks the most reliable transport automatically:
     * - Paired Classic/Dual hardware -> SPP_CLASSIC (stable, zero MTU fragmentation, low latency)
     * - Unpaired BLE hardware -> BLE_GATT (fast connect without Android pairing dialog)
     * - Single-mode hardware -> its supported transport
     */
    val recommendedMode: TransportMode
        get() = when {
            isPaired && supportsClassic -> TransportMode.SPP_CLASSIC
            supportsBle -> TransportMode.BLE_GATT
            supportsClassic -> TransportMode.SPP_CLASSIC
            else -> TransportMode.BLE_GATT
        }

    companion object {
        const val TARGET_HARDWARE_NAME = "Scale-SamHL32D"
        const val LEGACY_HARDWARE_NAME = "SmartScale-Pro"
    }
}

/**
 * Pure-Kotlin registry that merges paired + Classic + BLE discoveries,
 * deduplicates by normalized uppercase MAC address, and prioritizes active/last scale,
 * SmartScale-Pro exact matches, BLE service UUID matches, paired devices, and strongest RSSI.
 */
class DeviceDiscoveryRegistry {
    private val map = LinkedHashMap<String, DiscoveredScaleDevice>()
    private var preferredAddress: String? = null
    private var activeAddress: String? = null

    @Synchronized
    fun setPreferredAddress(address: String?) {
        preferredAddress = address?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.US)
    }

    @Synchronized
    fun setActiveAddress(address: String?) {
        activeAddress = address?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.US)
    }

    @Synchronized
    fun clearUnpaired(): List<DiscoveredScaleDevice> {
        val keep = map.values.filter { it.isPaired || it.address == activeAddress }
        map.clear()
        keep.forEach { map[it.address] = it }
        return snapshotLocked()
    }

    @Synchronized
    fun updateBondState(address: String, isPaired: Boolean): List<DiscoveredScaleDevice> {
        val norm = normalizeMac(address) ?: return snapshotLocked()
        val prev = map[norm] ?: return snapshotLocked()
        map[norm] = prev.copy(isPaired = isPaired)
        return snapshotLocked()
    }

    @Synchronized
    fun upsert(device: DiscoveredScaleDevice): List<DiscoveredScaleDevice> {
        val normAddress = normalizeMac(device.address) ?: return snapshotLocked()
        val cleanIncoming = device.copy(address = normAddress)
        val prev = map[normAddress]
        val merged = if (prev == null) {
            cleanIncoming
        } else {
            DiscoveredScaleDevice(
                name = mergeDeviceName(prev.name, cleanIncoming.name),
                address = normAddress,
                isPaired = prev.isPaired || cleanIncoming.isPaired,
                rssi = cleanIncoming.rssi ?: prev.rssi,
                supportsBle = prev.supportsBle || cleanIncoming.supportsBle,
                supportsClassic = prev.supportsClassic || cleanIncoming.supportsClassic,
                hasScaleServiceUuid = prev.hasScaleServiceUuid || cleanIncoming.hasScaleServiceUuid,
                lastSeenMs = maxOf(prev.lastSeenMs, cleanIncoming.lastSeenMs),
            )
        }
        map[normAddress] = merged
        return snapshotLocked()
    }

    @Synchronized
    fun snapshot(): List<DiscoveredScaleDevice> = snapshotLocked()

    private fun snapshotLocked(): List<DiscoveredScaleDevice> =
        map.values.sortedWith(
            compareByDescending<DiscoveredScaleDevice> { it.address == activeAddress }
                .thenByDescending { it.isExactSmartScalePro }
                .thenByDescending { it.isSmartScaleCandidate }
                .thenByDescending { it.address == preferredAddress }
                .thenByDescending { it.isPaired }
                .thenByDescending { it.rssi ?: Int.MIN_VALUE }
                .thenBy { it.name.lowercase(Locale.US) },
        )

    private fun isPlaceholderName(name: String): Boolean {
        val trimmed = name.trim()
        return trimmed.isEmpty() ||
            trimmed.equals("Unknown Device", ignoreCase = true) ||
            trimmed.equals("Paired Device", ignoreCase = true)
    }

    private fun mergeDeviceName(prev: String, incoming: String): String = when {
        !isPlaceholderName(incoming) -> incoming.trim()
        !isPlaceholderName(prev) -> prev.trim()
        incoming.isNotBlank() -> incoming.trim()
        else -> prev.trim().ifBlank { "Unknown Device" }
    }

    companion object {
        fun normalizeMac(address: String?): String? {
            val cleaned = address?.trim()?.uppercase(Locale.US) ?: return null
            return cleaned.takeIf { it.isNotEmpty() }
        }
    }
}
