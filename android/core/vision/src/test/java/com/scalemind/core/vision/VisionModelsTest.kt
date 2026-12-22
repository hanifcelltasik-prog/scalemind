package com.scalemind.core.vision

import com.scalemind.core.vision.contract.DetectedObject
import com.scalemind.core.vision.contract.NormalizedBox
import com.scalemind.core.vision.contract.TriggerReason
import com.scalemind.core.vision.contract.VisionConfig
import com.scalemind.core.vision.contract.VisionDetectionSnapshot
import com.scalemind.core.vision.contract.VisionTriggerMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionModelsTest {
    @Test
    fun defaultConfigHasTotalDisableAndEventDriven() {
        val cfg = VisionConfig()
        assertFalse(cfg.enabled)
        assertEquals(VisionTriggerMode.EVENT_DRIVEN, cfg.mode)
        assertEquals(333L, cfg.minFrameIntervalMs)
        assertEquals(5.0f, cfg.stableWeightDeltaGrams, 0.001f)
        assertEquals(1_800L, cfg.eventCooldownMs)
        assertEquals(0.45f, cfg.minConfidence, 0.001f)
        assertEquals(10, cfg.maxDetections)
        assertEquals(640, cfg.maxSnapshotDimensionPx)
        assertEquals(75, cfg.jpegQuality)
    }

    @Test
    fun normalizedBoxClampsInvertedAndOutOfBoundsValues() {
        val inv = NormalizedBox(left = 0.8f, top = 0.9f, right = 0.2f, bottom = 0.1f)
        assertEquals(0f, inv.areaRatio, 0.0001f)

        val over = NormalizedBox(left = -0.5f, top = -0.1f, right = 1.4f, bottom = 0.5f)
        assertEquals(0.5f, over.areaRatio, 0.0001f)
    }

    @Test
    fun compactContextSummaryFormatsEmptyAndPopulatedSnapshots() {
        val empty = VisionDetectionSnapshot(
            objects = emptyList(),
            modelId = "m1",
            modelLabel = "default",
            inferenceMs = 42L,
            frameWidth = 640,
            frameHeight = 480,
            timestampMs = 1_000L,
            triggerReason = TriggerReason.LIVE_THROTTLED,
        )
        assertEquals("model=default detections=none age_ms=250", empty.toCompactContextSummary(1_250L))

        val populated = empty.copy(
            objects = listOf(
                DetectedObject(43, "bottle", 0.873f, NormalizedBox(0.1f, 0.1f, 0.4f, 0.6f)),
                DetectedObject(46, "cup", 0.612f, NormalizedBox(0.5f, 0.2f, 0.8f, 0.7f)),
            ),
        )
        val summary = populated.toCompactContextSummary(1_420L)
        assertTrue(summary.contains("bottle(0.87)"))
        assertTrue(summary.contains("cup(0.61)"))
        assertTrue(summary.contains("age_ms=420"))
    }
}
