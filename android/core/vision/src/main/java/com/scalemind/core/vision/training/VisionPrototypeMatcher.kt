package com.scalemind.core.vision.training

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.scalemind.core.vision.contract.NormalizedBox
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

enum class VisionMatchSensitivity(
    val minSimilarity: Float,
    val minMargin: Float,
) {
    STRICT(minSimilarity = 0.78f, minMargin = 0.08f),
    BALANCED(minSimilarity = 0.68f, minMargin = 0.04f),
    RELAXED(minSimilarity = 0.58f, minMargin = 0.02f),
    ;

    companion object {
        fun fromName(raw: String?): VisionMatchSensitivity =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: BALANCED
    }
}

enum class MatchDecision {
    MATCHED_HIGH,
    MATCHED_BORDERLINE,
    UNKNOWN_REJECTED,
}

data class VisionPrototypeSample(
    val id: String,
    val label: String,
    val category: String = "BUAH",
    val featureVector: FloatArray,
    val embeddingType: String = VisionPrototypeMatcher.EMBEDDING_TYPE_HSV28,
    val typicalWeightGrams: Float? = null,
    val qualityScore: Float = 1.0f,
    val thumbnailPath: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
)

data class VisionPrototypeMatch(
    val label: String,
    val category: String,
    val similarity: Float,
    val visualScore: Float,
    val weightBonus: Float,
    val sampleCount: Int,
    val decision: MatchDecision = MatchDecision.MATCHED_HIGH,
)

data class VisionMatchResult(
    val topMatches: List<VisionPrototypeMatch>,
    val decision: MatchDecision,
    val margin: Float,
)

enum class ClassHealthStatus {
    OPTIMAL,    // >= 5 compatible samples
    ACCEPTABLE, // 3..4 compatible samples
    LOW,        // 1..2 compatible samples
}

data class ClassHealthSummary(
    val label: String,
    val totalCount: Int,
    val compatibleCount: Int,
    val legacyCount: Int,
    val outlierSampleIds: Set<String>,
    val status: ClassHealthStatus,
)

data class DatasetHealthReport(
    val totalSamples: Int,
    val compatibleSamples: Int,
    val legacyIncompatibleSamples: Int,
    val classes: List<ClassHealthSummary>,
)

data class CachedClassPrototype(
    val labelKey: String,
    val label: String,
    val category: String,
    val embeddingType: String,
    val centroid: FloatArray,
    val weightMean: Float?,
    val weightStd: Float?,
    val sampleCount: Int,
)

/**
 * Thread-safe prototype centroid cache keyed by (datasetVersion, embeddingType).
 * Eliminates recomputing 2-pass weighted centroids on every live frame or multi-object ROI.
 */
class PrototypeCentroidCache {
    @Volatile
    private var cachedKey: Pair<Int, String>? = null

    @Volatile
    private var cachedPrototypes: List<CachedClassPrototype> = emptyList()

    fun invalidate() {
        cachedKey = null
        cachedPrototypes = emptyList()
    }

    fun getOrBuild(
        datasetVersion: Int,
        embeddingType: String,
        samples: List<VisionPrototypeSample>,
    ): List<CachedClassPrototype> {
        val key = datasetVersion to embeddingType
        if (cachedKey == key) return cachedPrototypes
        synchronized(this) {
            if (cachedKey == key) return cachedPrototypes
            val built = VisionPrototypeMatcher.buildCachedPrototypes(samples, embeddingType)
            cachedPrototypes = built
            cachedKey = key
            return built
        }
    }
}

/**
 * Exponential Moving Average (EMA) smoother for real-time frame-by-frame cosine scores.
 * Prevents wildly flickering confidence bars in Vision Studio Test mode.
 */
