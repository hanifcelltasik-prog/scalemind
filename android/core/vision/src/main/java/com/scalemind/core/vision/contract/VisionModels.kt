package com.scalemind.core.vision.contract

import java.util.Locale

enum class VisionTriggerMode {
    EVENT_DRIVEN,
    ON_DEMAND,
    ;

    companion object {
        fun fromName(raw: String?): VisionTriggerMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: EVENT_DRIVEN
    }
}

enum class TriggerReason {
    LIVE_THROTTLED,
    SCALE_STABLE_CHANGE,
    MANUAL_CAPTURE,
    AI_TOOL_REQUEST,
}

enum class VisionBackendStatus {
    DISABLED,
    IDLE,
    PERMISSION_REQUIRED,
    STARTING,
    ACTIVE,
    MODEL_ERROR_FALLBACK,
    CAMERA_UNAVAILABLE,
}

enum class OutputTensorFormat {
    YOLO_RAW_CH_FIRST,  // [1, 4+C, N] (YOLOv8 / YOLO11 style)
    YOLO_RAW_BOX_FIRST, // [1, N, 4+C] (YOLOv5 / exported box-first style)
    SSD_DETECTION_PACK, // TFLite SSD / EfficientDet-Lite (boxes, classes, scores, count)
}

enum class TensorDType {
    UINT8,
    INT8,
    FLOAT32,
    UNSUPPORTED,
}

enum class LocalVisionEngineMode {
    /** Hanya LiteRT detector umum (COCO / custom .tflite). Paling ringan. */
    COCO_ONLY,

    /** Hanya MobileNetV3 + Prototype Matcher di reticle tengah (1 objek). */
    PROTOTYPE_ONLY,

    /** Two-stage multi-object: detector mencari kotak, embedder mencocokkan tiap kotak. */
    HYBRID_DETECT_THEN_EMBED,

    /** Paralel klasik: kotak COCO + klasifikasi reticle tengah secara terpisah. */
    HYBRID_PARALLEL,
    ;

    companion object {
        fun fromName(raw: String?): LocalVisionEngineMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
                ?: HYBRID_DETECT_THEN_EMBED
    }
}

enum class EmbedderStatus {
    DISABLED,
    LOADING,
    READY,
    FAILED_FALLBACK_HSV,
}

enum class DetectionSource {
    COCO_DETECTOR,
    PROTOTYPE_MATCHED,
    PROTOTYPE_BORDERLINE,
}

data class VisionConfig(
    val enabled: Boolean = false,
    val mode: VisionTriggerMode = VisionTriggerMode.EVENT_DRIVEN,
    val engineMode: LocalVisionEngineMode = LocalVisionEngineMode.HYBRID_DETECT_THEN_EMBED,
    val maxRoiEmbeddingsPerFrame: Int = 3,
    val nmsIouThreshold: Float = 0.45f,
    val minFrameIntervalMs: Long = 333L,
    val stableWeightDeltaGrams: Float = 5.0f,
    val eventCooldownMs: Long = 1_800L,
    val minConfidence: Float = 0.45f,
    val maxDetections: Int = 10,
    val maxSnapshotDimensionPx: Int = 640,
    val jpegQuality: Int = 75,
)

data class NormalizedBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun clamped(): NormalizedBox {
        val l = left.coerceIn(0f, 1f)
        val t = top.coerceIn(0f, 1f)
        val r = right.coerceIn(l, 1f)
        val b = bottom.coerceIn(t, 1f)
        return NormalizedBox(l, t, r, b)
    }

    val areaRatio: Float
        get() {
            val c = clamped()
            return (c.right - c.left) * (c.bottom - c.top)
        }
}

data class DetectedObject(
    val classId: Int,
    val label: String,
    val confidence: Float,
    val box: NormalizedBox,
    val source: DetectionSource = DetectionSource.COCO_DETECTOR,
    val secondaryLabel: String? = null,
)

data class VisionDetectionSnapshot(
    val objects: List<DetectedObject>,
    val modelId: String,
    val modelLabel: String,
    val inferenceMs: Long,
    val frameWidth: Int,
    val frameHeight: Int,
    val timestampMs: Long,
    val triggerReason: TriggerReason,
) {
    fun toCompactContextSummary(nowMs: Long = timestampMs): String {
        val ageMs = (nowMs - timestampMs).coerceAtLeast(0L)
        if (objects.isEmpty()) {
            return "model=$modelLabel detections=none age_ms=$ageMs"
        }
        val grouped = objects.groupBy { it.label.trim() }
        val items = grouped.entries.take(6).joinToString(", ") { (lbl, list) ->
            val best = list.maxOf { it.confidence.coerceIn(0f, 1f) }
            val pct = String.format(Locale.US, "%.2f", best)
            if (list.size > 1) "${list.size}x $lbl($pct)" else "$lbl($pct)"
        }
        return "model=$modelLabel detections=\"$items\" count=${objects.size} age_ms=$ageMs"
    }
}

data class VisionModelSpec(
    val id: String,
    val displayName: String,
    val isBundled: Boolean,
    val modelPath: String,
    val labelsPath: String?,
    val inputWidth: Int = 320,
    val inputHeight: Int = 320,
    val isQuantizedInt8: Boolean = true,
    val outputFormat: OutputTensorFormat = OutputTensorFormat.SSD_DETECTION_PACK,
)

data class ImageSnapshot(
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
    val mimeType: String = "image/jpeg",
    val timestampMs: Long,
    val triggerReason: TriggerReason,
    val croppedToTopObject: Boolean = false,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ImageSnapshot) return false
        return width == other.width &&
            height == other.height &&
            mimeType == other.mimeType &&
            timestampMs == other.timestampMs &&
            triggerReason == other.triggerReason &&
            croppedToTopObject == other.croppedToTopObject &&
            jpegBytes.contentEquals(other.jpegBytes)
    }

    override fun hashCode(): Int {
        var result = jpegBytes.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + timestampMs.hashCode()
        result = 31 * result + triggerReason.hashCode()
        result = 31 * result + croppedToTopObject.hashCode()
        return result
    }
}
