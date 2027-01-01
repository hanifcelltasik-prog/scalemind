package com.scalemind.feature.barista

import com.scalemind.feature.barista.engine.BrewCoachEngine
import com.scalemind.feature.barista.engine.CoachCueEvent
import com.scalemind.feature.barista.engine.CoachStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrewCoachEngineTest {

    private val stages = listOf(
        CoachStage(1, "Bloom", 45f, 0, 45, "Saturate"),
        CoachStage(2, "Main Pour", 150f, 45, 45, "Spiral pour"),
    )

    @Test
    fun `emits one shot pre transition and target reached cues`() {
        val engine = BrewCoachEngine(stages, targetToleranceGrams = 2.0f, preTransitionLeadSeconds = 3)

        val firstPre = engine.evaluate(elapsedSeconds = 42, currentMassGrams = 40f)
        assertTrue(firstPre.cues.any { it is CoachCueEvent.PreStageTransition })

        val secondPre = engine.evaluate(elapsedSeconds = 43, currentMassGrams = 40f)
        assertTrue(secondPre.cues.none { it is CoachCueEvent.PreStageTransition })

        val hit = engine.evaluate(elapsedSeconds = 44, currentMassGrams = 45.5f)
        assertTrue(hit.isWithinTargetWindow)
        assertTrue(hit.cues.any { it is CoachCueEvent.TargetMassReached })

        val repeatHit = engine.evaluate(elapsedSeconds = 44, currentMassGrams = 45.5f)
        assertTrue(repeatHit.cues.none { it is CoachCueEvent.TargetMassReached })

        engine.reset()
        val afterReset = engine.evaluate(elapsedSeconds = 42, currentMassGrams = 45f)
        assertEquals(2, afterReset.cues.size)
    }
}