class TemporalMatchSmoother(
    private val alpha: Float = 0.35f,
) {
    private val emaByLabel = LinkedHashMap<String, Float>()
    private val metaByLabel = LinkedHashMap<String, VisionPrototypeMatch>()

    fun reset() {
        emaByLabel.clear()
        metaByLabel.clear()
    }

    fun update(raw: VisionMatchResult, sensitivity: VisionMatchSensitivity): VisionMatchResult {
        if (raw.topMatches.isEmpty()) {
            val iter = emaByLabel.entries.iterator()
            while (iter.hasNext()) {
                val e = iter.next()
                val decayed = e.value * (1f - alpha)
                if (decayed < 0.05f) {
                    iter.remove()
                    metaByLabel.remove(e.key)
                } else {
                    e.setValue(decayed)
                }
            }
            if (emaByLabel.isEmpty()) return raw
        } else {
            val seen = HashSet<String>()
            for (m in raw.topMatches) {
                val k = m.label.trim().lowercase()
                seen.add(k)
                val prev = emaByLabel[k]
                // Zero-prior on first frame so a 1-frame spike cannot immediately beat an established class.
                emaByLabel[k] = if (prev == null) {
                    if (emaByLabel.isEmpty()) m.similarity else alpha * m.similarity
                } else {
                    alpha * m.similarity + (1f - alpha) * prev
                }
                metaByLabel[k] = m
            }
            val iter = emaByLabel.entries.iterator()
            while (iter.hasNext()) {
                val e = iter.next()
                if (e.key !in seen) {
                    val decayed = e.value * (1f - alpha * 0.6f)
                    if (decayed < 0.05f) {
                        iter.remove()
                        metaByLabel.remove(e.key)
                    } else {
                        e.setValue(decayed)
                    }
                }
            }
        }

        val ranked = emaByLabel.entries
            .mapNotNull { (k, score) ->
                metaByLabel[k]?.copy(similarity = score.coerceIn(0f, 1f))
            }
            .sortedByDescending { it.similarity }
        if (ranked.isEmpty()) return raw

        val top1 = ranked.first()
        val margin = if (ranked.size >= 2) (top1.similarity - ranked[1].similarity).coerceAtLeast(0f) else 1f
        val decision = when {
            top1.similarity < sensitivity.minSimilarity -> MatchDecision.UNKNOWN_REJECTED
            ranked.size >= 2 && margin < sensitivity.minMargin -> MatchDecision.MATCHED_BORDERLINE
            top1.similarity >= (sensitivity.minSimilarity + 0.08f).coerceAtMost(0.95f) -> MatchDecision.MATCHED_HIGH
            else -> MatchDecision.MATCHED_BORDERLINE
        }
        val annotated = ranked.take(3).mapIndexed { idx, item ->
            item.copy(decision = if (idx == 0) decision else MatchDecision.UNKNOWN_REJECTED)
        }
        return VisionMatchResult(topMatches = annotated, decision = decision, margin = margin)
    }
}

/**
 * Lightweight, 100% offline few-shot object recognizer supporting:
 * - Semantic 1024-D MobileNetV3-Small embeddings (preferred) AND 28-D HSV fallback
 * - Outlier-resistant weighted multi-shot L2 centroids
 * - Open-set unknown rejection (minimum similarity + top1-top2 margin)
 * - Gaussian scale-weight late sensor fusion (using raw Float grams)
 */
object VisionPrototypeMatcher {
    const val EMBEDDING_TYPE_HSV28 = "HSV_28"
    const val EMBEDDING_TYPE_MOBILENET_V3 = "MOBILENET_V3_1024"

    const val HUE_BINS = 12
    const val SAT_BINS = 6
    const val VAL_BINS = 6
    const val FEATURE_DIM = HUE_BINS + SAT_BINS + VAL_BINS + 4 // 28

