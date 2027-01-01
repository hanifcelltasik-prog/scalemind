package com.scalemind.core.vision

import com.scalemind.core.vision.contract.TriggerReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionBypassGateTest {

    @Test
    fun bypassLocalInferenceDropsFramesWhenNoCapturePending() {
        // Inactive always drops
        assertFalse(
            VisionRuntimeCoordinator.shouldAnalyzeGate(
                isActive = false,
                hasPendingRequest = true,
                bypassLocalInference = false,
                triggerReason = TriggerReason.LIVE_THROTTLED,
            ),
        )

        // When NOT bypassing, normal trigger reason allows frame
        assertTrue(
            VisionRuntimeCoordinator.shouldAnalyzeGate(
                isActive = true,
                hasPendingRequest = false,
                bypassLocalInference = false,
                triggerReason = TriggerReason.LIVE_THROTTLED,
            ),
        )

        // When bypassing (CLOUD_LIVE_DIRECT) with NO pending capture, drop zero-alloc
        assertFalse(
            VisionRuntimeCoordinator.shouldAnalyzeGate(
                isActive = true,
                hasPendingRequest = false,
                bypassLocalInference = true,
                triggerReason = TriggerReason.LIVE_THROTTLED,
            ),
        )

        // When bypassing WITH a pending capture (Scan / Tap-to-Ask / tool / 1 FPS), allow frame
        assertTrue(
            VisionRuntimeCoordinator.shouldAnalyzeGate(
                isActive = true,
                hasPendingRequest = true,
                bypassLocalInference = true,
                triggerReason = null,
            ),
        )
    }

    @Test
    fun snapshotProfilesHaveExpectedDimensionsAndQuality() {
        assertEquals(512, SnapshotProfile.LIVE_STREAM.maxDimensionPx)
        assertEquals(65, SnapshotProfile.LIVE_STREAM.jpegQuality)
        assertEquals(960, SnapshotProfile.INSPECT_HD.maxDimensionPx)
        assertEquals(80, SnapshotProfile.INSPECT_HD.jpegQuality)
        assertEquals(768, SnapshotProfile.ROI_CROP.maxDimensionPx)
        assertEquals(82, SnapshotProfile.ROI_CROP.jpegQuality)
    }
}
