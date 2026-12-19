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
}