    fun extractSignatureFromArgb(
        pixels: IntArray,
        width: Int,
        height: Int,
        areaRatio: Float = 1.0f,
    ): FloatArray {
        val vec = FloatArray(FEATURE_DIM)
        if (pixels.isEmpty() || width <= 0 || height <= 0) return vec

        var satSum = 0f
        var valSum = 0f
        var count = 0
        val step = (pixels.size / 1_600).coerceAtLeast(1)

        var i = 0
        while (i < pixels.size) {
            val c = pixels[i]
            val r = ((c shr 16) and 0xFF) / 255f
            val g = ((c shr 8) and 0xFF) / 255f
            val b = (c and 0xFF) / 255f

            val maxC = maxOf(r, g, b)
            val minC = minOf(r, g, b)
            val delta = maxC - minC
            val s = if (maxC <= 0f) 0f else delta / maxC
            val v = maxC
            val h = when {
                delta <= 0f -> 0f
                maxC == r -> (60f * (((g - b) / delta) % 6f)).let { if (it < 0f) it + 360f else it }
                maxC == g -> 60f * (((b - r) / delta) + 2f)
                else -> 60f * (((r - g) / delta) + 4f)
            }

            val hBin = ((h / 360f) * HUE_BINS).toInt().coerceIn(0, HUE_BINS - 1)
            val sBin = (s * SAT_BINS).toInt().coerceIn(0, SAT_BINS - 1)
            val vBin = (v * VAL_BINS).toInt().coerceIn(0, VAL_BINS - 1)

            vec[hBin] += 0.2f + s * 0.8f
            vec[HUE_BINS + sBin] += 1f
            vec[HUE_BINS + SAT_BINS + vBin] += 1f

            satSum += s
            valSum += v
            count++
            i += step
        }

        val inv = if (count > 0) 1f / count else 0f
        for (k in 0 until (HUE_BINS + SAT_BINS + VAL_BINS)) {
            vec[k] *= inv
        }
        val aspect = (width.toFloat() / height.toFloat()).coerceIn(0.2f, 5.0f) / 5.0f
        vec[HUE_BINS + SAT_BINS + VAL_BINS + 0] = aspect
        vec[HUE_BINS + SAT_BINS + VAL_BINS + 1] = areaRatio.coerceIn(0f, 1f)
        vec[HUE_BINS + SAT_BINS + VAL_BINS + 2] = satSum * inv
        vec[HUE_BINS + SAT_BINS + VAL_BINS + 3] = valSum * inv

        return l2Normalize(vec)
    }

    fun extractSignatureFromBitmap(
        bitmap: Bitmap,
        cropBox: NormalizedBox? = null,
    ): FloatArray {
        val c = cropBox?.clamped()
        val x = if (c != null) (c.left * bitmap.width).toInt().coerceIn(0, (bitmap.width - 1).coerceAtLeast(0)) else 0
        val y = if (c != null) (c.top * bitmap.height).toInt().coerceIn(0, (bitmap.height - 1).coerceAtLeast(0)) else 0
        val w = if (c != null) ((c.right - c.left) * bitmap.width).toInt().coerceIn(1, bitmap.width - x) else bitmap.width
        val h = if (c != null) ((c.bottom - c.top) * bitmap.height).toInt().coerceIn(1, bitmap.height - y) else bitmap.height

        val targetW = w.coerceAtMost(64)
        val targetH = h.coerceAtMost(64)
        val cropped = if (x != 0 || y != 0 || w != bitmap.width || h != bitmap.height) {
            Bitmap.createBitmap(bitmap, x, y, w, h)
        } else {
            bitmap
        }
        val scaled = if (cropped.width != targetW || cropped.height != targetH) {
            Bitmap.createScaledBitmap(cropped, targetW, targetH, true)
        } else {
            cropped
        }

        val pixels = IntArray(targetW * targetH)
        return try {
            scaled.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
            extractSignatureFromArgb(
                pixels = pixels,
                width = targetW,
                height = targetH,
                areaRatio = c?.areaRatio ?: 1.0f,
            )
        } finally {
            if (scaled !== cropped && scaled !== bitmap) scaled.recycle()
            if (cropped !== bitmap) cropped.recycle()
        }
    }

    fun extractSignatureFromJpeg(jpegBytes: ByteArray): FloatArray? = runCatching {
        val opts = BitmapFactory.Options().apply {
            inSampleSize = 4
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts) ?: return null
        try {
            extractSignatureFromBitmap(bmp, null)
        } finally {
            bmp.recycle()
        }
    }.getOrNull()

