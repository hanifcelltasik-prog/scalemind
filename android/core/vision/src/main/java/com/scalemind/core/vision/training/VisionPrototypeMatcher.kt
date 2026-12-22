package com.scalemind.core.vision.training

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.scalemind.core.vision.contract.NormalizedBox
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

data class VisionPrototypeSample(
    val id: String,
    val label: String,
    val category: String = "BUAH",
    val featureVector: FloatArray,
    val typicalWeightGrams: Float? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
)

data class VisionPrototypeMatch(
    val label: String,
    val category: String,
    val similarity: Float,
    val sampleCount: Int,
)

/**
 * Lightweight, 100% offline few-shot object recognizer (ideal for fruits like Apel, Pisang, Jeruk,
 * or custom kitchen/maker items). Uses a compact 28-dim HSV+shape signature + optional scale weight prior.
 * Pure Kotlin matching runs in < 2 ms with zero backpropagation or heavy NDK overhead.
 */
object VisionPrototypeMatcher {
    const val HUE_BINS = 12
    const val SAT_BINS = 6
    const val VAL_BINS = 6
    const val FEATURE_DIM = HUE_BINS + SAT_BINS + VAL_BINS + 4 // 28

    /**
     * Pure-JVM feature extraction from ARGB pixels so unit tests run without Android runtime.
     */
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

            // Weight hue by saturation so neutral shadows/backgrounds don't dominate fruit colors.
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
        scaled.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
        if (scaled !== cropped && scaled !== bitmap) scaled.recycle()
        if (cropped !== bitmap) cropped.recycle()

        return extractSignatureFromArgb(
            pixels = pixels,
            width = targetW,
            height = targetH,
            areaRatio = c?.areaRatio ?: 1.0f,
        )
    }

    fun extractSignatureFromJpeg(jpegBytes: ByteArray): FloatArray? = runCatching {
        val opts = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = 4
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = android.graphics.BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts)
            ?: return null
        try {
            extractSignatureFromBitmap(bmp, null)
        } finally {
            bmp.recycle()
        }
    }.getOrNull()

    fun match(
        queryVector: FloatArray,
        samples: List<VisionPrototypeSample>,
        liveWeightGrams: Float? = null,
        minSimilarity: Float = 0.68f,
    ): List<VisionPrototypeMatch> {
        if (samples.isEmpty() || queryVector.size != FEATURE_DIM) return emptyList()
        val normQuery = l2Normalize(queryVector)
        val grouped = samples.groupBy { it.label.trim().lowercase() }

        return grouped.mapNotNull { (_, labelSamples) ->
            val first = labelSamples.first()
            val bestScore = labelSamples.maxOf { sample ->
                val cos = cosineSimilarity(normQuery, sample.featureVector)
                val weightBonus = if (liveWeightGrams != null && liveWeightGrams > 1f && sample.typicalWeightGrams != null && sample.typicalWeightGrams > 1f) {
                    val relDiff = abs(liveWeightGrams - sample.typicalWeightGrams) / maxOf(liveWeightGrams, sample.typicalWeightGrams)
                    // Gentle bonus up to +0.08 when scale weight closely matches trained sample
                    (0.08f * exp(-relDiff * 3.0)).toFloat()
                } else {
                    0f
                }
                (cos + weightBonus).coerceIn(0f, 1f)
            }
            if (bestScore >= minSimilarity) {
                VisionPrototypeMatch(
                    label = first.label,
                    category = first.category,
                    similarity = bestScore,
                    sampleCount = labelSamples.size,
                )
            } else {
                null
            }
        }.sortedByDescending { it.similarity }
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
 * Tiny JSON file store for offline Vision prototypes (`filesDir/vision_models/vision_prototypes.json`).
 * Requires zero Room migration and zero background threads.
 */
class VisionPrototypeStore(context: Context) {
    private val file = File(File(context.applicationContext.filesDir, "vision_models").apply { mkdirs() }, "vision_prototypes.json")

    @Synchronized
    fun loadAll(): List<VisionPrototypeSample> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val vecArr = obj.optJSONArray("vec") ?: return@mapNotNull null
                val vec = FloatArray(vecArr.length()) { idx -> vecArr.optDouble(idx, 0.0).toFloat() }
                if (vec.size != VisionPrototypeMatcher.FEATURE_DIM) return@mapNotNull null
                VisionPrototypeSample(
                    id = obj.optString("id"),
                    label = obj.optString("label"),
                    category = obj.optString("category", "BUAH"),
                    featureVector = vec,
                    typicalWeightGrams = if (obj.has("weight_g") && !obj.isNull("weight_g")) {
                        obj.optDouble("weight_g").toFloat()
                    } else {
                        null
                    },
                    createdAtMs = obj.optLong("created_at_ms", 0L),
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun addSample(sample: VisionPrototypeSample): List<VisionPrototypeSample> {
        val next = (loadAll() + sample).takeLast(MAX_SAMPLES)
        saveAll(next)
        return next
    }

    @Synchronized
    fun deleteByLabel(label: String): List<VisionPrototypeSample> {
        val target = label.trim().lowercase()
        val next = loadAll().filterNot { it.label.trim().lowercase() == target }
        saveAll(next)
        return next
    }

    @Synchronized
    fun clearAll() {
        runCatching { file.delete() }
    }

    private fun saveAll(list: List<VisionPrototypeSample>) {
        val arr = JSONArray()
        for (s in list) {
            val vecArr = JSONArray()
            s.featureVector.forEach { vecArr.put(it.toDouble()) }
            val obj = JSONObject()
                .put("id", s.id)
                .put("label", s.label)
                .put("category", s.category)
                .put("vec", vecArr)
                .put("created_at_ms", s.createdAtMs)
            if (s.typicalWeightGrams != null) {
                obj.put("weight_g", s.typicalWeightGrams.toDouble())
            }
            arr.put(obj)
        }
        runCatching { file.writeText(arr.toString()) }
    }

    companion object {
        const val MAX_SAMPLES = 80
    }
}
