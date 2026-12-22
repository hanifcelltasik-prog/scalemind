package com.scalemind.core.vision

import com.scalemind.core.vision.training.FrameQualityAnalyzer
import com.scalemind.core.vision.training.FrameQualityIssue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameQualityAnalyzerTest {
    @Test
    fun detectsDarkOverexposedBlurryAndSharpFrames() {
        val w = 16
        val h = 16
        val dark = IntArray(w * h) { 0xFF0A0A0A.toInt() }
        assertEquals(FrameQualityIssue.TOO_DARK, FrameQualityAnalyzer.analyzeArgb(dark, w, h).issue)

        val bright = IntArray(w * h) { 0xFFFAFAFA.toInt() }
        assertEquals(FrameQualityIssue.OVEREXPOSED, FrameQualityAnalyzer.analyzeArgb(bright, w, h).issue)

        val flat = IntArray(w * h) { 0xFF808080.toInt() }
        assertEquals(FrameQualityIssue.BLURRY, FrameQualityAnalyzer.analyzeArgb(flat, w, h).issue)

        // Checkerboard pattern has strong edge gradients (sharp)
        val sharp = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if ((x + y) % 2 == 0) 0xFF202020.toInt() else 0xFFD0D0D0.toInt()
        }
        val report = FrameQualityAnalyzer.analyzeArgb(sharp, w, h)
        assertEquals(FrameQualityIssue.NONE, report.issue)
        assertTrue(report.isAcceptable)
        assertTrue(report.compositeScore > 0.7f)
    }
}
