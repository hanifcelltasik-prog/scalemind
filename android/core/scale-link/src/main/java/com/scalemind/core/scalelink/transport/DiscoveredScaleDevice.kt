package com.scalemind.core.scalelink.transport

data class DiscoveredScaleDevice(
    val name: String,
    val address: String,
    val isPaired: Boolean,
    val rssi: Int? = null,
    val supportsBle: Boolean = false,
    val supportsClassic: Boolean = false,
)

/**
 * Pure-Kotlin registry that merges paired + Classic + BLE discoveries,
 * deduplicates by MAC address, and prioritizes SmartScale* and paired devices.
 */
class DeviceDiscoveryRegistry {
    private val map = LinkedHashMap<String, DiscoveredScaleDevice>()

    @Synchronized
    fun clearUnpaired() {
        val paired = map.values.filter { it.isPaired }
        map.clear()
        paired.forEach { map[it.address] = it }
    }

    @Synchronized
    fun upsert(device: DiscoveredScaleDevice): List<DiscoveredScaleDevice> {
        val prev = map[device.address]
        val merged = if (prev == null) {
            device
        } else {
            DiscoveredScaleDevice(
                name = if (device.name != "Unknown Device" && device.name.isNotBlank()) device.name else prev.name,
                address = device.address,
                isPaired = prev.isPaired || device.isPaired,
                rssi = device.rssi ?: prev.rssi,
                supportsBle = prev.supportsBle || device.supportsBle,
                supportsClassic = prev.supportsClassic || device.supportsClassic,
            )
        }
        map[device.address] = merged
        return snapshotLocked()
    }

    @Synchronized
    fun snapshot(): List<DiscoveredScaleDevice> = snapshotLocked()

    private fun snapshotLocked(): List<DiscoveredScaleDevice> =
        map.values.sortedWith(
            compareByDescending<DiscoveredScaleDevice> { it.name.contains("SmartScale", ignoreCase = true) }
                .thenByDescending { it.isPaired }
                .thenByDescending { it.rssi ?: Int.MIN_VALUE }
                .thenBy { it.name }
        )
}
