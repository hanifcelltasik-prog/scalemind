package com.scalemind.core.scalelink.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScaleProtocolCodecTest {
    @Test
    fun parsesValidTelemetryFrameWithTemperature() {
        val raw = "{\"w\":125.42,\"t\":92.5,\"st\":1,\"ts\":171052300,\"cs\":\"58\"}"
        val result = ScaleProtocolCodec.parsePacket(raw)
        assertTrue(result.isSuccess)
        val packet = result.getOrThrow() as ScalePacket.Telemetry
        assertEquals(125.42f, packet.frame.weightGrams, 0.001f)
        assertEquals(92.5f, packet.frame.temperatureCelsius!!, 0.001f)
        assertTrue(packet.frame.isStable)
        assertEquals(171052300L, packet.frame.timestampMs)
    }

    @Test
    fun parsesTelemetryFrameWithNullTemperature() {
        val prefix = "{\"w\":42.10,\"t\":null,\"st\":0,\"ts\":5000"
        val cs = ScaleProtocolCodec.computeXorChecksum(prefix)
        val raw = "$prefix,\"cs\":\"$cs\"}"
        val packet = ScaleProtocolCodec.parsePacket(raw).getOrThrow() as ScalePacket.Telemetry
        assertEquals(42.10f, packet.frame.weightGrams, 0.001f)
        assertNull(packet.frame.temperatureCelsius)
    }

    @Test
    fun rejectsCorruptedChecksum() {
        val raw = "{\"w\":125.42,\"t\":92.5,\"st\":1,\"ts\":171052300,\"cs\":\"FF\"}"
        assertTrue(ScaleProtocolCodec.parsePacket(raw).isFailure)
    }

    @Test
    fun encodesCommandsWithCrlf() {
        assertEquals("{\"cmd\":\"TARE\"}\r\n", ScaleProtocolCodec.encodeCommand(ScaleCommand.Tare))
        assertEquals("{\"cmd\":\"CAL_ZERO\"}\r\n", ScaleProtocolCodec.encodeCommand(ScaleCommand.CalibrateZero))
        assertEquals("{\"cmd\":\"CAL\",\"val\":500.00}\r\n", ScaleProtocolCodec.encodeCommand(ScaleCommand.Calibrate(500f)))
        assertEquals("{\"cmd\":\"SYS_INFO\"}\r\n", ScaleProtocolCodec.encodeCommand(ScaleCommand.SysInfo))
        assertEquals("{\"cmd\":\"PING\"}\r\n", ScaleProtocolCodec.encodeCommand(ScaleCommand.Ping))
        assertEquals("{\"cmd\":\"STREAM_RATE\",\"hz\":5}\r\n", ScaleProtocolCodec.encodeCommand(ScaleCommand.StreamRate(5)))
        assertEquals("{\"cmd\":\"STREAM_RATE\",\"hz\":10}\r\n", ScaleProtocolCodec.encodeCommand(ScaleCommand.StreamRate(10)))
        assertEquals("{\"cmd\":\"STREAM_RATE\",\"hz\":20}\r\n", ScaleProtocolCodec.encodeCommand(ScaleCommand.StreamRate(99)))
        assertEquals(
            "{\"cmd\":\"LED_PULSE\",\"target\":\"BT\",\"mode\":\"LISTEN\"}\r\n",
            ScaleProtocolCodec.encodeCommand(ScaleCommand.LedPulse(LedTarget.BT, LedPulseMode.LISTEN)),
        )
        assertEquals(
            "{\"cmd\":\"LED_PULSE\",\"target\":\"TEMP\",\"mode\":\"ALERT\"}\r\n",
            ScaleProtocolCodec.encodeCommand(ScaleCommand.LedPulse(LedTarget.TEMP, LedPulseMode.ALERT)),
        )
    }

    @Test
    fun parsesV11PingAndSysInfoAckFields() {
        val pingPrefix = "{\"ack\":\"PING\",\"ok\":true,\"uptime_s\":42,\"rate_hz\":10,\"heap_free\":184320,\"ts\":42000"
        val pingCs = ScaleProtocolCodec.computeXorChecksum(pingPrefix)
        val pingAck = (ScaleProtocolCodec.parsePacket("$pingPrefix,\"cs\":\"$pingCs\"}").getOrThrow() as ScalePacket.Ack).ack
        assertEquals("PING", pingAck.command)
        assertTrue(pingAck.ok)
        assertEquals(42L, pingAck.uptimeSeconds)
        assertEquals(10, pingAck.rateHz)
        assertEquals(184320L, pingAck.heapFreeBytes)

        val sysPrefix = "{\"ack\":\"SYS_INFO\",\"ok\":true,\"fw\":\"1.1.0\",\"cal\":true,\"hx711\":true,\"temp_ok\":false,\"rate_hz\":20,\"heap_free\":180000,\"raw\":1234,\"scale\":421.35,\"t_off\":0.00,\"part\":\"ota_0\",\"ts\":50000"
        val sysCs = ScaleProtocolCodec.computeXorChecksum(sysPrefix)
        val sysAck = (ScaleProtocolCodec.parsePacket("$sysPrefix,\"cs\":\"$sysCs\"}").getOrThrow() as ScalePacket.Ack).ack
        assertEquals("SYS_INFO", sysAck.command)
        assertEquals("1.1.0", sysAck.firmwareVersion)
        assertEquals(true, sysAck.hx711Ready)
        assertEquals(false, sysAck.tempOk)
        assertEquals(20, sysAck.rateHz)
        assertEquals(180000L, sysAck.heapFreeBytes)
        assertEquals(1234L, sysAck.rawAdc)
    }

    @Test
    fun reassemblesFragmentedBleLines() {
        val reassembler = LineStreamReassembler()
        val full = "{\"w\":10.00,\"t\":null,\"st\":1,\"ts\":1,\"cs\":\"00\"}\r\n"
        val p1 = reassembler.feed(full.substring(0, 15).toByteArray())
        val p2 = reassembler.feed(full.substring(15, 32).toByteArray())
        val p3 = reassembler.feed(full.substring(32).toByteArray())
        assertTrue(p1.isEmpty())
        assertTrue(p2.isEmpty())
        assertEquals(listOf(full.trimEnd('\r', '\n')), p3)
    }

    @Test
    fun encodesAndParsesV12CalStatusAndSetLoadCell() {
        assertEquals("{\"cmd\":\"CAL_STATUS\"}\r\n", ScaleProtocolCodec.encodeCommand(ScaleCommand.CalStatus))
        val setCmd = ScaleProtocolCodec.encodeCommand(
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
        assertTrue(setCmd.contains("\"cmd\":\"SET_LOADCELL\""))
        assertTrue(setCmd.contains("\"type\":2"))
        assertTrue(setCmd.contains("\"cap_g\":50000.0"))
        assertTrue(setCmd.contains("\"flt\":2"))
        assertTrue(setCmd.endsWith("\r\n"))

        val prefix = "{\"ack\":\"CAL_STATUS\",\"ok\":true,\"nvs\":\"MIGRATED_V2\",\"cal_flags\":7,\"cal_cnt\":4," +
            "\"zero\":-25000,\"scale\":421.3520,\"t_ref\":26.5,\"t_off\":-0.25,\"k_temp\":0.0000," +
            "\"cap_g\":5000,\"res_g\":0.020,\"lc_type\":1,\"flt\":0,\"azt_g\":0.080,\"dz_g\":0.050," +
            "\"ovl_pct\":105,\"mv_v\":1.00,\"ref_g\":500.0,\"sps\":80.0,\"rms_g\":0.004,\"p2p\":18," +
            "\"raw\":-24998,\"hx711\":true,\"temp_ok\":true,\"ovl\":false,\"sat\":false,\"ts\":99999"
        val cs = ScaleProtocolCodec.computeXorChecksum(prefix)
        val ack = (ScaleProtocolCodec.parsePacket("$prefix,\"cs\":\"$cs\"}").getOrThrow() as ScalePacket.Ack).ack
        assertEquals("CAL_STATUS", ack.command)
        assertEquals("MIGRATED_V2", ack.nvsStatus)
        assertEquals(7, ack.calFlags)
        assertEquals(4, ack.calCount)
        assertEquals(-25000L, ack.zeroOffset)
        assertEquals(421.3520f, ack.scaleFactor!!, 0.0005f)
        assertEquals(5000f, ack.capacityGrams!!, 0.1f)
        assertEquals(80.0f, ack.spsHz!!, 0.1f)
        assertEquals(0.004f, ack.noiseRmsGrams!!, 0.0005f)
        assertEquals(18L, ack.p2pAdc)
        assertEquals(false, ack.overload)
        assertEquals(false, ack.saturated)
    }

    @Test
    fun calibrationAccuracyMathHandlesCapacityAndRecommendations() {
        val pass = com.scalemind.core.scalelink.calibration.CalibrationAccuracyMath
            .evaluateVerification(measuredGrams = 500.25f, referenceGrams = 500f, readabilityGrams = 0.02f)
        assertTrue(pass.withinTolerance)
        assertEquals(99.95f, pass.accuracyPercent, 0.02f)
        assertEquals(50f, com.scalemind.core.scalelink.calibration.CalibrationAccuracyMath.utilizationPercent(2500f, 5000f), 0.1f)
        assertTrue(com.scalemind.core.scalelink.calibration.CalibrationAccuracyMath.recommendedReferenceMasses(50_000f).contains(10_000f))
        assertEquals(
            com.scalemind.core.scalelink.calibration.CalibrationHealth.DEFAULTS,
            com.scalemind.core.scalelink.calibration.CalibrationAccuracyMath.evaluateHealth(0, "DEFAULTS", null),
        )
        assertEquals(
            com.scalemind.core.scalelink.calibration.CalibrationHealth.EXCELLENT,
            com.scalemind.core.scalelink.calibration.CalibrationAccuracyMath.evaluateHealth(3, "OK", 99.95f),
        )
    }

    @Test
    fun parsesV13TelemetryFlagsAndButtonEvent() {
        val tPrefix = "{\"w\":5100.00,\"t\":30.2,\"st\":0,\"ts\":12345,\"hx\":0,\"ovl\":1,\"sat\":1"
        val tCs = ScaleProtocolCodec.computeXorChecksum(tPrefix)
        val tFrame = (ScaleProtocolCodec.parsePacket("$tPrefix,\"cs\":\"$tCs\"}").getOrThrow() as ScalePacket.Telemetry).frame
        assertEquals(false, tFrame.hx711Ok)
        assertEquals(true, tFrame.overload)
        assertEquals(true, tFrame.saturated)

        val bPrefix = "{\"ack\":\"BTN\",\"ok\":true,\"act\":\"SHORT\",\"ts\":12346"
        val bCs = ScaleProtocolCodec.computeXorChecksum(bPrefix)
        val bAck = (ScaleProtocolCodec.parsePacket("$bPrefix,\"cs\":\"$bCs\"}").getOrThrow() as ScalePacket.Ack).ack
        assertEquals("BTN", bAck.command)
        assertEquals("SHORT", bAck.action)

        val sPrefix = "{\"ack\":\"SYS_INFO\",\"ok\":true,\"fw\":\"1.3.0\",\"name\":\"Scale-SamHL32D\",\"btn\":true,\"ts\":12347"
        val sCs = ScaleProtocolCodec.computeXorChecksum(sPrefix)
        val sAck = (ScaleProtocolCodec.parsePacket("$sPrefix,\"cs\":\"$sCs\"}").getOrThrow() as ScalePacket.Ack).ack
        assertEquals("Scale-SamHL32D", sAck.deviceName)
        assertEquals(true, sAck.hasButton)
    }
}
