package com.scalemind.core.ui.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Lightweight 24 kHz 16-bit PCM sine wave synthesizer for crisp laboratory-grade scale beeps.
 * Zero external audio assets, zero click/pop artifacts (smooth fade envelope), minSdk 23 safe.
 */
class ScaleAudioBeepPlayer(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val serialDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ScaleBeepAudio").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + serialDispatcher)
    private val waveformCache = ConcurrentHashMap<ScaleBeepEvent, ShortArray>()
    private val playbackSeq = AtomicLong(0L)

    fun play(event: ScaleBeepEvent) {
        // Respect device silent ringer mode for non-urgent cues
        if (event.priority != BeepPriority.URGENT && audioManager?.ringerMode == AudioManager.RINGER_MODE_SILENT) {
            return
        }
        val mySeq = playbackSeq.incrementAndGet()
        scope.launch {
            // Skip stale queued beeps if a newer cue already arrived (prevents lag on rapid PTT taps)
            if (event.priority != BeepPriority.URGENT && mySeq != playbackSeq.get()) {
                return@launch
            }
            val samples = waveformCache.getOrPut(event) { synthesize(event) }
            playPcmStatic(samples, mySeq, event.priority == BeepPriority.URGENT)
        }
    }

    private suspend fun playPcmStatic(samples: ShortArray, mySeq: Long, isUrgent: Boolean) {
        if (samples.isEmpty()) return
        val byteLen = samples.size * 2
        var track: AudioTrack? = null
        try {
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(byteLen)
                .build()

            if (track.state != AudioTrack.STATE_INITIALIZED) {
                return
            }
            val written = track.write(samples, 0, samples.size)
            if (written <= 0) {
                return
            }
            track.play()
            val totalMs = ((samples.size * 1000L) / SAMPLE_RATE) + 20L
            // Poll in short slices so a newer PTT tap can cut off a trailing beep immediately
            var elapsed = 0L
            while (elapsed < totalMs) {
                if (!isUrgent && mySeq != playbackSeq.get()) break
                delay(20L)
                elapsed += 20L
            }
        } catch (_: Throwable) {
            // Audio hardware unavailable or interrupted — never crash telemetry or UI
        } finally {
            runCatching { track?.stop() }
            runCatching { track?.release() }
        }
    }

    private fun synthesize(event: ScaleBeepEvent): ShortArray {
        val segments: List<ToneSegment> = when (event) {
            ScaleBeepEvent.STABLE_LOCK -> listOf(
                ToneSegment(1320.0, 90, 0.35),
            )
            ScaleBeepEvent.WEIGHT_CHANGE -> listOf(
                ToneSegment(880.0, 45, 0.22),
            )
            ScaleBeepEvent.CONTAINER_DETECTED -> listOf(
                ToneSegment(988.0, 65, 0.30),
                ToneSegment.silence(40),
                ToneSegment(1318.0, 65, 0.32),
            )
            ScaleBeepEvent.ZERO_DRIFT -> listOf(
                ToneSegment(523.0, 140, 0.28),
            )
            ScaleBeepEvent.TARE_OK -> listOf(
                ToneSegment(1568.0, 60, 0.30),
            )
            ScaleBeepEvent.SNAPSHOT_SAVED -> listOf(
                ToneSegment(1046.0, 45, 0.28),
                ToneSegment.silence(30),
                ToneSegment(1568.0, 55, 0.30),
            )
            ScaleBeepEvent.RECIPE_STEP_DONE -> listOf(
                ToneSegment(1046.0, 65, 0.32),
                ToneSegment.silence(30),
                ToneSegment(1318.0, 65, 0.32),
                ToneSegment.silence(30),
                ToneSegment(1568.0, 90, 0.34),
            )
            ScaleBeepEvent.TARE_ERROR -> listOf(
                ToneSegment(330.0, 100, 0.42),
                ToneSegment.silence(55),
                ToneSegment(330.0, 110, 0.42),
            )
            ScaleBeepEvent.THERMAL_CRITICAL -> listOf(
                ToneSegment(1760.0, 85, 0.45),
                ToneSegment.silence(45),
                ToneSegment(1760.0, 85, 0.45),
                ToneSegment.silence(45),
                ToneSegment(1760.0, 100, 0.48),
            )
            ScaleBeepEvent.LINK_CONNECTED -> listOf(
                ToneSegment(880.0, 65, 0.28),
                ToneSegment.silence(30),
                ToneSegment(1320.0, 90, 0.30),
            )
            ScaleBeepEvent.STREAM_STALE -> listOf(
                ToneSegment(587.0, 95, 0.28),
            )
            ScaleBeepEvent.LINK_LOST -> listOf(
                ToneSegment(660.0, 115, 0.40),
                ToneSegment.silence(45),
                ToneSegment(440.0, 150, 0.42),
            )
            ScaleBeepEvent.PTT_START -> listOf(
                ToneSegment(660.0, 45, 0.34),
                ToneSegment.silence(18),
                ToneSegment(1046.0, 72, 0.38),
            )
            ScaleBeepEvent.PTT_STOP -> listOf(
                ToneSegment(988.0, 45, 0.32),
                ToneSegment.silence(18),
                ToneSegment(587.0, 72, 0.34),
            )
            ScaleBeepEvent.PTT_DENIED -> listOf(
                ToneSegment(300.0, 60, 0.38),
                ToneSegment.silence(35),
                ToneSegment(260.0, 75, 0.40),
            )
        }

        val totalSamples = segments.sumOf { (SAMPLE_RATE * it.durationMs) / 1000 }
        val out = ShortArray(totalSamples)
        var cursor = 0
        for (seg in segments) {
            val count = (SAMPLE_RATE * seg.durationMs) / 1000
            val fadeSamples = min(count / 3, (SAMPLE_RATE * ENVELOPE_MS) / 1000).coerceAtLeast(1)
            if (seg.freqHz <= 0.0) {
                cursor += count
                continue
            }
            for (i in 0 until count) {
                val env = when {
                    i < fadeSamples -> i.toDouble() / fadeSamples
                    i >= count - fadeSamples -> (count - 1 - i).toDouble() / fadeSamples
                    else -> 1.0
                }
                val sample = sin(2.0 * PI * seg.freqHz * i / SAMPLE_RATE) * seg.amplitude * env * Short.MAX_VALUE
                out[cursor + i] = sample.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            cursor += count
        }
        return out
    }

    private data class ToneSegment(val freqHz: Double, val durationMs: Int, val amplitude: Double) {
        companion object {
            fun silence(durationMs: Int) = ToneSegment(0.0, durationMs, 0.0)
        }
    }

    companion object {
        private const val SAMPLE_RATE = 24_000
        private const val ENVELOPE_MS = 6
    }
}
