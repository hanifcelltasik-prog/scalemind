package com.scalemind.core.vision.detector

import com.scalemind.core.vision.contract.DetectedObject
import com.scalemind.core.vision.contract.NormalizedBox
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-JVM post-processing helpers for multi-object two-stage Detect-then-Embed.
 * Class-agnostic NMS avoids cropping the same physical object twice under overlapping labels.
 */
object DetectionPostProcessor {

    fun computeIoU(a: NormalizedBox, b: NormalizedBox): Float {
        val ca = a.clamped()
        val cb = b.clamped()
        val interL = max(ca.left, cb.left)
        val interT = max(ca.top, cb.top)
        val interR = min(ca.right, cb.right)
        val interB = min(ca.bottom, cb.bottom)
        val interW = (interR - interL).coerceAtLeast(0f)
        val interH = (interB - interT).coerceAtLeast(0f)
        val interArea = interW * interH
        if (interArea <= 0f) return 0f

        val areaA = (ca.right - ca.left) * (ca.bottom - ca.top)
        val areaB = (cb.right - cb.left) * (cb.bottom - cb.top)
        val union = areaA + areaB - interArea
        return if (union <= 1e-6f) 0f else (interArea / union).coerceIn(0f, 1f)
    }

    fun applyClassAgnosticNms(
        detections: List<DetectedObject>,
        iouThreshold: Float = 0.45f,
        maxOutput: Int = 10,
    ): List<DetectedObject> {
        if (detections.size <= 1) return detections.take(maxOutput.coerceAtLeast(0))
        val safeMax = maxOutput.coerceAtLeast(0)
        if (safeMax == 0) return emptyList()

        val sorted = detections.sortedByDescending { it.confidence }
        val kept = ArrayList<DetectedObject>(min(sorted.size, safeMax))
        for (candidate in sorted) {
            if (kept.size >= safeMax) break
            val overlaps = kept.any { computeIoU(it.box, candidate.box) >= iouThreshold }
            if (!overlaps) {
                kept.add(candidate)
            }
        }
        return kept
    }
}
