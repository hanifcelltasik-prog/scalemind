package com.scalemind.core.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import com.scalemind.core.vision.camera.CameraCaptureEngine
import com.scalemind.core.vision.camera.CameraPort
import com.scalemind.core.vision.camera.FrameCompressor
import com.scalemind.core.vision.contract.ImageSnapshot
import com.scalemind.core.vision.contract.NormalizedBox
import com.scalemind.core.vision.contract.TriggerReason
import com.scalemind.core.vision.contract.VisionBackendStatus
import com.scalemind.core.vision.contract.VisionConfig
import com.scalemind.core.vision.contract.VisionDetectionSnapshot
import com.scalemind.core.vision.contract.VisionModelSpec
import com.scalemind.core.vision.detector.LiteRtObjectDetector
import com.scalemind.core.vision.detector.VisionDetectorPort
import com.scalemind.core.vision.model.VisionModelManager
import com.scalemind.core.vision.training.FrameQualityAnalyzer
import com.scalemind.core.vision.training.FrameQualityReport
import com.scalemind.core.vision.training.MobileNetV3Embedder
import com.scalemind.core.vision.training.VisionPrototypeMatcher
import com.scalemind.core.vision.trigger.VisionTriggerController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class TrainingCaptureResult(
    val embedding: FloatArray,
    val embeddingType: String,
    val thumbnailJpeg: ByteArray?,
    val quality: FrameQualityReport,
    val cropBox: NormalizedBox,
)

data class SnapshotWithEmbedding(
    val snapshot: ImageSnapshot?,
    val embedding: Pair<FloatArray, String>?,
)

private class PendingCaptureRequest(
    val cropTopObject: Boolean,
    val extractEmbedding: Boolean = false,
    val embeddingRoi: NormalizedBox? = null,
    val deferred: CompletableDeferred<SnapshotWithEmbedding>,
)

private class PendingTrainingRequest(
    val roiBox: NormalizedBox,
    val deferred: CompletableDeferred<TrainingCaptureResult?>,
)

/**
 * Single orchestrator for :core:vision enforcing strict Total Disable:
 * when disabled, zero camera bindings, zero LiteRT interpreters, zero executors,
 * and zero cached frames/detections exist in memory.
 */
