package com.scalemind.core.vision.training

import android.graphics.Bitmap
import kotlin.math.abs

enum class FrameQualityIssue {
    NONE,
    TOO_DARK,
    OVEREXPOSED,
    BLURRY,
}

data class FrameQualityReport(
    val brightness: Float,
    val sharpness: Float,
    val issue: FrameQualityIssue,
) {
    val isAcceptable: Boolean get() = issue == FrameQualityIssue.NONE
    val compositeScore: Float
        get() {
            val lightScore = 1f - (abs(brightness - 0.5f) * 2f).coerceIn(0f, 1f)
            val sharpScore = (sharpness / 0.12f).coerceIn(0f, 1f)
            return (0.4f * lightScore + 0.6f * sharpScore).coerceIn(0f, 1f)
        }
}

/**
 * Ultra-fast (< 1 ms) brightness & edge-gradient sharpness analyzer.
 * Pure-JVM entry point `analyzeArgb(...)` allows direct unit testing without Android runtime.
 */
object FrameQualityAnalyzer {
    const val MIN_BRIGHTNESS = 0.16f
    const val MAX_BRIGHTNESS = 0.90f
    const val MIN_SHARPNESS = 0.025f

    fun analyzeArgb(pixels: IntArray, width: Int, height: Int): FrameQualityReport {
        if (pixels.isEmpty() || width < 3 || height < 3) {
            return FrameQualityReport(0f, 0f, FrameQualityIssue.TOO_DARK)
        }
        val luma = FloatArray(width * height)
        var sum = 0f
        for (i in 0 until width * height) {
            val c = pixels[i]
            val r = ((c shr 16) and 0xFF) / 255f
            val g = ((c shr 8) and 0xFF) / 255f
            val b = (c and 0xFF) / 255f
            val y = 0.299f * r + 0.587f * g + 0.114f * b
            luma[i] = y
            sum += y
        }
        val meanBrightness = (sum / (width * height)).coerceIn(0f, 1f)

        // Mean absolute forward-neighbor gradient (captures both 1px fine texture and wider edges)
        var gradSum = 0f
        var gradCount = 0
        for (y in 0 until height - 1) {
            val row = y * width
            for (x in 0 until width - 1) {
                val idx = row + x
                val gx = abs(luma[idx + 1] - luma[idx])
                val gy = abs(luma[idx + width] - luma[idx])
                gradSum += (gx + gy) * 0.5f
                gradCount++
            }
        }
        val sharpness = if (gradCount > 0) (gradSum / gradCount).coerceIn(0f, 1f) else 0f

        val issue = when {
            meanBrightness < MIN_BRIGHTNESS -> FrameQualityIssue.TOO_DARK
            meanBrightness > MAX_BRIGHTNESS -> FrameQualityIssue.OVEREXPOSED
            sharpness < MIN_SHARPNESS -> FrameQualityIssue.BLURRY
            else -> FrameQualityIssue.NONE
        }
        return FrameQualityReport(
            brightness = meanBrightness,
            sharpness = sharpness,
            issue = issue,
        )
    }

    fun analyzeBitmap(bitmap: Bitmap): FrameQualityReport {
        val targetW = 64
        val targetH = 64
        val scaled = if (bitmap.width != targetW || bitmap.height != targetH) {
            Bitmap.createScaledBitmap(bitmap, targetW, targetH, false)
        } else {
            bitmap
        }
        val pixels = IntArray(targetW * targetH)
        return try {
            scaled.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
            analyzeArgb(pixels, targetW, targetH)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }
}
