package com.scalemind.core.ui

import com.scalemind.core.ui.audio.ScaleBeepEngine
import com.scalemind.core.ui.audio.ScaleBeepEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScaleBeepEngineTest {

    @Test
    fun masterOffSilencesEveryEventIncludingUrgent() {
        val engine = ScaleBeepEngine()
        engine.masterEnabled = false

        assertNull(engine.onFrame(0f, isStable = false, agentSpeaking = false, nowMs = 1000L))
        assertNull(engine.onFrame(150f, isStable = true, agentSpeaking = false, nowMs = 1500L))
        assertFalse(engine.shouldPlay(ScaleBeepEvent.THERMAL_CRITICAL, nowMs = 2000L))
        assertFalse(engine.shouldPlay(ScaleBeepEvent.TARE_ERROR, nowMs = 2000L))
        assertFalse(engine.shouldPlay(ScaleBeepEvent.LINK_LOST, nowMs = 2000L))
    }

    @Test
    fun stableLockFiresOnUnstableToStableTransitionAndRespectsCooldown() {
        val engine = ScaleBeepEngine()
        // Initial frame seeds state (no spurious beep on connect)
        assertNull(engine.onFrame(0f, isStable = true, agentSpeaking = false, nowMs = 1000L))

        // Unstable ramp (small delta < 5g so no WEIGHT_CHANGE yet)
        assertNull(engine.onFrame(3.0f, isStable = false, agentSpeaking = false, nowMs = 1200L))

        // Transitions to stable >= 1g -> STABLE_LOCK!
        assertEquals(
            ScaleBeepEvent.STABLE_LOCK,
            engine.onFrame(3.2f, isStable = true, agentSpeaking = false, nowMs = 1500L),
        )

        // Immediate jitter unstable -> stable within cooldown -> suppressed
        assertNull(engine.onFrame(4.8f, isStable = false, agentSpeaking = false, nowMs = 2000L))
        assertNull(engine.onFrame(4.8f, isStable = true, agentSpeaking = false, nowMs = 2200L))

        // After 2.5s cooldown & >= 1g weight change -> fires again
        assertNull(engine.onFrame(6.0f, isStable = false, agentSpeaking = false, nowMs = 4200L))
        assertEquals(
            ScaleBeepEvent.STABLE_LOCK,
            engine.onFrame(6.0f, isStable = true, agentSpeaking = false, nowMs = 4300L),
        )
    }

    @Test
    fun weightChangeIgnoresSmallJitterAndFiresOnSignificantDelta() {
        val engine = ScaleBeepEngine()
        engine.beepOnStable = false
        assertNull(engine.onFrame(100f, isStable = true, agentSpeaking = false, nowMs = 1000L))

        // Small jitter (< 5g) must not beep
        assertNull(engine.onFrame(102.5f, isStable = false, agentSpeaking = false, nowMs = 1200L))
        assertNull(engine.onFrame(104.0f, isStable = false, agentSpeaking = false, nowMs = 1400L))

        // Jump >= 5g triggers WEIGHT_CHANGE
        assertEquals(
            ScaleBeepEvent.WEIGHT_CHANGE,
            engine.onFrame(112.0f, isStable = false, agentSpeaking = false, nowMs = 1600L),
        )

        // Within 1.2s cooldown -> suppressed
        assertNull(engine.onFrame(130.0f, isStable = false, agentSpeaking = false, nowMs = 2000L))

        // After cooldown -> fires again
        assertEquals(
            ScaleBeepEvent.WEIGHT_CHANGE,
            engine.onFrame(140.0f, isStable = false, agentSpeaking = false, nowMs = 3000L),
        )
    }

    @Test
    fun quietModeSuppressesNormalAndMediumButKeepsUrgentAndAction() {
        val engine = ScaleBeepEngine()
        engine.quietModeEnabled = true

        assertFalse(engine.shouldPlay(ScaleBeepEvent.STABLE_LOCK, nowMs = 1000L))
        assertFalse(engine.shouldPlay(ScaleBeepEvent.WEIGHT_CHANGE, nowMs = 1000L))
        assertFalse(engine.shouldPlay(ScaleBeepEvent.CONTAINER_DETECTED, nowMs = 1000L))
        assertFalse(engine.shouldPlay(ScaleBeepEvent.ZERO_DRIFT, nowMs = 1000L))

        assertTrue(engine.shouldPlay(ScaleBeepEvent.TARE_OK, nowMs = 1000L))
        assertTrue(engine.shouldPlay(ScaleBeepEvent.SNAPSHOT_SAVED, nowMs = 1000L))
        assertTrue(engine.shouldPlay(ScaleBeepEvent.TARE_ERROR, nowMs = 1000L))
        assertTrue(engine.shouldPlay(ScaleBeepEvent.THERMAL_CRITICAL, nowMs = 1000L))
        assertTrue(engine.shouldPlay(ScaleBeepEvent.LINK_LOST, nowMs = 1000L))
    }

    @Test
    fun agentSpeakingBlocksNormalBeepsButAllowsUrgentAlerts() {
        val engine = ScaleBeepEngine()
        assertNull(engine.onFrame(0f, isStable = false, agentSpeaking = true, nowMs = 1000L))
        assertNull(engine.onFrame(50f, isStable = true, agentSpeaking = true, nowMs = 1500L))
        assertFalse(engine.shouldPlay(ScaleBeepEvent.WEIGHT_CHANGE, agentSpeaking = true, nowMs = 2000L))

        // Urgent thermal warning MUST still alert even while AI is speaking
        assertTrue(engine.shouldPlay(ScaleBeepEvent.THERMAL_CRITICAL, agentSpeaking = true, nowMs = 2000L))
    }

    @Test
    fun pttEventsWorkInQuietModeAndWhileSpeakingWithCooldown() {
        val engine = ScaleBeepEngine()
        engine.quietModeEnabled = true

        assertTrue(engine.shouldPlay(ScaleBeepEvent.PTT_START, agentSpeaking = true, nowMs = 1000L))
        assertFalse(engine.shouldPlay(ScaleBeepEvent.PTT_START, agentSpeaking = true, nowMs = 1100L))
        assertTrue(engine.shouldPlay(ScaleBeepEvent.PTT_START, agentSpeaking = true, nowMs = 1250L))

        assertTrue(engine.shouldPlay(ScaleBeepEvent.PTT_STOP, agentSpeaking = true, nowMs = 2000L))
        assertFalse(engine.shouldPlay(ScaleBeepEvent.PTT_STOP, agentSpeaking = true, nowMs = 2150L))
        assertTrue(engine.shouldPlay(ScaleBeepEvent.PTT_STOP, agentSpeaking = true, nowMs = 2250L))

        assertTrue(engine.shouldPlay(ScaleBeepEvent.PTT_DENIED, agentSpeaking = false, nowMs = 3000L))
        assertFalse(engine.shouldPlay(ScaleBeepEvent.PTT_DENIED, agentSpeaking = false, nowMs = 3300L))
        assertTrue(engine.shouldPlay(ScaleBeepEvent.PTT_DENIED, agentSpeaking = false, nowMs = 3450L))
    }
}
