package com.scalemind.core.ai.audio

import android.util.Base64
import android.util.Log
import com.scalemind.core.ai.contract.AgentEmotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Streaming Neural Text-to-Speech client using Gemini 3.8 TTS (`v1beta/interactions`).
 * Outputs raw 24 kHz 16-bit signed little-endian mono PCM (`audio/l16`) chunks that flow
 * directly into `AudioPipelineManager.writePlaybackPcm24k()` with zero NDK dependencies.
 */
class GeminiNeuralTtsClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build(),
    private val base64Decoder: (String) -> ByteArray = { Base64.decode(it, Base64.DEFAULT) },
    private val endpointUrl: String = DEFAULT_ENDPOINT,
    private val logger: (String) -> Unit = { msg -> runCatching { Log.i(TAG, msg) } },
) {
    @Volatile
    private var activeCall: Call? = null

    fun cancelActive() {
        activeCall?.cancel()
        activeCall = null
    }

    /**
     * Synthesizes [text] into 24 kHz mono PCM chunks via SSE streaming.
     * Returns `true` if audio playback succeeded, `false` if cancelled or failed
     * (so callers can fall back to local Android TTS cleanly).
     */
    suspend fun streamToPcm24k(
        text: String,
        apiKey: String,
        model: String = DEFAULT_MODEL,
        voiceName: String = "Aoede",
        emotion: AgentEmotion = AgentEmotion.NEUTRAL,
        isIndonesian: Boolean = true,
        onPcmChunk: (ByteArray) -> Unit,
        onError: (String) -> Unit = {},
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanText = SentenceSpeechBuffer.sanitizeForSpeech(text)
        val cleanKey = apiKey.trim()
        if (cleanText.isEmpty() || cleanKey.isEmpty()) {
            return@withContext false
        }

        val cleanModel = model.trim().ifEmpty { DEFAULT_MODEL }
        val cleanVoice = voiceName.trim().ifEmpty { "Aoede" }
        val style = emotionToSpeechStyle(emotion, isIndonesian)
        val payload = buildInteractionsRequestJson(
            text = cleanText,
            model = cleanModel,
            voiceName = cleanVoice,
            style = style,
            stream = true,
        )

        val req = Request.Builder()
            .url(endpointUrl)
            .addHeader("x-goog-api-key", cleanKey)
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "text/event-stream")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = client.newCall(req)
        activeCall = call
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val rawErr = resp.body?.string().orEmpty().take(180)
                    val msg = "Gemini TTS HTTP ${resp.code}: $rawErr"
                    logger(msg)
                    onError(msg)
                    return@withContext false
                }
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                val body = resp.body ?: return@withContext false
                val emittedAny = if (contentType.contains("text/event-stream")) {
                    parseSseAudioStream(body.source(), call, onPcmChunk)
                } else {
                    parseUnaryAudioResponse(body.string(), onPcmChunk)
                }
                if (!emittedAny && !call.isCanceled()) {
                    onError("Gemini TTS returned no audio chunks")
                }
                emittedAny
            }
        } catch (e: IOException) {
            if (!call.isCanceled()) {
                val msg = "Gemini TTS network error: ${e.message ?: "IO"}"
                logger(msg)
                onError(msg)
            }
            false
        } catch (e: Exception) {
            val msg = "Gemini TTS failed: ${e.message ?: "error"}"
            logger(msg)
            onError(msg)
            false
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    private fun parseSseAudioStream(
        source: BufferedSource,
        call: Call,
        onPcmChunk: (ByteArray) -> Unit,
    ): Boolean {
        var emittedAny = false
        val dataBuf = StringBuilder()
        while (!call.isCanceled() && !source.exhausted()) {
            val line = source.readUtf8Line() ?: break
            if (line.isEmpty()) {
                if (dataBuf.isNotEmpty()) {
                    val rawJson = dataBuf.toString().trim()
                    dataBuf.clear()
                    if (rawJson != "[DONE]") {
                        val pcm = extractAudioBytesFromSseJson(rawJson)
                        if (pcm != null && pcm.isNotEmpty()) {
                            onPcmChunk(stripWavHeaderIfPresent(pcm))
                            emittedAny = true
                        }
                    }
                }
            } else if (line.startsWith("data:")) {
                val piece = line.substring(5).trimStart()
                if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                dataBuf.append(piece)
            }
        }
        if (dataBuf.isNotEmpty() && !call.isCanceled()) {
            val rawJson = dataBuf.toString().trim()
            if (rawJson != "[DONE]") {
                val pcm = extractAudioBytesFromSseJson(rawJson)
                if (pcm != null && pcm.isNotEmpty()) {
                    onPcmChunk(stripWavHeaderIfPresent(pcm))
                    emittedAny = true
                }
            }
        }
        return emittedAny
    }

    private fun parseUnaryAudioResponse(rawJson: String, onPcmChunk: (ByteArray) -> Unit): Boolean {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return false
        val b64 = root.optJSONObject("output_audio")?.optString("data", "").orEmpty()
            .ifBlank { extractGenerateContentAudioB64(root) }
        if (b64.isBlank()) return false
        val bytes = runCatching { base64Decoder(b64) }.getOrNull() ?: return false
        val pcm = stripWavHeaderIfPresent(bytes)
        if (pcm.isEmpty()) return false
        onPcmChunk(pcm)
        return true
    }

    internal fun extractAudioBytesFromSseJson(rawJson: String): ByteArray? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val eventType = obj.optString("event_type", "")
        if (eventType == "step.delta" || obj.has("delta")) {
            val delta = obj.optJSONObject("delta")
            if (delta != null && delta.optString("type") == "audio") {
                val b64 = delta.optString("data", "")
                if (b64.isNotBlank()) return runCatching { base64Decoder(b64) }.getOrNull()
            }
        }
        val outAudio = obj.optJSONObject("output_audio")?.optString("data", "").orEmpty()
        if (outAudio.isNotBlank()) return runCatching { base64Decoder(outAudio) }.getOrNull()
        val gcB64 = extractGenerateContentAudioB64(obj)
        if (gcB64.isNotBlank()) return runCatching { base64Decoder(gcB64) }.getOrNull()
        return null
    }

    private fun extractGenerateContentAudioB64(root: JSONObject): String {
        val candidates = root.optJSONArray("candidates") ?: return ""
        for (i in 0 until candidates.length()) {
            val parts = candidates.optJSONObject(i)?.optJSONObject("content")?.optJSONArray("parts") ?: continue
            for (j in 0 until parts.length()) {
                val inline = parts.optJSONObject(j)?.optJSONObject("inlineData") ?: continue
                if (inline.optString("mimeType", "").startsWith("audio/")) {
                    val data = inline.optString("data", "")
                    if (data.isNotBlank()) return data
                }
            }
        }
        return ""
    }

    companion object {
        private const val TAG = "GeminiNeuralTTS"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val DEFAULT_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/interactions"
        const val DEFAULT_MODEL = "gemini-3.8-flash-lite-tts"
        val PRESET_TTS_MODELS = listOf(
            "gemini-3.8-flash-lite-tts",
            "gemini-3.8-flash-tts",
        )

        fun buildInteractionsRequestJson(
            text: String,
            model: String = DEFAULT_MODEL,
            voiceName: String = "Aoede",
            style: String = "friendly and natural",
            stream: Boolean = true,
        ): String {
            val annotation = JSONObject()
                .put("type", "speech_metadata")
                .put("style", style)
            val contentItem = JSONObject()
                .put("type", "text")
                .put("text", text)
                .put("annotations", JSONArray().put(annotation))
            val turn = JSONObject()
                .put("type", "user_input")
                .put("content", JSONArray().put(contentItem))
            val responseFormat = JSONObject()
                .put("type", "audio")
                .put("mime_type", "audio/l16")
                .put("sample_rate", 24_000)
            val speechCfg = JSONArray().put(JSONObject().put("voice", voiceName))
            val genCfg = JSONObject().put("speech_config", speechCfg)

            return JSONObject()
                .put("model", model)
                .put("input", JSONArray().put(turn))
                .put("response_format", responseFormat)
                .put("generation_config", genCfg)
                .put("stream", stream)
                .toString()
        }

        fun emotionToSpeechStyle(emotion: AgentEmotion, isIndonesian: Boolean): String = when (emotion) {
            AgentEmotion.HAPPY -> if (isIndonesian) "ramah, hangat, ceria, dan alami" else "warm, cheerful, and natural"
            AgentEmotion.ALERT -> if (isIndonesian) "tegas, jelas, dan sigap" else "clear, urgent, and attentive"
            AgentEmotion.THINKING -> if (isIndonesian) "tenang dan informatif" else "calm and informative"
            AgentEmotion.SURPRISED -> if (isIndonesian) "antusias dan jelas" else "curious and engaging"
            AgentEmotion.SAD -> if (isIndonesian) "lembut dan empatik" else "gentle and empathetic"
            else -> if (isIndonesian) "ramah, santai, dan percakapan alami" else "friendly and conversational"
        }

        fun stripWavHeaderIfPresent(bytes: ByteArray): ByteArray {
            if (bytes.size >= 44 &&
                bytes[0] == 'R'.code.toByte() &&
                bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() &&
                bytes[3] == 'F'.code.toByte() &&
                bytes[8] == 'W'.code.toByte() &&
                bytes[9] == 'A'.code.toByte() &&
                bytes[10] == 'V'.code.toByte() &&
                bytes[11] == 'E'.code.toByte()
            ) {
                return bytes.copyOfRange(44, bytes.size)
            }
            return bytes
        }
    }
}