class VisionRuntimeCoordinator(
    private val modelManager: VisionModelManager,
    private val detectorFactory: () -> VisionDetectorPort,
    private val cameraFactory: () -> CameraPort,
    private val embedderFactory: (() -> MobileNetV3Embedder)? = null,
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
        embedderFactory = { MobileNetV3Embedder(context.applicationContext) },
        initialConfig = initialConfig,
    )

    private val triggerController = VisionTriggerController(initialConfig)
    private val isActiveFlag = AtomicBoolean(initialConfig.enabled)
    private val pendingCaptureRef = AtomicReference<PendingCaptureRequest?>(null)
    private val pendingTrainingRef = AtomicReference<PendingTrainingRequest?>(null)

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

    private val _latestQuality = MutableStateFlow<FrameQualityReport?>(null)
    val latestQuality: StateFlow<FrameQualityReport?> = _latestQuality.asStateFlow()

    private val _latestEmbedding = MutableStateFlow<Pair<FloatArray, String>?>(null)
    val latestEmbedding: StateFlow<Pair<FloatArray, String>?> = _latestEmbedding.asStateFlow()

    private val _embedderReady = MutableStateFlow(false)
    val embedderReady: StateFlow<Boolean> = _embedderReady.asStateFlow()

    private val _latestInferenceMs = MutableStateFlow(0L)
    val latestInferenceMs: StateFlow<Long> = _latestInferenceMs.asStateFlow()

    val activeModelSpec: StateFlow<VisionModelSpec> = modelManager.activeModelSpec
    val lastFallbackReason: StateFlow<String?> = modelManager.lastFallbackReason

    @Volatile
    private var executor: ExecutorService? = null

    @Volatile
    private var detector: VisionDetectorPort? = null

    @Volatile
    private var embedder: MobileNetV3Embedder? = null

    @Volatile
    private var cameraPort: CameraPort? = null

    @Volatile
    private var liveEmbeddingRoi: NormalizedBox? = null

    @Volatile
    private var useCenterReticleForEmbedding: Boolean = true

    @Volatile
    private var bypassLocalInference: Boolean = false

    @Volatile
    private var lastAnalyzedReason: TriggerReason? = null

    @Synchronized
    fun setEnabled(enabled: Boolean) {
        updateConfig(_config.value.copy(enabled = enabled))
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

    fun setLiveEmbeddingRoi(roi: NormalizedBox?) {
        liveEmbeddingRoi = roi?.clamped()
    }

    fun setUseCenterReticleOnly(enabled: Boolean) {
        useCenterReticleForEmbedding = enabled
    }

    /**
     * When true (CLOUD_LIVE_DIRECT / CLOUD_MULTIMODAL_DIRECT), skips local EfficientDet & MobileNetV3
     * inference so cloud multimodal models receive clean JPEG frames with zero anchoring collision.
     */
    fun setBypassLocalInference(bypass: Boolean) {
        bypassLocalInference = bypass
        if (bypass) {
            _latestDetection.value = null
            _latestEmbedding.value = null
            _latestQuality.value = null
            _latestInferenceMs.value = 0L
        }
    }

    val isBypassingLocalInference: Boolean get() = bypassLocalInference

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
            shouldAnalyze = { nowMs ->
                if (!isActiveFlag.get()) {
                    false
                } else if (pendingTrainingRef.get() != null || pendingCaptureRef.get() != null) {
                    lastAnalyzedReason = TriggerReason.MANUAL_CAPTURE
                    true
                } else {
                    val reason = triggerController.evaluateFrameGate(nowMs)
                    lastAnalyzedReason = reason
                    reason != null
                }
            },
            onFrame = { bmp, rotDeg, nowMs ->
                val reason = lastAnalyzedReason ?: TriggerReason.LIVE_THROTTLED
                lastAnalyzedReason = null
                handleFrameWithReason(bmp, rotDeg, reason, nowMs)
            },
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
        liveEmbeddingRoi = null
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
    ): ImageSnapshot? = captureFreshSnapshotWithEmbedding(
        cropTopObject = cropTopObject,
        extractEmbedding = false,
        timeoutMs = timeoutMs,
    ).snapshot

    /**
     * Captures a fresh upright JPEG snapshot AND optionally extracts its semantic MobileNetV3
     * embedding from the exact same frame so "Scan & Ask AI" matches Vision Studio samples.
     */
    suspend fun captureFreshSnapshotWithEmbedding(
        cropTopObject: Boolean = false,
        extractEmbedding: Boolean = true,
        embeddingRoi: NormalizedBox = DEFAULT_CENTER_RETICLE,
        timeoutMs: Long = 2_500L,
    ): SnapshotWithEmbedding {
        if (!isActiveFlag.get()) return SnapshotWithEmbedding(null, null)
        val req = PendingCaptureRequest(
            cropTopObject = cropTopObject,
            extractEmbedding = extractEmbedding,
            embeddingRoi = embeddingRoi.clamped(),
            deferred = CompletableDeferred(),
        )
        pendingCaptureRef.getAndSet(req)?.deferred?.cancel()
        triggerController.requestToolCapture()

        val fresh = withTimeoutOrNull(timeoutMs) { req.deferred.await() }
        pendingCaptureRef.compareAndSet(req, null)
        return fresh ?: SnapshotWithEmbedding(_latestSnapshot.value, _latestEmbedding.value)
    }

    suspend fun captureTrainingSample(
        roiBox: NormalizedBox = DEFAULT_CENTER_RETICLE,
        timeoutMs: Long = 2_500L,
    ): TrainingCaptureResult? {
        if (!isActiveFlag.get()) return null
        val req = PendingTrainingRequest(
            roiBox = roiBox.clamped(),
            deferred = CompletableDeferred(),
        )
        pendingTrainingRef.getAndSet(req)?.deferred?.cancel()
        val result = withTimeoutOrNull(timeoutMs) { req.deferred.await() }
        pendingTrainingRef.compareAndSet(req, null)
        return result
    }

    fun requestManualCapture(cropTopObject: Boolean = false) {
        if (!isActiveFlag.get()) return
        val req = PendingCaptureRequest(cropTopObject = cropTopObject, deferred = CompletableDeferred())
        pendingCaptureRef.getAndSet(req)?.deferred?.cancel()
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
        handleFrameWithReason(bitmap, rotationDegrees, reason, nowMs)
    }

    private fun handleFrameWithReason(
        rawBitmap: Bitmap,
        rotationDegrees: Int,
        reason: TriggerReason,
        nowMs: Long,
    ) {
        if (!isActiveFlag.get()) return
        val cfg = _config.value
        var upright: Bitmap? = null

        try {
            // Rotate ONCE into an upright bitmap so detector boxes, embedder ROI, and JPEG match PreviewView
            val frame = if (rotationDegrees % 360 != 0) {
                val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
                Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true)
                    .also { upright = it }
            } else {
                rawBitmap
            }

            // Update frame quality when live training ROI is active or capturing training sample
            val trainReq = pendingTrainingRef.getAndSet(null)
            val needsQuality = liveEmbeddingRoi != null || trainReq != null
            val quality = if (needsQuality) {
                FrameQualityAnalyzer.analyzeBitmap(frame).also { _latestQuality.value = it }
            } else {
                null
            }

            // Handle one-shot training sample capture (uses semantic MobileNetV3 embedding if loaded)
            if (trainReq != null && isActiveFlag.get()) {
                val vecPair = computeEmbeddingPair(frame, trainReq.roiBox)
                val thumb = FrameCompressor.compressBitmapToJpeg(
                    source = frame,
                    rotationDegrees = 0,
                    maxDimensionPx = 96,
                    jpegQuality = 72,
                    cropBox = trainReq.roiBox,
                )?.first
                trainReq.deferred.complete(
                    TrainingCaptureResult(
                        embedding = vecPair.first,
                        embeddingType = vecPair.second,
                        thumbnailJpeg = thumb,
                        quality = quality ?: FrameQualityAnalyzer.analyzeBitmap(frame),
                        cropBox = trainReq.roiBox,
                    ),
                )
            }

            // Run object detector on the upright frame (skipped when cloud multimodal owns vision)
            val skipLocal = bypassLocalInference
            val det = if (skipLocal) null else detector
            val snapshot = det?.detect(
                bitmap = frame,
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
            } else if (skipLocal && isActiveFlag.get() && _status.value == VisionBackendStatus.STARTING) {
                _status.value = VisionBackendStatus.ACTIVE
            }

            // Compute live semantic embedding when Vision Studio Uji/Sandbox is active
            val roi = liveEmbeddingRoi
            if (!skipLocal && roi != null && isActiveFlag.get()) {
                val startNs = System.nanoTime()
                val targetBox = if (useCenterReticleForEmbedding) {
                    roi
                } else {
                    snapshot?.objects?.maxByOrNull { it.confidence }?.box ?: roi
                }
                val embPair = computeEmbeddingPair(frame, targetBox)
                _latestEmbedding.value = embPair
                _latestInferenceMs.value = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            }

            // Handle one-shot JPEG capture request (with optional synchronized semantic embedding)
            val capReq = pendingCaptureRef.getAndSet(null)
            val wantsJpeg = capReq != null ||
                reason == TriggerReason.SCALE_STABLE_CHANGE ||
                reason == TriggerReason.MANUAL_CAPTURE ||
                reason == TriggerReason.AI_TOOL_REQUEST
            if (wantsJpeg && isActiveFlag.get()) {
                val cropBox = if (!skipLocal && capReq?.cropTopObject == true) {
                    snapshot?.objects?.maxByOrNull { it.confidence }?.box
                } else {
                    null
                }
                val extractedEmb = if (!skipLocal && capReq?.extractEmbedding == true) {
                    val embBox = if (useCenterReticleForEmbedding) {
                        capReq.embeddingRoi ?: DEFAULT_CENTER_RETICLE
                    } else {
                        snapshot?.objects?.maxByOrNull { it.confidence }?.box ?: capReq.embeddingRoi ?: DEFAULT_CENTER_RETICLE
                    }
                    computeEmbeddingPair(frame, embBox).also { _latestEmbedding.value = it }
                } else {
                    null
                }
                val compressed = FrameCompressor.compressBitmapToJpeg(
                    source = frame,
                    rotationDegrees = 0,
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
                    capReq?.deferred?.complete(SnapshotWithEmbedding(img, extractedEmb))
                } else {
                    capReq?.deferred?.complete(SnapshotWithEmbedding(null, extractedEmb))
                }
            }
        } catch (_: OutOfMemoryError) {
            _latestSnapshot.value = null
            pendingCaptureRef.getAndSet(null)?.deferred?.complete(SnapshotWithEmbedding(null, null))
            pendingTrainingRef.getAndSet(null)?.deferred?.complete(null)
        } catch (t: Throwable) {
            if (!isActiveFlag.get()) return
            // Only rollback custom models; never falsely report fallback for the bundled default.
            if (!modelManager.activeModelSpec.value.isBundled) {
                modelManager.rollbackToDefault(t.message ?: "Detector runtime error")
                _status.value = VisionBackendStatus.MODEL_ERROR_FALLBACK
            }
            pendingCaptureRef.getAndSet(null)?.deferred?.complete(SnapshotWithEmbedding(null, null))
            pendingTrainingRef.getAndSet(null)?.deferred?.complete(null)
        } finally {
            if (upright != null && upright !== rawBitmap && !upright!!.isRecycled) {
                upright!!.recycle()
            }
        }
    }

    private fun computeEmbeddingPair(frame: Bitmap, roiBox: NormalizedBox): Pair<FloatArray, String> {
        val emb = embedder
        if (emb != null && emb.isLoaded) {
            val vec = emb.embed(frame, roiBox)
            if (vec != null && vec.isNotEmpty()) {
                return vec to VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3
            }
        }
        val fallback = VisionPrototypeMatcher.extractSignatureFromBitmap(frame, roiBox)
        return fallback to VisionPrototypeMatcher.EMBEDDING_TYPE_HSV28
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
            // Load semantic embedder once (MobileNetV3-Small Float32 XNNPACK)
            if (embedderFactory != null && embedder == null) {
                val e = embedderFactory.invoke()
                val ok = e.load()
                if (ok && isActiveFlag.get()) {
                    embedder = e
                    _embedderReady.value = true
                } else {
                    e.close()
                    _embedderReady.value = false
                }
            }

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
                    _status.value = VisionBackendStatus.IDLE
                }
            }
        }
    }

    private fun teardownLocked() {
        pendingCaptureRef.getAndSet(null)?.deferred?.cancel()
        pendingTrainingRef.getAndSet(null)?.deferred?.cancel()
        liveEmbeddingRoi = null
        lastAnalyzedReason = null

        runCatching { cameraPort?.unbind() }
        cameraPort = null

        val detToClose = detector
        detector = null
        val embToClose = embedder
        embedder = null
        _embedderReady.value = false

        val execToStop = executor
        executor = null

        if (execToStop != null && !execToStop.isShutdown) {
            runCatching {
                execToStop.execute {
                    runCatching { detToClose?.close() }
                    runCatching { embToClose?.close() }
                }
            }
            runCatching { execToStop.shutdownNow() }
        } else {
            runCatching { detToClose?.close() }
            runCatching { embToClose?.close() }
        }

        _latestDetection.value = null
        _latestSnapshot.value = null
        _latestQuality.value = null
        _latestEmbedding.value = null
        _latestInferenceMs.value = 0L
        triggerController.reset()
    }

    companion object {
        val DEFAULT_CENTER_RETICLE = NormalizedBox(0.18f, 0.14f, 0.82f, 0.86f)
    }
}
