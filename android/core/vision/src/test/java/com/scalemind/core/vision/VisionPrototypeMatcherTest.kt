package com.scalemind.core.vision

import android.graphics.Color
import com.scalemind.core.vision.training.VisionPrototypeMatcher
import com.scalemind.core.vision.training.VisionPrototypeSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionPrototypeMatcherTest {
    @Test
    fun matchesRedAppleVsYellowBananaOfflineWithWeightPrior() {
        val redPixels = IntArray(64) { 0xFFD92626.toInt() }
        val yellowPixels = IntArray(64) { 0xFFF2D62E.toInt() }

        val redVec = VisionPrototypeMatcher.extractSignatureFromArgb(redPixels, 8, 8)
        val yellowVec = VisionPrototypeMatcher.extractSignatureFromArgb(yellowPixels, 8, 8)

        val samples = listOf(
            VisionPrototypeSample(
                id = "s1",
                label = "Apel Merah",
                category = "BUAH",
                featureVector = redVec,
                typicalWeightGrams = 180f,
            ),
            VisionPrototypeSample(
                id = "s2",
                label = "Pisang",
                category = "BUAH",
                featureVector = yellowVec,
                typicalWeightGrams = 120f,
            ),
        )

        val matchesApple = VisionPrototypeMatcher.match(redVec, samples, liveWeightGrams = 175f)
        assertTrue(matchesApple.isNotEmpty())
        assertEquals("Apel Merah", matchesApple.first().label)
        assertTrue(matchesApple.first().similarity > 0.9f)

        val matchesBanana = VisionPrototypeMatcher.match(yellowVec, samples, liveWeightGrams = 118f)
        assertTrue(matchesBanana.isNotEmpty())
        assertEquals("Pisang", matchesBanana.first().label)
    }
}