    /**
     * Precomputes outlier-resistant weighted L2 centroids and weight distributions per class
     * for a single compatible embedding space.
     */
    fun buildCachedPrototypes(
        samples: List<VisionPrototypeSample>,
        embeddingType: String,
    ): List<CachedClassPrototype> {
        val compatible = samples.filter {
            it.embeddingType == embeddingType && it.featureVector.isNotEmpty()
        }
        if (compatible.isEmpty()) return emptyList()

        return compatible.groupBy { it.label.trim().lowercase() }.mapNotNull { (key, classSamples) ->
            val dim = classSamples.first().featureVector.size
            val sameDim = classSamples.filter { it.featureVector.size == dim }
            if (sameDim.isEmpty()) return@mapNotNull null
            val first = sameDim.first()
            val centroid = computeWeightedCentroid(sameDim)
            val weights = sameDim.mapNotNull { it.typicalWeightGrams }.filter { it > 1f }
            val mean = if (weights.isNotEmpty()) weights.average().toFloat() else null
            val std = if (mean != null) {
                if (weights.size >= 2) {
                    val variance = weights.sumOf { ((it - mean) * (it - mean)).toDouble() } / weights.size
                    sqrt(variance.toFloat()).coerceAtLeast(mean * 0.12f)
                } else {
                    (mean * 0.20f).coerceAtLeast(5f)
                }
            } else {
                null
            }
            CachedClassPrototype(
                labelKey = key,
                label = first.label,
                category = first.category,
                embeddingType = embeddingType,
                centroid = centroid,
                weightMean = mean,
                weightStd = std,
                sampleCount = sameDim.size,
            )
        }
    }

    /**
     * Fast O(C * D) evaluation against precomputed cached prototypes.
     */
    fun evaluateAgainstCached(
        queryVector: FloatArray,
        cachedPrototypes: List<CachedClassPrototype>,
        liveWeightGrams: Float? = null,
        weightFusionEnabled: Boolean = true,
        sensitivity: VisionMatchSensitivity = VisionMatchSensitivity.BALANCED,
    ): VisionMatchResult {
        val compatible = cachedPrototypes.filter { it.centroid.size == queryVector.size }
        if (compatible.isEmpty() || queryVector.isEmpty()) {
            return VisionMatchResult(emptyList(), MatchDecision.UNKNOWN_REJECTED, 0f)
        }

        val normQuery = l2Normalize(queryVector)
        val ranked = compatible.map { proto ->
            val visualScore = cosineSimilarity(normQuery, proto.centroid)
            val weightBonus = if (
                weightFusionEnabled &&
                liveWeightGrams != null &&
                liveWeightGrams > 1f &&
                proto.weightMean != null &&
                proto.weightStd != null
            ) {
                val z = abs(liveWeightGrams - proto.weightMean) / proto.weightStd
                (0.08f * exp(-(z * z) * 0.5)).toFloat()
            } else {
                0f
            }
            val totalScore = (visualScore + weightBonus).coerceIn(0f, 1f)
            VisionPrototypeMatch(
                label = proto.label,
                category = proto.category,
                similarity = totalScore,
                visualScore = visualScore,
                weightBonus = weightBonus,
                sampleCount = proto.sampleCount,
            )
        }.sortedByDescending { it.similarity }

        val top1 = ranked.first()
        val margin = if (ranked.size >= 2) (top1.similarity - ranked[1].similarity).coerceAtLeast(0f) else 1f
        val decision = when {
            top1.similarity < sensitivity.minSimilarity -> MatchDecision.UNKNOWN_REJECTED
            ranked.size >= 2 && margin < sensitivity.minMargin -> MatchDecision.MATCHED_BORDERLINE
            top1.similarity >= (sensitivity.minSimilarity + 0.08f).coerceAtMost(0.95f) -> MatchDecision.MATCHED_HIGH
            else -> MatchDecision.MATCHED_BORDERLINE
        }

        val annotated = ranked.take(3).mapIndexed { index, item ->
            item.copy(decision = if (index == 0) decision else MatchDecision.UNKNOWN_REJECTED)
        }
        return VisionMatchResult(
            topMatches = annotated,
            decision = decision,
            margin = margin,
        )
    }

