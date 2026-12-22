package com.scalemind.core.vision

import android.content.Context
import android.graphics.Bitmap
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import com.scalemind.core.vision.camera.CameraCaptureEngine
import com.scalemind.core.vision.camera.CameraPort
import com.scalemind.core.vision.camera.FrameCompressor
import com.scalemind.core.vision.contract.ImageSnapshot
import com.scalemind.core.vision.contract.TriggerReason
import com.scalemind.core.vision.contract.VisionBackendStatus
import com.scalemind.core.vision.contract.VisionConfig
import com.scalemind.core.vision.contract.VisionDetectionSnapshot
import com.scalemind.core.vision.contract.VisionModelSpec
import com.scalemind.core.vision.detector.LiteRtObjectDetector
import com.scalemind.core.vision.detector.VisionDetectorPort
import com.scalemind.core.vision.model.VisionModelManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single orchestrator for :core:vision enforcing strict Total Disable:
 * when disabled, zero camera bindings, zero LiteRT interpreters, zero executors,
 * and zero cached frames/detections exist in memory.
 */
class VisionRuntimeCoordinator(
    private val modelManager: VisionModelManager,
    private val detectorFactory: () -> VisionDetectorPort,
    private val cameraFactory: () -> CameraPort,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    initialConfig: VisionConfig = VisionConfig(),
) {
    constructor(
        context: Context,
        initialConfig: VisionConfig = VisionConfig(),
    ) : this(
        modelManager = VisionModelManager(context.applicationContext),
        detectorFactory = { LiteRtObjectDetector(context.applicationContext) },
        cameraFactory = { CameraCaptureEngine(context.applicationContext) },
        initialConfig = initialConfig,
    )

    private val triggerController = com.scalemind.core.vision.trigger.VisionTriggerController(initialConfig)
    private val isActiveFlag = AtomicBoolean(initialConfig.enabled)

    private val _config = MutableStateFlow(initialConfig)
    val config: StateFlow<VisionConfig> = _config.asStateFlow()

    private val _status = MutableStateFlow(
        if (initialConfig.enabled) VisionBackendStatus.IDLE else VisionBackendStatus.DISABLED,
    )
    val status: StateFlow<VisionBackendStatus> = _status.asStateFlow()

    private val _latestDetection = MutableStateFlow<VisionDetectionSnapshot?>(null)
    val latestDetection: StateFlow<VisionDetectionSnapshot?> = _latestDetection.asStateFlow()

    private val _latestSnapshot = MutableStateFlow<ImageSnapshot?>(null)
    val latestSnapshot: StateFlow<ImageSnapshot?> = _latestSnapshot.asStateFlow()

    val activeModelSpec: StateFlow<VisionModelSpec> = modelManager.activeModelSpec
    val lastFallbackReason: StateFlow<String?> = modelManager.lastFallbackReason

    @Volatile
    private var executor: ExecutorService? = null

    @Volatile
    private var detector: VisionDetectorPort? = null

    @Volatile
    private var cameraPort: CameraPort? = null

    @Volatile
    private var pendingCaptureDeferred: CompletableDeferred<ImageSnapshot?>? = null

    @Volatile
    private var pendingCropTopObject: Boolean = false

    @Synchronized
    fun setEnabled(enabled: Boolean) {
        val next = _config.value.copy(enabled = enabled)
        updateConfig(next)
    }

    @Synchronized
    fun updateConfig(newConfig: VisionConfig) {
        val wasEnabled = _config.value.enabled
        _config.value = newConfig
        triggerController.updateConfig(newConfig)

        if (!newConfig.enabled) {
            isActiveFlag.set(false)
            teardownLocked()
            _status.value = VisionBackendStatus.DISABLED
            return
        }

        isActiveFlag.set(true)
        if (!wasEnabled) {
            _status.value = VisionBackendStatus.IDLE
        }
    }

    fun onPermissionMissing() {
        if (!isActiveFlag.get()) return
        _status.value = VisionBackendStatus.PERMISSION_REQUIRED
    }

    fun onScaleReading(weightGrams: Float, isStable: Boolean, nowMs: Long = clockMs()) {
        if (!isActiveFlag.get()) return
        triggerController.onScaleReading(weightGrams, isStable, nowMs)
    }

    @Synchronized
    fun attachUiSurface(lifecycleOwner: LifecycleOwner, previewView: PreviewView?) {
        if (!isActiveFlag.get()) {
            _status.value = VisionBackendStatus.DISABLED
            return
        }
        val exec = ensureExecutorLocked()
        ensureDetectorLoadedAsync(exec, modelManager.activeModelSpec.value)

        val cam = cameraPort ?: cameraFactory().also { cameraPort = it }
        _status.value = VisionBackendStatus.STARTING
        cam.bind(
            lifecycleOwner = lifecycleOwner,
            previewView = previewView,
            executor = exec,
            onFrame = { bmp, rotDeg -> handleFrame(bmp, rotDeg) },
            onError = { err ->
                if (!isActiveFlag.get()) return@bind
                if (err is OutOfMemoryError) {
                    _latestSnapshot.value = null
                } else {
                    _status.value = VisionBackendStatus.CAMERA_UNAVAILABLE
                }
            },
        )
    }

    @Synchronized
    fun detachUiSurface() {
        runCatching { cameraPort?.unbind() }
        if (isActiveFlag.get()) {
            _status.value = VisionBackendStatus.IDLE
        }
    }

    @Synchronized
    fun reloadActiveModel() {
        if (!isActiveFlag.get()) return
        val exec = ensureExecutorLocked()
        ensureDetectorLoadedAsync(exec, modelManager.activeModelSpec.value)
    }

    suspend fun captureFreshSnapshot(
        cropTopObject: Boolean = false,
        timeoutMs: Long = 2_500L,
    ): ImageSnapshot? {
        if (!isActiveFlag.get()) return null
        val deferred = CompletableDeferred<ImageSnapshot?>()
        pendingCropTopObject = cropTopObject
        pendingCaptureDeferred?.cancel()
        pendingCaptureDeferred = deferred
        triggerController.requestToolCapture()

        val fresh = withTimeoutOrNull(timeoutMs) { deferred.await() }
        if (pendingCaptureDeferred === deferred) pendingCaptureDeferred = null
        return fresh ?: _latestSnapshot.value
    }

    fun requestManualCapture(cropTopObject: Boolean = false) {
        if (!isActiveFlag.get()) return
        pendingCropTopObject = cropTopObject
        triggerController.requestManualCapture()
    }

    fun latestContextSummary(nowMs: Long = clockMs()): String? {
        if (!isActiveFlag.get()) return null
        return _latestDetection.value?.toCompactContextSummary(nowMs)
    }

    @Synchronized
    fun releaseAll() {
        isActiveFlag.set(false)
        teardownLocked()
        _status.value = VisionBackendStatus.DISABLED
    }

    fun handleFrame(bitmap: Bitmap, rotationDegrees: Int, nowMs: Long = clockMs()) {
        if (!isActiveFlag.get()) return
        val reason = triggerController.evaluateFrameGate(nowMs) ?: return
        val cfg = _config.value

        try {
            val det = detector
            val snapshot = det?.detect(
                bitmap = bitmap,
                triggerReason = reason,
                minConfidence = cfg.minConfidence,
                maxDetections = cfg.maxDetections,
                nowMs = nowMs,
            )
            if (isActiveFlag.get() && snapshot != null) {
                _latestDetection.value = snapshot
                if (_status.value == VisionBackendStatus.STARTING) {
                    _status.value = VisionBackendStatus.ACTIVE
                }
            }

            val wantsJpeg = reason == TriggerReason.SCALE_STABLE_CHANGE ||
                reason == TriggerReason.MANUAL_CAPTURE ||
                reason == TriggerReason.AI_TOOL_REQUEST
            if (wantsJpeg && isActiveFlag.get()) {
                val cropBox = if (pendingCropTopObject) {
                    snapshot?.objects?.maxByOrNull { it.confidence }?.box
                } else {
                    null
                }
                pendingCropTopObject = false
                val compressed = FrameCompressor.compressBitmapToJpeg(
                    source = bitmap,
                    rotationDegrees = rotationDegrees,
                    maxDimensionPx = cfg.maxSnapshotDimensionPx,
                    jpegQuality = cfg.jpegQuality,
                    cropBox = cropBox,
                )
                if (compressed != null && isActiveFlag.get()) {
                    val img = ImageSnapshot(
                        jpegBytes = compressed.first,
                        width = compressed.second,
                        height = compressed.third,
                        timestampMs = nowMs,
                        triggerReason = reason,
                        croppedToTopObject = cropBox != null,
                    )
                    _latestSnapshot.value = img
                    pendingCaptureDeferred?.complete(img)
                } else {
                    pendingCaptureDeferred?.complete(null)
                }
            }
        } catch (_: OutOfMemoryError) {
            _latestSnapshot.value = null
            pendingCaptureDeferred?.complete(null)
        } catch (t: Throwable) {
            if (!isActiveFlag.get()) return
            modelManager.rollbackToDefault(t.message ?: "Detector runtime error")
            _status.value = VisionBackendStatus.MODEL_ERROR_FALLBACK
            pendingCaptureDeferred?.complete(null)
        }
    }

    private fun ensureExecutorLocked(): ExecutorService {
        val current = executor
        if (current != null && !current.isShutdown) return current
        return Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ScaleMindVision").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
            }
        }.also { executor = it }
    }

    private fun ensureDetectorLoadedAsync(exec: ExecutorService, spec: VisionModelSpec) {
        exec.execute {
            if (!isActiveFlag.get()) return@execute
            val det = detector ?: detectorFactory().also { detector = it }
            val result = det.load(spec)
            if (result.isSuccess) {
                result.getOrNull()?.let { modelManager.updateActiveSpecMetadata(it) }
                if (isActiveFlag.get()) _status.value = VisionBackendStatus.ACTIVE
            } else {
                val reason = result.exceptionOrNull()?.message ?: "Model load failed"
                if (!spec.isBundled) {
                    modelManager.rollbackToDefault(reason)
                    val fallback = det.load(modelManager.defaultModelSpec())
                    if (isActiveFlag.get()) {
                        _status.value = if (fallback.isSuccess) {
                            VisionBackendStatus.MODEL_ERROR_FALLBACK
                        } else {
                            VisionBackendStatus.IDLE
                        }
                    }
                } else if (isActiveFlag.get()) {
                    // Graceful cloud-only fallback when bundled asset is missing/unreadable
                    _status.value = VisionBackendStatus.IDLE
                }
            }
        }
    }

    private fun teardownLocked() {
        pendingCaptureDeferred?.cancel()
        pendingCaptureDeferred = null
        pendingCropTopObject = false

        runCatching { cameraPort?.unbind() }
        cameraPort = null

        val detToClose = detector
        detector = null
        val execToStop = executor
        executor = null

        if (execToStop != null && !execToStop.isShutdown) {
            runCatching { execToStop.execute { runCatching { detToClose?.close() } } }
            runCatching { execToStop.shutdownNow() }
        } else {
            runCatching { detToClose?.close() }
        }

        _latestDetection.value = null
        _latestSnapshot.value = null
        triggerController.reset()
    }
}
