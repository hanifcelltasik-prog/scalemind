package com.scalemind.core.vision.model

import com.scalemind.core.vision.contract.OutputTensorFormat
import com.scalemind.core.vision.contract.TensorDType

sealed interface ModelValidationResult {
    data class Valid(val warning: String? = null) : ModelValidationResult
    data class Invalid(val reason: String) : ModelValidationResult
}

object ModelTensorValidator {
    const val WARN_FILE_BYTES: Long = 50L * 1024L * 1024L
    const val MAX_FILE_BYTES: Long = 100L * 1024L * 1024L
    const val MIN_INPUT_DIM = 160
    const val MAX_INPUT_DIM = 640

    fun validateFileSize(bytes: Long): ModelValidationResult {
        if (bytes <= 0L) return ModelValidationResult.Invalid("Model file is empty")
        if (bytes > MAX_FILE_BYTES) {
            return ModelValidationResult.Invalid("Model file exceeds 100 MB limit")
        }
        return if (bytes > WARN_FILE_BYTES) {
            ModelValidationResult.Valid(warning = "Large model (> 50 MB) may increase RAM usage")
        } else {
            ModelValidationResult.Valid()
        }
    }

    fun validateInputShape(shape: IntArray, dtype: TensorDType): ModelValidationResult {
        if (dtype == TensorDType.UNSUPPORTED) {
            return ModelValidationResult.Invalid("Unsupported input tensor dtype")
        }
        if (shape.size != 4 || shape[0] != 1) {
            return ModelValidationResult.Invalid("Expected 4D input tensor [1, H, W, 3]")
        }
        val h = shape[1]
        val w = shape[2]
        val c = shape[3]
        if (c != 3) {
            return ModelValidationResult.Invalid("Expected 3 RGB input channels, got $c")
        }
        if (h !in MIN_INPUT_DIM..MAX_INPUT_DIM || w !in MIN_INPUT_DIM..MAX_INPUT_DIM) {
            return ModelValidationResult.Invalid("Input dimensions ${w}x$h outside $MIN_INPUT_DIM..$MAX_INPUT_DIM")
        }
        return ModelValidationResult.Valid()
    }

    fun detectOutputFormat(outputShapes: List<IntArray>): OutputTensorFormat? {
        if (outputShapes.isEmpty()) return null
        if (outputShapes.size >= 4) {
            val boxes = outputShapes[0]
            if (boxes.size == 3 && boxes[0] == 1 && boxes[2] == 4) {
                return OutputTensorFormat.SSD_DETECTION_PACK
            }
        }
        val primary = outputShapes[0]
        if (primary.size == 3 && primary[0] == 1) {
            val d1 = primary[1]
            val d2 = primary[2]
            if (d1 >= 5 && d2 >= 5) {
                return if (d1 < d2) {
                    OutputTensorFormat.YOLO_RAW_CH_FIRST
                } else {
                    OutputTensorFormat.YOLO_RAW_BOX_FIRST
                }
            }
        }
        return null
    }
}
