package com.scalemind.ai

import android.Manifest
import android.content.pm.PackageManager
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.ImageAttachment
import com.scalemind.core.ai.contract.LiveVisionStreamMode
import com.scalemind.core.ai.contract.OpenAiProviderPreset
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.i18n.DynamicLocaleManager
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.core.ui.vision.OverlayBoxRole
import com.scalemind.core.ui.vision.VisionBoundingBoxOverlay
import com.scalemind.core.ui.vision.VisionOverlayBox
import com.scalemind.core.vision.SnapshotProfile
import com.scalemind.core.vision.contract.DetectionSource
import com.scalemind.core.vision.contract.LocalVisionEngineMode
import com.scalemind.core.vision.contract.NormalizedBox
import com.scalemind.core.vision.contract.VisionBackendStatus
import com.scalemind.core.vision.contract.VisionExecutionRoute
import com.scalemind.core.vision.contract.VisionRoutingPolicy
import com.scalemind.core.vision.contract.VisionTriggerMode
import com.scalemind.core.vision.training.MatchDecision
import com.scalemind.core.vision.training.VisionMatchSensitivity
import com.scalemind.core.vision.training.VisionPrototypeMatcher
import com.scalemind.core.vision.training.VisionPrototypeStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Compact, lifecycle-bound camera preview panel rendered inside the Assistant tab ONLY
 * when `settings.visionEnabled == true`. Unbinds CameraX immediately when collapsed,
 * when switching tabs, or when Vision is turned OFF.
 */
