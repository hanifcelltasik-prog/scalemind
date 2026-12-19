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
