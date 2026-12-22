package com.scalemind.core.vision

import com.scalemind.core.vision.camera.FrameCompressor
import com.scalemind.core.vision.contract.NormalizedBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameCompressorTest {
    @Test
    fun computeTargetSizePreservesAspectRatio() {
        val land = FrameCompressor.computeTargetSize(1280, 960, 640)
        assertEquals(640, land.width)
        assertEquals(480, land.height)

        val small = FrameCompressor.computeTargetSize(320, 240, 640)
        assertEquals(320, small.width)
        assertEquals(240, small.height)
    }

    @Test
    fun computePaddedRoiClampsInsideFrameBounds() {
        val roi = FrameCompressor.computePaddedRoi(
            box = NormalizedBox(0.0f, 0.0f, 0.5f, 0.5f),
            srcWidth = 640,
            srcHeight = 480,
            paddingRatio = 0.14f,
        )
        assertEquals(0, roi.left)
        assertEquals(0, roi.top)
        assertTrue(roi.width in 320..640)
        assertTrue(roi.height in 240..480)
    }
}
