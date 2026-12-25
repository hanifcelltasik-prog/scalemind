package com.scalemind.core.vision

import com.scalemind.core.vision.contract.DetectedObject
import com.scalemind.core.vision.contract.NormalizedBox
import com.scalemind.core.vision.detector.DetectionPostProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionPostProcessorTest {

    @Test
    fun computeIoU_disjointAndIdentical() {
        val a = NormalizedBox(0.0f, 0.0f, 0.4f, 0.4f)
        val b = NormalizedBox(0.6f, 0.6f, 1.0f, 1.0f)
        assertEquals(0f, DetectionPostProcessor.computeIoU(a, b), 1e-5f)
        assertEquals(1f, DetectionPostProcessor.computeIoU(a, a), 1e-5f)
    }

    @Test
    fun applyClassAgnosticNms_suppressesOverlappingDifferentLabels() {
        val d1 = DetectedObject(1, "apple", 0.91f, NormalizedBox(0.10f, 0.10f, 0.50f, 0.50f))
        val d2 = DetectedObject(2, "orange", 0.72f, NormalizedBox(0.12f, 0.12f, 0.48f, 0.48f))
        val d3 = DetectedObject(3, "cup", 0.65f, NormalizedBox(0.60f, 0.20f, 0.92f, 0.75f))

        val result = DetectionPostProcessor.applyClassAgnosticNms(
            detections = listOf(d2, d3, d1),
            iouThreshold = 0.45f,
            maxOutput = 5,
        )

        assertEquals(2, result.size)
        assertEquals("apple", result[0].label)
        assertEquals("cup", result[1].label)
        assertTrue(result[0].confidence >= result[1].confidence)
    }
}