    /**
     * Evaluates query vector against compatible trained classes using:
     * 1. Quality- & intra-class-consistency-weighted L2 centroid per class
     * 2. Optional Gaussian scale-weight bonus (max +0.08) when live weight is valid
     * 3. Threshold + top1-top2 margin gate for open-set unknown rejection
     */
    fun evaluateWithRejection(
        queryVector: FloatArray,
        embeddingType: String,
        samples: List<VisionPrototypeSample>,
        liveWeightGrams: Float? = null,
        weightFusionEnabled: Boolean = true,
        sensitivity: VisionMatchSensitivity = VisionMatchSensitivity.BALANCED,
    ): VisionMatchResult {
        val cached = buildCachedPrototypes(samples, embeddingType)
        return evaluateAgainstCached(
            queryVector = queryVector,
            cachedPrototypes = cached,
            liveWeightGrams = liveWeightGrams,
            weightFusionEnabled = weightFusionEnabled,
            sensitivity = sensitivity,
        )
    }

    /**
     * Class-balanced quality/consistency eviction (inspired by Partitioning Reservoir Sampling).
     * Never wipes out small healthy classes via FIFO; evicts legacy incompatible samples first,
     * then the lowest quality*consistency sample inside the largest class.
     */
    fun evictClassBalanced(
        samples: List<VisionPrototypeSample>,
        maxGlobal: Int = VisionPrototypeStore.MAX_SAMPLES,
        maxPerClass: Int = VisionPrototypeStore.MAX_SAMPLES_PER_CLASS,
        preferredEmbeddingType: String = EMBEDDING_TYPE_MOBILENET_V3,
    ): Pair<List<VisionPrototypeSample>, List<VisionPrototypeSample>> {
        val kept = samples.toMutableList()
        val dropped = mutableListOf<VisionPrototypeSample>()

        fun pickLowestValueIndex(candidates: List<VisionPrototypeSample>): Int {
            if (candidates.size == 1) return 0
            // 1. Always evict legacy incompatible embedding type first
            val legacyIdx = candidates.indexOfFirst { it.embeddingType != preferredEmbeddingType }
            if (legacyIdx >= 0) return legacyIdx

            // 2. Score by qualityScore * consistency to class centroid
            val sameDim = candidates.filter { it.featureVector.isNotEmpty() }
            val dim = sameDim.firstOrNull()?.featureVector?.size ?: 0
            val centroid = if (dim > 0 && candidates.all { it.featureVector.size == dim }) {
                computeWeightedCentroid(candidates)
            } else {
                null
            }
            var worstIdx = 0
            var worstScore = Float.MAX_VALUE
            candidates.forEachIndexed { idx, s ->
                val cons = if (centroid != null && s.featureVector.size == centroid.size) {
                    cosineSimilarity(l2Normalize(s.featureVector), centroid).coerceIn(0.1f, 1f)
                } else {
                    0.5f
                }
                val value = s.qualityScore.coerceIn(0.1f, 1f) * cons
                if (value < worstScore) {
                    worstScore = value
                    worstIdx = idx
                }
            }
            return worstIdx
        }

        // Phase 1: enforce per-class cap
        val labels = kept.map { it.label.trim().lowercase() }.distinct()
        for (lbl in labels) {
            while (true) {
                val classItems = kept.filter { it.label.trim().lowercase() == lbl }
                if (classItems.size <= maxPerClass) break
                val victim = classItems[pickLowestValueIndex(classItems)]
                kept.remove(victim)
                dropped.add(victim)
            }
        }

        // Phase 2: enforce global cap by evicting from the largest class first
        while (kept.size > maxGlobal) {
            val grouped = kept.groupBy { it.label.trim().lowercase() }
            val largestClass = grouped.values.maxByOrNull { it.size } ?: break
            val victim = largestClass[pickLowestValueIndex(largestClass)]
            kept.remove(victim)
            dropped.add(victim)
        }

        return kept to dropped
    }

