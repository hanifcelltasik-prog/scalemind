package com.scalemind.core.scalelink.protocol

/**
 * Thread-safe raw-byte stream reassembler that stitches fragmented BLE GATT notifications
 * (<20-byte chunks) or RFCOMM stream reads into complete \r\n-delimited UTF-8 lines.
 */
class LineStreamReassembler(private val maxLineBytes: Int = 512) {
    private val byteBuf = ByteArray(maxLineBytes.coerceAtLeast(64))
    private var count = 0

    @Synchronized
    fun feed(chunk: ByteArray, length: Int = chunk.size): List<String> {
        val safeLen = length.coerceAtMost(chunk.size)
        if (safeLen <= 0) return emptyList()
        val lines = ArrayList<String>(2)
        for (i in 0 until safeLen) {
            val b = chunk[i]
            when (b) {
                '\r'.code.toByte() -> Unit
                '\n'.code.toByte() -> {
                    if (count > 0) {
                        lines.add(String(byteBuf, 0, count, Charsets.UTF_8))
                        count = 0
                    }
                }
                else -> {
                    if (count < byteBuf.size) {
                        byteBuf[count++] = b
                    } else {
                        count = 0 // Drop runaway partial frame
                    }
                }
            }
        }
        return lines
    }

    @Synchronized
    fun reset() {
        count = 0
    }
}
