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
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Compact, lifecycle-bound camera preview panel rendered inside the Assistant tab ONLY
 * when `settings.visionEnabled == true`. Unbinds CameraX immediately when collapsed,
 * when switching tabs, or when Vision is turned OFF.
 */
@Composable
fun VisionMiniPreviewPanel(
    app: ScaleMindApplication,
    formattedWeight: String,
    unitSymbol: String,
    formattedTemp: String?,
    isScaleConnected: Boolean,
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

    DisposableEffect(lifecycleOwner, expanded, hasCameraPermission, settings.visionEnabled) {
        if (settings.visionEnabled && expanded) {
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
            SkeuoTactileButton(
                label = if (expanded) stringResource(R.string.vision_panel_hide) else stringResource(R.string.vision_panel_show),
                onClick = { expanded = !expanded },
                selected = expanded,
                accentColor = colors.accentCyan,
                height = 32.dp,
            )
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
                                val snap = coordinator.captureFreshSnapshot(cropTopObject = false, timeoutMs = 2_500L)
                                val detSummary = coordinator.latestContextSummary() ?: "none"
                                val scaleCtx = if (isScaleConnected) {
                                    "weight=$formattedWeight$unitSymbol temp=${formattedTemp ?: "N/A"}"
                                } else {
                                    "scale=disconnected"
                                }
                                val prompt = if (DynamicLocaleManager.isIndonesian()) {
                                    "[ScaleContext $scaleCtx]\n[VisionLocal $detSummary]\nTolong identifikasi benda pada gambar ini dan jelaskan kaitannya dengan pembacaan timbangan."
                                } else {
                                    "[ScaleContext $scaleCtx]\n[VisionLocal $detSummary]\nPlease identify the object in this image and relate it to the scale reading."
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
