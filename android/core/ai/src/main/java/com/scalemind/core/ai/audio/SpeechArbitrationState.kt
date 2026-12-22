package com.scalemind.core.ai.audio

import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.TtsEngineMode

enum class SpeechOwner {
    NONE,
    NEURAL_PCM,
    LOCAL_TTS,
    LIVE_PCM,
}

data class SpeechClaim(
    val generation: Long,
    val previousOwner: SpeechOwner,
    val shouldStopNeural: Boolean,
    val shouldStopPcm: Boolean,
    val shouldStopLocal: Boolean,
)

/**
 * Pure-Kotlin, thread-safe single-owner speech arbiter preventing any overlap or ping-pong
 * between Gemini Neural TTS (24 kHz AudioTrack), Gemini Live audio, and Android Offline TTS.
 */
class SpeechArbiter {
    private val lock = Any()
    private var generation: Long = 0L
    private var activeOwner: SpeechOwner = SpeechOwner.NONE
    private var lockedToLocalGeneration: Long = -1L

    fun currentGeneration(): Long = synchronized(lock) { generation }

    fun currentOwner(): SpeechOwner = synchronized(lock) { activeOwner }

    /**
     * Claims exclusive speech ownership.
     * - When `resetTurn == true`, bumps generation and instructs caller to hard-stop any other active engine.
     * - When `resetTurn == false` (queued sentence within same turn), switches cleanly if owner changed.
     */
    fun claim(owner: SpeechOwner, resetTurn: Boolean): SpeechClaim = synchronized(lock) {
        val prev = activeOwner
        if (resetTurn) {
            generation++
            lockedToLocalGeneration = -1L
            activeOwner = owner
            return SpeechClaim(
                generation = generation,
                previousOwner = prev,
                shouldStopNeural = prev == SpeechOwner.NEURAL_PCM || owner != SpeechOwner.NEURAL_PCM,
                shouldStopPcm = prev == SpeechOwner.NEURAL_PCM || prev == SpeechOwner.LIVE_PCM,
                shouldStopLocal = prev == SpeechOwner.LOCAL_TTS || owner != SpeechOwner.LOCAL_TTS,
            )
        }
        val switching = prev != SpeechOwner.NONE && prev != owner
        if (switching) {
            generation++
        }
        activeOwner = owner
        SpeechClaim(
            generation = generation,
            previousOwner = prev,
            shouldStopNeural = switching && prev == SpeechOwner.NEURAL_PCM,
            shouldStopPcm = switching && (prev == SpeechOwner.NEURAL_PCM || prev == SpeechOwner.LIVE_PCM),
            shouldStopLocal = switching && prev == SpeechOwner.LOCAL_TTS,
        )
    }

    /**
     * Locks the remainder of the current turn to Local Android TTS so mid-turn fallback
     * never ping-pongs back to Gemini Neural TTS on subsequent sentences.
     */
    fun lockTurnToLocal(gen: Long) = synchronized(lock) {
        if (gen == generation) {
            lockedToLocalGeneration = gen
            activeOwner = SpeechOwner.LOCAL_TTS
        }
    }

    fun isTurnLockedToLocal(gen: Long): Boolean = synchronized(lock) {
        lockedToLocalGeneration == gen && gen == generation
    }

    /**
     * Releases ownership only when the completing callback matches both the active owner
     * and the active generation — stale `onDone`/`onError` callbacks are safely ignored.
     */
    fun releaseIfCurrent(owner: SpeechOwner, gen: Long): Boolean = synchronized(lock) {
        if (activeOwner == owner && generation == gen) {
            activeOwner = SpeechOwner.NONE
            true
        } else {
            false
        }
    }

    fun stopAll(): Long = synchronized(lock) {
        generation++
        activeOwner = SpeechOwner.NONE
        lockedToLocalGeneration = -1L
        generation
    }

    companion object {
        /**
         * Single source of truth deciding whether Gemini Neural HTTP TTS may be invoked.
         * Guarantees `OFFLINE_LOCAL` and `GEMINI_LIVE` NEVER call Gemini Neural HTTP TTS,
         * even if a previous Multi-AI preset left `ttsEngineMode = GEMINI_NEURAL`.
         */
        fun resolveShouldUseNeural(
            backendType: AgentBackendType,
            ttsEngineMode: TtsEngineMode,
            ttsReadoutEnabled: Boolean,
            hasGeminiKey: Boolean,
        ): Boolean {
            if (!ttsReadoutEnabled) return false
            if (backendType != AgentBackendType.OPENAI_COMPAT) return false
            return when (ttsEngineMode) {
                TtsEngineMode.LOCAL_ANDROID -> false
                TtsEngineMode.GEMINI_NEURAL,
                TtsEngineMode.AUTO_NEURAL -> hasGeminiKey
            }
        }
    }
}
