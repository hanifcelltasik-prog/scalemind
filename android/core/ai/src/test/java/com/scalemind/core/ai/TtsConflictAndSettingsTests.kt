package com.scalemind.core.ai

import android.speech.tts.Voice
import com.scalemind.core.ai.audio.OfflineTtsVoiceSelector
import com.scalemind.core.ai.audio.OfflineVoiceOption
import com.scalemind.core.ai.audio.SpeechArbiter
import com.scalemind.core.ai.audio.SpeechOwner
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.TtsEngineMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsConflictAndSettingsTests {

    @Test
    fun resolveShouldUseNeural_neverUsesNeuralInOfflineOrGeminiLiveModes() {
        assertFalse(
            SpeechArbiter.resolveShouldUseNeural(
                backendType = AgentBackendType.OFFLINE_LOCAL,
                ttsEngineMode = TtsEngineMode.GEMINI_NEURAL,
                ttsReadoutEnabled = true,
                hasGeminiKey = true,
            ),
        )
        assertFalse(
            SpeechArbiter.resolveShouldUseNeural(
                backendType = AgentBackendType.OFFLINE_LOCAL,
                ttsEngineMode = TtsEngineMode.AUTO_NEURAL,
                ttsReadoutEnabled = true,
                hasGeminiKey = true,
            ),
        )
        assertFalse(
            SpeechArbiter.resolveShouldUseNeural(
                backendType = AgentBackendType.GEMINI_LIVE,
                ttsEngineMode = TtsEngineMode.GEMINI_NEURAL,
                ttsReadoutEnabled = true,
                hasGeminiKey = true,
            ),
        )
        assertTrue(
            SpeechArbiter.resolveShouldUseNeural(
                backendType = AgentBackendType.OPENAI_COMPAT,
                ttsEngineMode = TtsEngineMode.GEMINI_NEURAL,
                ttsReadoutEnabled = true,
                hasGeminiKey = true,
            ),
        )
        assertTrue(
            SpeechArbiter.resolveShouldUseNeural(
                backendType = AgentBackendType.OPENAI_COMPAT,
                ttsEngineMode = TtsEngineMode.AUTO_NEURAL,
                ttsReadoutEnabled = true,
                hasGeminiKey = true,
            ),
        )
        assertFalse(
            SpeechArbiter.resolveShouldUseNeural(
                backendType = AgentBackendType.OPENAI_COMPAT,
                ttsEngineMode = TtsEngineMode.LOCAL_ANDROID,
                ttsReadoutEnabled = true,
                hasGeminiKey = true,
            ),
        )
        assertFalse(
            SpeechArbiter.resolveShouldUseNeural(
                backendType = AgentBackendType.OPENAI_COMPAT,
                ttsEngineMode = TtsEngineMode.GEMINI_NEURAL,
                ttsReadoutEnabled = false,
                hasGeminiKey = true,
            ),
        )
        assertFalse(
            SpeechArbiter.resolveShouldUseNeural(
                backendType = AgentBackendType.OPENAI_COMPAT,
                ttsEngineMode = TtsEngineMode.GEMINI_NEURAL,
                ttsReadoutEnabled = true,
                hasGeminiKey = false,
            ),
        )
    }

    @Test
    fun speechArbiter_enforcesSingleOwnerAndCancelsPrevious() {
        val arbiter = SpeechArbiter()

        val first = arbiter.claim(SpeechOwner.NEURAL_PCM, resetTurn = true)
        assertEquals(SpeechOwner.NEURAL_PCM, arbiter.currentOwner())
        assertEquals(first.generation, arbiter.currentGeneration())

        // Claiming LOCAL_TTS on the same turn switches owner, bumps generation, and stops Neural + PCM
        val switchToLocal = arbiter.claim(SpeechOwner.LOCAL_TTS, resetTurn = false)
        assertTrue(switchToLocal.generation > first.generation)
        assertEquals(SpeechOwner.NEURAL_PCM, switchToLocal.previousOwner)
        assertTrue(switchToLocal.shouldStopNeural)
        assertTrue(switchToLocal.shouldStopPcm)
        assertFalse(switchToLocal.shouldStopLocal)
        assertEquals(SpeechOwner.LOCAL_TTS, arbiter.currentOwner())

        // Claiming LIVE_PCM with resetTurn hard-stops Local TTS
        val switchToLive = arbiter.claim(SpeechOwner.LIVE_PCM, resetTurn = true)
        assertTrue(switchToLive.generation > switchToLocal.generation)
        assertTrue(switchToLive.shouldStopLocal)
        assertTrue(switchToLive.shouldStopNeural)
        assertEquals(SpeechOwner.LIVE_PCM, arbiter.currentOwner())
    }

    @Test
    fun speechArbiter_locksTurnToLocalAfterFallbackWithoutPingPong() {
        val arbiter = SpeechArbiter()
        val claim = arbiter.claim(SpeechOwner.NEURAL_PCM, resetTurn = true)
        assertFalse(arbiter.isTurnLockedToLocal(claim.generation))

        arbiter.lockTurnToLocal(claim.generation)
        assertTrue(arbiter.isTurnLockedToLocal(claim.generation))
        assertEquals(SpeechOwner.LOCAL_TTS, arbiter.currentOwner())

        // Stale generation lock attempt must not unlock or mutate a newer turn
        val nextClaim = arbiter.claim(SpeechOwner.NEURAL_PCM, resetTurn = true)
        assertFalse(arbiter.isTurnLockedToLocal(nextClaim.generation))
        arbiter.lockTurnToLocal(claim.generation)
        assertFalse(arbiter.isTurnLockedToLocal(nextClaim.generation))
        assertEquals(SpeechOwner.NEURAL_PCM, arbiter.currentOwner())
    }

    @Test
    fun speechArbiter_ignoresStaleUtteranceDoneCallbacks() {
        val arbiter = SpeechArbiter()
        val c1 = arbiter.claim(SpeechOwner.LOCAL_TTS, resetTurn = true)
        val c2 = arbiter.claim(SpeechOwner.LOCAL_TTS, resetTurn = true)

        assertFalse(arbiter.releaseIfCurrent(SpeechOwner.LOCAL_TTS, c1.generation))
        assertEquals(SpeechOwner.LOCAL_TTS, arbiter.currentOwner())

        assertFalse(arbiter.releaseIfCurrent(SpeechOwner.NEURAL_PCM, c2.generation))
        assertEquals(SpeechOwner.LOCAL_TTS, arbiter.currentOwner())

        assertTrue(arbiter.releaseIfCurrent(SpeechOwner.LOCAL_TTS, c2.generation))
        assertEquals(SpeechOwner.NONE, arbiter.currentOwner())
    }

    @Test
    fun offlineTtsVoiceSelector_producesDistinctFriendlyNamesForVariantIds() {
        val idc = OfflineTtsVoiceSelector.formatFriendlyVoiceName("id-id-x-idc-local", "id-ID", Voice.QUALITY_HIGH)
        val idf = OfflineTtsVoiceSelector.formatFriendlyVoiceName("id-id-x-idf-local", "id-ID", Voice.QUALITY_HIGH)
        val multi = OfflineTtsVoiceSelector.formatFriendlyVoiceName("id-id-x-multi-local#male_1", "id-ID", Voice.QUALITY_VERY_HIGH)

        assertEquals("IDC (id-ID · HQ)", idc)
        assertEquals("IDF (id-ID · HQ)", idf)
        assertNotEquals(idc, idf)
        assertTrue(multi.contains("Multi"))
        assertTrue(multi.contains("HQ+"))
    }

    @Test
    fun offlineTtsVoiceSelector_filtersNetworkAndNotInstalledVoices() {
        val candidates = listOf(
            OfflineVoiceOption(
                name = "id-id-x-idc-network",
                displayName = "IDC (id-ID · HQ+)",
                localeTag = "id-ID",
                quality = Voice.QUALITY_VERY_HIGH,
                latency = 400,
                isOffline = false,
                isInstalled = true,
            ),
            OfflineVoiceOption(
                name = "id-id-x-ide-local",
                displayName = "IDE (id-ID · HQ)",
                localeTag = "id-ID",
                quality = Voice.QUALITY_HIGH,
                latency = 150,
                isOffline = true,
                isInstalled = false,
            ),
            OfflineVoiceOption(
                name = "id-id-x-idf-local",
                displayName = "IDF (id-ID · HQ)",
                localeTag = "id-ID",
                quality = Voice.QUALITY_HIGH,
                latency = 200,
                isOffline = true,
                isInstalled = true,
            ),
            OfflineVoiceOption(
                name = "id-id-x-idc-local",
                displayName = "IDC (id-ID · Std)",
                localeTag = "id-ID",
                quality = Voice.QUALITY_NORMAL,
                latency = 100,
                isOffline = true,
                isInstalled = true,
            ),
        )

        val ranked = OfflineTtsVoiceSelector.rankOfflineCandidates(candidates, "id")
        assertEquals(2, ranked.size)
        assertEquals("id-id-x-idf-local", ranked.first().name)
        assertEquals("id-id-x-idc-local", ranked.last().name)

        // Preferred installed offline voice wins even if lower quality
        val rankedWithPref = OfflineTtsVoiceSelector.rankOfflineCandidates(
            candidates = candidates,
            targetLanguageTag = "id",
            preferredVoiceName = "id-id-x-idc-local",
        )
        assertEquals("id-id-x-idc-local", rankedWithPref.first().name)
    }
}
