package com.scalemind.feature.barista

import com.scalemind.feature.barista.engine.BaristaBrewMode
import com.scalemind.feature.barista.engine.BaristaBrewState
import com.scalemind.feature.barista.engine.BaristaCueAdvisor
import com.scalemind.feature.barista.engine.BaristaVoiceCue
import com.scalemind.feature.barista.engine.BrewFsmSnapshot
import com.scalemind.feature.barista.engine.RatioKind
import com.scalemind.feature.barista.engine.SaturationPhase
import org.junit.Assert.assertTrue
import org.junit.Test

class BaristaCueAdvisorTest {

    private fun snap(
        mode: BaristaBrewMode,
        state: BaristaBrewState,
        currentG: Float,
        targetG: Float,
        elapsedMs: Long,
        satSlow: Boolean = false,
    ) = BrewFsmSnapshot(
        mode = mode,
        state = state,
        ratioKind = if (mode == BaristaBrewMode.ESPRESSO) RatioKind.POWDER_LIQUID else RatioKind.POWDER_WATER,
        doseGrams = if (mode == BaristaBrewMode.ESPRESSO) 18f else 15f,
        currentWeightGrams = currentG,
        flowRateGs = 3.5f,
        elapsedMillis = elapsedMs,
        liveRatio = if (mode == BaristaBrewMode.ESPRESSO) currentG / 18f else currentG / 15f,
        targetWaterGrams = targetG,
        targetRatio = if (mode == BaristaBrewMode.ESPRESSO) targetG / 18f else targetG / 15f,
        frozenWeightGrams = null,
        frozenElapsedMillis = null,
        pauseRemainingSeconds = null,
        countdownRemainingSeconds = null,
        saturationPhase = if (state == BaristaBrewState.SATURATING) SaturationPhase.TIMING else SaturationPhase.HIDDEN,
        saturationElapsedMillis = if (satSlow) 8_500L else 2_000L,
        saturationSlowWarning = satSlow,
        missingSetupFields = emptyList(),
    )

    @Test
    fun `emits pour over near reached exceeded and fast finish cues once`() {
        val advisor = BaristaCueAdvisor()
        val near = advisor.evaluate(snap(BaristaBrewMode.POUR_OVER, BaristaBrewState.BREWING, 205f, 225f, 30_000L))
        assertTrue(near.contains(BaristaVoiceCue.HAND_NEAR))
        assertTrue(near.contains(BaristaVoiceCue.HAND_FAST_FINISH))

        val reached = advisor.evaluate(snap(BaristaBrewMode.POUR_OVER, BaristaBrewState.BREWING, 224f, 225f, 35_000L))
        assertTrue(reached.contains(BaristaVoiceCue.HAND_REACHED))
        assertTrue(advisor.evaluate(snap(BaristaBrewMode.POUR_OVER, BaristaBrewState.BREWING, 224f, 225f, 36_000L)).isEmpty())

        val exceeded = advisor.evaluate(snap(BaristaBrewMode.POUR_OVER, BaristaBrewState.BREWING, 240f, 225f, 40_000L))
        assertTrue(exceeded.contains(BaristaVoiceCue.HAND_EXCEEDED))
    }

    @Test
    fun `emits espresso saturation started and slow warnings`() {
        val advisor = BaristaCueAdvisor()
        val sat = advisor.evaluate(snap(BaristaBrewMode.ESPRESSO, BaristaBrewState.SATURATING, 0.5f, 36f, 2_000L, satSlow = false))
        assertTrue(sat.contains(BaristaVoiceCue.ESPRESSO_SATURATION_STARTED))

        val slow = advisor.evaluate(snap(BaristaBrewMode.ESPRESSO, BaristaBrewState.SATURATING, 0.8f, 36f, 8_500L, satSlow = true))
        assertTrue(slow.contains(BaristaVoiceCue.ESPRESSO_SATURATION_SLOW))
    }
}
