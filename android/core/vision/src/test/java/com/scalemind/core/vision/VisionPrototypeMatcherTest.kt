package com.scalemind.core.vision

import com.scalemind.core.vision.training.ClassHealthStatus
import com.scalemind.core.vision.training.MatchDecision
import com.scalemind.core.vision.training.PrototypeCentroidCache
import com.scalemind.core.vision.training.TemporalMatchSmoother
import com.scalemind.core.vision.training.VisionMatchResult
import com.scalemind.core.vision.training.VisionMatchSensitivity
import com.scalemind.core.vision.training.VisionPrototypeMatch
import com.scalemind.core.vision.training.VisionPrototypeMatcher
import com.scalemind.core.vision.training.VisionPrototypeSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionPrototypeMatcherTest {
    @Test
    fun matchesRedAppleVsYellowBananaOfflineWithWeightFusion() {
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

        val appleRes = VisionPrototypeMatcher.evaluateWithRejection(
            queryVector = redVec,
            embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_HSV28,
            samples = samples,
            liveWeightGrams = 178f,
            sensitivity = VisionMatchSensitivity.BALANCED,
        )
        assertEquals(MatchDecision.MATCHED_HIGH, appleRes.decision)
        assertEquals("Apel Merah", appleRes.topMatches.first().label)
        assertTrue(appleRes.topMatches.first().weightBonus > 0.04f)
    }

    @Test
    fun rejectsUnseenOutOfDistributionObjectAsUnknown() {
        val samples = listOf(
            VisionPrototypeSample(
                id = "a1",
                label = "Apel",
                embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3,
                featureVector = floatArrayOf(1f, 0f, 0f, 0f),
            ),
            VisionPrototypeSample(
                id = "b1",
                label = "Pisang",
                embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3,
                featureVector = floatArrayOf(0f, 1f, 0f, 0f),
            ),
        )
        val unseen = floatArrayOf(0f, 0f, 1f, 0f)
        val result = VisionPrototypeMatcher.evaluateWithRejection(
            queryVector = unseen,
            embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3,
            samples = samples,
            weightFusionEnabled = false,
            sensitivity = VisionMatchSensitivity.BALANCED,
        )
        assertEquals(MatchDecision.UNKNOWN_REJECTED, result.decision)
    }

    @Test
    fun weightedCentroidSuppressesSingleNoisyOutlier() {
        val good1 = floatArrayOf(0.9f, 0.1f, 0f, 0f)
        val good2 = floatArrayOf(0.92f, 0.08f, 0f, 0f)
        val outlier = floatArrayOf(0f, 0f, 1f, 0f)
        val samples = listOf(
            VisionPrototypeSample("1", "Apel", featureVector = good1, qualityScore = 0.95f),
            VisionPrototypeSample("2", "Apel", featureVector = good2, qualityScore = 0.95f),
            VisionPrototypeSample("3", "Apel", featureVector = outlier, qualityScore = 0.30f),
        )
        val centroid = VisionPrototypeMatcher.computeWeightedCentroid(samples)
        val simToGood = VisionPrototypeMatcher.cosineSimilarity(centroid, good1)
        val simToOutlier = VisionPrototypeMatcher.cosineSimilarity(centroid, outlier)
        assertTrue(simToGood > 0.95f)
        assertTrue(simToOutlier < 0.25f)
    }

    @Test
    fun temporalSmootherDampensSingleFrameSpike() {
        val smoother = TemporalMatchSmoother(alpha = 0.35f)
        val stable = VisionMatchResult(
            topMatches = listOf(VisionPrototypeMatch("Apel", "BUAH", 0.90f, 0.90f, 0f, 5, MatchDecision.MATCHED_HIGH)),
            decision = MatchDecision.MATCHED_HIGH,
            margin = 0.50f,
        )
        val spike = VisionMatchResult(
            topMatches = listOf(VisionPrototypeMatch("Jeruk", "BUAH", 0.72f, 0.72f, 0f, 3, MatchDecision.MATCHED_BORDERLINE)),
            decision = MatchDecision.MATCHED_BORDERLINE,
            margin = 0.20f,
        )
        smoother.update(stable, VisionMatchSensitivity.BALANCED)
        val afterSpike = smoother.update(spike, VisionMatchSensitivity.BALANCED)
        assertEquals("Apel", afterSpike.topMatches.first().label)
    }

    @Test
    fun analyzeDatasetHealthFlagsLegacyAndOutliers() {
        val samples = listOf(
            VisionPrototypeSample("1", "Apel", embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3, featureVector = floatArrayOf(1f, 0f, 0f)),
            VisionPrototypeSample("2", "Apel", embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3, featureVector = floatArrayOf(0.98f, 0.1f, 0f)),
            VisionPrototypeSample("3", "Apel", embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3, featureVector = floatArrayOf(0f, 0f, 1f)),
            VisionPrototypeSample("4", "Apel", embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_HSV28, featureVector = floatArrayOf(1f, 0f, 0f)),
        )
        val report = VisionPrototypeMatcher.analyzeDatasetHealth(samples, VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3)
        assertEquals(4, report.totalSamples)
        assertEquals(3, report.compatibleSamples)
        assertEquals(1, report.legacyIncompatibleSamples)
        val apel = report.classes.first()
        assertEquals(ClassHealthStatus.ACCEPTABLE, apel.status)
        assertTrue("3" in apel.outlierSampleIds)
    }

    @Test
    fun centroidCacheReusesInstanceAndInvalidatesOnVersionChange() {
        val cache = PrototypeCentroidCache()
        val samples = listOf(
            VisionPrototypeSample("1", "Apel", embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3, featureVector = floatArrayOf(1f, 0f, 0f)),
            VisionPrototypeSample("2", "Apel", embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3, featureVector = floatArrayOf(0.9f, 0.1f, 0f)),
        )
        val first = cache.getOrBuild(1, VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3, samples)
        val second = cache.getOrBuild(1, VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3, samples)
        assertTrue(first === second)

        val updated = cache.getOrBuild(2, VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3, samples)
        assertTrue(first !== updated)
    }

    @Test
    fun evictClassBalancedDropsLegacyFirstAndProtectsSmallClass() {
        val samples = listOf(
            // Small healthy class (should NEVER be evicted)
            VisionPrototypeSample("s1", "Mangga", embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3, featureVector = floatArrayOf(0f, 1f, 0f), qualityScore = 0.9f),
            // Large class with 1 legacy sample + 3 modern samples
            VisionPrototypeSample("a_leg", "Apel", embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_HSV28, featureVector = floatArrayOf(1f, 0f, 0f), qualityScore = 1.0f),
            VisionPrototypeSample("a1", "Apel", embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3, featureVector = floatArrayOf(1f, 0f, 0f), qualityScore = 0.95f),
            VisionPrototypeSample("a2", "Apel", embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3, featureVector = floatArrayOf(0.98f, 0.1f, 0f), qualityScore = 0.90f),
            VisionPrototypeSample("a3", "Apel", embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3, featureVector = floatArrayOf(0.2f, 0.9f, 0f), qualityScore = 0.40f),
        )
        val (kept, dropped) = VisionPrototypeMatcher.evictClassBalanced(
            samples = samples,
            maxGlobal = 3,
            maxPerClass = 10,
            preferredEmbeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3,
        )
        assertEquals(3, kept.size)
        assertEquals(2, dropped.size)
        // Legacy and low-quality outlier from largest class dropped; Mangga preserved
        assertTrue(dropped.any { it.id == "a_leg" })
        assertTrue(dropped.any { it.id == "a3" })
        assertTrue(kept.any { it.id == "s1" })
    }

    @Test
    fun weightFusionDisabledGivesZeroBonusForMultiObjectSafety() {
        val samples = listOf(
            VisionPrototypeSample("1", "Apel", embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3, featureVector = floatArrayOf(1f, 0f, 0f), typicalWeightGrams = 150f),
        )
        val res = VisionPrototypeMatcher.evaluateWithRejection(
            queryVector = floatArrayOf(0.9f, 0.1f, 0f),
            embeddingType = VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3,
            samples = samples,
            liveWeightGrams = 150f,
            weightFusionEnabled = false,
            sensitivity = VisionMatchSensitivity.BALANCED,
        )
        assertEquals(0f, res.topMatches.first().weightBonus, 1e-6f)
    }
}
