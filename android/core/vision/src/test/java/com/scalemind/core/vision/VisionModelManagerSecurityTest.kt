package com.scalemind.core.vision

import com.scalemind.core.vision.model.VisionModelManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class VisionModelManagerSecurityTest {

    @Test
    fun copyWithLimitSucceedsWithinBound() {
        val data = ByteArray(1024) { 42 }
        val out = ByteArrayOutputStream()
        val copied = VisionModelManager.copyWithLimit(ByteArrayInputStream(data), out, maxBytes = 2048L)
        assertEquals(1024L, copied)
        assertEquals(1024, out.size())
    }

    @Test(expected = IllegalArgumentException::class)
    fun copyWithLimitThrowsBeforeWritingFullOverflow() {
        val data = ByteArray(4096) { 7 }
        val out = ByteArrayOutputStream()
        VisionModelManager.copyWithLimit(ByteArrayInputStream(data), out, maxBytes = 1024L)
    }

    @Test
    fun hasTfliteMagicHeaderValidatesBytes() {
        val validFile = File.createTempFile("valid_model", ".tflite")
        val invalidFile = File.createTempFile("bad_model", ".tflite")
        try {
            validFile.writeBytes(byteArrayOf(0x1C, 0x00, 0x00, 0x00, 'T'.code.toByte(), 'F'.code.toByte(), 'L'.code.toByte(), '3'.code.toByte(), 0x00))
            invalidFile.writeBytes("not-a-tflite-file".toByteArray())

            assertTrue(VisionModelManager.hasTfliteMagicHeader(validFile))
            assertFalse(VisionModelManager.hasTfliteMagicHeader(invalidFile))
        } finally {
            validFile.delete()
            invalidFile.delete()
        }
    }
}
