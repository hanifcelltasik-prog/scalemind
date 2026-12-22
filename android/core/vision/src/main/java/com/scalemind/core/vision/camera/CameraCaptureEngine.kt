package com.scalemind.core.vision.camera

import android.content.Context
import android.graphics.Bitmap
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.ExecutorService

interface CameraPort {
    fun bind(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView?,
        executor: ExecutorService,
        shouldAnalyze: (nowMs: Long) -> Boolean,
        onFrame: (bitmap: Bitmap, rotationDegrees: Int, nowMs: Long) -> Unit,
        onError: (Throwable) -> Unit,
    )
    fun unbind()
}

/**
 * Lifecycle-bound CameraX 1.4+ wrapper tuned for low-memory stability across API 23-35.
 * Uses ResolutionSelector, STRATEGY_KEEP_ONLY_LATEST, and **pre-throttle zero-alloc** dropping:
 * frames skipped by `shouldAnalyze()` are closed immediately before calling `toBitmap()`.
 */
class CameraCaptureEngine(
    private val context: Context,
) : CameraPort {

    private var cameraProvider: ProcessCameraProvider? = null

    @Volatile
    private var isBound: Boolean = false

    override fun bind(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView?,
        executor: ExecutorService,
        shouldAnalyze: (nowMs: Long) -> Boolean,
        onFrame: (bitmap: Bitmap, rotationDegrees: Int, nowMs: Long) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                try {
                    val provider = future.get()
                    cameraProvider = provider
                    provider.unbindAll()

                    val resolutionSelector = ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(640, 480),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                            ),
                        )
                        .build()

                    val analysis = ImageAnalysis.Builder()
                        .setResolutionSelector(resolutionSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build()

                    analysis.setAnalyzer(executor) { imageProxy: ImageProxy ->
                        var allocated: Bitmap? = null
                        try {
                            val nowMs = System.currentTimeMillis()
                            // Zero-alloc fast drop BEFORE converting ImageProxy to ARGB Bitmap
                            if (!shouldAnalyze(nowMs)) {
                                return@setAnalyzer
                            }
                            val bmp = imageProxy.toBitmap().also { allocated = it }
                            val rot = imageProxy.imageInfo.rotationDegrees
                            onFrame(bmp, rot, nowMs)
                        } catch (oom: OutOfMemoryError) {
                            onError(oom)
                        } catch (t: Throwable) {
                            onError(t)
                        } finally {
                            allocated?.let { if (!it.isRecycled) it.recycle() }
                            imageProxy.close()
                        }
                    }

                    val selector = CameraSelector.DEFAULT_BACK_CAMERA
                    if (previewView != null) {
                        val preview = Preview.Builder()
                            .setResolutionSelector(resolutionSelector)
                            .build()
                            .also { it.setSurfaceProvider(previewView.surfaceProvider) }
                        provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                    } else {
                        provider.bindToLifecycle(lifecycleOwner, selector, analysis)
                    }
                    isBound = true
                } catch (t: Throwable) {
                    isBound = false
                    onError(t)
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    override fun unbind() {
        runCatching {
            val main = ContextCompat.getMainExecutor(context)
            main.execute {
                runCatching { cameraProvider?.unbindAll() }
            }
        }
        isBound = false
    }
}
