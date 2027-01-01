package com.scalemind.feature.barista

import com.scalemind.feature.barista.engine.BaristaBrewFsm
import com.scalemind.feature.barista.engine.BaristaBrewMode
import com.scalemind.feature.barista.engine.BaristaBrewState
import com.scalemind.feature.barista.engine.BrewSideEffect
import com.scalemind.feature.barista.engine.MissingSetupField
import com.scalemind.feature.barista.engine.RatioKind
import com.scalemind.feature.barista.engine.SaturationPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BaristaBrewFsmTest {

    @Test
    fun `pour over dosing stabilizes and ignores single spike noise`() {
        val fsm = BaristaBrewFsm(BaristaBrewMode.POUR_OVER, initialDoseGrams = 15f, initialTargetRatio = 15f)
        assertEquals(RatioKind.POWDER_WATER, fsm.snapshot(0L).ratioKind)

        fsm.onTelemetry(15.0f, 0f, 0L)
        val armed = fsm.onTelemetry(15.0f, 0f, 1_600L)
        assertEquals(BaristaBrewState.ARMED, armed.snapshot.state)

        val spike = fsm.onTelemetry(15.55f, 0.2f, 1_700L)
        assertEquals(BaristaBrewState.ARMED, spike.snapshot.state)
        assertFalse(spike.sideEffects.contains(BrewSideEffect.BrewStarted))

        val pour = fsm.onTelemetry(16.2f, 3.5f, 1_750L)
        assertEquals(BaristaBrewState.BREWING, pour.snapshot.state)
        assertTrue(pour.sideEffects.contains(BrewSideEffect.BrewStarted))
    }

    @Test
    fun `optional pour over countdown transitions ARMED_COUNTDOWN to ARMED`() {
        val fsm = BaristaBrewFsm(
            initialMode = BaristaBrewMode.POUR_OVER,
            initialDoseGrams = 15f,
            initialTargetRatio = 15f,
            initialCountdownEnabled = true,
        )
        val cd = fsm.lockDoseAndArm(1_000L, 15f)
        assertEquals(BaristaBrewState.ARMED_COUNTDOWN, cd.state)
        assertEquals(3, cd.countdownRemainingSeconds)

        val t1 = fsm.tick(1_500L)
        assertTrue(t1.sideEffects.any { it is BrewSideEffect.CountdownTick })

        val done = fsm.tick(4_100L)
        assertEquals(BaristaBrewState.ARMED, done.snapshot.state)
        assertTrue(done.sideEffects.contains(BrewSideEffect.CountdownComplete))
    }

    @Test
    fun `pour over auto pauses on server lift and freezes after 40s timeout`() {
        val fsm = BaristaBrewFsm(BaristaBrewMode.POUR_OVER, initialDoseGrams = 15f, initialTargetRatio = 15f)
        fsm.lockDoseAndArm(0L, 15f)
        fsm.onTelemetry(15.0f, 0f, 100L)
        fsm.onTelemetry(16.5f, 4.0f, 150L)
        fsm.onTelemetry(115.0f, 4.0f, 20_000L)

        val paused = fsm.onTelemetry(0f, 0f, 21_000L)
        assertEquals(BaristaBrewState.PAUSED, paused.snapshot.state)
        assertTrue(paused.sideEffects.contains(BrewSideEffect.BrewAutoPaused))

        val frozen = fsm.onTelemetry(0f, 0f, 62_000L)
        assertEquals(BaristaBrewState.AUTO_FREEZE, frozen.snapshot.state)
        assertEquals(100f, frozen.snapshot.frozenWeightGrams ?: 0f, 0.1f)
        assertTrue(frozen.sideEffects.contains(BrewSideEffect.BrewAutoFrozen))
    }

    @Test
    fun `espresso tracks saturation pre infusion and emits slow warning after 8s`() {
        val fsm = BaristaBrewFsm(BaristaBrewMode.ESPRESSO, initialDoseGrams = 18f, initialTargetRatio = 2f)
        assertEquals(RatioKind.POWDER_LIQUID, fsm.snapshot(0L).ratioKind)

        fsm.onTelemetry(120f, 0f, 0L)
        val tareReq = fsm.onTelemetry(120f, 0f, 1_100L)
        assertEquals(BaristaBrewState.TARE_SETTLING, tareReq.snapshot.state)
        assertTrue(tareReq.sideEffects.contains(BrewSideEffect.RequestAutoTare))

        fsm.onTelemetry(0f, 0f, 1_300L)
        val armed = fsm.onTelemetry(0f, 0f, 1_600L)
        assertEquals(BaristaBrewState.ARMED, armed.snapshot.state)

        // First drip enters SATURATING
        val sat = fsm.onTelemetry(0.4f, 0.1f, 2_000L)
        assertEquals(BaristaBrewState.SATURATING, sat.snapshot.state)
        assertEquals(SaturationPhase.TIMING, sat.snapshot.saturationPhase)
        assertTrue(sat.sideEffects.contains(BrewSideEffect.SaturationStarted))

        // Slow drip > 8s triggers warning
        val slow = fsm.onTelemetry(0.8f, 0.1f, 10_200L)
        assertTrue(slow.snapshot.saturationSlowWarning)
        assertTrue(slow.sideEffects.contains(BrewSideEffect.SaturationSlow))

        // Steady flow promotes to BREWING
        val brew = fsm.onTelemetry(2.2f, 1.4f, 11_000L)
        assertEquals(BaristaBrewState.BREWING, brew.snapshot.state)
        assertEquals(SaturationPhase.COMPLETED, brew.snapshot.saturationPhase)
        assertTrue(brew.sideEffects.contains(BrewSideEffect.BrewStarted))

        // Cup removal freezes shot
        fsm.onTelemetry(36f, 1.5f, 28_000L)
        val frozen = fsm.onTelemetry(0f, 0f, 29_000L)
        assertEquals(BaristaBrewState.AUTO_FREEZE, frozen.snapshot.state)
        assertEquals(36f, frozen.snapshot.frozenWeightGrams ?: 0f, 0.1f)
    }

    @Test
    fun `missing setup fields are reported when dose or ratio is zero`() {
        val fsm = BaristaBrewFsm(BaristaBrewMode.ESPRESSO, initialDoseGrams = 0f, initialTargetRatio = 0f)
        val snap = fsm.snapshot(0L)
        assertFalse(snap.isSetupComplete)
        assertTrue(snap.missingSetupFields.contains(MissingSetupField.POWDER_WEIGHT))
        assertTrue(snap.missingSetupFields.contains(MissingSetupField.POWDER_LIQUID_RATIO))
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
