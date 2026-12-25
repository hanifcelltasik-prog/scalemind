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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.scalemind.core.ai.contract.ImageAttachment
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.i18n.DynamicLocaleManager
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.core.ui.vision.VisionBoundingBoxOverlay
import com.scalemind.core.ui.vision.VisionOverlayBox
import com.scalemind.core.vision.contract.VisionBackendStatus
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

    var expanded by rememberSaveable { mutableStateOf(true) }
    var isScanning by remember { mutableStateOf(false) }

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

    SkeuoSectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "VISION • $modeBadge",
                    style = SkeuoTypography.microLabel,
                    color = if (visionStatus == VisionBackendStatus.ACTIVE) colors.emeraldText else colors.amberText,
                )
                val metaLine = buildString {
                    append(statusText)
                    latestDetection?.let { d ->
                        append(" • ${d.inferenceMs}ms • ${d.objects.size} obj")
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
                        VisionOverlayBox(
                            left = it.box.left,
                            top = it.box.top,
                            right = it.box.right,
                            bottom = it.box.bottom,
                            label = it.label,
                            confidence = it.confidence,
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
            val summaryText = latestDetection?.let { det ->
                if (det.objects.isEmpty()) {
                    stringResource(R.string.vision_panel_no_objects)
                } else {
                    det.objects.take(4).joinToString(", ") {
                        "${it.label} ${(it.confidence * 100f).toInt()}%"
                    }
                }
            } ?: stringResource(R.string.vision_panel_hint)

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
                                val captured = coordinator.captureFreshSnapshotWithEmbedding(
                                    cropTopObject = false,
                                    extractEmbedding = true,
                                    timeoutMs = 2_500L,
                                )
                                val snap = captured.snapshot
                                val detSummary = coordinator.latestContextSummary() ?: "none"
                                val sens = VisionMatchSensitivity.fromName(settings.visionMatchSensitivity)
                                val protoRes = withContext(Dispatchers.Default) {
                                    val store = VisionPrototypeStore(context.applicationContext)
                                    val samples = store.loadAll()
                                    val embPair = captured.embedding
                                        ?: coordinator.latestEmbedding.value
                                        ?: snap?.let {
                                            VisionPrototypeMatcher.extractSignatureFromJpeg(it.jpegBytes)?.let { v ->
                                                v to VisionPrototypeMatcher.EMBEDDING_TYPE_HSV28
                                            }
                                        }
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
                                val acceptedProtos = if (protoRes != null && protoRes.decision != MatchDecision.UNKNOWN_REJECTED) {
                                    protoRes.topMatches.take(2)
                                } else {
                                    emptyList()
                                }
                                val protoText = acceptedProtos.joinToString(", ") {
                                    "${it.label} (${(it.similarity * 100f).toInt()}%)"
                                }
                                val isOffline = app.agentController.backendType.value == AgentBackendType.OFFLINE_LOCAL
                                val isId = DynamicLocaleManager.isIndonesian()
                                val scaleCtx = if (isScaleConnected) {
                                    "weight=$formattedWeight$unitSymbol temp=${formattedTemp ?: "N/A"}"
                                } else {
                                    "scale=disconnected"
                                }

                                if (isOffline) {
                                    val detObjects = coordinator.latestDetection.value?.objects.orEmpty()
                                    val cocoText = detObjects.take(3).joinToString(", ") {
                                        "${it.label} (${(it.confidence * 100f).toInt()}%)"
                                    }
                                    val userQ = if (isId) "Scan & cek objek (Offline)" else "Scan & check object (Offline)"
                                    val reply = if (isId) {
                                        buildString {
                                            append("Hasil deteksi offline")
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
                                                    append("belum ada objek dikenali. Tambah contoh di Pustaka → Otak AI → Training Vision.")
                                            }
                                            append(" Untuk baca merek/kemasan detail, aktifkan AI online di Pengaturan.")
                                        }
                                    } else {
                                        buildString {
                                            append("Offline detection")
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
                                                    append("no objects recognized yet. Teach examples in Library → AI Brain → Vision Training.")
                                            }
                                            append(" For detailed packaging/brand reading, switch to an online AI backend.")
                                        }
                                    }
                                    app.agentController.postOfflineVisionReply(userQ, reply)
                                    return@launch
                                }

                                val prompt = if (isId) {
                                    buildString {
                                        append("[ScaleContext $scaleCtx]\n")
                                        append("[VisionLocal $detSummary")
                                        if (protoText.isNotEmpty()) append(" trained=\"$protoText\"")
                                        append("]\n")
                                        append("Tolong identifikasi benda pada gambar ini dan jelaskan kaitannya dengan pembacaan timbangan.")
                                    }
                                } else {
                                    buildString {
                                        append("[ScaleContext $scaleCtx]\n")
                                        append("[VisionLocal $detSummary")
                                        if (protoText.isNotEmpty()) append(" trained=\"$protoText\"")
                                        append("]\n")
                                        append("Please identify the object in this image and relate it to the scale reading.")
                                    }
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
