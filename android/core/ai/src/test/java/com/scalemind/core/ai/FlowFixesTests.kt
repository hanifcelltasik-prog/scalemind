package com.scalemind.core.ai

import com.scalemind.core.ai.proactive.AutoTareMode
import com.scalemind.core.ai.proactive.ContainerProfileInfo
import com.scalemind.core.ai.proactive.ProactiveEvent
import com.scalemind.core.ai.proactive.ScaleProactiveEngine
import com.scalemind.core.ai.recipe.NoteRecipeParser
import com.scalemind.core.ai.recipe.RecipeRunnerEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowFixesTests {

    @Test
    fun detectUnLockedContainerHintReturnsMatchOnlyWhileUnlocked() {
        val engine = ScaleProactiveEngine()
        val bowl = ContainerProfileInfo(
            id = 1,
            containerKey = "mangkok_besar",
            name = "Mangkok Besar",
            tareWeightGrams = 250f,
            toleranceGrams = 4f,
            autoTareEnabled = false,
        )
        engine.containers = listOf(bowl)

        // Below threshold -> null
        assertNull(engine.detectUnLockedContainerHint(2.0f))

        // Unmatched weight -> null
        assertNull(engine.detectUnLockedContainerHint(120.0f))

        // Matching vessel while unlocked -> returns vessel hint for Niaga warning banner
        val hint = engine.detectUnLockedContainerHint(251.5f)
        assertNotNull(hint)
        assertEquals("Mangkok Besar", hint?.name)

        // Once locked via verified TARE -> warning hint must disappear
        engine.onContainerApplied(bowl, 251.5f)
        assertNull(engine.detectUnLockedContainerHint(251.5f))
    }

    @Test
    fun forceEvaluateCurrentEmitsContainerDetectedOnSettledLoad() {
        val engine = ScaleProactiveEngine()
        val cup = ContainerProfileInfo(
            id = 2,
            containerKey = "gelas_kaca",
            name = "Gelas Kaca",
            tareWeightGrams = 180f,
            toleranceGrams = 3.5f,
            autoTareEnabled = true,
        )
        engine.containers = listOf(cup)
        engine.autoTareMode = AutoTareMode.CONFIRM

        // Unstable reading must not force-fire
        assertNull(engine.forceEvaluateCurrent(180.2f, 25f, isStable = false, flowRateGs = 1.5f, nowMs = 1000L))

        // Settled reading triggers ContainerDetected immediately (used when switching to Niaga)
        val ev = engine.forceEvaluateCurrent(180.2f, 25f, isStable = true, flowRateGs = 0f, nowMs = 1500L)
        assertTrue(ev is ProactiveEvent.ContainerDetected)
        val cd = ev as ProactiveEvent.ContainerDetected
        assertEquals("Gelas Kaca", cd.matched?.name)
    }

    @Test
    fun engineDetectsContainerFromLiveWeightEvenWhenUiHoldWeightIsFrozen() {
        val engine = ScaleProactiveEngine(settleDebounceMs = 400L)
        val bowl = ContainerProfileInfo(
            id = 3,
            containerKey = "baskom_biru",
            name = "Baskom Biru",
            tareWeightGrams = 300f,
            toleranceGrams = 5f,
            autoTareEnabled = false,
        )
        engine.containers = listOf(bowl)
        engine.autoTareMode = AutoTareMode.CONFIRM

        // Simulate raw live telemetry stream advancing while UI HOLD display would stay at 0g
        assertTrue(engine.onFrame(300.5f, 26f, isStable = true, flowRateGs = 0f, thermalThresholdC = 60f, nowMs = 1000L).isEmpty())
        val events = engine.onFrame(300.4f, 26f, isStable = true, flowRateGs = 0f, thermalThresholdC = 60f, nowMs = 1500L)
        assertEquals(1, events.size)
        val detected = events.first() as ProactiveEvent.ContainerDetected
        assertEquals("Baskom Biru", detected.matched?.name)
        assertEquals(300.4f, detected.grossGrams, 0.01f)
    }

    @Test
    fun recipeRunnerSetLanguageUpdatesActivePromptImmediately() {
        val steps = NoteRecipeParser.parseFromNote(
            "V60",
            "1. Taruh filter & tare\n2. Tuang 15g kopi",
        )
        val runner = RecipeRunnerEngine()
        runner.start("V60", steps, noteId = 1L, currentWeightG = 0f, nowMs = 1000L, isId = true)
        runner.nextStep(nowMs = 1500L) // step 2: add 15g

        val idFeedback = runner.state.value.feedbackText
        assertTrue("Expected Indonesian prompt, got: $idFeedback", idFeedback.contains("Tuang") || idFeedback.contains("Tambah"))

        runner.setLanguage(isId = false)
        val enFeedback = runner.state.value.feedbackText
        assertTrue("Expected English prompt, got: $enFeedback", enFeedback.contains("Add") || enFeedback.contains("Pour") || enFeedback.contains("15.0g"))

        runner.setLanguage(isId = true)
        val backToId = runner.state.value.feedbackText
        assertTrue("Expected Indonesian prompt again, got: $backToId", backToId.contains("Tuang") || backToId.contains("Tambah"))
    }
}
