package com.scalemind.feature.barista

import com.scalemind.feature.barista.engine.BaristaBrewFsm
import com.scalemind.feature.barista.engine.BaristaBrewMode
import com.scalemind.feature.barista.engine.BaristaBrewState
import com.scalemind.feature.barista.engine.BrewSideEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BaristaBrewFsmTest {

    @Test
    fun `pour over dosing stabilizes and ignores single spike noise`() {
        val fsm = BaristaBrewFsm(BaristaBrewMode.POUR_OVER, initialDoseGrams = 15f, initialTargetRatio = 15f)
        // Dose 15g stable for 1.5s -> ARMED
        fsm.onTelemetry(15.0f, 0f, 0L)
        val armed = fsm.onTelemetry(15.0f, 0f, 1_600L)
        assertEquals(BaristaBrewState.ARMED, armed.snapshot.state)

        // Single brief vibration spike of 0.55g must NOT auto-start brewing
        val spike = fsm.onTelemetry(15.55f, 0.2f, 1_700L)
        assertEquals(BaristaBrewState.ARMED, spike.snapshot.state)
        assertFalse(spike.sideEffects.contains(BrewSideEffect.BrewStarted))

        // Sustained pour >= 0.8g burst triggers BREWING
        val pour = fsm.onTelemetry(16.2f, 3.5f, 1_750L)
        assertEquals(BaristaBrewState.BREWING, pour.snapshot.state)
        assertTrue(pour.sideEffects.contains(BrewSideEffect.BrewStarted))
    }

    @Test
    fun `pour over auto pauses on server lift and freezes after 40s timeout`() {
        val fsm = BaristaBrewFsm(BaristaBrewMode.POUR_OVER, initialDoseGrams = 15f, initialTargetRatio = 15f)
        fsm.lockDoseAndArm(0L, 15f)
        fsm.onTelemetry(15.0f, 0f, 100L)
        fsm.onTelemetry(16.5f, 4.0f, 150L) // BREWING
        fsm.onTelemetry(115.0f, 4.0f, 20_000L) // 100g brewed

        // Server lifted (>50g sudden drop)
        val paused = fsm.onTelemetry(0f, 0f, 21_000L)
        assertEquals(BaristaBrewState.PAUSED, paused.snapshot.state)
        assertTrue(paused.sideEffects.contains(BrewSideEffect.BrewAutoPaused))

        // Exceed 40s pause timeout -> AUTO_FREEZE
        val frozen = fsm.onTelemetry(0f, 0f, 62_000L)
        assertEquals(BaristaBrewState.AUTO_FREEZE, frozen.snapshot.state)
        assertEquals(100f, frozen.snapshot.frozenWeightGrams ?: 0f, 0.1f)
        assertTrue(frozen.sideEffects.contains(BrewSideEffect.BrewAutoFrozen))
    }

    @Test
    fun `espresso auto tares cup then freezes on cup removal`() {
        val fsm = BaristaBrewFsm(BaristaBrewMode.ESPRESSO, initialDoseGrams = 18f, initialTargetRatio = 2f)
        fsm.onTelemetry(120f, 0f, 0L)
        val tareReq = fsm.onTelemetry(120f, 0f, 1_100L)
        assertEquals(BaristaBrewState.TARE_SETTLING, tareReq.snapshot.state)
        assertTrue(tareReq.sideEffects.contains(BrewSideEffect.RequestAutoTare))

        fsm.onTelemetry(0f, 0f, 1_300L)
        val armed = fsm.onTelemetry(0f, 0f, 1_600L)
        assertEquals(BaristaBrewState.ARMED, armed.snapshot.state)

        val started = fsm.onTelemetry(1.2f, 1.5f, 2_000L)
        assertEquals(BaristaBrewState.BREWING, started.snapshot.state)

        fsm.onTelemetry(36f, 1.5f, 28_000L)
        val frozen = fsm.onTelemetry(0f, 0f, 29_000L)
        assertEquals(BaristaBrewState.AUTO_FREEZE, frozen.snapshot.state)
        assertEquals(36f, frozen.snapshot.frozenWeightGrams ?: 0f, 0.1f)
    }

    @Test
    fun `post tare cooldown blocks immediate false auto start`() {
        val fsm = BaristaBrewFsm(BaristaBrewMode.POUR_OVER, initialDoseGrams = 15f, initialTargetRatio = 15f)
        fsm.lockDoseAndArm(1_000L, 0f)
        fsm.onTareExecuted(1_000L)
        val duringCooldown = fsm.onTelemetry(2.0f, 2.0f, 1_100L)
        assertEquals(BaristaBrewState.ARMED, duringCooldown.snapshot.state)
    }

    @Test
    fun `explicit pause and resume preserve elapsed time`() {
        val fsm = BaristaBrewFsm(BaristaBrewMode.MANUAL, initialDoseGrams = 15f, initialTargetRatio = 15f)
        fsm.startBrewing(1_000L)
        val paused = fsm.pauseBrewing(6_000L)
        assertEquals(BaristaBrewState.PAUSED, paused.snapshot.state)
        assertEquals(5_000L, paused.snapshot.elapsedMillis)

        val resumed = fsm.resumeBrewing(16_000L)
        assertEquals(BaristaBrewState.BREWING, resumed.snapshot.state)
        assertEquals(8_000L, fsm.snapshot(19_000L).elapsedMillis)
    }
}
