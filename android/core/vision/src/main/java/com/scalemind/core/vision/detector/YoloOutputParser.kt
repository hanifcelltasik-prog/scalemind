package com.scalemind.core.vision.detector

import com.scalemind.core.vision.contract.DetectedObject
import com.scalemind.core.vision.contract.NormalizedBox
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-JVM parser for both YOLO raw outputs ([1, 4+C, N] or [1, N, 4+C])
 * and SSD/EfficientDet-Lite detection packs, with class-aware NMS.
 */
object YoloOutputParser {

    fun dequantize(value: Int, scale: Float, zeroPoint: Int): Float =
        (value - zeroPoint) * scale

    /**
     * Parses channel-first YOLO output `[numAttrs, numBoxes]` where `numAttrs = 4 + numClasses`.
     * Box coords are expected in normalized `[0..1]` or pixel `[0..inputSize]`.
     */
    fun parseYoloChannelFirst(
        data: FloatArray,
        numAttrs: Int,
        numBoxes: Int,
        labels: List<String>,
        inputWidth: Float,
        inputHeight: Float,
        minConfidence: Float = 0.45f,
        iouThreshold: Float = 0.45f,
        maxDetections: Int = 10,
    ): List<DetectedObject> {
        if (numAttrs < 5 || numBoxes <= 0 || data.size < numAttrs * numBoxes) return emptyList()
        val numClasses = numAttrs - 4
        val candidates = ArrayList<DetectedObject>()

        for (b in 0 until numBoxes) {
            var bestClass = -1
            var bestScore = minConfidence
            for (c in 0 until numClasses) {
                val score = data[(4 + c) * numBoxes + b]
                if (score >= bestScore) {
                    bestScore = score
                    bestClass = c
                }
            }
            if (bestClass < 0) continue

            val cx = data[0 * numBoxes + b]
            val cy = data[1 * numBoxes + b]
            val w = data[2 * numBoxes + b]
            val h = data[3 * numBoxes + b]
            val box = centerSizeToNormalized(cx, cy, w, h, inputWidth, inputHeight)
            if (box.areaRatio <= 0f) continue

            candidates.add(
                DetectedObject(
                    classId = bestClass,
                    label = LabelMapParser.labelFor(labels, bestClass),
                    confidence = bestScore.coerceIn(0f, 1f),
                    box = box,
                ),
            )
        }
        return applyNms(candidates, iouThreshold = iouThreshold, maxDetections = maxDetections)
    }

    /**
     * Parses box-first YOLO output `[numBoxes, numAttrs]` where `numAttrs = 4 + numClasses`.
     */
    fun parseYoloBoxFirst(
        data: FloatArray,
        numBoxes: Int,
        numAttrs: Int,
        labels: List<String>,
        inputWidth: Float,
        inputHeight: Float,
        minConfidence: Float = 0.45f,
        iouThreshold: Float = 0.45f,
        maxDetections: Int = 10,
    ): List<DetectedObject> {
        if (numAttrs < 5 || numBoxes <= 0 || data.size < numAttrs * numBoxes) return emptyList()
        val numClasses = numAttrs - 4
        val candidates = ArrayList<DetectedObject>()

        for (b in 0 until numBoxes) {
            val row = b * numAttrs
            var bestClass = -1
            var bestScore = minConfidence
            for (c in 0 until numClasses) {
                val score = data[row + 4 + c]
                if (score >= bestScore) {
                    bestScore = score
                    bestClass = c
                }
            }
            if (bestClass < 0) continue

            val cx = data[row + 0]
            val cy = data[row + 1]
            val w = data[row + 2]
            val h = data[row + 3]
            val box = centerSizeToNormalized(cx, cy, w, h, inputWidth, inputHeight)
            if (box.areaRatio <= 0f) continue

            candidates.add(
                DetectedObject(
                    classId = bestClass,
                    label = LabelMapParser.labelFor(labels, bestClass),
                    confidence = bestScore.coerceIn(0f, 1f),
                    box = box,
                ),
            )
        }
        return applyNms(candidates, iouThreshold = iouThreshold, maxDetections = maxDetections)
    }

