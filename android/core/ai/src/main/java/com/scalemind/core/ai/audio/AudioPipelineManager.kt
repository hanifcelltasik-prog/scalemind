package com.scalemind.core.ai.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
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
    private val audioManager: AudioManager? = null,
) {
    private var recordJob: Job? = null
    private var playbackJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var audioTrack: AudioTrack? = null
    private var audioTrackCommRoute: Boolean? = null
    private var commModeApplied = false
    private val playbackLock = Any()

    @Volatile
    private var activeCommRoute = false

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
        continuousMode: Boolean = false,
        useCommunicationRoute: Boolean = false,
        bargeInRmsThreshold: Float = 0.055f,
        bargeInSustainedFrames: Int = 3,
        isAiSpeakingProvider: () -> Boolean = { false },
        onBargeInDetected: () -> Unit = {},
    ): Result<Unit> {
        stopCapture()
        activeCommRoute = useCommunicationRoute
        if (useCommunicationRoute) {
            applyCommunicationAudioMode()
        }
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
            var bargeInFrames = 0
            var bargeInFiredForUtterance = false
            val requiredBargeInFrames = bargeInSustainedFrames.coerceIn(1, 8)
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

                    val aiSpeaking = isAiSpeakingProvider()
                    if (aiSpeaking) {
                        // Sustained elevated-RMS gate avoids false barge-in from speaker echo spikes.
                        if (rms >= bargeInRmsThreshold) {
                            bargeInFrames++
                            if (bargeInFrames >= requiredBargeInFrames && !bargeInFiredForUtterance) {
                                bargeInFiredForUtterance = true
                                wasSpeaking = true
                                silenceFrames = 0
                                onBargeInDetected()
                            }
                        } else {
                            bargeInFrames = 0
                        }
                    } else {
                        bargeInFrames = 0
                        bargeInFiredForUtterance = false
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
                                if (!continuousMode) {
                                    // Caller handles stopping capture in single-turn mode.
                                }
                            }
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
        activeCommRoute = false
        restoreNormalAudioMode()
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
                    if (audioTrack != null && audioTrackCommRoute != activeCommRoute) {
                        runCatching { audioTrack?.stop() }
                        runCatching { audioTrack?.release() }
                        audioTrack = null
                        audioTrackCommRoute = null
                    }
                    val track = audioTrack ?: createAudioTrack(activeCommRoute).also {
                        audioTrack = it
                        audioTrackCommRoute = activeCommRoute
                    }
                    if (track != null) {
                        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                            if (activeCommRoute) {
                                enforceSpeakerOutputIfNoHeadset(track)
                            }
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

    private fun findOutputDevice(types: Set<Int>): AudioDeviceInfo? {
        val am = audioManager ?: return null
        return runCatching {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in types }
        }.getOrNull()
    }

    private fun hasConnectedHeadset(): Boolean {
        val headsetTypes = buildSet {
            add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
            add(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                add(AudioDeviceInfo.TYPE_USB_HEADSET)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(AudioDeviceInfo.TYPE_BLE_HEADSET)
                add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
            }
        }
        return findOutputDevice(headsetTypes) != null
    }

    private fun findBuiltinSpeaker(): AudioDeviceInfo? =
        findOutputDevice(setOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))

    private fun enforceSpeakerOutputIfNoHeadset(track: AudioTrack? = null) {
        val am = audioManager ?: return
        if (hasConnectedHeadset()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { am.clearCommunicationDevice() }
            }
            @Suppress("DEPRECATION")
            runCatching { am.isSpeakerphoneOn = false }
            runCatching { track?.setPreferredDevice(null) }
            return
        }
        val speaker = findBuiltinSpeaker()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && speaker != null) {
            runCatching { am.setCommunicationDevice(speaker) }
        }
        @Suppress("DEPRECATION")
        runCatching { am.isSpeakerphoneOn = true }
        if (speaker != null) {
            runCatching { track?.setPreferredDevice(speaker) }
        }
    }

    private fun applyCommunicationAudioMode() {
        val am = audioManager ?: return
        if (commModeApplied) return
        runCatching {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            enforceSpeakerOutputIfNoHeadset()
            commModeApplied = true
            val onSpeaker = !hasConnectedHeadset()
            Log.i(TAG, "Audio mode -> MODE_IN_COMMUNICATION (speaker=$onSpeaker)")
        }
    }

    private fun restoreNormalAudioMode() {
        val am = audioManager ?: return
        if (!commModeApplied) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.clearCommunicationDevice()
            }
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = false
            am.mode = AudioManager.MODE_NORMAL
            commModeApplied = false
            Log.i(TAG, "Audio mode restored -> MODE_NORMAL")
        }
    }

    /**
     * Uses USAGE_VOICE_COMMUNICATION when duplex communication route is active so hardware AEC
     * gets a proper playback reference signal. Falls back to USAGE_MEDIA for single-turn playback.
     */
    private fun createAudioTrack(useCommRoute: Boolean): AudioTrack? = runCatching {
        val minBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4800)
        val usage = if (useCommRoute && audioManager != null) {
            AudioAttributes.USAGE_VOICE_COMMUNICATION
        } else {
            AudioAttributes.USAGE_MEDIA
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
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
            if (useCommRoute) {
                enforceSpeakerOutputIfNoHeadset(track)
            }
            runCatching { Log.i(TAG, "AudioTrack initialized (24kHz mono, comm=$useCommRoute, buf=${minBuf * 2})") }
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