    /**
     * Backward-compatible convenience wrapper returning only accepted matches.
     */
    fun match(
        queryVector: FloatArray,
        samples: List<VisionPrototypeSample>,
        liveWeightGrams: Float? = null,
        minSimilarity: Float = 0.68f,
        embeddingType: String = EMBEDDING_TYPE_HSV28,
    ): List<VisionPrototypeMatch> {
        val sens = when {
            minSimilarity >= 0.76f -> VisionMatchSensitivity.STRICT
            minSimilarity <= 0.60f -> VisionMatchSensitivity.RELAXED
            else -> VisionMatchSensitivity.BALANCED
        }
        val result = evaluateWithRejection(
            queryVector = queryVector,
            embeddingType = embeddingType,
            samples = samples,
            liveWeightGrams = liveWeightGrams,
            sensitivity = sens,
        )
        return if (result.decision == MatchDecision.UNKNOWN_REJECTED) {
            emptyList()
        } else {
            result.topMatches.filter { it.similarity >= minSimilarity }
        }
    }

    fun computeWeightedCentroid(samples: List<VisionPrototypeSample>): FloatArray {
        val dim = samples.first().featureVector.size
        if (samples.size == 1) return l2Normalize(samples.first().featureVector)

        // Step 1: initial quality-weighted mean
        val initial = FloatArray(dim)
        for (s in samples) {
            val w = s.qualityScore.coerceIn(0.25f, 1.0f)
            val norm = l2Normalize(s.featureVector)
            for (i in 0 until dim) initial[i] += norm[i] * w
        }
        val meanInit = l2Normalize(initial)

        // Step 2: down-weight outlier shots that disagree strongly with the class cluster
        val refined = FloatArray(dim)
        for (s in samples) {
            val norm = l2Normalize(s.featureVector)
            val consistency = cosineSimilarity(norm, meanInit).coerceIn(0.1f, 1.0f)
            val w = s.qualityScore.coerceIn(0.25f, 1.0f) * consistency
            for (i in 0 until dim) refined[i] += norm[i] * w
        }
        return l2Normalize(refined)
    }

    private fun computeGaussianWeightBonus(liveWeightG: Float, samples: List<VisionPrototypeSample>): Float {
        val weights = samples.mapNotNull { it.typicalWeightGrams }.filter { it > 1f }
        if (weights.isEmpty()) return 0f
        val mean = weights.average().toFloat()
        val std = if (weights.size >= 2) {
            val variance = weights.sumOf { ((it - mean) * (it - mean)).toDouble() } / weights.size
            sqrt(variance.toFloat()).coerceAtLeast(mean * 0.12f)
        } else {
            (mean * 0.20f).coerceAtLeast(5f)
        }
        val z = abs(liveWeightG - mean) / std
        // Smooth Gaussian likelihood bonus up to +0.08
        return (0.08f * exp(-(z * z) * 0.5)).toFloat()
    }

