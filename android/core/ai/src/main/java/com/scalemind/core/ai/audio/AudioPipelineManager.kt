package com.scalemind.core.ai.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

interface VoiceActivityDetector {
    fun isSpeech(pcm16Le: ByteArray, length: Int = pcm16Le.size): Boolean
    fun computeRmsNormalized(pcm16Le: ByteArray, length: Int = pcm16Le.size): Float
}

/**
 * Zero-dependency RMS energy VAD for Phase 1/2.
 * Can be swapped cleanly with sherpa-onnx Silero VAD in Phase 4.
 */
class RmsEnergyVad(
    private val threshold: Float = 0.025f,
) : VoiceActivityDetector {
    override fun computeRmsNormalized(pcm16Le: ByteArray, length: Int): Float {
        val safeLen = length.coerceAtMost(pcm16Le.size) and 0x7FFFFFFE
        if (safeLen <= 0) return 0f
        var sumSq = 0.0
        var samples = 0
        var i = 0
        while (i < safeLen) {
            val lo = pcm16Le[i].toInt() and 0xFF
            val hi = pcm16Le[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = sample.toShort().toDouble() / 32768.0
            sumSq += norm * norm
            samples++
            i += 2
        }
        if (samples == 0) return 0f
        return sqrt(sumSq / samples).toFloat().coerceIn(0f, 1f)
    }

    override fun isSpeech(pcm16Le: ByteArray, length: Int): Boolean =
        computeRmsNormalized(pcm16Le, length) >= threshold
}

/**
 * Manages 16 kHz mono PCM capture (with guarded hardware AEC/NS) and non-blocking 24 kHz mono PCM playback.
 * Compatible with Android 6.0 (API 23) through Android 15+ (API 35+).
 */
class AudioPipelineManager(
    private val scope: CoroutineScope,
    private val vad: VoiceActivityDetector = RmsEnergyVad(),
) {
    private var recordJob: Job? = null
    private var playbackJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var audioTrack: AudioTrack? = null
    private val playbackLock = Any()

    // Non-blocking playback queue so AudioTrack.write() NEVER runs on the Android UI thread.
    private val playbackQueue = Channel<ByteArray>(
        capacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private val _inputLevel = MutableStateFlow(0f)
    val inputLevel: StateFlow<Float> = _inputLevel.asStateFlow()

    private val _outputLevel = MutableStateFlow(0f)
    val outputLevel: StateFlow<Float> = _outputLevel.asStateFlow()

    @Volatile
    private var lastInputLevelMs = 0L

    @Volatile
    private var lastOutputLevelMs = 0L

    val isHardwareAecAvailable: Boolean
        get() = runCatching { AcousticEchoCanceler.isAvailable() }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    fun startCapture(
        onPcmChunk: suspend (ByteArray) -> Unit,
        onSpeechStarted: () -> Unit = {},
        onSpeechEnded: () -> Unit = {},
        onCaptureError: (String) -> Unit = {},
    ): Result<Unit> {
        stopCapture()
        val minBuf = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            return Result.failure(IllegalStateException("AudioRecord buffer unavailable on this device"))
        }
        // 60ms chunk = 960 samples * 2 bytes = 1920 bytes @ 16kHz (matches Gemini Live & Whisper STT sweet spot)
        val chunkBytes = 1920
        val record = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                INPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf * 2, chunkBytes * 4),
            )
        }.getOrElse { return Result.failure(it) }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return Result.failure(IllegalStateException("AudioRecord failed to initialize"))
        }

        val sessionId = record.audioSessionId
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
        }

        audioRecord = record
        runCatching { record.startRecording() }.getOrElse {
            stopCapture()
            return Result.failure(it)
        }
        runCatching { Log.i(TAG, "AudioRecord started (16kHz mono, aec=${aec != null}, ns=${ns != null})") }

        recordJob = scope.launch(Dispatchers.IO) {
            val buf = ByteArray(chunkBytes)
            var wasSpeaking = false
            var silenceFrames = 0
            while (isActive) {
                val read = record.read(buf, 0, buf.size)
                if (read > 0) {
                    val rms = vad.computeRmsNormalized(buf, read)
                    val now = System.currentTimeMillis()
                    if (now - lastInputLevelMs >= LEVEL_THROTTLE_MS) {
                        lastInputLevelMs = now
                        _inputLevel.value = rms
                    }
                    // Send ordered chunk directly on IO thread (no per-chunk coroutine churn).
                    onPcmChunk(buf.copyOf(read))

                    val speaking = vad.isSpeech(buf, read)
                    if (speaking) {
                        silenceFrames = 0
                        if (!wasSpeaking) {
                            wasSpeaking = true
                            onSpeechStarted()
                        }
                    } else if (wasSpeaking) {
                        silenceFrames++
                        if (silenceFrames >= SILENCE_END_FRAMES) { // ~1.08s silence endpointing
                            wasSpeaking = false
                            silenceFrames = 0
                            onSpeechEnded()
                        }
                    }
                } else if (read < 0) {
                    runCatching { Log.w(TAG, "AudioRecord.read error code=$read") }
                    onCaptureError("Microphone read failed (code $read)")
                    break
                }
            }
        }
        return Result.success(Unit)
    }

    fun stopCapture() {
        recordJob?.cancel()
        recordJob = null
        val rec = audioRecord
        audioRecord = null
        if (rec != null) {
            runCatching { rec.stop() }
            runCatching { rec.release() }
            runCatching { Log.i(TAG, "AudioRecord stopped") }
        }
        runCatching { aec?.release() }
        aec = null
        runCatching { ns?.release() }
        ns = null
        _inputLevel.value = 0f
    }

    /**
     * Non-blocking enqueue for 24 kHz mono 16-bit LE PCM output.
     */
    fun writePlaybackPcm24k(pcm24kMonoLe: ByteArray) {
        if (pcm24kMonoLe.isEmpty()) return
        ensurePlaybackWorker()
        playbackQueue.trySend(pcm24kMonoLe)
    }

    private fun ensurePlaybackWorker() {
        if (playbackJob?.isActive == true) return
        playbackJob = scope.launch(Dispatchers.IO) {
            for (chunk in playbackQueue) {
                val rms = vad.computeRmsNormalized(chunk)
                val now = System.currentTimeMillis()
                if (now - lastOutputLevelMs >= LEVEL_THROTTLE_MS) {
                    lastOutputLevelMs = now
                    _outputLevel.value = rms
                }
                synchronized(playbackLock) {
                    val track = audioTrack ?: createAudioTrack().also { audioTrack = it }
                    if (track != null) {
                        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                            runCatching { track.play() }
                        }
                        val written = runCatching { track.write(chunk, 0, chunk.size) }.getOrDefault(0)
                        if (written < 0) {
                            runCatching { Log.w(TAG, "AudioTrack.write error code=$written") }
                        }
                    }
                }
            }
        }
    }

    fun stopPlaybackImmediately() {
        while (playbackQueue.tryReceive().isSuccess) {
            // drain queued PCM chunks immediately for barge-in / turn end
        }
        synchronized(playbackLock) {
            audioTrack?.let { track ->
                runCatching { track.pause() }
                runCatching { track.flush() }
            }
        }
        _outputLevel.value = 0f
    }

    fun release() {
        stopCapture()
        playbackJob?.cancel()
        playbackJob = null
        stopPlaybackImmediately()
        synchronized(playbackLock) {
            runCatching { audioTrack?.stop() }
            runCatching { audioTrack?.release() }
            audioTrack = null
        }
        _outputLevel.value = 0f
    }

    /**
     * Uses USAGE_MEDIA + CONTENT_TYPE_SPEECH so replies play cleanly over the main loudspeaker
     * on devices (such as MIUI/Redmi Note 7) where USAGE_VOICE_COMMUNICATION routes quietly to earpiece.
     */
    private fun createAudioTrack(): AudioTrack? = runCatching {
        val minBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4800)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(OUTPUT_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            runCatching { Log.w(TAG, "AudioTrack failed to initialize") }
            null
        } else {
            runCatching { Log.i(TAG, "AudioTrack initialized (24kHz mono, MEDIA/SPEECH, buf=${minBuf * 2})") }
            track
        }
    }.onFailure {
        runCatching { Log.w(TAG, "AudioTrack creation error: ${it.message}") }
    }.getOrNull()

    companion object {
        private const val TAG = "ScaleAudio"
        const val INPUT_SAMPLE_RATE = 16_000
        const val OUTPUT_SAMPLE_RATE = 24_000
        private const val SILENCE_END_FRAMES = 18 // 18 * 60ms = ~1.08s
        private const val LEVEL_THROTTLE_MS = 80L // ~12.5 Hz UI updates
    }
}
