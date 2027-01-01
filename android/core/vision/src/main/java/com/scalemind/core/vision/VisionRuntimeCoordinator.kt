package com.scalemind.core.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import com.scalemind.core.vision.camera.CameraCaptureEngine
import com.scalemind.core.vision.camera.CameraPort
import com.scalemind.core.vision.camera.FrameCompressor
import com.scalemind.core.vision.contract.DetectedObject
import com.scalemind.core.vision.contract.DetectionSource
import com.scalemind.core.vision.contract.EmbedderStatus
import com.scalemind.core.vision.contract.ImageSnapshot
import com.scalemind.core.vision.contract.LocalVisionEngineMode
import com.scalemind.core.vision.contract.NormalizedBox
import com.scalemind.core.vision.contract.TriggerReason
import com.scalemind.core.vision.contract.VisionBackendStatus
import com.scalemind.core.vision.contract.VisionConfig
import com.scalemind.core.vision.contract.VisionDetectionSnapshot
import com.scalemind.core.vision.contract.VisionModelSpec
import com.scalemind.core.vision.detector.DetectionPostProcessor
import com.scalemind.core.vision.detector.LiteRtObjectDetector
import com.scalemind.core.vision.detector.VisionDetectorPort
import com.scalemind.core.vision.model.VisionModelManager
import com.scalemind.core.vision.training.FrameQualityAnalyzer
import com.scalemind.core.vision.training.FrameQualityReport
import com.scalemind.core.vision.training.MatchDecision
import com.scalemind.core.vision.training.MobileNetV3Embedder
import com.scalemind.core.vision.training.PrototypeCentroidCache
import com.scalemind.core.vision.training.VisionMatchSensitivity
import com.scalemind.core.vision.training.VisionPrototypeMatcher
import com.scalemind.core.vision.training.VisionPrototypeSample
import com.scalemind.core.vision.trigger.VisionTriggerController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class SnapshotProfile(
    val maxDimensionPx: Int,
    val jpegQuality: Int,
    val name: String,
) {
    companion object {
        val LIVE_STREAM = SnapshotProfile(maxDimensionPx = 512, jpegQuality = 65, name = "LIVE_STREAM")
        val INSPECT_HD = SnapshotProfile(maxDimensionPx = 960, jpegQuality = 80, name = "INSPECT_HD")
        val ROI_CROP = SnapshotProfile(maxDimensionPx = 768, jpegQuality = 82, name = "ROI_CROP")
    }
}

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
    val quality: FrameQualityReport? = null,
)

