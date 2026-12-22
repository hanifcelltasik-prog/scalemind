package com.scalemind.core.vision.detector

import android.content.Context
import android.graphics.Bitmap
import com.scalemind.core.vision.contract.DetectedObject
import com.scalemind.core.vision.contract.OutputTensorFormat
import com.scalemind.core.vision.contract.TensorDType
import com.scalemind.core.vision.contract.TriggerReason
import com.scalemind.core.vision.contract.VisionDetectionSnapshot
import com.scalemind.core.vision.contract.VisionModelSpec
import com.scalemind.core.vision.model.ModelTensorValidator
import com.scalemind.core.vision.model.ModelValidationResult
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

interface VisionDetectorPort {
    fun load(spec: VisionModelSpec): Result<VisionModelSpec>
    fun detect(
        bitmap: Bitmap,
        triggerReason: TriggerReason,
        minConfidence: Float,
        maxDetections: Int,
        nowMs: Long,
    ): VisionDetectionSnapshot?
    fun close()
}

/**
 * Single-thread-owned TensorFlow Lite (LiteRT) detector using CPU + XNNPACK (numThreads = 2)
 * with reusable input/pixel buffers and defensive teardown.
 */
class LiteRtObjectDetector(
    private val context: Context,
) : VisionDetectorPort {

    private var interpreter: Interpreter? = null
    private var activeSpec: VisionModelSpec? = null
    private var labels: List<String> = emptyList()
    private var inputBuffer: ByteBuffer? = null
    private var pixelBuffer: IntArray = IntArray(0)
    private var inputDataType: DataType = DataType.UINT8

    override fun load(spec: VisionModelSpec): Result<VisionModelSpec> {
        close()
        return runCatching {
            val mapped = if (spec.isBundled) {
                loadAssetModel(spec.modelPath)
            } else {
                loadFileModel(File(spec.modelPath))
            }

            val options = Interpreter.Options().apply {
                setNumThreads(2)
                setUseXNNPACK(true)
            }
            val interp = Interpreter(mapped, options)
            try {
                val inTensor = interp.getInputTensor(0)
                val inShape = inTensor.shape()
                val inDType = mapDataType(inTensor.dataType())
                val inCheck = ModelTensorValidator.validateInputShape(inShape, inDType)
                if (inCheck is ModelValidationResult.Invalid) {
                    throw IllegalArgumentException(inCheck.reason)
                }

                val outShapes = (0 until interp.outputTensorCount).map {
                    interp.getOutputTensor(it).shape()
                }
                val detectedFormat = ModelTensorValidator.detectOutputFormat(outShapes)
                    ?: throw IllegalArgumentException("Unsupported model output format")

                val width = inShape[2]
                val height = inShape[1]
                val bytesPerChannel = if (inTensor.dataType() == DataType.FLOAT32) 4 else 1
                val buf = ByteBuffer.allocateDirect(width * height * 3 * bytesPerChannel)
                    .order(ByteOrder.nativeOrder())

                val resolvedSpec = spec.copy(
                    inputWidth = width,
                    inputHeight = height,
                    isQuantizedInt8 = inTensor.dataType() != DataType.FLOAT32,
                    outputFormat = detectedFormat,
                )

                val loadedLabels = loadLabels(resolvedSpec)

                interpreter = interp
                activeSpec = resolvedSpec
                labels = loadedLabels
                inputDataType = inTensor.dataType()
                inputBuffer = buf
                pixelBuffer = IntArray(width * height)
                resolvedSpec
            } catch (t: Throwable) {
                runCatching { interp.close() }
                throw t
            }
        }
    }

    override fun detect(
        bitmap: Bitmap,
        triggerReason: TriggerReason,
        minConfidence: Float,
        maxDetections: Int,
        nowMs: Long,
    ): VisionDetectionSnapshot? {
        val interp = interpreter ?: return null
        val spec = activeSpec ?: return null
        val inBuf = inputBuffer ?: return null

        val startMs = System.currentTimeMillis()
        var scaled: Bitmap? = null
        return try {
            val targetW = spec.inputWidth
            val targetH = spec.inputHeight
            val workBmp = if (bitmap.width != targetW || bitmap.height != targetH) {
                Bitmap.createScaledBitmap(bitmap, targetW, targetH, false).also { scaled = it }
            } else {
                bitmap
            }

            fillInputBuffer(workBmp, inBuf, targetW, targetH, inputDataType)

            val objects = when (spec.outputFormat) {
                OutputTensorFormat.SSD_DETECTION_PACK -> runSsdPack(
                    interp = interp,
                    inBuf = inBuf,
                    minConfidence = minConfidence,
                    maxDetections = maxDetections,
                )
                OutputTensorFormat.YOLO_RAW_CH_FIRST,
                OutputTensorFormat.YOLO_RAW_BOX_FIRST,
                -> runYoloRaw(
                    interp = interp,
                    inBuf = inBuf,
                    spec = spec,
                    minConfidence = minConfidence,
                    maxDetections = maxDetections,
                )
            }

            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
            VisionDetectionSnapshot(
                objects = objects,
                modelId = spec.id,
                modelLabel = spec.displayName,
                inferenceMs = elapsed,
                frameWidth = bitmap.width,
                frameHeight = bitmap.height,
                timestampMs = nowMs,
                triggerReason = triggerReason,
            )
        } finally {
            if (scaled != null && scaled !== bitmap) {
                scaled?.recycle()
            }
        }
    }

    override fun close() {
        runCatching { interpreter?.close() }
        interpreter = null
        activeSpec = null
        inputBuffer = null
        pixelBuffer = IntArray(0)
        labels = emptyList()
    }

    private fun runSsdPack(
        interp: Interpreter,
        inBuf: ByteBuffer,
        minConfidence: Float,
        maxDetections: Int,
    ): List<DetectedObject> {
        val outShape = interp.getOutputTensor(0).shape()
        val numSlots = if (outShape.size >= 2 && outShape[1] > 0) outShape[1] else 25
        val boxes = Array(1) { Array(numSlots) { FloatArray(4) } }
        val classes = Array(1) { FloatArray(numSlots) }
        val scores = Array(1) { FloatArray(numSlots) }
        val count = FloatArray(1)

        val outputs = HashMap<Int, Any>(4).apply {
            put(0, boxes)
            put(1, classes)
            put(2, scores)
            put(3, count)
        }
        inBuf.rewind()
        interp.runForMultipleInputsOutputs(arrayOf(inBuf), outputs)
        return YoloOutputParser.parseSsdPack(
            boxes = boxes[0],
            classes = classes[0],
            scores = scores[0],
            count = count[0].toInt().coerceIn(0, numSlots),
            labels = labels,
            minConfidence = minConfidence,
            maxDetections = maxDetections,
        )
    }

    private fun runYoloRaw(
        interp: Interpreter,
        inBuf: ByteBuffer,
        spec: VisionModelSpec,
        minConfidence: Float,
        maxDetections: Int,
    ): List<DetectedObject> {
        val outTensor = interp.getOutputTensor(0)
        val shape = outTensor.shape()
        if (shape.size != 3 || shape[0] != 1) return emptyList()
        val d1 = shape[1]
        val d2 = shape[2]
        val total = d1 * d2
        val flat = FloatArray(total)

        inBuf.rewind()
        when (outTensor.dataType()) {
            DataType.FLOAT32 -> {
                val outBuf = ByteBuffer.allocateDirect(total * 4).order(ByteOrder.nativeOrder())
                interp.run(inBuf, outBuf)
                outBuf.rewind()
                outBuf.asFloatBuffer().get(flat)
            }
            DataType.UINT8 -> {
                val q = outTensor.quantizationParams()
                val outBuf = ByteBuffer.allocateDirect(total).order(ByteOrder.nativeOrder())
                interp.run(inBuf, outBuf)
                outBuf.rewind()
                for (i in 0 until total) {
                    val u = outBuf.get(i).toInt() and 0xFF
                    flat[i] = YoloOutputParser.dequantize(u, q.scale, q.zeroPoint)
                }
            }
            DataType.INT8 -> {
                val q = outTensor.quantizationParams()
                val outBuf = ByteBuffer.allocateDirect(total).order(ByteOrder.nativeOrder())
                interp.run(inBuf, outBuf)
                outBuf.rewind()
                for (i in 0 until total) {
                    val s = outBuf.get(i).toInt()
                    flat[i] = YoloOutputParser.dequantize(s, q.scale, q.zeroPoint)
                }
            }
            else -> return emptyList()
        }

        return if (spec.outputFormat == OutputTensorFormat.YOLO_RAW_CH_FIRST) {
            YoloOutputParser.parseYoloChannelFirst(
                data = flat,
                numAttrs = d1,
                numBoxes = d2,
                labels = labels,
                inputWidth = spec.inputWidth.toFloat(),
                inputHeight = spec.inputHeight.toFloat(),
                minConfidence = minConfidence,
                maxDetections = maxDetections,
            )
        } else {
            YoloOutputParser.parseYoloBoxFirst(
                data = flat,
                numBoxes = d1,
                numAttrs = d2,
                labels = labels,
                inputWidth = spec.inputWidth.toFloat(),
                inputHeight = spec.inputHeight.toFloat(),
                minConfidence = minConfidence,
                maxDetections = maxDetections,
            )
        }
    }

    private fun fillInputBuffer(
        bmp: Bitmap,
        inBuf: ByteBuffer,
        width: Int,
        height: Int,
        dtype: DataType,
    ) {
        val needed = width * height
        if (pixelBuffer.size != needed) pixelBuffer = IntArray(needed)
        bmp.getPixels(pixelBuffer, 0, width, 0, 0, width, height)
        inBuf.rewind()

        when (dtype) {
            DataType.FLOAT32 -> {
                for (i in 0 until needed) {
                    val p = pixelBuffer[i]
                    inBuf.putFloat(((p shr 16) and 0xFF) / 255f)
                    inBuf.putFloat(((p shr 8) and 0xFF) / 255f)
                    inBuf.putFloat((p and 0xFF) / 255f)
                }
            }
            DataType.INT8 -> {
                for (i in 0 until needed) {
                    val p = pixelBuffer[i]
                    inBuf.put((((p shr 16) and 0xFF) - 128).toByte())
                    inBuf.put((((p shr 8) and 0xFF) - 128).toByte())
                    inBuf.put(((p and 0xFF) - 128).toByte())
                }
            }
            else -> {
                for (i in 0 until needed) {
                    val p = pixelBuffer[i]
                    inBuf.put(((p shr 16) and 0xFF).toByte())
                    inBuf.put(((p shr 8) and 0xFF).toByte())
                    inBuf.put((p and 0xFF).toByte())
                }
            }
        }
        inBuf.rewind()
    }

    private fun loadAssetModel(assetPath: String): MappedByteBuffer {
        context.assets.openFd(assetPath).use { afd ->
            FileInputStream(afd.fileDescriptor).use { fis ->
                return fis.channel.map(
                    FileChannel.MapMode.READ_ONLY,
                    afd.startOffset,
                    afd.declaredLength,
                )
            }
        }
    }

    private fun loadFileModel(file: File): MappedByteBuffer {
        val check = ModelTensorValidator.validateFileSize(file.length())
        if (check is ModelValidationResult.Invalid) {
            throw IllegalArgumentException(check.reason)
        }
        FileInputStream(file).use { fis ->
            return fis.channel.map(FileChannel.MapMode.READ_ONLY, 0L, file.length())
        }
    }

    private fun loadLabels(spec: VisionModelSpec): List<String> {
        val path = spec.labelsPath ?: return emptyList()
        return runCatching {
            val raw = if (spec.isBundled) {
                context.assets.open(path).bufferedReader().use { it.readText() }
            } else {
                File(path).readText()
            }
            LabelMapParser.parse(raw)
        }.getOrDefault(emptyList())
    }

    private fun mapDataType(dt: DataType): TensorDType = when (dt) {
        DataType.UINT8 -> TensorDType.UINT8
        DataType.INT8 -> TensorDType.INT8
        DataType.FLOAT32 -> TensorDType.FLOAT32
        else -> TensorDType.UNSUPPORTED
    }
}
