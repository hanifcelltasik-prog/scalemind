package com.scalemind.core.vision.training

import android.content.Context
import android.graphics.Bitmap
import com.scalemind.core.vision.contract.NormalizedBox
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.sqrt

/**
 * On-device semantic image embedder powered by MediaPipe MobileNetV3-Small Float32
 * (`224x224x3` -> L2-normalized `1024-D` embedding).
 * Uses Float32 + XNNPACK (numThreads = 2) to avoid SE/h-swish full-INT8 PTQ accuracy collapse.
 */
class MobileNetV3Embedder(
    private val context: Context,
) {
    private var interpreter: Interpreter? = null
    private var inputWidth: Int = 224
    private var inputHeight: Int = 224
    private var outputDim: Int = 1024
    private var inputDataType: DataType = DataType.FLOAT32
    private var inputBuffer: ByteBuffer? = null
    private var outputBuffer: ByteBuffer? = null
    private var pixelBuffer: IntArray = IntArray(0)

    val isLoaded: Boolean get() = interpreter != null
    val embeddingDimension: Int get() = outputDim

    fun load(assetPath: String = DEFAULT_EMBEDDER_ASSET): Boolean {
        close()
        return runCatching {
            val mapped = loadAssetModel(assetPath)
            val options = Interpreter.Options().apply {
                setNumThreads(2)
                setUseXNNPACK(true)
            }
            val interp = Interpreter(mapped, options)
            try {
                val inTensor = interp.getInputTensor(0)
                val inShape = inTensor.shape()
                if (inShape.size != 4 || inShape[3] != 3) {
                    throw IllegalArgumentException("Unexpected embedder input shape")
                }
                val outTensor = interp.getOutputTensor(0)
                val outShape = outTensor.shape()
                val outSize = outShape.fold(1) { acc, v -> acc * v.coerceAtLeast(1) }

                inputHeight = inShape[1]
                inputWidth = inShape[2]
                outputDim = outSize
                inputDataType = inTensor.dataType()

                val inBytes = if (inputDataType == DataType.FLOAT32) 4 else 1
                inputBuffer = ByteBuffer.allocateDirect(inputWidth * inputHeight * 3 * inBytes)
                    .order(ByteOrder.nativeOrder())
                val outBytes = if (outTensor.dataType() == DataType.FLOAT32) 4 else 1
                outputBuffer = ByteBuffer.allocateDirect(outSize * outBytes)
                    .order(ByteOrder.nativeOrder())
                pixelBuffer = IntArray(inputWidth * inputHeight)
                interpreter = interp
                true
            } catch (t: Throwable) {
                runCatching { interp.close() }
                throw t
            }
        }.getOrDefault(false)
    }

    /**
     * Extracts an L2-normalized semantic embedding vector from an upright bitmap
     * (optionally cropped to `roiBox` in normalized `[0..1]` coordinates).
     */
    fun embed(bitmap: Bitmap, roiBox: NormalizedBox? = null): FloatArray? {
        val interp = interpreter ?: return null
        val inBuf = inputBuffer ?: return null
        val outBuf = outputBuffer ?: return null

        var cropped: Bitmap? = null
        var scaled: Bitmap? = null
        return try {
            val source = if (roiBox != null) {
                val c = roiBox.clamped()
                val x = (c.left * bitmap.width).toInt().coerceIn(0, (bitmap.width - 1).coerceAtLeast(0))
                val y = (c.top * bitmap.height).toInt().coerceIn(0, (bitmap.height - 1).coerceAtLeast(0))
                val w = ((c.right - c.left) * bitmap.width).toInt().coerceIn(1, bitmap.width - x)
                val h = ((c.bottom - c.top) * bitmap.height).toInt().coerceIn(1, bitmap.height - y)
                Bitmap.createBitmap(bitmap, x, y, w, h).also { cropped = it }
            } else {
                bitmap
            }

            val workBmp = if (source.width != inputWidth || source.height != inputHeight) {
                Bitmap.createScaledBitmap(source, inputWidth, inputHeight, true).also { scaled = it }
            } else {
                source
            }

            val needed = inputWidth * inputHeight
            if (pixelBuffer.size != needed) pixelBuffer = IntArray(needed)
            workBmp.getPixels(pixelBuffer, 0, inputWidth, 0, 0, inputWidth, inputHeight)
            inBuf.rewind()
            if (inputDataType == DataType.FLOAT32) {
                // MediaPipe MobileNetV3-Small expects [-1, 1] float RGB
                for (i in 0 until needed) {
                    val p = pixelBuffer[i]
                    inBuf.putFloat((((p shr 16) and 0xFF) - 127.5f) / 127.5f)
                    inBuf.putFloat((((p shr 8) and 0xFF) - 127.5f) / 127.5f)
                    inBuf.putFloat(((p and 0xFF) - 127.5f) / 127.5f)
                }
            } else {
                for (i in 0 until needed) {
                    val p = pixelBuffer[i]
                    inBuf.put(((p shr 16) and 0xFF).toByte())
                    inBuf.put(((p shr 8) and 0xFF).toByte())
                    inBuf.put((p and 0xFF).toByte())
                }
            }
            inBuf.rewind()
            outBuf.rewind()
            interp.run(inBuf, outBuf)
            outBuf.rewind()

            val outTensor = interp.getOutputTensor(0)
            val raw = FloatArray(outputDim)
            when (outTensor.dataType()) {
                DataType.FLOAT32 -> outBuf.asFloatBuffer().get(raw)
                DataType.UINT8 -> {
                    val q = outTensor.quantizationParams()
                    for (i in 0 until outputDim) {
                        val u = outBuf.get(i).toInt() and 0xFF
                        raw[i] = (u - q.zeroPoint) * q.scale
                    }
                }
                else -> {
                    val q = outTensor.quantizationParams()
                    for (i in 0 until outputDim) {
                        raw[i] = (outBuf.get(i).toInt() - q.zeroPoint) * q.scale
                    }
                }
            }

            l2Normalize(raw)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Throwable) {
            null
        } finally {
            if (scaled != null && scaled !== cropped && scaled !== bitmap) scaled?.recycle()
            if (cropped != null && cropped !== bitmap) cropped?.recycle()
        }
    }

    fun close() {
        runCatching { interpreter?.close() }
        interpreter = null
        inputBuffer = null
        outputBuffer = null
        pixelBuffer = IntArray(0)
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

    private fun l2Normalize(v: FloatArray): FloatArray {
        var sumSq = 0f
        for (x in v) sumSq += x * x
        val norm = sqrt(sumSq)
        if (norm <= 1e-6f) return v
        return FloatArray(v.size) { v[it] / norm }
    }

    companion object {
        const val DEFAULT_EMBEDDER_ASSET = "models/default_embedder_mobilenetv3_small.tflite"
        const val EMBEDDING_TYPE_MOBILENET_V3 = "MOBILENET_V3_1024"
    }
}
