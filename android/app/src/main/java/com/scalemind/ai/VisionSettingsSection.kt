package com.scalemind.ai

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.settings.ScaleMindSettings
import com.scalemind.core.ui.settings.ScaleSettingsStore
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.core.vision.contract.EmbedderStatus
import com.scalemind.core.vision.contract.LocalVisionEngineMode
import com.scalemind.core.vision.contract.VisionTriggerMode
import com.scalemind.core.vision.model.VisionModelManager

/**
 * Dedicated Settings panel for Hybrid 2-Tier Vision (:core:vision).
 * Enforces Total Disable when toggled OFF (zero camera bind, zero LiteRT memory, zero threads).
 */
@Composable
fun VisionSettingsSection(
    settings: ScaleMindSettings,
    settingsStore: ScaleSettingsStore,
    onVisionToggled: (Boolean) -> Unit,
    onOpenVisionStudio: () -> Unit = {},
) {
    val context = LocalContext.current
    val app = context.applicationContext as ScaleMindApplication
    val colors = LocalSkeuoColors.current
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            settingsStore.setVisionEnabled(true)
            app.syncVisionConfigFromSettings()
            onVisionToggled(true)
            statusMessage = null
        } else {
            settingsStore.setVisionEnabled(false)
            app.releaseVisionIfActive()
            onVisionToggled(false)
            statusMessage = context.getString(R.string.vision_settings_perm_denied)
        }
    }

    val modelPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val mgr = VisionModelManager(context.applicationContext)
        val result = mgr.importCustomModel(uri)
        if (result.isSuccess) {
            app.visionCoordinatorOrNull()?.reloadActiveModel()
            statusMessage = context.getString(R.string.vision_settings_model_imported)
        } else {
            statusMessage = result.exceptionOrNull()?.message
                ?: context.getString(R.string.vision_settings_model_import_failed)
        }
    }

    SkeuoSectionCard {
        Text(
            text = stringResource(R.string.vision_settings_section),
            style = SkeuoTypography.microLabel,
            color = colors.emeraldText,
        )
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.vision_settings_enable),
                style = SkeuoTypography.body,
                color = colors.lcdDigitPrimary,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = settings.visionEnabled,
                onCheckedChange = { wantEnabled ->
                    if (!wantEnabled) {
                        settingsStore.setVisionEnabled(false)
                        app.releaseVisionIfActive()
                        onVisionToggled(false)
                        statusMessage = null
                    } else {
                        val hasCam = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.CAMERA,
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasCam) {
                            settingsStore.setVisionEnabled(true)
                            app.syncVisionConfigFromSettings()
                            onVisionToggled(true)
                            statusMessage = null
                        } else {
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        }
                    }
                },
            )
        }
        Text(
            text = if (settings.visionEnabled) {
                stringResource(R.string.vision_settings_active_hint)
            } else {
                stringResource(R.string.vision_settings_disabled_hint)
            },
            style = SkeuoTypography.body,
            color = colors.labelEngraved,
        )

        if (settings.visionEnabled) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.vision_settings_trigger_mode),
                style = SkeuoTypography.microLabel,
                color = colors.labelEngraved,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                val modes = listOf(
                    VisionTriggerMode.EVENT_DRIVEN.name to stringResource(R.string.vision_mode_event_driven),
                    VisionTriggerMode.ON_DEMAND.name to stringResource(R.string.vision_mode_on_demand),
                )
                modes.forEach { (id, label) ->
                    SkeuoTactileButton(
                        label = label,
                        onClick = {
                            settingsStore.setVisionTriggerMode(id)
                            app.syncVisionConfigFromSettings()
                        },
                        selected = settings.visionTriggerMode == id,
                        accentColor = colors.accentCyan,
                        modifier = Modifier.weight(1f),
                        height = 38.dp,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.vision_settings_snapshot_res),
                style = SkeuoTypography.microLabel,
                color = colors.labelEngraved,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(512, 640, 768).forEach { dim ->
                    SkeuoTactileButton(
                        label = "${dim}px",
                        onClick = {
                            settingsStore.setVisionMaxSnapshotDimPx(dim)
                            app.syncVisionConfigFromSettings()
                        },
                        selected = settings.visionMaxSnapshotDimPx == dim,
                        accentColor = colors.accentCyan,
                        modifier = Modifier.weight(1f),
                        height = 38.dp,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = "MODE MESIN LOKAL (OFFLINE)",
                style = SkeuoTypography.microLabel,
                color = colors.labelEngraved,
            )
            Spacer(Modifier.height(6.dp))
            val engineModes = listOf(
                LocalVisionEngineMode.COCO_ONLY.name to "COCO",
                LocalVisionEngineMode.PROTOTYPE_ONLY.name to "Latih",
                LocalVisionEngineMode.HYBRID_DETECT_THEN_EMBED.name to "Hybrid",
                LocalVisionEngineMode.HYBRID_PARALLEL.name to "Paralel",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                engineModes.forEach { (id, label) ->
                    SkeuoTactileButton(
                        label = label,
                        onClick = {
                            settingsStore.setVisionEngineMode(id)
                            app.syncVisionConfigFromSettings()
                        },
                        selected = settings.visionEngineMode == id,
                        accentColor = if (id == LocalVisionEngineMode.HYBRID_DETECT_THEN_EMBED.name) {
                            colors.ledEmeraldActive
                        } else {
                            colors.accentCyan
                        },
                        modifier = Modifier.weight(1f),
                        height = 36.dp,
                    )
                }
            }
            val modeHint = when (LocalVisionEngineMode.fromName(settings.visionEngineMode)) {
                LocalVisionEngineMode.COCO_ONLY -> "Hanya detektor umum COCO / .tflite kustom (paling ringan)."
                LocalVisionEngineMode.PROTOTYPE_ONLY -> "Hanya objek hasil latihan di reticle tengah (bebas label COCO)."
                LocalVisionEngineMode.HYBRID_DETECT_THEN_EMBED -> "Multi-objek 2 tahap: deteksi kotak → cocokkan sampel latih (fallback ke COCO)."
                LocalVisionEngineMode.HYBRID_PARALLEL -> "Paralel klasik: tampilkan kotak COCO dan reticle tengah terpisah."
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = modeHint,
                style = SkeuoTypography.body,
                color = colors.labelEngraved,
            )

            if (settings.visionEngineMode == LocalVisionEngineMode.HYBRID_DETECT_THEN_EMBED.name) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "MAKS. OBJEK DIANALISIS / FRAME (MULTI-OBJECT)",
                    style = SkeuoTypography.microLabel,
                    color = colors.labelEngraved,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(1, 3, 5).forEach { maxRoi ->
                        SkeuoTactileButton(
                            label = "$maxRoi obj",
                            onClick = {
                                settingsStore.setVisionMaxRoiPerFrame(maxRoi)
                                app.syncVisionConfigFromSettings()
                            },
                            selected = settings.visionMaxRoiPerFrame == maxRoi,
                            accentColor = colors.accentCyan,
                            modifier = Modifier.weight(1f),
                            height = 36.dp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            val coord = app.visionCoordinatorOrNull()
            val embedderStatus by (coord?.embedderStatus?.collectAsState()
                ?: remember { mutableStateOf(EmbedderStatus.DISABLED) })
            val embedderLabel = when (embedderStatus) {
                EmbedderStatus.READY -> "Embedder: MobileNetV3 1024-D (Siap)"
                EmbedderStatus.LOADING -> "Embedder: Memuat MobileNetV3..."
                EmbedderStatus.FAILED_FALLBACK_HSV -> "Embedder: Fallback HSV-28 (sampel 1024-D tidak terbaca)"
                EmbedderStatus.DISABLED -> "Embedder: Nonaktif"
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = embedderLabel,
                    style = SkeuoTypography.body,
                    color = when (embedderStatus) {
                        EmbedderStatus.READY -> colors.emeraldText
                        EmbedderStatus.FAILED_FALLBACK_HSV -> colors.amberText
                        else -> colors.labelEngraved
                    },
                    modifier = Modifier.weight(1f),
                )
                if (embedderStatus == EmbedderStatus.FAILED_FALLBACK_HSV) {
                    SkeuoTactileButton(
                        label = "Muat Ulang",
                        onClick = { coord?.retryLoadEmbedder() },
                        accentColor = colors.amberText,
                        height = 32.dp,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            val activeModel by (coord?.activeModelSpec?.collectAsState()
                ?: remember { mutableStateOf(null) })
            Text(
                text = stringResource(
                    R.string.vision_settings_active_model,
                    activeModel?.displayName ?: "EfficientDet-Lite0 INT8 (Default)",
                ),
                style = SkeuoTypography.body,
                color = colors.lcdDigitPrimary,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                SkeuoTactileButton(
                    label = stringResource(R.string.vision_studio_open_btn),
                    onClick = onOpenVisionStudio,
                    selected = false,
                    accentColor = colors.ledEmeraldActive,
                    modifier = Modifier.weight(1f),
                    height = 38.dp,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                SkeuoTactileButton(
                    label = stringResource(R.string.vision_settings_import_model),
                    onClick = { modelPickerLauncher.launch(arrayOf("*/*")) },
                    selected = false,
                    accentColor = colors.accentCyan,
                    modifier = Modifier.weight(1f),
                    height = 38.dp,
                )
                SkeuoTactileButton(
                    label = stringResource(R.string.vision_settings_reset_model),
                    onClick = {
                        val mgr = VisionModelManager(context.applicationContext)
                        mgr.resetToDefault()
                        app.visionCoordinatorOrNull()?.reloadActiveModel()
                        statusMessage = context.getString(R.string.vision_settings_model_reset)
                    },
                    selected = false,
                    accentColor = colors.accentCyan,
                    modifier = Modifier.weight(1f),
                    height = 38.dp,
                )
            }
        }

        if (!statusMessage.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = statusMessage!!,
                style = SkeuoTypography.body,
                color = colors.amberText,
            )
        }
    }
}
