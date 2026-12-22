package com.scalemind.core.vision

import com.scalemind.core.vision.contract.TriggerReason
import com.scalemind.core.vision.contract.VisionConfig
import com.scalemind.core.vision.contract.VisionTriggerMode
import com.scalemind.core.vision.trigger.VisionTriggerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VisionTriggerControllerTest {
    @Test
    fun disabledConfigRejectsAllFramesScaleEventsAndManualRequests() {
        val ctrl = VisionTriggerController(VisionConfig(enabled = false))
        assertNull(ctrl.onScaleReading(100f, true, 1_000L))
        assertNull(ctrl.evaluateFrameGate(1_000L))
        ctrl.requestManualCapture()
        assertNull(ctrl.evaluateFrameGate(1_500L))
    }

    @Test
    fun eventDrivenThrottlesFramesAndEnforcesWeightDeltaAndCooldown() {
        val ctrl = VisionTriggerController(
            VisionConfig(
                enabled = true,
                mode = VisionTriggerMode.EVENT_DRIVEN,
                minFrameIntervalMs = 333L,
                stableWeightDeltaGrams = 5.0f,
                eventCooldownMs = 1_800L,
            ),
        )

        assertEquals(TriggerReason.LIVE_THROTTLED, ctrl.evaluateFrameGate(1_000L))
        assertNull(ctrl.evaluateFrameGate(1_200L))
        assertEquals(TriggerReason.LIVE_THROTTLED, ctrl.evaluateFrameGate(1_333L))

        assertNull(ctrl.onScaleReading(50f, false, 1_500L))
        assertEquals(TriggerReason.SCALE_STABLE_CHANGE, ctrl.onScaleReading(50f, true, 2_000L))
        assertEquals(TriggerReason.SCALE_STABLE_CHANGE, ctrl.evaluateFrameGate(2_010L))

        // Below delta threshold
        assertNull(ctrl.onScaleReading(53f, true, 4_500L))
        // Above delta threshold but inside cooldown
        assertNull(ctrl.onScaleReading(70f, true, 3_000L))
        // Outside cooldown and above delta threshold
        assertEquals(TriggerReason.SCALE_STABLE_CHANGE, ctrl.onScaleReading(70f, true, 3_800L))
    }

    @Test
    fun onDemandIgnoresPeriodicFramesAndAllowsOneShotManualAndToolCaptures() {
        val ctrl = VisionTriggerController(
            VisionConfig(enabled = true, mode = VisionTriggerMode.ON_DEMAND),
        )
        assertNull(ctrl.onScaleReading(100f, true, 1_000L))
        assertNull(ctrl.evaluateFrameGate(1_000L))

        ctrl.requestManualCapture()
        assertEquals(TriggerReason.MANUAL_CAPTURE, ctrl.evaluateFrameGate(1_100L))
        assertNull(ctrl.evaluateFrameGate(2_000L))

        ctrl.requestToolCapture()
        assertEquals(TriggerReason.AI_TOOL_REQUEST, ctrl.evaluateFrameGate(2_100L))
        assertNull(ctrl.evaluateFrameGate(3_000L))
    }
}
