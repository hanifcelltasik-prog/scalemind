package com.scalemind.core.ai.audio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

/**
 * Lightweight optional Speech-to-Text helper targeting Groq's Whisper endpoint.
 * Wraps raw 16 kHz mono 16-bit LE PCM in a 44-byte WAV header in memory (zero NDK/ffmpeg).
 */
class GroqWhisperSttClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    suspend fun transcribePcm16(
        pcm16kMonoLe: ByteArray,
        apiKey: String,
        languageTag: String = "id",
        endpointUrl: String = DEFAULT_ENDPOINT,
        model: String = DEFAULT_MODEL,
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Groq API key is required for Whisper STT"))
        }
        if (pcm16kMonoLe.size < MIN_PCM_BYTES) {
            return@withContext Result.failure(IllegalArgumentException("Audio clip is too short"))
        }
        val wavBytes = wrapPcm16AsWav(pcm16kMonoLe, sampleRate = 16_000, channels = 1)
        val lang = if (languageTag == "in" || languageTag == "id") "id" else "en"
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", model)
            .addFormDataPart("language", lang)
            .addFormDataPart("response_format", "json")
            .addFormDataPart(
                "file",
                "utterance.wav",
                wavBytes.toRequestBody("audio/wav".toMediaType()),
            )
            .build()

        val req = Request.Builder()
            .url(endpointUrl)
            .addHeader("Authorization", "Bearer $cleanKey")
            .post(body)
            .build()

        runCatching {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Whisper HTTP ${resp.code}: ${raw.take(180)}")
                }
                JSONObject(raw).optString("text", "").trim()
            }
        }
    }

    companion object {
        const val DEFAULT_ENDPOINT = "https://api.groq.com/openai/v1/audio/transcriptions"
        const val DEFAULT_MODEL = "whisper-large-v3-turbo"
        private const val MIN_PCM_BYTES = 3_200 // >= 100ms @ 16kHz mono PCM16

        fun wrapPcm16AsWav(pcm: ByteArray, sampleRate: Int, channels: Int): ByteArray {
            val byteRate = sampleRate * channels * 2
            val blockAlign = (channels * 2).toShort()
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(36 + pcm.size)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16) // PCM chunk size
                putShort(1) // AudioFormat = PCM
                putShort(channels.toShort())
                putInt(sampleRate)
                putInt(byteRate)
                putShort(blockAlign)
                putShort(16) // Bits per sample
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(pcm.size)
            }.array()

            val out = ByteArrayOutputStream(header.size + pcm.size)
            out.write(header)
            out.write(pcm)
            return out.toByteArray()
        }
    }
}
