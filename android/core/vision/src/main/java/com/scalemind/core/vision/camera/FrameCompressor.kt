package com.scalemind.core.vision.camera

import android.graphics.Bitmap
import android.graphics.Matrix
import com.scalemind.core.vision.contract.NormalizedBox
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class TargetSize(val width: Int, val height: Int)
data class PixelRect(val left: Int, val top: Int, val width: Int, val height: Int)

object FrameCompressor {

    fun computeTargetSize(srcWidth: Int, srcHeight: Int, maxDim: Int): TargetSize {
        if (srcWidth <= 0 || srcHeight <= 0 || maxDim <= 0) return TargetSize(0, 0)
        val longest = max(srcWidth, srcHeight)
        if (longest <= maxDim) return TargetSize(srcWidth, srcHeight)
        val scale = maxDim.toFloat() / longest.toFloat()
        return TargetSize(
            width = (srcWidth * scale).roundToInt().coerceAtLeast(1),
            height = (srcHeight * scale).roundToInt().coerceAtLeast(1),
        )
    }

    fun computePaddedRoi(
        box: NormalizedBox,
        srcWidth: Int,
        srcHeight: Int,
        paddingRatio: Float = 0.14f,
    ): PixelRect {
        if (srcWidth <= 0 || srcHeight <= 0) return PixelRect(0, 0, 0, 0)
        val c = box.clamped()
        val padW = (c.right - c.left) * paddingRatio.coerceAtLeast(0f)
        val padH = (c.bottom - c.top) * paddingRatio.coerceAtLeast(0f)
        val l = ((c.left - padW).coerceIn(0f, 1f) * srcWidth).roundToInt()
        val t = ((c.top - padH).coerceIn(0f, 1f) * srcHeight).roundToInt()
        val r = ((c.right + padW).coerceIn(0f, 1f) * srcWidth).roundToInt().coerceAtLeast(l + 1)
        val b = ((c.bottom + padH).coerceIn(0f, 1f) * srcHeight).roundToInt().coerceAtLeast(t + 1)
        return PixelRect(
            left = l.coerceIn(0, (srcWidth - 1).coerceAtLeast(0)),
            top = t.coerceIn(0, (srcHeight - 1).coerceAtLeast(0)),
            width = (r - l).coerceIn(1, srcWidth - l.coerceIn(0, (srcWidth - 1).coerceAtLeast(0))),
            height = (b - t).coerceIn(1, srcHeight - t.coerceIn(0, (srcHeight - 1).coerceAtLeast(0))),
        )
    }

    fun compressBitmapToJpeg(
        source: Bitmap,
        rotationDegrees: Int,
        maxDimensionPx: Int,
        jpegQuality: Int,
        cropBox: NormalizedBox? = null,
    ): Triple<ByteArray, Int, Int>? {
        var rotated: Bitmap? = null
        var cropped: Bitmap? = null
        var scaled: Bitmap? = null
        return try {
            val base = if (rotationDegrees % 360 != 0) {
                val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
                Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
                    .also { rotated = it }
            } else {
                source
            }

            val region = if (cropBox != null) {
                val roi = computePaddedRoi(cropBox, base.width, base.height)
                if (roi.width > 1 && roi.height > 1) {
                    Bitmap.createBitmap(base, roi.left, roi.top, roi.width, roi.height)
                        .also { cropped = it }
                } else {
                    base
                }
            } else {
                base
            }

            val target = computeTargetSize(region.width, region.height, maxDimensionPx)
            val finalBmp = if (target.width != region.width || target.height != region.height) {
                Bitmap.createScaledBitmap(region, target.width, target.height, true)
                    .also { scaled = it }
            } else {
                region
            }

            val out = ByteArrayOutputStream()
            val ok = finalBmp.compress(
                Bitmap.CompressFormat.JPEG,
                jpegQuality.coerceIn(30, 95),
                out,
            )
            if (!ok) return null
            Triple(out.toByteArray(), finalBmp.width, finalBmp.height)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Throwable) {
            null
        } finally {
            if (scaled != null && scaled !== cropped && scaled !== rotated && scaled !== source) {
                scaled?.recycle()
            }
            if (cropped != null && cropped !== rotated && cropped !== source) {
                cropped?.recycle()
            }
            if (rotated != null && rotated !== source) {
                rotated?.recycle()
            }
        }
    }
}