@Composable
fun VisionMiniPreviewPanel(
    app: ScaleMindApplication,
    rawWeightGrams: Float,
    formattedWeight: String,
    unitSymbol: String,
    formattedTemp: String?,
    isScaleConnected: Boolean,
    isScaleStable: Boolean,
    pausedForStudio: Boolean = false,
    onOpenStudio: () -> Unit = {},
    compactLandscape: Boolean = false,
    previewHeight: Dp = 156.dp,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = LocalSkeuoColors.current
    val scope = rememberCoroutineScope()
    val settings by app.settingsStore.settings.collectAsState()

    if (!settings.visionEnabled) return

    val coordinator = remember { app.getOrCreateVisionCoordinator() }
    val visionStatus by coordinator.status.collectAsState()
    val latestDetection by coordinator.latestDetection.collectAsState()
    val agentState by app.agentController.state.collectAsState()
    val agentBackend by app.agentController.backendType.collectAsState()
    val liveDiagnostics by app.agentController.diagnostics.collectAsState()

    val isBackendConnected = agentState != AgentState.DISCONNECTED && agentState != AgentState.ERROR
    val activePreset = OpenAiProviderPreset.fromId(settings.openAiPresetId)
    val activeCloudModel = settings.presetModel(activePreset.id, activePreset.defaultModel)
    val activeRoute = VisionRoutingPolicy.resolve(
        visionEnabled = settings.visionEnabled,
        studioOpen = pausedForStudio,
        backendName = agentBackend.name,
        isBackendConnected = isBackendConnected,
        cloudModelId = activeCloudModel,
        cloudPresetId = activePreset.id,
    )

    var expanded by rememberSaveable { mutableStateOf(true) }
    var isScanning by remember { mutableStateOf(false) }
    var liveStreamModeName by rememberSaveable { mutableStateOf(LiveVisionStreamMode.ON_DEMAND.name) }
    val liveStreamMode = LiveVisionStreamMode.fromName(liveStreamModeName)
    var lastAutoFrameWeight by remember { mutableFloatStateOf(rawWeightGrams) }
    var tapFocusPoint by remember { mutableStateOf<Offset?>(null) }
    var previewBoxSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(activeRoute, pausedForStudio) {
        if (!pausedForStudio) {
            coordinator.setBypassLocalInference(!activeRoute.runsLocalInference)
        }
    }

    LaunchedEffect(liveStreamMode, activeRoute) {
        if (activeRoute == VisionExecutionRoute.CLOUD_LIVE_DIRECT) {
            app.agentController.updateLiveVisionMode(liveStreamMode.name)
        }
    }

    // Clear temporary tap-to-focus reticle after 1.6s
    LaunchedEffect(tapFocusPoint) {
        if (tapFocusPoint != null) {
            delay(1_600L)
            tapFocusPoint = null
        }
    }

    // AUTO_WEIGHT: send clean frame when scale weight settles after a real delta
    LaunchedEffect(liveStreamMode, activeRoute, isScaleStable, rawWeightGrams, expanded, pausedForStudio) {
        if (liveStreamMode == LiveVisionStreamMode.AUTO_WEIGHT &&
            activeRoute == VisionExecutionRoute.CLOUD_LIVE_DIRECT &&
            isScaleStable &&
            expanded &&
            !pausedForStudio
        ) {
            val delta = kotlin.math.abs(rawWeightGrams - lastAutoFrameWeight)
            if (delta >= settings.visionDeltaGrams) {
                lastAutoFrameWeight = rawWeightGrams
                val snap = coordinator.captureFreshSnapshot(
                    cropTopObject = false,
                    timeoutMs = 1_800L,
                    profile = SnapshotProfile.LIVE_STREAM,
                )
                if (snap != null) {
                    app.agentController.sendLiveVideoFrame(snap.jpegBytes, snap.mimeType, forceImmediate = false)
                }
            }
        }
    }

    // CONTINUOUS_1FPS: adaptive <= 1 FPS clean frame stream while preview is visible & connected
    LaunchedEffect(liveStreamMode, activeRoute, expanded, pausedForStudio) {
        if (liveStreamMode == LiveVisionStreamMode.CONTINUOUS_1FPS &&
            activeRoute == VisionExecutionRoute.CLOUD_LIVE_DIRECT &&
            expanded &&
            !pausedForStudio
        ) {
            while (true) {
                val snap = coordinator.captureFreshSnapshot(
                    cropTopObject = false,
                    timeoutMs = 1_200L,
                    profile = SnapshotProfile.LIVE_STREAM,
                )
                if (snap != null) {
                    app.agentController.sendLiveVideoFrame(snap.jpegBytes, snap.mimeType, forceImmediate = false)
                }
                delay(1_050L)
            }
        }
    }

    val hasCameraPermission = remember(context) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }

    val previewView = remember(context) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner, expanded, hasCameraPermission, settings.visionEnabled, pausedForStudio) {
        if (settings.visionEnabled && expanded && !pausedForStudio) {
            if (hasCameraPermission) {
                app.syncVisionConfigFromSettings()
                coordinator.attachUiSurface(lifecycleOwner, previewView)
            } else {
                coordinator.onPermissionMissing()
            }
        } else {
            coordinator.detachUiSurface()
        }
        onDispose {
            coordinator.detachUiSurface()
        }
    }

    val statusText = when (visionStatus) {
        VisionBackendStatus.ACTIVE -> stringResource(R.string.vision_panel_status_active)
        VisionBackendStatus.STARTING -> stringResource(R.string.vision_panel_status_starting)
        VisionBackendStatus.PERMISSION_REQUIRED -> stringResource(com.scalemind.core.vision.R.string.vision_status_permission_required)
        VisionBackendStatus.MODEL_ERROR_FALLBACK -> stringResource(com.scalemind.core.vision.R.string.vision_status_model_fallback)
        VisionBackendStatus.CAMERA_UNAVAILABLE -> stringResource(com.scalemind.core.vision.R.string.vision_status_camera_unavailable)
        VisionBackendStatus.IDLE -> stringResource(R.string.vision_panel_status_idle)
        VisionBackendStatus.DISABLED -> stringResource(com.scalemind.core.vision.R.string.vision_status_disabled)
    }
    val modeBadge = if (settings.visionTriggerMode == VisionTriggerMode.ON_DEMAND.name) {
        stringResource(R.string.vision_mode_on_demand)
    } else {
        stringResource(R.string.vision_mode_event_driven)
    }

    val routeLabel = when (activeRoute) {
        VisionExecutionRoute.LOCAL_OFFLINE -> "LOKAL"
        VisionExecutionRoute.CLOUD_LIVE_DIRECT -> "LIVE LANGSUNG"
        VisionExecutionRoute.CLOUD_MULTIMODAL_DIRECT -> "CLOUD LANGSUNG"
        VisionExecutionRoute.LOCAL_ASSIST_FOR_TEXT -> "TEKS + LOKAL"
        VisionExecutionRoute.LOCAL_FALLBACK -> "FALLBACK LOKAL"
        VisionExecutionRoute.LOCAL_STUDIO -> "STUDIO"
        VisionExecutionRoute.DISABLED -> "OFF"
    }
    val routeColor = when (activeRoute) {
        VisionExecutionRoute.CLOUD_LIVE_DIRECT,
        VisionExecutionRoute.CLOUD_MULTIMODAL_DIRECT -> colors.cyanText
        VisionExecutionRoute.LOCAL_FALLBACK,
        VisionExecutionRoute.LOCAL_ASSIST_FOR_TEXT -> colors.amberText
        else -> colors.emeraldText
    }

    SkeuoSectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "VISION • $routeLabel",
                    style = SkeuoTypography.microLabel,
                    color = routeColor,
                )
                val metaLine = buildString {
                    append(statusText)
                    if (activeRoute == VisionExecutionRoute.CLOUD_LIVE_DIRECT) {
                        val modeTag = when (liveStreamMode) {
                            LiveVisionStreamMode.ON_DEMAND -> "Manual"
                            LiveVisionStreamMode.AUTO_WEIGHT -> "Auto-Berat"
                            LiveVisionStreamMode.CONTINUOUS_1FPS -> "TX 1 FPS"
                        }
                        append(" • $modeTag")
                        if (liveDiagnostics.videoFramesSent > 0) {
                            val kb = (liveDiagnostics.lastVideoFrameBytes / 1024).coerceAtLeast(1)
                            append(" • #${liveDiagnostics.videoFramesSent} (${kb}KB)")
                        }
                    } else if (!activeRoute.runsLocalInference) {
                        append(" • Bypass lokal")
                    } else {
                        latestDetection?.let { d ->
                            append(" • ${d.inferenceMs}ms • ${d.objects.size} obj")
                        }
                    }
                }
                Text(
                    text = metaLine,
                    style = SkeuoTypography.body.copy(fontSize = 11.sp),
                    color = colors.labelEngraved,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(if (compactLandscape) 4.dp else 6.dp)) {
                SkeuoTactileButton(
                    label = stringResource(R.string.vision_studio_short_btn),
                    onClick = onOpenStudio,
                    accentColor = colors.ledEmeraldActive,
                    height = if (compactLandscape) 28.dp else 32.dp,
                )
                SkeuoTactileButton(
                    label = if (expanded) stringResource(R.string.vision_panel_hide) else stringResource(R.string.vision_panel_show),
                    onClick = { expanded = !expanded },
                    selected = expanded,
                    accentColor = colors.accentCyan,
                    height = if (compactLandscape) 28.dp else 32.dp,
                )
            }
        }

        if (expanded) {
            Spacer(Modifier.height(if (compactLandscape) 4.dp else 6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(previewHeight)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.lcdScreenBackground)
                    .onSizeChanged { previewBoxSize = it }
                    .pointerInput(activeRoute, hasCameraPermission, isScanning, previewBoxSize) {
                        if (activeRoute == VisionExecutionRoute.CLOUD_LIVE_DIRECT && hasCameraPermission) {
                            detectTapGestures { tapOffset ->
                                if (isScanning || previewBoxSize.width <= 0 || previewBoxSize.height <= 0) return@detectTapGestures
                                tapFocusPoint = tapOffset
                                val nx = (tapOffset.x / previewBoxSize.width.toFloat()).coerceIn(0f, 1f)
                                val ny = (tapOffset.y / previewBoxSize.height.toFloat()).coerceIn(0f, 1f)
                                val half = 0.24f
                                val roi = NormalizedBox(nx - half, ny - half, nx + half, ny + half).clamped()
                                isScanning = true
                                scope.launch {
                                    try {
                                        val isId = DynamicLocaleManager.isIndonesian()
                                        val scaleCtx = if (isScaleConnected) {
                                            "weight=$formattedWeight$unitSymbol temp=${formattedTemp ?: "N/A"}"
                                        } else {
                                            "scale=disconnected"
                                        }
                                        val snap = coordinator.captureFreshSnapshot(
                                            cropTopObject = false,
                                            timeoutMs = 2_200L,
                                            customBox = roi,
                                            profile = SnapshotProfile.ROI_CROP,
                                        )
                                        if (snap != null) {
                                            val prompt = if (isId) {
                                                "[ScaleContext $scaleCtx]\nFokuskan analisa pada area yang baru saja saya ketuk pada gambar ini."
                                            } else {
                                                "[ScaleContext $scaleCtx]\nFocus your analysis on the region I just tapped in this image."
                                            }
                                            app.agentController.sendMultimodal(
                                                prompt,
                                                listOf(
                                                    ImageAttachment(
                                                        jpegBytes = snap.jpegBytes,
                                                        mimeType = snap.mimeType,
                                                        width = snap.width,
                                                        height = snap.height,
                                                    ),
                                                ),
                                            )
                                        }
                                    } finally {
                                        isScanning = false
                                    }
                                }
                            }
                        }
                    },
            ) {
                if (hasCameraPermission) {
                    AndroidView(
                        factory = { previewView },
                        modifier = Modifier.fillMaxSize(),
                    )
                    tapFocusPoint?.let { pt ->
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            drawCircle(
                                color = colors.accentCyan,
                                radius = 26.dp.toPx(),
                                center = pt,
                                style = Stroke(width = 2.dp.toPx()),
                            )
                        }
                    }
                    val boxes = latestDetection?.objects?.map {
                        val role = when (it.source) {
                            DetectionSource.PROTOTYPE_MATCHED -> OverlayBoxRole.MATCHED
                            DetectionSource.PROTOTYPE_BORDERLINE -> OverlayBoxRole.BORDERLINE
                            DetectionSource.COCO_DETECTOR -> OverlayBoxRole.GENERAL
                        }
                        val tag = when (it.source) {
                            DetectionSource.PROTOTYPE_MATCHED -> "[L]"
                            DetectionSource.PROTOTYPE_BORDERLINE -> "[?]"
                            DetectionSource.COCO_DETECTOR -> null
                        }
                        VisionOverlayBox(
                            left = it.box.left,
                            top = it.box.top,
                            right = it.box.right,
                            bottom = it.box.bottom,
                            label = it.label,
                            confidence = it.confidence,
                            sourceTag = tag,
                            role = role,
                        )
                    }.orEmpty()
                    VisionBoundingBoxOverlay(boxes = boxes)
                } else {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(R.string.vision_settings_perm_denied),
                            style = SkeuoTypography.body.copy(fontSize = 12.sp),
                            color = colors.amberText,
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            val summaryText = if (!activeRoute.runsLocalInference) {
                if (activeRoute == VisionExecutionRoute.CLOUD_LIVE_DIRECT) {
                    when (liveStreamMode) {
                        LiveVisionStreamMode.ON_DEMAND ->
                            "Mode Manual: ketuk Scan atau ketuk titik objek pada preview."
                        LiveVisionStreamMode.AUTO_WEIGHT ->
                            "Mode Auto-Berat: kirim frame bersih tiap berat stabil berubah."
                        LiveVisionStreamMode.CONTINUOUS_1FPS ->
                            "LIVE TX 1 FPS aktif: kamera mengalir langsung ke Gemini Live."
                    }
                } else {
                    "Mode Cloud Langsung: gambar bersih dikirim langsung ke AI multimodal."
                }
            } else {
                latestDetection?.let { det ->
                    if (det.objects.isEmpty()) {
                        stringResource(R.string.vision_panel_no_objects)
                    } else {
                        det.objects.take(4).joinToString(", ") {
                            "${it.label} ${(it.confidence * 100f).toInt()}%"
                        }
                    }
                } ?: stringResource(R.string.vision_panel_hint)
            }

            Text(
                text = summaryText,
                style = SkeuoTypography.body.copy(fontSize = 11.sp),
                color = colors.lcdDigitPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(Modifier.height(if (compactLandscape) 4.dp else 6.dp))
            if (activeRoute == VisionExecutionRoute.CLOUD_LIVE_DIRECT) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(if (compactLandscape) 4.dp else 6.dp),
                ) {
                    SkeuoTactileButton(
                        label = "Manual",
                        onClick = { liveStreamModeName = LiveVisionStreamMode.ON_DEMAND.name },
                        selected = liveStreamMode == LiveVisionStreamMode.ON_DEMAND,
                        accentColor = colors.accentCyan,
                        modifier = Modifier.weight(1f),
                        height = if (compactLandscape) 28.dp else 32.dp,
                    )
                    SkeuoTactileButton(
                        label = "Berat",
                        onClick = { liveStreamModeName = LiveVisionStreamMode.AUTO_WEIGHT.name },
                        selected = liveStreamMode == LiveVisionStreamMode.AUTO_WEIGHT,
                        accentColor = colors.accentCyan,
                        modifier = Modifier.weight(1f),
                        height = if (compactLandscape) 28.dp else 32.dp,
                    )
                    SkeuoTactileButton(
                        label = "1 FPS",
                        onClick = { liveStreamModeName = LiveVisionStreamMode.CONTINUOUS_1FPS.name },
                        selected = liveStreamMode == LiveVisionStreamMode.CONTINUOUS_1FPS,
                        accentColor = colors.ledEmeraldActive,
                        modifier = Modifier.weight(1f),
                        height = if (compactLandscape) 28.dp else 32.dp,
                    )
                }
                Spacer(Modifier.height(if (compactLandscape) 4.dp else 6.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SkeuoTactileButton(
                    label = if (isScanning) {
                        stringResource(R.string.vision_panel_scanning)
                    } else {
                        stringResource(R.string.vision_panel_scan_ask)
                    },
                    onClick = {
                        if (isScanning || !hasCameraPermission) return@SkeuoTactileButton
                        isScanning = true
                        scope.launch {
                            try {
                                val isId = DynamicLocaleManager.isIndonesian()
                                val scaleCtx = if (isScaleConnected) {
                                    "weight=$formattedWeight$unitSymbol temp=${formattedTemp ?: "N/A"}"
                                } else {
                                    "scale=disconnected"
                                }

                                // 1. CLOUD DIRECT (Gemini Live / Multimodal Cloud): send CLEAN HD JPEG only, zero local prompt poisoning!
                                if (activeRoute.sendsCleanImageToCloud) {
                                    val snap = coordinator.captureFreshSnapshot(
                                        cropTopObject = false,
                                        timeoutMs = 2_500L,
                                        profile = SnapshotProfile.INSPECT_HD,
                                    )
                                    val prompt = if (isId) {
                                        "[ScaleContext $scaleCtx]\nAnalisa langsung benda pada gambar ini (tanpa asumsi sebelumnya) dan kaitkan dengan pembacaan timbangan."
                                    } else {
                                        "[ScaleContext $scaleCtx]\nAnalyze the object in this image directly and relate it to the scale reading."
                                    }
                                    val attachments = if (snap != null) {
                                        listOf(
                                            ImageAttachment(
                                                jpegBytes = snap.jpegBytes,
                                                mimeType = snap.mimeType,
                                                width = snap.width,
                                                height = snap.height,
                                            ),
                                        )
                                    } else {
                                        emptyList()
                                    }
                                    app.agentController.sendMultimodal(prompt, attachments)
                                    return@launch
                                }

                                // 2. LOCAL pipeline (Offline, Fallback, or Text-Only Cloud Assist)
                                val engineMode = LocalVisionEngineMode.fromName(settings.visionEngineMode)
                                val captured = coordinator.captureFreshSnapshotWithEmbedding(
                                    cropTopObject = false,
                                    extractEmbedding = engineMode != LocalVisionEngineMode.COCO_ONLY,
                                    timeoutMs = 2_500L,
                                )
                                val snap = captured.snapshot
                                val detSummary = coordinator.latestContextSummary() ?: "none"
                                val sens = VisionMatchSensitivity.fromName(settings.visionMatchSensitivity)
                                val detObjects = coordinator.latestDetection.value?.objects.orEmpty()
                                val protoRes = if (engineMode != LocalVisionEngineMode.COCO_ONLY &&
                                    engineMode != LocalVisionEngineMode.HYBRID_DETECT_THEN_EMBED
                                ) {
                                    withContext(Dispatchers.Default) {
                                        val store = VisionPrototypeStore(context.applicationContext)
                                        val samples = store.loadAll()
                                        val embPair = captured.embedding
                                            ?: coordinator.latestEmbedding.value
                                            ?: snap?.let { coordinator.extractEmbeddingFromJpeg(it.jpegBytes) }
                                        if (embPair != null && samples.isNotEmpty()) {
                                            VisionPrototypeMatcher.evaluateWithRejection(
                                                queryVector = embPair.first,
                                                embeddingType = embPair.second,
                                                samples = samples,
                                                liveWeightGrams = if (isScaleConnected && rawWeightGrams > 1f) rawWeightGrams else null,
                                                weightFusionEnabled = settings.visionWeightFusionEnabled,
                                                sensitivity = sens,
                                            )
                                        } else {
                                            null
                                        }
                                    }
                                } else {
                                    null
                                }
                                val acceptedProtos = if (protoRes != null && protoRes.decision != MatchDecision.UNKNOWN_REJECTED) {
                                    protoRes.topMatches.take(2)
                                } else {
                                    emptyList()
                                }
                                val protoText = acceptedProtos.joinToString(", ") {
                                    "${it.label} (${(it.similarity * 100f).toInt()}%)"
                                }
                                val groupedMultiSummary = if (detObjects.isNotEmpty()) {
                                    detObjects.groupBy { it.label.trim() }.entries.joinToString(", ") { (lbl, list) ->
                                        val best = (list.maxOf { it.confidence } * 100f).toInt()
                                        val srcMark = when (list.first().source) {
                                            DetectionSource.PROTOTYPE_MATCHED -> " [latih]"
                                            DetectionSource.PROTOTYPE_BORDERLINE -> " [ragu]"
                                            DetectionSource.COCO_DETECTOR -> ""
                                        }
                                        if (list.size > 1) "${list.size}x $lbl ($best%)$srcMark" else "$lbl ($best%)$srcMark"
                                    }
                                } else {
                                    ""
                                }
                                val cocoText = groupedMultiSummary

                                if (activeRoute == VisionExecutionRoute.LOCAL_ASSIST_FOR_TEXT) {
                                    // Text-only cloud model: send verified local observations WITHOUT image_url
                                    val prompt = if (isId) {
                                        "[ScaleContext $scaleCtx]\n[VisionLocal $detSummary" +
                                            (if (protoText.isNotEmpty()) " trained=\"$protoText\"" else "") +
                                            "]\nModel aktif tidak mendukung gambar langsung. Berdasarkan deteksi lokal di atas dan berat timbangan, berikan penjelasan singkat."
                                    } else {
                                        "[ScaleContext $scaleCtx]\n[VisionLocal $detSummary" +
                                            (if (protoText.isNotEmpty()) " trained=\"$protoText\"" else "") +
                                            "]\nActive model is text-only. Based on the local detections above and scale reading, give a concise explanation."
                                    }
                                    app.agentController.sendText(prompt)
                                    return@launch
                                }

                                // OFFLINE_LOCAL or LOCAL_FALLBACK: answer directly from local brain
                                val fallbackTag = if (activeRoute == VisionExecutionRoute.LOCAL_FALLBACK) {
                                    if (isId) " [Fallback Offline]" else " [Offline Fallback]"
                                } else ""
                                val userQ = (if (isId) "Scan & cek objek" else "Scan & check object") + fallbackTag
                                val reply = if (isId) {
                                    buildString {
                                        append("Hasil deteksi lokal$fallbackTag")
                                        if (isScaleConnected) append(" (berat $formattedWeight $unitSymbol)")
                                        append(": ")
                                        when {
                                            protoText.isNotEmpty() && cocoText.isNotEmpty() ->
                                                append("cocok dengan latihan Anda [$protoText], deteksi umum [$cocoText].")
                                            protoText.isNotEmpty() ->
                                                append("cocok dengan latihan Anda [$protoText].")
                                            cocoText.isNotEmpty() ->
                                                append("[$cocoText].")
                                            else ->
                                                append("belum ada objek dikenali. Tambah contoh di Vision Studio.")
                                        }
                                    }
                                } else {
                                    buildString {
                                        append("Local detection$fallbackTag")
                                        if (isScaleConnected) append(" (weight $formattedWeight $unitSymbol)")
                                        append(": ")
                                        when {
                                            protoText.isNotEmpty() && cocoText.isNotEmpty() ->
                                                append("matched trained samples [$protoText], general model [$cocoText].")
                                            protoText.isNotEmpty() ->
                                                append("matched trained samples [$protoText].")
                                            cocoText.isNotEmpty() ->
                                                append("[$cocoText].")
                                            else ->
                                                append("no objects recognized yet. Train samples in Vision Studio.")
                                        }
                                    }
                                }
                                app.agentController.postOfflineVisionReply(userQ, reply)
                            } finally {
                                isScanning = false
                            }
                        }
                    },
                    selected = isScanning,
                    accentColor = colors.ledEmeraldActive,
                    modifier = Modifier.weight(1f),
                    height = if (compactLandscape) 32.dp else 38.dp,
                )
            }
        }
    }
}
