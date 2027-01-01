package com.scalemind.feature.barista.audio

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import com.scalemind.core.ui.haptics.HapticClickEngine

/**
 * Local Android audio + tactile cue player for Barista Brew Coach.
 * Reuses a single ToneGenerator instance and releases cleanly when torn down.
 */
class BrewCoachCuePlayer(context: Context) {
    private val haptic = HapticClickEngine(context)
    private val lock = Any()
    private var toneGenerator: ToneGenerator? = null

    fun playPreStageCue(audioEnabled: Boolean) {
        haptic.tick(20L)
        if (audioEnabled) {
            playTone(ToneGenerator.TONE_PROP_BEEP, 120)
        }
    }

    fun playTargetReachedCue(audioEnabled: Boolean) {
        haptic.tick(30L)
        if (audioEnabled) {
            playTone(ToneGenerator.TONE_PROP_ACK, 180)
        }
    }

    fun playBrewStartCue(audioEnabled: Boolean) {
        haptic.tick(18L)
        if (audioEnabled) {
            playTone(ToneGenerator.TONE_PROP_BEEP2, 100)
        }
    }

    fun playCountdownTick(audioEnabled: Boolean) {
        haptic.tick(12L)
        if (audioEnabled) {
            playTone(ToneGenerator.TONE_DTMF_1, 70)
        }
    }

    fun playWarningCue(audioEnabled: Boolean) {
        haptic.tick(45L)
        if (audioEnabled) {
            playTone(ToneGenerator.TONE_PROP_NACK, 200)
        }
    }

    private fun playTone(toneType: Int, durationMs: Int) {
        synchronized(lock) {
            runCatching {
                val tg = toneGenerator ?: ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70).also {
                    toneGenerator = it
                }
                tg.startTone(toneType, durationMs)
            }
        }
    }

    fun release() {
        synchronized(lock) {
            runCatching { toneGenerator?.release() }
            toneGenerator = null
        }
    }
}