    fun analyzeDatasetHealth(
        samples: List<VisionPrototypeSample>,
        activeEmbeddingType: String,
        outlierThreshold: Float = 0.55f,
    ): DatasetHealthReport {
        val grouped = samples.groupBy { it.label.trim().lowercase() }
        var compatibleTotal = 0
        var legacyTotal = 0
        val summaries = grouped.values.map { classSamples ->
            val label = classSamples.first().label
            val compat = classSamples.filter { it.embeddingType == activeEmbeddingType }
            val legacy = classSamples.size - compat.size
            compatibleTotal += compat.size
            legacyTotal += legacy

            val outliers = if (compat.size >= 3) {
                val centroid = computeWeightedCentroid(compat)
                compat.filter { cosineSimilarity(l2Normalize(it.featureVector), centroid) < outlierThreshold }
                    .map { it.id }
                    .toSet()
            } else {
                emptySet()
            }

            val status = when {
                compat.size >= 5 -> ClassHealthStatus.OPTIMAL
                compat.size >= 3 -> ClassHealthStatus.ACCEPTABLE
                else -> ClassHealthStatus.LOW
            }
            ClassHealthSummary(
                label = label,
                totalCount = classSamples.size,
                compatibleCount = compat.size,
                legacyCount = legacy,
                outlierSampleIds = outliers,
                status = status,
            )
        }.sortedBy { it.label.lowercase() }

        return DatasetHealthReport(
            totalSamples = samples.size,
            compatibleSamples = compatibleTotal,
            legacyIncompatibleSamples = legacyTotal,
            classes = summaries,
        )
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0f
        var na = 0f
        var nb = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na * nb)
        return if (denom <= 1e-6f) 0f else (dot / denom).coerceIn(0f, 1f)
    }

    private fun l2Normalize(v: FloatArray): FloatArray {
        var sumSq = 0f
        for (x in v) sumSq += x * x
        val norm = sqrt(sumSq)
        if (norm <= 1e-6f) return v.copyOf()
        return FloatArray(v.size) { v[it] / norm }
    }
}

/**
 * Local JSON v2 store (`filesDir/vision_models/vision_prototypes.json`) + small 96px JPEG thumbnails
 * in `filesDir/vision_models/thumbs/`. Backward-compatible with v1 records.
 */
class VisionPrototypeStore(context: Context) {
    private val modelsDir = File(context.applicationContext.filesDir, "vision_models").apply { mkdirs() }
    private val thumbsDir = File(modelsDir, "thumbs").apply { mkdirs() }
    private val file = File(modelsDir, "vision_prototypes.json")

    @Synchronized
    fun loadAll(): List<VisionPrototypeSample> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val raw = file.readText().trim()
            val arr = if (raw.startsWith("{")) {
                JSONObject(raw).optJSONArray("samples") ?: JSONArray()
            } else {
                JSONArray(raw)
            }
            parseSamplesArray(arr)
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveThumbnail(sampleId: String, jpegBytes: ByteArray): String? = runCatching {
        thumbsDir.mkdirs()
        val dst = File(thumbsDir, "$sampleId.jpg")
        dst.writeBytes(jpegBytes)
        dst.absolutePath
    }.getOrNull()

    @Synchronized
    fun addSample(sample: VisionPrototypeSample): List<VisionPrototypeSample> {
        val current = loadAll()
        val combined = current + sample
        val (kept, dropped) = VisionPrototypeMatcher.evictClassBalanced(
            samples = combined,
            maxGlobal = MAX_SAMPLES,
            maxPerClass = MAX_SAMPLES_PER_CLASS,
        )
        dropped.forEach { d -> d.thumbnailPath?.let { p -> runCatching { File(p).delete() } } }
        saveAll(kept)
        return kept
    }

    fun currentDatasetVersion(): Int = datasetVersion.get()

    fun countIncompatibleSamples(activeEmbeddingType: String): Int =
        loadAll().count { it.embeddingType != activeEmbeddingType }

    @Synchronized
    fun deleteById(sampleId: String): List<VisionPrototypeSample> {
        val current = loadAll()
        current.filter { it.id == sampleId }.forEach { s ->
            s.thumbnailPath?.let { p -> runCatching { File(p).delete() } }
        }
        val next = current.filterNot { it.id == sampleId }
        saveAll(next)
        return next
    }

    @Synchronized
    fun deleteByLabel(label: String): List<VisionPrototypeSample> {
        val target = label.trim().lowercase()
        val current = loadAll()
        current.filter { it.label.trim().lowercase() == target }.forEach { s ->
            s.thumbnailPath?.let { p -> runCatching { File(p).delete() } }
        }
        val next = current.filterNot { it.label.trim().lowercase() == target }
        saveAll(next)
        return next
    }