    /**
     * Parses TFLite SSD / EfficientDet-Lite output pack:
     * boxes: `[N][4]` in `[top, left, bottom, right]` normalized order,
     * classes: `[N]`, scores: `[N]`, count: integer detection count.
     */
    fun parseSsdPack(
        boxes: Array<FloatArray>,
        classes: FloatArray,
        scores: FloatArray,
        count: Int,
        labels: List<String>,
        minConfidence: Float = 0.45f,
        iouThreshold: Float = 0.45f,
        maxDetections: Int = 10,
    ): List<DetectedObject> {
        val safeCount = count.coerceIn(0, minOf(boxes.size, classes.size, scores.size))
        val candidates = ArrayList<DetectedObject>(safeCount)
        for (i in 0 until safeCount) {
            val score = scores[i]
            if (score < minConfidence || score.isNaN()) continue
            val coords = boxes[i]
            if (coords.size < 4) continue
            val box = NormalizedBox(
                left = coords[1],
                top = coords[0],
                right = coords[3],
                bottom = coords[2],
            ).clamped()
            if (box.areaRatio <= 0f) continue
            val classId = classes[i].toInt().coerceAtLeast(0)
            candidates.add(
                DetectedObject(
                    classId = classId,
                    label = LabelMapParser.labelFor(labels, classId),
                    confidence = score.coerceIn(0f, 1f),
                    box = box,
                ),
            )
        }
        return applyNms(candidates, iouThreshold = iouThreshold, maxDetections = maxDetections)
    }

    fun applyNms(
        candidates: List<DetectedObject>,
        iouThreshold: Float = 0.45f,
        maxDetections: Int = 10,
    ): List<DetectedObject> {
        if (candidates.isEmpty() || maxDetections <= 0) return emptyList()
        val sorted = candidates.sortedByDescending { it.confidence }
        val kept = ArrayList<DetectedObject>(minOf(sorted.size, maxDetections))

        for (candidate in sorted) {
            if (kept.size >= maxDetections) break
            val suppressed = kept.any { existing ->
                existing.classId == candidate.classId &&
                    computeIoU(existing.box, candidate.box) > iouThreshold
            }
            if (!suppressed) kept.add(candidate)
        }
        return kept
    }

    fun computeIoU(a: NormalizedBox, b: NormalizedBox): Float {
        val x1 = max(a.left, b.left)
        val y1 = max(a.top, b.top)
        val x2 = min(a.right, b.right)
        val y2 = min(a.bottom, b.bottom)
        val interW = max(0f, x2 - x1)
        val interH = max(0f, y2 - y1)
        val interArea = interW * interH
        if (interArea <= 0f) return 0f
        val union = a.areaRatio + b.areaRatio - interArea
        return if (union <= 0f) 0f else (interArea / union).coerceIn(0f, 1f)
    }

    private fun centerSizeToNormalized(
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        inputWidth: Float,
        inputHeight: Float,
    ): NormalizedBox {
        val looksPixelSpace = max(max(cx, cy), max(w, h)) > 2.0f
        val ncx = if (looksPixelSpace && inputWidth > 0f) cx / inputWidth else cx
        val ncy = if (looksPixelSpace && inputHeight > 0f) cy / inputHeight else cy
        val nw = if (looksPixelSpace && inputWidth > 0f) w / inputWidth else w
        val nh = if (looksPixelSpace && inputHeight > 0f) h / inputHeight else h
        return NormalizedBox(
            left = ncx - nw / 2f,
            top = ncy - nh / 2f,
            right = ncx + nw / 2f,
            bottom = ncy + nh / 2f,
        ).clamped()
    }
}
