package com.scalemind.core.vision

import com.scalemind.core.vision.contract.NormalizedBox
import com.scalemind.core.vision.contract.OutputTensorFormat
import com.scalemind.core.vision.contract.TensorDType
import com.scalemind.core.vision.detector.LabelMapParser
import com.scalemind.core.vision.detector.YoloOutputParser
import com.scalemind.core.vision.model.ModelTensorValidator
import com.scalemind.core.vision.model.ModelValidationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionParsersAndValidatorTest {
    @Test
    fun labelMapParserHandlesCommentsBlanksAndFallback() {
        val labels = LabelMapParser.parse("# comment\n\n  bottle  \ncup\n???\n")
        assertEquals(listOf("bottle", "cup", "???"), labels)
        assertEquals("bottle", LabelMapParser.labelFor(labels, 0))
        assertEquals("class_2", LabelMapParser.labelFor(labels, 2))
        assertEquals("class_99", LabelMapParser.labelFor(labels, 99))
    }

    @Test
    fun yoloChannelFirstAppliesConfidenceFilterAndNms() {
        // numAttrs = 6 (4 box + 2 classes), numBoxes = 3
        val data = FloatArray(6 * 3)
        // box 0: class 0 score 0.90 center (160, 160) size (100, 100)
        data[0 * 3 + 0] = 160f; data[1 * 3 + 0] = 160f; data[2 * 3 + 0] = 100f; data[3 * 3 + 0] = 100f; data[4 * 3 + 0] = 0.90f
        // box 1: overlapping class 0 score 0.75 (should be suppressed by NMS)
        data[0 * 3 + 1] = 165f; data[1 * 3 + 1] = 160f; data[2 * 3 + 1] = 100f; data[3 * 3 + 1] = 100f; data[4 * 3 + 1] = 0.75f
        // box 2: class 1 score 0.20 (below threshold)
        data[0 * 3 + 2] = 50f; data[1 * 3 + 2] = 50f; data[2 * 3 + 2] = 40f; data[3 * 3 + 2] = 40f; data[5 * 3 + 2] = 0.20f

        val res = YoloOutputParser.parseYoloChannelFirst(
            data = data,
            numAttrs = 6,
            numBoxes = 3,
            labels = listOf("bottle", "cup"),
            inputWidth = 320f,
            inputHeight = 320f,
            minConfidence = 0.45f,
            iouThreshold = 0.45f,
            maxDetections = 10,
        )
        assertEquals(1, res.size)
        assertEquals("bottle", res[0].label)
        assertEquals(0.90f, res[0].confidence, 0.001f)
    }

    @Test
    fun ssdPackParsesTopLeftBottomRightBoxes() {
        val boxes = arrayOf(floatArrayOf(0.1f, 0.2f, 0.6f, 0.7f))
        val classes = floatArrayOf(1f)
        val scores = floatArrayOf(0.88f)
        val res = YoloOutputParser.parseSsdPack(boxes, classes, scores, 1, listOf("bottle", "cup"))
        assertEquals(1, res.size)
        assertEquals("cup", res[0].label)
        assertEquals(NormalizedBox(0.2f, 0.1f, 0.7f, 0.6f), res[0].box)
    }

    @Test
    fun validatorChecksFileSizeInputShapeAndOutputFormat() {
        assertTrue(ModelTensorValidator.validateFileSize(0L) is ModelValidationResult.Invalid)
        assertTrue(ModelTensorValidator.validateFileSize(101L * 1024L * 1024L) is ModelValidationResult.Invalid)
        val warn = ModelTensorValidator.validateFileSize(60L * 1024L * 1024L)
        assertTrue(warn is ModelValidationResult.Valid && warn.warning != null)

        assertTrue(ModelTensorValidator.validateInputShape(intArrayOf(1, 320, 320, 3), TensorDType.UINT8) is ModelValidationResult.Valid)
        assertTrue(ModelTensorValidator.validateInputShape(intArrayOf(1, 320, 320, 1), TensorDType.UINT8) is ModelValidationResult.Invalid)
        assertTrue(ModelTensorValidator.validateInputShape(intArrayOf(1, 100, 100, 3), TensorDType.UINT8) is ModelValidationResult.Invalid)

        assertEquals(
            OutputTensorFormat.SSD_DETECTION_PACK,
            ModelTensorValidator.detectOutputFormat(
                listOf(intArrayOf(1, 25, 4), intArrayOf(1, 25), intArrayOf(1, 25), intArrayOf(1)),
            ),
        )
        assertEquals(
            OutputTensorFormat.YOLO_RAW_CH_FIRST,
            ModelTensorValidator.detectOutputFormat(listOf(intArrayOf(1, 84, 2100))),
        )
        assertEquals(
            OutputTensorFormat.YOLO_RAW_BOX_FIRST,
            ModelTensorValidator.detectOutputFormat(listOf(intArrayOf(1, 2100, 84))),
        )
        assertNull(ModelTensorValidator.detectOutputFormat(emptyList()))
    }
}
