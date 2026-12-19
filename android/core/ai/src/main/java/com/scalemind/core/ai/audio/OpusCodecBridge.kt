package com.scalemind.core.ai.audio

/**
 * Abstraction for Opus 16kHz encode / 24kHz decode (60ms frames) required by XiaoZhi WebSocket protocol.
 * On minSdk 23, MediaCodec lacks reliable Opus encoding below API 29, so production XiaoZhi audio
 * plugs in libopus via Android NDK/CMake (`System.loadLibrary("scalemind_opus")`).
 * Keeping this bridge optional lets the APK compile cleanly even before CMake/libopus source is added.
 */
interface OpusCodecBridge {
    val isAvailable: Boolean
    fun encode16kMono60ms(pcm16Le: ByteArray): ByteArray?
    fun decodeTo24kMono(opusFrame: ByteArray): ByteArray?
    fun release()
}

class UnbundledOpusCodecBridge : OpusCodecBridge {
    override val isAvailable: Boolean = false
    override fun encode16kMono60ms(pcm16Le: ByteArray): ByteArray? = null
    override fun decodeTo24kMono(opusFrame: ByteArray): ByteArray? = null
    override fun release() = Unit
}
