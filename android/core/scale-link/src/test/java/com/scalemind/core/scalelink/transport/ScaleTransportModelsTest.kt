package com.scalemind.core.scalelink.transport

import android.Manifest
import com.scalemind.core.scalelink.permissions.BluetoothPermissionHelper
import com.scalemind.core.scalelink.protocol.FilterPreset
import com.scalemind.core.scalelink.protocol.LineStreamReassembler
import com.scalemind.core.scalelink.protocol.LoadCellType
import com.scalemind.core.scalelink.protocol.ScaleCommand
import com.scalemind.core.scalelink.protocol.ScaleProtocolCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScaleTransportModelsTest {

    @Test
    fun registryNormalizesMacDeduplicatesAndUpgradesPlaceholderNames() {
        val registry = DeviceDiscoveryRegistry()
        registry.upsert(
            DiscoveredScaleDevice(
                name = "Paired Device",
                address = "aa:bb:cc:dd:ee:ff",
                isPaired = true,
                supportsClassic = true,
            ),
        )
        val merged = registry.upsert(
            DiscoveredScaleDevice(
                name = "SmartScale-Pro",
                address = "AA:BB:CC:DD:EE:FF",
                isPaired = false,
                rssi = -54,
                supportsBle = true,
                hasScaleServiceUuid = true,
            ),
        )
        assertEquals(1, merged.size)
        val dev = merged.single()
        assertEquals("AA:BB:CC:DD:EE:FF", dev.address)
        assertEquals("SmartScale-Pro", dev.name)
        assertTrue(dev.isPaired)
        assertTrue(dev.supportsClassic)
        assertTrue(dev.supportsBle)
        assertTrue(dev.hasScaleServiceUuid)
        assertTrue(dev.isExactSmartScalePro)
        assertEquals(-54, dev.rssi)
        assertEquals(TransportMode.SPP_CLASSIC, dev.recommendedMode)
    }

    @Test
    fun registryPrioritizesActiveThenSmartScaleProThenUuidThenPreferredThenPaired() {
        val registry = DeviceDiscoveryRegistry()
        registry.setPreferredAddress("11:11:11:11:11:11")
        registry.upsert(DiscoveredScaleDevice("Headset", "00:00:00:00:00:01", isPaired = true, rssi = -40))
        registry.upsert(DiscoveredScaleDevice("PreferredOther", "11:11:11:11:11:11", isPaired = false, rssi = -80))
        registry.upsert(DiscoveredScaleDevice("Unknown Device", "22:22:22:22:22:22", isPaired = false, rssi = -75, supportsBle = true, hasScaleServiceUuid = true))
        registry.upsert(DiscoveredScaleDevice("SmartScale-Pro", "33:33:33:33:33:33", isPaired = false, rssi = -68, supportsBle = true))

        val initial = registry.snapshot()
        assertEquals("33:33:33:33:33:33", initial[0].address)
        assertEquals("22:22:22:22:22:22", initial[1].address)
        assertEquals("11:11:11:11:11:11", initial[2].address)
        assertEquals("00:00:00:00:00:01", initial[3].address)

        registry.setActiveAddress("00:00:00:00:00:01")
        val withActive = registry.snapshot()
        assertEquals("00:00:00:00:00:01", withActive[0].address)
        assertEquals("33:33:33:33:33:33", withActive[1].address)
    }

    @Test
    fun recommendedModeAndSignalLevelsWorkAsExpected() {
        val unpairedBle = DiscoveredScaleDevice("SmartScale-Pro", "AA:00:00:00:00:01", isPaired = false, supportsBle = true, supportsClassic = true, rssi = -58)
        assertEquals(TransportMode.BLE_GATT, unpairedBle.recommendedMode)
        assertEquals(SignalLevel.EXCELLENT, unpairedBle.signalLevel)

        val pairedDual = unpairedBle.copy(isPaired = true, rssi = -70)
        assertEquals(TransportMode.SPP_CLASSIC, pairedDual.recommendedMode)
        assertEquals(SignalLevel.GOOD, pairedDual.signalLevel)

        val fairClassic = DiscoveredScaleDevice("SmartScale-Mini", "AA:00:00:00:00:02", isPaired = false, supportsClassic = true, rssi = -80)
        assertEquals(TransportMode.SPP_CLASSIC, fairClassic.recommendedMode)
        assertEquals(SignalLevel.FAIR, fairClassic.signalLevel)

        val weakUnknown = DiscoveredScaleDevice("Other", "AA:00:00:00:00:03", isPaired = false, rssi = -92)
        assertEquals(SignalLevel.WEAK, weakUnknown.signalLevel)
        assertEquals(SignalLevel.UNKNOWN, weakUnknown.copy(rssi = null).signalLevel)
    }

    @Test
    fun permissionHelperMatchesAndroidVersionMatrix() {
        for (api in 23..30) {
            val perms = BluetoothPermissionHelper.requiredPermissions(api)
            assertEquals(listOf(Manifest.permission.ACCESS_FINE_LOCATION), perms)
            assertTrue(BluetoothPermissionHelper.isLocationServiceRequired(api))
        }
        for (api in 31..35) {
            val perms = BluetoothPermissionHelper.requiredPermissions(api)
            assertEquals(
                listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT),
                perms,
            )
            assertFalse(BluetoothPermissionHelper.isLocationServiceRequired(api))
        }
    }

    @Test
    fun blePacketChunkerReassemblesLongLoadCellCommandAtMtu23And128() {
        val cmd = ScaleProtocolCodec.encodeCommand(
            ScaleCommand.SetLoadCellConfig(
                type = LoadCellType.PLATFORM_HEAVY,
                capacityGrams = 50_000f,
                usePresetDefaults = false,
                filterPreset = FilterPreset.PRECISION,
                readabilityGrams = 1.0f,
                aztBandGrams = 2.5f,
                zeroDeadbandGrams = 1.5f,
                thermalDriftCoeff = 0.0f,
                overloadPct = 110f,
                ratedMvPerV = 2.0f,
            ),
        )
        val payload = cmd.toByteArray(Charsets.UTF_8)

        val chunks23 = BlePacketChunker.chunk(payload, negotiatedMtu = 23)
        assertTrue(chunks23.size > 1)
        assertTrue(chunks23.all { it.size <= 20 })
        val re23 = LineStreamReassembler()
        val lines23 = chunks23.flatMap { re23.feed(it) }
        assertEquals(listOf(cmd.trimEnd('\r', '\n')), lines23)

        val chunks128 = BlePacketChunker.chunk(payload, negotiatedMtu = 128)
        assertTrue(chunks128.all { it.size <= 125 })
        val re128 = LineStreamReassembler()
        val lines128 = chunks128.flatMap { re128.feed(it) }
        assertEquals(listOf(cmd.trimEnd('\r', '\n')), lines128)
    }

    @Test
    fun reconnectBackoffFollowsBoundedExponentialCurve() {
        assertEquals(1_000L, ReconnectBackoffPolicy.delayForAttemptMs(1))
        assertEquals(2_000L, ReconnectBackoffPolicy.delayForAttemptMs(2))
        assertEquals(4_000L, ReconnectBackoffPolicy.delayForAttemptMs(3))
        assertEquals(8_000L, ReconnectBackoffPolicy.delayForAttemptMs(4))
        assertEquals(30_000L, ReconnectBackoffPolicy.delayForAttemptMs(10))
        assertEquals(30_000L, ReconnectBackoffPolicy.delayForAttemptMs(25))
    }

    @Test
    fun clearUnpairedKeepsPairedAndActiveDevices() {
        val registry = DeviceDiscoveryRegistry()
        registry.upsert(DiscoveredScaleDevice("Paired", "AA:00:00:00:00:01", isPaired = true))
        registry.upsert(DiscoveredScaleDevice("Active", "BB:00:00:00:00:02", isPaired = false))
        registry.upsert(DiscoveredScaleDevice("Stale", "CC:00:00:00:00:03", isPaired = false))
        registry.setActiveAddress("BB:00:00:00:00:02")
        val kept = registry.clearUnpaired()
        assertEquals(2, kept.size)
        assertTrue(kept.any { it.address == "AA:00:00:00:00:01" })
        assertTrue(kept.any { it.address == "BB:00:00:00:00:02" })
        assertFalse(kept.any { it.address == "CC:00:00:00:00:03" })
    }
}