private class PendingCaptureRequest(
    val cropTopObject: Boolean,
    val extractEmbedding: Boolean = false,
    val embeddingRoi: NormalizedBox? = null,
    val customBox: NormalizedBox? = null,
    val profile: SnapshotProfile? = null,
    val includeQualityCheck: Boolean = false,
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

    private val _embedderStatus = MutableStateFlow(EmbedderStatus.DISABLED)
    val embedderStatus: StateFlow<EmbedderStatus> = _embedderStatus.asStateFlow()

    private val _latestInferenceMs = MutableStateFlow(0L)
    val latestInferenceMs: StateFlow<Long> = _latestInferenceMs.asStateFlow()

    private val centroidCache = PrototypeCentroidCache()

    @Volatile
    private var prototypeDataProvider: (() -> Pair<Int, List<VisionPrototypeSample>>)? = null

    @Volatile
    private var prototypeSensitivity: VisionMatchSensitivity = VisionMatchSensitivity.BALANCED

    @Volatile
    private var prototypeWeightFusionEnabled: Boolean = true

    @Volatile
    private var lastKnownWeightGrams: Float? = null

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

    fun setPrototypeDataProvider(provider: (() -> Pair<Int, List<VisionPrototypeSample>>)?) {
        prototypeDataProvider = provider
        if (provider == null) centroidCache.invalidate()
    }

    fun updatePrototypeMatcherConfig(
        sensitivity: VisionMatchSensitivity,
        weightFusionEnabled: Boolean,
    ) {
        prototypeSensitivity = sensitivity
        prototypeWeightFusionEnabled = weightFusionEnabled
    }

    @Synchronized
    fun retryLoadEmbedder() {
        if (!isActiveFlag.get() || embedderFactory == null) return
        val exec = ensureExecutorLocked()
        _embedderStatus.value = EmbedderStatus.LOADING
        exec.execute {
            if (!isActiveFlag.get()) return@execute
            runCatching { embedder?.close() }
            embedder = null
            val e = embedderFactory.invoke()
            val ok = e.load()
            if (ok && isActiveFlag.get()) {
                embedder = e
                _embedderReady.value = true
                _embedderStatus.value = EmbedderStatus.READY
            } else {
                e.close()
                _embedderReady.value = false
                _embedderStatus.value = if (isActiveFlag.get()) {
                    EmbedderStatus.FAILED_FALLBACK_HSV
                } else {
                    EmbedderStatus.DISABLED
                }
            }
        }
    }

    /**
     * Decodes a JPEG snapshot and extracts an embedding using the active MobileNetV3Embedder
     * first (returning MOBILENET_V3_1024), falling back to HSV_28 only if the embedder is unloaded.
     */
    suspend fun extractEmbeddingFromJpeg(
        jpegBytes: ByteArray,
        roiBox: NormalizedBox? = null,
    ): Pair<FloatArray, String>? = withContext(Dispatchers.Default) {
        if (jpegBytes.isEmpty()) return@withContext null
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = runCatching {
            BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts)
        }.getOrNull() ?: return@withContext null
        try {
            computeEmbeddingPair(bmp, roiBox ?: NormalizedBox(0f, 0f, 1f, 1f))
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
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
        lastKnownWeightGrams = if (weightGrams.isFinite() && weightGrams > 1f) weightGrams else null
        triggerController.onScaleReading(weightGrams, isStable, nowMs)
    }

    internal fun shouldAnalyzeFrameInternal(nowMs: Long): Boolean {
        val hasPending = pendingTrainingRef.get() != null || pendingCaptureRef.get() != null
        val triggerReason = if (!bypassLocalInference && !hasPending && isActiveFlag.get()) {
            triggerController.evaluateFrameGate(nowMs)
        } else {
            null
        }
        val allow = shouldAnalyzeGate(
            isActive = isActiveFlag.get(),
            hasPendingRequest = hasPending,
            bypassLocalInference = bypassLocalInference,
            triggerReason = triggerReason,
        )
        lastAnalyzedReason = when {
            !allow -> null
            hasPending -> TriggerReason.MANUAL_CAPTURE
            else -> triggerReason
        }
        return allow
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
            shouldAnalyze = { nowMs -> shouldAnalyzeFrameInternal(nowMs) },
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
        customBox: NormalizedBox? = null,
        profile: SnapshotProfile? = null,
    ): ImageSnapshot? = captureFreshSnapshotWithEmbedding(
        cropTopObject = cropTopObject,
        extractEmbedding = false,
        customBox = customBox,
        profile = profile,
        includeQualityCheck = false,
        timeoutMs = timeoutMs,
    ).snapshot

    /**
     * Captures a fresh upright JPEG snapshot AND optionally extracts its semantic MobileNetV3
     * embedding and lightweight frame quality report from the exact same frame.
     */
    suspend fun captureFreshSnapshotWithEmbedding(
        cropTopObject: Boolean = false,
        extractEmbedding: Boolean = true,
        embeddingRoi: NormalizedBox = DEFAULT_CENTER_RETICLE,
        customBox: NormalizedBox? = null,
        profile: SnapshotProfile? = null,
        includeQualityCheck: Boolean = false,
        timeoutMs: Long = 2_500L,
    ): SnapshotWithEmbedding {
        if (!isActiveFlag.get()) return SnapshotWithEmbedding(null, null)
        val req = PendingCaptureRequest(
            cropTopObject = cropTopObject,
            extractEmbedding = extractEmbedding,
            embeddingRoi = embeddingRoi.clamped(),
            customBox = customBox?.clamped(),
            profile = profile,
            includeQualityCheck = includeQualityCheck,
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

            // Run local inference respecting LocalVisionEngineMode (skipped when cloud owns vision)
            val skipLocal = bypassLocalInference
            val engineMode = cfg.engineMode
            val wantsDetector = !skipLocal && engineMode != LocalVisionEngineMode.PROTOTYPE_ONLY
            val det = if (wantsDetector) detector else null
            val rawSnapshot = det?.detect(
                bitmap = frame,
                triggerReason = reason,
                minConfidence = cfg.minConfidence,
                maxDetections = cfg.maxDetections,
                nowMs = nowMs,
            )

            // Apply class-agnostic IoU NMS + optional two-stage multi-object prototype enrichment
            val finalSnapshot = if (!skipLocal) {
                buildEngineModeSnapshot(
                    frame = frame,
                    rawSnapshot = rawSnapshot,
                    cfg = cfg,
                    reason = reason,
                    nowMs = nowMs,
                )
            } else {
                null
            }

            if (isActiveFlag.get() && finalSnapshot != null) {
                _latestDetection.value = finalSnapshot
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
                    finalSnapshot?.objects?.maxByOrNull { it.confidence }?.box ?: roi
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
                val cropBox = when {
                    capReq?.customBox != null -> capReq.customBox
                    !skipLocal && capReq?.cropTopObject == true ->
                        finalSnapshot?.objects?.maxByOrNull { it.confidence }?.box
                    else -> null
                }
                val captureQuality = if (capReq?.includeQualityCheck == true) {
                    quality ?: FrameQualityAnalyzer.analyzeBitmap(frame)
                } else {
                    null
                }
                val extractedEmb = if (!skipLocal && capReq?.extractEmbedding == true) {
                    val embBox = if (useCenterReticleForEmbedding || engineMode == LocalVisionEngineMode.PROTOTYPE_ONLY) {
                        capReq.embeddingRoi ?: DEFAULT_CENTER_RETICLE
                    } else {
                        finalSnapshot?.objects?.maxByOrNull { it.confidence }?.box ?: capReq.embeddingRoi ?: DEFAULT_CENTER_RETICLE
                    }
                    computeEmbeddingPair(frame, embBox).also { _latestEmbedding.value = it }
                } else {
                    null
                }
                val maxDim = capReq?.profile?.maxDimensionPx ?: cfg.maxSnapshotDimensionPx
                val jpgQuality = capReq?.profile?.jpegQuality ?: cfg.jpegQuality
                val compressed = FrameCompressor.compressBitmapToJpeg(
                    source = frame,
                    rotationDegrees = 0,
                    maxDimensionPx = maxDim,
                    jpegQuality = jpgQuality,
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
                    capReq?.deferred?.complete(SnapshotWithEmbedding(img, extractedEmb, captureQuality))
                } else {
                    capReq?.deferred?.complete(SnapshotWithEmbedding(null, extractedEmb, captureQuality))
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

    private fun buildEngineModeSnapshot(
        frame: Bitmap,
        rawSnapshot: VisionDetectionSnapshot?,
        cfg: VisionConfig,
        reason: TriggerReason,
        nowMs: Long,
    ): VisionDetectionSnapshot? {
        return when (cfg.engineMode) {
            LocalVisionEngineMode.COCO_ONLY -> {
                val base = rawSnapshot ?: return null
                val nms = DetectionPostProcessor.applyClassAgnosticNms(
                    detections = base.objects,
                    iouThreshold = cfg.nmsIouThreshold,
                    maxOutput = cfg.maxDetections,
                )
                base.copy(objects = nms)
            }

            LocalVisionEngineMode.HYBRID_PARALLEL -> {
                val base = rawSnapshot ?: return null
                val nms = DetectionPostProcessor.applyClassAgnosticNms(
                    detections = base.objects,
                    iouThreshold = cfg.nmsIouThreshold,
                    maxOutput = cfg.maxDetections,
                )
                base.copy(objects = nms)
            }

            LocalVisionEngineMode.PROTOTYPE_ONLY -> {
                val startNs = System.nanoTime()
                val embPair = computeEmbeddingPair(frame, DEFAULT_CENTER_RETICLE)
                _latestEmbedding.value = embPair
                val objects = matchRoiToDetectedObject(
                    embPair = embPair,
                    box = DEFAULT_CENTER_RETICLE,
                    fallbackCoco = null,
                    allowWeightFusion = prototypeWeightFusionEnabled,
                )?.let { listOf(it) } ?: emptyList()
                val elapsed = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                _latestInferenceMs.value = elapsed
                VisionDetectionSnapshot(
                    objects = objects,
                    modelId = "prototype_matcher",
                    modelLabel = "Prototype (${embPair.second})",
                    inferenceMs = elapsed,
                    frameWidth = frame.width,
                    frameHeight = frame.height,
                    timestampMs = nowMs,
                    triggerReason = reason,
                )
            }

            LocalVisionEngineMode.HYBRID_DETECT_THEN_EMBED -> {
                val base = rawSnapshot ?: return null
                val nms = DetectionPostProcessor.applyClassAgnosticNms(
                    detections = base.objects,
                    iouThreshold = cfg.nmsIouThreshold,
                    maxOutput = cfg.maxDetections,
                )
                val provider = prototypeDataProvider
                if (provider == null || nms.isEmpty()) {
                    // No boxes from COCO (e.g. close-up fruit); try center reticle prototype if available
                    if (provider != null && nms.isEmpty()) {
                        val embPair = computeEmbeddingPair(frame, DEFAULT_CENTER_RETICLE)
                        _latestEmbedding.value = embPair
                        val protoObj = matchRoiToDetectedObject(
                            embPair = embPair,
                            box = DEFAULT_CENTER_RETICLE,
                            fallbackCoco = null,
                            allowWeightFusion = prototypeWeightFusionEnabled,
                        )
                        if (protoObj != null) {
                            return base.copy(objects = listOf(protoObj))
                        }
                    }
                    return base.copy(objects = nms)
                }

                // Multi-object safety guard: disable scale-weight Gaussian bonus when > 1 object is present
                val allowWeightFusion = prototypeWeightFusionEnabled && nms.size == 1
                val budget = cfg.maxRoiEmbeddingsPerFrame.coerceIn(1, 8)
                val enrichStartNs = System.nanoTime()
                val enriched = nms.mapIndexed { idx, obj ->
                    if (idx >= budget) {
                        obj
                    } else {
                        val padded = padBox(obj.box, 0.06f)
                        val embPair = computeEmbeddingPair(frame, padded)
                        if (idx == 0) _latestEmbedding.value = embPair
                        matchRoiToDetectedObject(
                            embPair = embPair,
                            box = obj.box,
                            fallbackCoco = obj,
                            allowWeightFusion = allowWeightFusion,
                        ) ?: obj
                    }
                }
                val enrichMs = ((System.nanoTime() - enrichStartNs) / 1_000_000L).coerceAtLeast(0L)
                base.copy(
                    objects = enriched,
                    inferenceMs = base.inferenceMs + enrichMs,
                )
            }
        }
    }

    private fun matchRoiToDetectedObject(
        embPair: Pair<FloatArray, String>,
        box: NormalizedBox,
        fallbackCoco: DetectedObject?,
        allowWeightFusion: Boolean,
    ): DetectedObject? {
        val provider = prototypeDataProvider ?: return fallbackCoco
        val (version, samples) = provider()
        if (samples.isEmpty()) return fallbackCoco
        val cached = centroidCache.getOrBuild(version, embPair.second, samples)
        if (cached.isEmpty()) return fallbackCoco

        val res = VisionPrototypeMatcher.evaluateAgainstCached(
            queryVector = embPair.first,
            cachedPrototypes = cached,
            liveWeightGrams = if (allowWeightFusion) lastKnownWeightGrams else null,
            weightFusionEnabled = allowWeightFusion,
            sensitivity = prototypeSensitivity,
        )
        val top1 = res.topMatches.firstOrNull() ?: return fallbackCoco
        return when (res.decision) {
            MatchDecision.MATCHED_HIGH -> DetectedObject(
                classId = fallbackCoco?.classId ?: -1,
                label = top1.label,
                confidence = top1.similarity,
                box = box,
                source = DetectionSource.PROTOTYPE_MATCHED,
                secondaryLabel = fallbackCoco?.label,
            )
            MatchDecision.MATCHED_BORDERLINE -> DetectedObject(
                classId = fallbackCoco?.classId ?: -1,
                label = top1.label,
                confidence = top1.similarity,
                box = box,
                source = DetectionSource.PROTOTYPE_BORDERLINE,
                secondaryLabel = fallbackCoco?.label,
            )
            MatchDecision.UNKNOWN_REJECTED -> fallbackCoco
        }
    }

    private fun padBox(box: NormalizedBox, ratio: Float): NormalizedBox {
        val c = box.clamped()
        val pw = (c.right - c.left) * ratio
        val ph = (c.bottom - c.top) * ratio
        return NormalizedBox(c.left - pw, c.top - ph, c.right + pw, c.bottom + ph).clamped()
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
                _embedderStatus.value = EmbedderStatus.LOADING
                val e = embedderFactory.invoke()
                val ok = e.load()
                if (ok && isActiveFlag.get()) {
                    embedder = e
                    _embedderReady.value = true
                    _embedderStatus.value = EmbedderStatus.READY
                } else {
                    e.close()
                    _embedderReady.value = false
                    _embedderStatus.value = if (isActiveFlag.get()) {
                        EmbedderStatus.FAILED_FALLBACK_HSV
                    } else {
                        EmbedderStatus.DISABLED
                    }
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
        _embedderStatus.value = EmbedderStatus.DISABLED
        centroidCache.invalidate()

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

        /**
         * Pure-JVM frame gate enforcing Total Disable and zero-alloc frame dropping when local
         * inference is bypassed (CLOUD_LIVE_DIRECT / CLOUD_MULTIMODAL_DIRECT).
         */
        internal fun shouldAnalyzeGate(
            isActive: Boolean,
            hasPendingRequest: Boolean,
            bypassLocalInference: Boolean,
            triggerReason: TriggerReason?,
        ): Boolean {
            if (!isActive) return false
            if (hasPendingRequest) return true
            if (bypassLocalInference) return false
            return triggerReason != null
        }
    }
}
