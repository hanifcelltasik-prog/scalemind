package com.scalemind.core.vision.camera

import android.content.Context
import android.graphics.Bitmap
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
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
        onFrame: (bitmap: Bitmap, rotationDegrees: Int) -> Unit,
        onError: (Throwable) -> Unit,
    )
    fun unbind()
}

/**
 * Lifecycle-bound CameraX wrapper tuned for low-memory stability across API 23-35.
 * Uses STRATEGY_KEEP_ONLY_LATEST and 640x480 analysis resolution.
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
        onFrame: (bitmap: Bitmap, rotationDegrees: Int) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                try {
                    val provider = future.get()
                    cameraProvider = provider
                    provider.unbindAll()

                    val analysis = ImageAnalysis.Builder()
                        .setTargetResolution(Size(640, 480))
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build()

                    analysis.setAnalyzer(executor) { imageProxy: ImageProxy ->
                        try {
                            val bmp = imageProxy.toBitmap()
                            val rot = imageProxy.imageInfo.rotationDegrees
                            onFrame(bmp, rot)
                        } catch (oom: OutOfMemoryError) {
                            onError(oom)
                        } catch (t: Throwable) {
                            onError(t)
                        } finally {
                            imageProxy.close()
                        }
                    }

                    val selector = CameraSelector.DEFAULT_BACK_CAMERA
                    if (previewView != null) {
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }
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
