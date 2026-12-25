package com.scalemind.ai

import android.Manifest
import android.content.pm.PackageManager
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.ImageAttachment
import com.scalemind.core.ai.contract.OpenAiProviderPreset
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.i18n.DynamicLocaleManager
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.core.ui.vision.OverlayBoxRole
import com.scalemind.core.ui.vision.VisionBoundingBoxOverlay
import com.scalemind.core.ui.vision.VisionOverlayBox
import com.scalemind.core.vision.contract.DetectionSource
import com.scalemind.core.vision.contract.LocalVisionEngineMode
import com.scalemind.core.vision.contract.VisionBackendStatus
import com.scalemind.core.vision.contract.VisionExecutionRoute
import com.scalemind.core.vision.contract.VisionRoutingPolicy
import com.scalemind.core.vision.contract.VisionTriggerMode
import com.scalemind.core.vision.training.MatchDecision
import com.scalemind.core.vision.training.VisionMatchSensitivity
import com.scalemind.core.vision.training.VisionPrototypeMatcher
import com.scalemind.core.vision.training.VisionPrototypeStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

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
    var autoFrameLive by rememberSaveable { mutableStateOf(false) }
    var lastAutoFrameWeight by remember { mutableFloatStateOf(rawWeightGrams) }

    LaunchedEffect(activeRoute, pausedForStudio) {
        if (!pausedForStudio) {
            coordinator.setBypassLocalInference(!activeRoute.runsLocalInference)
        }
    }

    // Optional clean Auto-Frame push to Gemini Live when weight settles after a real change (default OFF)
    LaunchedEffect(autoFrameLive, activeRoute, isScaleStable, rawWeightGrams) {
        if (autoFrameLive && activeRoute == VisionExecutionRoute.CLOUD_LIVE_DIRECT && isScaleStable && !pausedForStudio) {
            val delta = kotlin.math.abs(rawWeightGrams - lastAutoFrameWeight)
            if (delta >= settings.visionDeltaGrams) {
                lastAutoFrameWeight = rawWeightGrams
                val snap = coordinator.captureFreshSnapshot(cropTopObject = false, timeoutMs = 1_800L)
                if (snap != null) {
                    app.agentController.sendLiveVideoFrame(snap.jpegBytes, snap.mimeType)
                }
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
                    if (!activeRoute.runsLocalInference) {
                        append(" • Bypass lokal aktif")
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
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SkeuoTactileButton(
                    label = stringResource(R.string.vision_studio_short_btn),
                    onClick = onOpenStudio,
                    accentColor = colors.ledEmeraldActive,
                    height = 32.dp,
                )
                SkeuoTactileButton(
                    label = if (expanded) stringResource(R.string.vision_panel_hide) else stringResource(R.string.vision_panel_show),
                    onClick = { expanded = !expanded },
                    selected = expanded,
                    accentColor = colors.accentCyan,
                    height = 32.dp,
                )
            }
        }

        if (expanded) {
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(156.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.lcdScreenBackground),
            ) {
                if (hasCameraPermission) {
                    AndroidView(
                        factory = { previewView },
                        modifier = Modifier.fillMaxSize(),
                    )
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
                    if (autoFrameLive) "Mode Live Langsung: auto-kirim frame bersih saat berat stabil."
                    else "Mode Live Langsung: ketuk Scan untuk kirim gambar bersih tanpa tebakan lokal."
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

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (activeRoute == VisionExecutionRoute.CLOUD_LIVE_DIRECT) {
                    SkeuoTactileButton(
                        label = if (autoFrameLive) "Auto-Frame: ON" else "Auto-Frame",
                        onClick = { autoFrameLive = !autoFrameLive },
                        selected = autoFrameLive,
                        accentColor = colors.accentCyan,
                        height = 38.dp,
                    )
                }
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

                                // 1. CLOUD DIRECT (Gemini Live / Multimodal Cloud): send CLEAN JPEG only, zero local prompt poisoning!
                                if (activeRoute.sendsCleanImageToCloud) {
                                    val snap = coordinator.captureFreshSnapshot(cropTopObject = false, timeoutMs = 2_500L)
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
                    height = 38.dp,
                )
            }
        }
    }
}