    @Synchronized
    fun exportDatasetJson(): String {
        val root = JSONObject()
            .put("version", SCHEMA_VERSION)
            .put("exported_at_ms", System.currentTimeMillis())
            .put("samples", serializeSamples(loadAll()))
        return root.toString()
    }

    @Synchronized
    fun importDatasetJson(jsonText: String): Result<Int> = runCatching {
        val trimmed = jsonText.trim()
        val arr = if (trimmed.startsWith("{")) {
            JSONObject(trimmed).optJSONArray("samples") ?: JSONArray()
        } else {
            JSONArray(trimmed)
        }
        val imported = parseSamplesArray(arr)
        val mergedRaw = (loadAll() + imported).distinctBy { it.id }
        val (kept, dropped) = VisionPrototypeMatcher.evictClassBalanced(
            samples = mergedRaw,
            maxGlobal = MAX_SAMPLES,
            maxPerClass = MAX_SAMPLES_PER_CLASS,
        )
        dropped.forEach { d -> d.thumbnailPath?.let { p -> runCatching { File(p).delete() } } }
        saveAll(kept)
        imported.size
    }

    @Synchronized
    fun clearAll() {
        runCatching { thumbsDir.deleteRecursively() }
        runCatching { file.delete() }
    }

    private fun parseSamplesArray(arr: JSONArray): List<VisionPrototypeSample> =
        (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            val vecArr = obj.optJSONArray("vec") ?: return@mapNotNull null
            val vec = FloatArray(vecArr.length()) { idx -> vecArr.optDouble(idx, 0.0).toFloat() }
            if (vec.isEmpty()) return@mapNotNull null
            val inferredType = if (obj.has("emb_type")) {
                obj.optString("emb_type", VisionPrototypeMatcher.EMBEDDING_TYPE_HSV28)
            } else if (vec.size == 1024) {
                VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3
            } else {
                VisionPrototypeMatcher.EMBEDDING_TYPE_HSV28
            }
            VisionPrototypeSample(
                id = obj.optString("id"),
                label = obj.optString("label"),
                category = obj.optString("category", "BUAH"),
                featureVector = vec,
                embeddingType = inferredType,
                typicalWeightGrams = if (obj.has("weight_g") && !obj.isNull("weight_g")) {
                    obj.optDouble("weight_g").toFloat()
                } else {
                    null
                },
                qualityScore = obj.optDouble("quality", 1.0).toFloat().coerceIn(0.1f, 1.0f),
                thumbnailPath = obj.optString("thumb_path", "").takeIf { it.isNotBlank() && File(it).exists() },
                createdAtMs = obj.optLong("created_at_ms", 0L),
            )
        }

    private fun serializeSamples(list: List<VisionPrototypeSample>): JSONArray {
        val arr = JSONArray()
        for (s in list) {
            val vecArr = JSONArray()
            s.featureVector.forEach { vecArr.put(it.toDouble()) }
            val obj = JSONObject()
                .put("id", s.id)
                .put("label", s.label)
                .put("category", s.category)
                .put("emb_type", s.embeddingType)
                .put("quality", s.qualityScore.toDouble())
                .put("vec", vecArr)
                .put("created_at_ms", s.createdAtMs)
            if (s.typicalWeightGrams != null) obj.put("weight_g", s.typicalWeightGrams.toDouble())
            if (s.thumbnailPath != null) obj.put("thumb_path", s.thumbnailPath)
            arr.put(obj)
        }
        return arr
    }

    private fun saveAll(list: List<VisionPrototypeSample>) {
        val root = JSONObject()
            .put("version", SCHEMA_VERSION)
            .put("samples", serializeSamples(list))
        runCatching { file.writeText(root.toString()) }
        datasetVersion.incrementAndGet()
    }

    companion object {
        const val SCHEMA_VERSION = 2
        const val MAX_SAMPLES = 240
        const val MAX_SAMPLES_PER_CLASS = 15
        private val datasetVersion = AtomicInteger(1)
    }
}
