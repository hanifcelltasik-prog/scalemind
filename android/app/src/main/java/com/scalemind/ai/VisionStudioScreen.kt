package com.scalemind.ai

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoSegmentedBar
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.core.ui.vision.VisionBoundingBoxOverlay
import com.scalemind.core.ui.vision.VisionOverlayBox
import com.scalemind.core.vision.VisionRuntimeCoordinator
import com.scalemind.core.vision.contract.VisionBackendStatus
import com.scalemind.core.vision.model.VisionModelManager
import com.scalemind.core.vision.training.ClassHealthStatus
import com.scalemind.core.vision.training.FrameQualityIssue
import com.scalemind.core.vision.training.MatchDecision
import com.scalemind.core.vision.training.TemporalMatchSmoother
import com.scalemind.core.vision.training.VisionMatchSensitivity
import com.scalemind.core.vision.training.VisionPrototypeMatcher
import com.scalemind.core.vision.training.VisionPrototypeSample
import com.scalemind.core.vision.training.VisionPrototypeStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * Dedicated full-screen Vision Studio workspace with 3 structured tabs:
 * 0: Train (live camera + center reticle + quality checks + multi-shot thumbnails)
 * 1: Test  (real-time MobileNetV3 semantic matching + top-3 confidence bars + unknown rejection + correction)
 * 2: Model (per-class dataset manager + JSON export/import + custom .tflite/labels.txt SAF import)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VisionStudioScreen(
    app: ScaleMindApplication,
    rawWeightGrams: Float,
    isScaleConnected: Boolean,
    isScaleStable: Boolean,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = LocalSkeuoColors.current
    val scope = rememberCoroutineScope()
    val settings by app.settingsStore.settings.collectAsState()

    var subTab by rememberSaveable { mutableIntStateOf(0) }
    val store = remember(context) { VisionPrototypeStore(context.applicationContext) }
    var samples by remember { mutableStateOf(store.loadAll()) }
    var labelDraft by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf("BUAH") }
    var statusFeedback by remember { mutableStateOf<String?>(null) }
    var isCapturing by remember { mutableStateOf(false) }
    var burstProgressText by remember { mutableStateOf<String?>(null) }
    var pendingDeleteShot by remember { mutableStateOf<VisionPrototypeSample?>(null) }
    var pendingLabelsUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var armedClearAll by remember { mutableStateOf(false) }
    val smoother = remember { TemporalMatchSmoother(alpha = 0.35f) }

    val hasCameraPermission = remember(context, settings.visionEnabled) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }

    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val mgr = VisionModelManager(context.applicationContext)
        val res = mgr.importCustomModel(uri, labelsUri = pendingLabelsUri)
        if (res.isSuccess) {
            app.visionCoordinatorOrNull()?.reloadActiveModel()
            statusFeedback = context.getString(R.string.vision_settings_model_imported)
        } else {
            statusFeedback = res.exceptionOrNull()?.message
                ?: context.getString(R.string.vision_settings_model_import_failed)
        }
    }

    val labelsPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pendingLabelsUri = uri
        statusFeedback = context.getString(R.string.vision_studio_labels_ready)
    }

    val exportDatasetLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(store.exportDatasetJson().toByteArray(Charsets.UTF_8))
                }
            }.isSuccess
            withContext(Dispatchers.Main) {
                statusFeedback = context.getString(
                    if (ok) R.string.vision_studio_export_ok else R.string.vision_studio_export_fail,
                )
            }
        }
    }

    val importDatasetLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val res = runCatching {
                val txt = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("Empty file")
                store.importDatasetJson(txt).getOrThrow()
            }
            val loaded = store.loadAll()
            withContext(Dispatchers.Main) {
                samples = loaded
                statusFeedback = if (res.isSuccess) {
                    context.getString(R.string.vision_studio_import_ok, res.getOrNull() ?: 0)
                } else {
                    res.exceptionOrNull()?.message ?: context.getString(R.string.vision_studio_import_fail)
                }
            }
        }
    }

    LaunchedEffect(armedClearAll) {
        if (armedClearAll) {
            kotlinx.coroutines.delay(3_000L)
            armedClearAll = false
        }
    }

    val coordinator = remember(settings.visionEnabled) {
        if (settings.visionEnabled) app.getOrCreateVisionCoordinator() else null
    }
    val previewView = remember(context) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner, coordinator, hasCameraPermission, subTab, settings.visionUseCenterReticleOnly) {
        if (coordinator != null && hasCameraPermission && (subTab == 0 || subTab == 1)) {
            app.syncVisionConfigFromSettings()
            coordinator.setBypassLocalInference(false)
            coordinator.setUseCenterReticleOnly(settings.visionUseCenterReticleOnly)
            coordinator.setLiveEmbeddingRoi(VisionRuntimeCoordinator.DEFAULT_CENTER_RETICLE)
            coordinator.attachUiSurface(lifecycleOwner, previewView)
        } else {
            coordinator?.setLiveEmbeddingRoi(null)
            coordinator?.detachUiSurface()
        }
        onDispose {
            coordinator?.setLiveEmbeddingRoi(null)
            coordinator?.detachUiSurface()
        }
    }

    val visionStatus by (coordinator?.status?.collectAsState()
        ?: remember { mutableStateOf(VisionBackendStatus.DISABLED) })
    val latestDetection by (coordinator?.latestDetection?.collectAsState()
        ?: remember { mutableStateOf(null) })
    val latestQuality by (coordinator?.latestQuality?.collectAsState()
        ?: remember { mutableStateOf(null) })
    val latestEmbedding by (coordinator?.latestEmbedding?.collectAsState()
        ?: remember { mutableStateOf(null) })
    val embedderReady by (coordinator?.embedderReady?.collectAsState()
        ?: remember { mutableStateOf(false) })
    val latestInferenceMs by (coordinator?.latestInferenceMs?.collectAsState()
        ?: remember { mutableStateOf(0L) })
    val activeModel by (coordinator?.activeModelSpec?.collectAsState()
        ?: remember { mutableStateOf(null) })

    val activeEmbeddingType = if (embedderReady) {
        VisionPrototypeMatcher.EMBEDDING_TYPE_MOBILENET_V3
    } else {
        VisionPrototypeMatcher.EMBEDDING_TYPE_HSV28
    }

    val datasetHealth = remember(samples, activeEmbeddingType) {
        VisionPrototypeMatcher.analyzeDatasetHealth(samples, activeEmbeddingType)
    }

    LaunchedEffect(subTab, settings.visionTemporalSmoothing) {
        if (subTab != 1 || !settings.visionTemporalSmoothing) {
            smoother.reset()
        }
    }

    val sensitivity = VisionMatchSensitivity.fromName(settings.visionMatchSensitivity)
    val liveMatchResult = remember(
        latestEmbedding,
        samples,
        rawWeightGrams,
        isScaleConnected,
        sensitivity,
        settings.visionWeightFusionEnabled,
        settings.visionTemporalSmoothing,
    ) {
        val pair = latestEmbedding ?: return@remember null
        val raw = VisionPrototypeMatcher.evaluateWithRejection(
            queryVector = pair.first,
            embeddingType = pair.second,
            samples = samples,
            liveWeightGrams = if (isScaleConnected && rawWeightGrams > 1f) rawWeightGrams else null,
            weightFusionEnabled = settings.visionWeightFusionEnabled,
            sensitivity = sensitivity,
        )
        if (settings.visionTemporalSmoothing) {
            smoother.update(raw, sensitivity)
        } else {
            raw
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.chassisBackground)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.vision_studio_title),
                    style = SkeuoTypography.cardTitle,
                    color = colors.lcdDigitPrimary,
                )
                val engineLabel = if (embedderReady) "MobileNetV3 1024-D" else "HSV-28 Fallback"
                Text(
                    text = "$engineLabel • ${samples.size} samples • ${samples.groupBy { it.label.lowercase() }.size} classes",
                    style = SkeuoTypography.body.copy(fontSize = 11.sp),
                    color = if (embedderReady) colors.emeraldText else colors.amberText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            SkeuoTactileButton(
                label = stringResource(R.string.vision_studio_close),
                onClick = onClose,
                accentColor = colors.accentCyan,
                height = 34.dp,
            )
        }

        SkeuoSegmentedBar(
            items = listOf(
                stringResource(R.string.vision_studio_tab_train),
                stringResource(R.string.vision_studio_tab_test),
                stringResource(R.string.vision_studio_tab_model),
            ),
            selectedIndex = subTab,
            onSelect = { subTab = it },
        )

        if (!settings.visionEnabled || coordinator == null) {
            SkeuoSectionCard {
                Text(
                    text = stringResource(R.string.vision_train_disabled_hint),
                    style = SkeuoTypography.body,
                    color = colors.amberText,
                )
            }
            return@Column
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (subTab == 0 || subTab == 1) {
                item {
                    // Single Focal Point: Live Camera Preview + Target Reticle / Detection Boxes
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(232.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.lcdScreenBackground)
                            .border(1.dp, colors.dividerHairline, RoundedCornerShape(12.dp)),
                    ) {
                        if (hasCameraPermission) {
                            AndroidView(
                                factory = { previewView },
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (subTab == 0) {
                                ReticleOverlay(color = colors.ledEmeraldActive)
                            } else {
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
                            }
                        } else {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    text = stringResource(R.string.vision_settings_perm_denied),
                                    style = SkeuoTypography.body,
                                    color = colors.amberText,
                                )
                            }
                        }

                        // Compact overlay status strip
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .background(Color.Black.copy(alpha = 0.58f))
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val qualityLabel = when (latestQuality?.issue) {
                                FrameQualityIssue.TOO_DARK -> stringResource(R.string.vision_quality_dark)
                                FrameQualityIssue.OVEREXPOSED -> stringResource(R.string.vision_quality_bright)
                                FrameQualityIssue.BLURRY -> stringResource(R.string.vision_quality_blur)
                                FrameQualityIssue.NONE -> stringResource(R.string.vision_quality_ok)
                                null -> visionStatus.name
                            }
                            Text(
                                text = qualityLabel,
                                style = SkeuoTypography.body.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                color = if (latestQuality?.isAcceptable == true) colors.emeraldText else colors.amberText,
                            )
                            val weightText = if (isScaleConnected) {
                                val stab = if (isScaleStable) "STAB" else "MOV"
                                String.format(Locale.US, "%.1fg %s", rawWeightGrams, stab)
                            } else {
                                "NO SCALE"
                            }
                            Text(
                                text = weightText,
                                style = SkeuoTypography.body.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                                color = colors.lcdDigitPrimary,
                            )
                        }
                    }
                }
            }

            when (subTab) {
                0 -> item {
                    SkeuoSectionCard {
                        Text(
                            text = stringResource(R.string.vision_studio_train_guide),
                            style = SkeuoTypography.body.copy(fontSize = 12.sp),
                            color = colors.labelEngraved,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = labelDraft,
                            onValueChange = { labelDraft = it.take(32) },
                            label = { Text(stringResource(R.string.vision_train_label_hint)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("Apel Merah", "Apel Hijau", "Pisang", "Jeruk", "Biji Kopi", "Wadah").forEach { preset ->
                                SkeuoTactileButton(
                                    label = preset,
                                    onClick = { labelDraft = preset },
                                    selected = labelDraft.equals(preset, ignoreCase = true),
                                    accentColor = colors.accentCyan,
                                    height = 30.dp,
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf(
                                "BUAH" to stringResource(R.string.vision_cat_fruit),
                                "DAPUR" to stringResource(R.string.vision_cat_kitchen),
                                "WADAH" to stringResource(R.string.vision_cat_vessel),
                            ).forEach { (cat, title) ->
                                SkeuoTactileButton(
                                    label = title,
                                    onClick = { selectedCategory = cat },
                                    selected = selectedCategory == cat,
                                    accentColor = colors.accentCyan,
                                    modifier = Modifier.weight(1f),
                                    height = 32.dp,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        val currentCountForLabel = remember(samples, labelDraft) {
                            val norm = labelDraft.trim().lowercase()
                            if (norm.isEmpty()) 0 else samples.count { it.label.trim().lowercase() == norm }
                        }
                        val burstTarget = settings.visionAutoBurstCount
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            SkeuoTactileButton(
                                label = if (isCapturing) {
                                    burstProgressText ?: stringResource(R.string.vision_train_capturing)
                                } else {
                                    stringResource(R.string.vision_studio_capture_btn, currentCountForLabel, burstTarget)
                                },
                                onClick = {
                                    val cleanLabel = labelDraft.trim()
                                    if (cleanLabel.isEmpty()) {
                                        statusFeedback = context.getString(R.string.vision_train_need_label)
                                        return@SkeuoTactileButton
                                    }
                                    if (!hasCameraPermission || isCapturing) return@SkeuoTactileButton
                                    isCapturing = true
                                    burstProgressText = null
                                    scope.launch {
                                        try {
                                            val capture = coordinator.captureTrainingSample(
                                                roiBox = VisionRuntimeCoordinator.DEFAULT_CENTER_RETICLE,
                                                timeoutMs = 2_500L,
                                            )
                                            if (capture == null) {
                                                statusFeedback = context.getString(R.string.vision_train_no_frame)
                                                return@launch
                                            }
                                            // Strict Quality Gate: block blurry / dark / overexposed captures
                                            if (!capture.quality.isAcceptable) {
                                                val issueRes = when (capture.quality.issue) {
                                                    FrameQualityIssue.TOO_DARK -> R.string.vision_quality_dark
                                                    FrameQualityIssue.OVEREXPOSED -> R.string.vision_quality_bright
                                                    FrameQualityIssue.BLURRY -> R.string.vision_quality_blur
                                                    FrameQualityIssue.NONE -> R.string.vision_quality_ok
                                                }
                                                statusFeedback = "Ditolak (Quality Gate ketat): ${context.getString(issueRes)}. Stabilkan kamera / tambah cahaya."
                                                return@launch
                                            }
                                            val sampleId = UUID.randomUUID().toString()
                                            val thumbPath = withContext(Dispatchers.IO) {
                                                capture.thumbnailJpeg?.let { store.saveThumbnail(sampleId, it) }
                                            }
                                            val weight = if (isScaleConnected && rawWeightGrams > 1f) rawWeightGrams else null
                                            val updated = withContext(Dispatchers.IO) {
                                                store.addSample(
                                                    VisionPrototypeSample(
                                                        id = sampleId,
                                                        label = cleanLabel,
                                                        category = selectedCategory,
                                                        featureVector = capture.embedding,
                                                        embeddingType = capture.embeddingType,
                                                        typicalWeightGrams = weight,
                                                        qualityScore = capture.quality.compositeScore,
                                                        thumbnailPath = thumbPath,
                                                    ),
                                                )
                                            }
                                            samples = updated
                                            statusFeedback = context.getString(
                                                R.string.vision_studio_sample_saved,
                                                cleanLabel,
                                                updated.count { it.label.equals(cleanLabel, ignoreCase = true) },
                                            )
                                        } finally {
                                            isCapturing = false
                                            burstProgressText = null
                                        }
                                    }
                                },
                                selected = isCapturing,
                                accentColor = colors.ledEmeraldActive,
                                modifier = Modifier.weight(1.3f),
                                height = 42.dp,
                            )
                            SkeuoTactileButton(
                                label = "Burst ${burstTarget}x",
                                onClick = {
                                    val cleanLabel = labelDraft.trim()
                                    if (cleanLabel.isEmpty()) {
                                        statusFeedback = context.getString(R.string.vision_train_need_label)
                                        return@SkeuoTactileButton
                                    }
                                    if (!hasCameraPermission || isCapturing) return@SkeuoTactileButton
                                    isCapturing = true
                                    scope.launch {
                                        var savedCount = 0
                                        var rejectedCount = 0
                                        try {
                                            val maxAttempts = burstTarget * 2
                                            var attempt = 0
                                            while (savedCount < burstTarget && attempt < maxAttempts) {
                                                attempt++
                                                burstProgressText = "$savedCount/$burstTarget"
                                                val capture = coordinator.captureTrainingSample(
                                                    roiBox = VisionRuntimeCoordinator.DEFAULT_CENTER_RETICLE,
                                                    timeoutMs = 2_000L,
                                                )
                                                if (capture != null && capture.quality.isAcceptable) {
                                                    val sampleId = UUID.randomUUID().toString()
                                                    val thumbPath = withContext(Dispatchers.IO) {
                                                        capture.thumbnailJpeg?.let { store.saveThumbnail(sampleId, it) }
                                                    }
                                                    val weight = if (isScaleConnected && rawWeightGrams > 1f) rawWeightGrams else null
                                                    val updated = withContext(Dispatchers.IO) {
                                                        store.addSample(
                                                            VisionPrototypeSample(
                                                                id = sampleId,
                                                                label = cleanLabel,
                                                                category = selectedCategory,
                                                                featureVector = capture.embedding,
                                                                embeddingType = capture.embeddingType,
                                                                typicalWeightGrams = weight,
                                                                qualityScore = capture.quality.compositeScore,
                                                                thumbnailPath = thumbPath,
                                                            ),
                                                        )
                                                    }
                                                    samples = updated
                                                    savedCount++
                                                } else {
                                                    rejectedCount++
                                                }
                                                delay(420L)
                                            }
                                            statusFeedback = if (savedCount > 0) {
                                                "Burst selesai: $savedCount/$burstTarget sampel tajam tersimpan ($rejectedCount dilewati Quality Gate)."
                                            } else {
                                                "Burst gagal: semua frame ditolak Quality Gate (gelap/blur/silau)."
                                            }
                                        } finally {
                                            isCapturing = false
                                            burstProgressText = null
                                        }
                                    }
                                },
                                enabled = !isCapturing,
                                accentColor = colors.accentCyan,
                                modifier = Modifier.weight(0.75f),
                                height = 42.dp,
                            )
                        }

                        // Thumbnail strip for active label (with safe delete confirmation)
                        val activeLabelShots = remember(samples, labelDraft) {
                            val norm = labelDraft.trim().lowercase()
                            if (norm.isEmpty()) samples.takeLast(6).reversed()
                            else samples.filter { it.label.trim().lowercase() == norm }.reversed()
                        }
                        if (activeLabelShots.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(activeLabelShots, key = { it.id }) { shot ->
                                    SampleThumbnailChip(
                                        sample = shot,
                                        selected = pendingDeleteShot?.id == shot.id,
                                        onClick = { pendingDeleteShot = if (pendingDeleteShot?.id == shot.id) null else shot },
                                    )
                                }
                            }
                            pendingDeleteShot?.let { shot ->
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(colors.bezelRecessed)
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${shot.label} • ${shot.embeddingType.substringBefore('_')} • ${(shot.qualityScore * 100).toInt()}%",
                                        style = SkeuoTypography.body.copy(fontSize = 11.sp),
                                        color = colors.lcdDigitPrimary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SkeuoTactileButton(
                                            label = "Batal",
                                            onClick = { pendingDeleteShot = null },
                                            accentColor = colors.accentCyan,
                                            height = 28.dp,
                                        )
                                        SkeuoTactileButton(
                                            label = stringResource(R.string.vision_train_delete),
                                            onClick = {
                                                scope.launch(Dispatchers.IO) {
                                                    val updated = store.deleteById(shot.id)
                                                    withContext(Dispatchers.Main) {
                                                        samples = updated
                                                        pendingDeleteShot = null
                                                    }
                                                }
                                            },
                                            isDestructive = true,
                                            height = 28.dp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> item {
                    SkeuoSectionCard {
                        val decision = liveMatchResult?.decision ?: MatchDecision.UNKNOWN_REJECTED
                        val badgeColor = when (decision) {
                            MatchDecision.MATCHED_HIGH -> colors.emeraldText
                            MatchDecision.MATCHED_BORDERLINE -> colors.amberText
                            MatchDecision.UNKNOWN_REJECTED -> colors.crimsonText
                        }
                        val badgeText = when (decision) {
                            MatchDecision.MATCHED_HIGH -> stringResource(R.string.vision_test_matched_high)
                            MatchDecision.MATCHED_BORDERLINE -> stringResource(R.string.vision_test_borderline)
                            MatchDecision.UNKNOWN_REJECTED -> stringResource(R.string.vision_test_unknown)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = badgeText,
                                style = SkeuoTypography.cardTitle.copy(fontSize = 14.sp),
                                color = badgeColor,
                            )
                            Text(
                                text = "${latestInferenceMs}ms • margin=${String.format(Locale.US, "%.2f", liveMatchResult?.margin ?: 0f)}",
                                style = SkeuoTypography.body.copy(fontSize = 11.sp),
                                color = colors.labelEngraved,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            SkeuoTactileButton(
                                label = if (settings.visionUseCenterReticleOnly) "Fokus Reticle" else "Auto-Box",
                                onClick = {
                                    val next = !settings.visionUseCenterReticleOnly
                                    app.settingsStore.setVisionUseCenterReticleOnly(next)
                                    coordinator.setUseCenterReticleOnly(next)
                                },
                                selected = settings.visionUseCenterReticleOnly,
                                accentColor = colors.accentCyan,
                                modifier = Modifier.weight(1f),
                                height = 30.dp,
                            )
                            SkeuoTactileButton(
                                label = if (settings.visionTemporalSmoothing) "EMA Stabil: ON" else "EMA Stabil: OFF",
                                onClick = { app.settingsStore.setVisionTemporalSmoothing(!settings.visionTemporalSmoothing) },
                                selected = settings.visionTemporalSmoothing,
                                accentColor = colors.ledEmeraldActive,
                                modifier = Modifier.weight(1f),
                                height = 30.dp,
                            )
                        }
                        Spacer(Modifier.height(8.dp))

                        if (liveMatchResult == null || liveMatchResult.topMatches.isEmpty()) {
                            Text(
                                text = stringResource(R.string.vision_test_empty),
                                style = SkeuoTypography.body.copy(fontSize = 12.sp),
                                color = colors.labelEngraved,
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                liveMatchResult.topMatches.forEach { m ->
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = "${m.label} (${m.sampleCount}x)",
                                                style = SkeuoTypography.body.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                                color = colors.lcdDigitPrimary,
                                            )
                                            val bonusTxt = if (m.weightBonus > 0.005f) {
                                                " (+${(m.weightBonus * 100).toInt()}% wt)"
                                            } else {
                                                ""
                                            }
                                            Text(
                                                text = "${(m.similarity * 100).toInt()}%$bonusTxt",
                                                style = SkeuoTypography.body.copy(fontSize = 12.sp),
                                                color = if (m.decision == MatchDecision.MATCHED_HIGH) colors.emeraldText else colors.labelEngraved,
                                            )
                                        }
                                        LinearProgressIndicator(
                                            progress = { m.similarity.coerceIn(0f, 1f) },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(RoundedCornerShape(4.dp)),
                                            color = if (m.decision == MatchDecision.MATCHED_HIGH) colors.ledEmeraldActive else colors.accentCyan,
                                            trackColor = colors.bezelRecessed,
                                        )
                                    }
                                }
                            }
                        }

                        // Active learning 1-tap correction (prefills label when jumping to Train)
                        Spacer(Modifier.height(10.dp))
                        val topCandidate = liveMatchResult?.topMatches?.firstOrNull()?.label
                        SkeuoTactileButton(
                            label = if (!topCandidate.isNullOrBlank()) {
                                "Tambah Sampel: $topCandidate"
                            } else {
                                stringResource(R.string.vision_test_teach_current)
                            },
                            onClick = {
                                if (!topCandidate.isNullOrBlank()) labelDraft = topCandidate
                                subTab = 0
                            },
                            accentColor = colors.accentCyan,
                            modifier = Modifier.fillMaxWidth(),
                            height = 36.dp,
                        )
                    }
                }

                2 -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SkeuoSectionCard {
                            Text(
                                text = stringResource(R.string.vision_model_sens_title),
                                style = SkeuoTypography.microLabel,
                                color = colors.labelEngraved,
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                listOf(
                                    "STRICT" to stringResource(R.string.vision_sens_strict),
                                    "BALANCED" to stringResource(R.string.vision_sens_balanced),
                                    "RELAXED" to stringResource(R.string.vision_sens_relaxed),
                                ).forEach { (id, lbl) ->
                                    SkeuoTactileButton(
                                        label = lbl,
                                        onClick = { app.settingsStore.setVisionMatchSensitivity(id) },
                                        selected = settings.visionMatchSensitivity == id,
                                        accentColor = colors.accentCyan,
                                        modifier = Modifier.weight(1f),
                                        height = 34.dp,
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.vision_model_weight_fusion),
                                    style = SkeuoTypography.body.copy(fontSize = 12.sp),
                                    color = colors.lcdDigitPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                Switch(
                                    checked = settings.visionWeightFusionEnabled,
                                    onCheckedChange = { app.settingsStore.setVisionWeightFusionEnabled(it) },
                                )
                            }
                        }

                        SkeuoSectionCard {
                            Text(
                                text = stringResource(R.string.vision_model_classes_title, datasetHealth.classes.size),
                                style = SkeuoTypography.microLabel,
                                color = colors.emeraldText,
                            )
                            if (datasetHealth.legacyIncompatibleSamples > 0) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Peringatan: ${datasetHealth.legacyIncompatibleSamples} sampel format lama (HSV_28) tidak kompatibel dengan $activeEmbeddingType. Latih ulang agar terbaca.",
                                    style = SkeuoTypography.body.copy(fontSize = 11.sp),
                                    color = colors.amberText,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Jumlah Auto-Burst Capture",
                                style = SkeuoTypography.microLabel,
                                color = colors.labelEngraved,
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                listOf(3, 5, 8).forEach { cnt ->
                                    SkeuoTactileButton(
                                        label = "${cnt}x",
                                        onClick = { app.settingsStore.setVisionAutoBurstCount(cnt) },
                                        selected = settings.visionAutoBurstCount == cnt,
                                        accentColor = colors.accentCyan,
                                        modifier = Modifier.weight(1f),
                                        height = 32.dp,
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            val grouped = samples.groupBy { it.label }
                            if (datasetHealth.classes.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.vision_model_classes_empty),
                                    style = SkeuoTypography.body.copy(fontSize = 12.sp),
                                    color = colors.labelEngraved,
                                )
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    datasetHealth.classes.forEach { summary ->
                                        val list = grouped[summary.label].orEmpty()
                                        val avgW = list.mapNotNull { it.typicalWeightGrams }.takeIf { it.isNotEmpty() }?.average()
                                        val statusColor = when (summary.status) {
                                            ClassHealthStatus.OPTIMAL -> colors.emeraldText
                                            ClassHealthStatus.ACCEPTABLE -> colors.cyanText
                                            ClassHealthStatus.LOW -> colors.amberText
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = buildString {
                                                        append("${summary.label} (${summary.compatibleCount}/${summary.totalCount}x)")
                                                        if (avgW != null) append(" • ~${avgW.toInt()}g")
                                                    },
                                                    style = SkeuoTypography.body.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                                    color = colors.lcdDigitPrimary,
                                                )
                                                val metaParts = buildList {
                                                    add(summary.status.name)
                                                    if (summary.legacyCount > 0) add("${summary.legacyCount} legacy")
                                                    if (summary.outlierSampleIds.isNotEmpty()) add("${summary.outlierSampleIds.size} outlier")
                                                }
                                                Text(
                                                    text = metaParts.joinToString(" • "),
                                                    style = SkeuoTypography.microLabel,
                                                    color = if (summary.outlierSampleIds.isNotEmpty() || summary.legacyCount > 0) colors.amberText else statusColor,
                                                )
                                            }
                                            SkeuoTactileButton(
                                                label = stringResource(R.string.vision_train_delete),
                                                onClick = {
                                                    scope.launch(Dispatchers.IO) {
                                                        val updated = store.deleteByLabel(summary.label)
                                                        withContext(Dispatchers.Main) { samples = updated }
                                                    }
                                                },
                                                accentColor = colors.ledCrimsonAlert,
                                                height = 28.dp,
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                SkeuoTactileButton(
                                    label = stringResource(R.string.vision_studio_export),
                                    onClick = { exportDatasetLauncher.launch("scalemind_vision_dataset.json") },
                                    accentColor = colors.accentCyan,
                                    modifier = Modifier.weight(1f),
                                    height = 34.dp,
                                )
                                SkeuoTactileButton(
                                    label = stringResource(R.string.vision_studio_import),
                                    onClick = { importDatasetLauncher.launch(arrayOf("application/json", "*/*")) },
                                    accentColor = colors.accentCyan,
                                    modifier = Modifier.weight(1f),
                                    height = 34.dp,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            SkeuoTactileButton(
                                label = if (armedClearAll) {
                                    stringResource(R.string.vision_studio_confirm_clear)
                                } else {
                                    stringResource(R.string.vision_train_clear_all)
                                },
                                onClick = {
                                    if (!armedClearAll) {
                                        armedClearAll = true
                                    } else {
                                        armedClearAll = false
                                        scope.launch(Dispatchers.IO) {
                                            store.clearAll()
                                            withContext(Dispatchers.Main) {
                                                samples = emptyList()
                                                statusFeedback = context.getString(R.string.vision_train_cleared)
                                            }
                                        }
                                    }
                                },
                                selected = armedClearAll,
                                accentColor = colors.ledCrimsonAlert,
                                modifier = Modifier.fillMaxWidth(),
                                height = 34.dp,
                            )
                        }

                        SkeuoSectionCard {
                            Text(
                                text = stringResource(R.string.vision_model_custom_title),
                                style = SkeuoTypography.microLabel,
                                color = colors.labelEngraved,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(
                                    R.string.vision_settings_active_model,
                                    activeModel?.displayName ?: "EfficientDet-Lite0 INT8 (Default)",
                                ),
                                style = SkeuoTypography.body.copy(fontSize = 12.sp),
                                color = colors.lcdDigitPrimary,
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                SkeuoTactileButton(
                                    label = stringResource(R.string.vision_studio_pick_labels),
                                    onClick = { labelsPicker.launch(arrayOf("text/plain", "*/*")) },
                                    selected = pendingLabelsUri != null,
                                    accentColor = colors.accentCyan,
                                    modifier = Modifier.weight(1f),
                                    height = 34.dp,
                                )
                                SkeuoTactileButton(
                                    label = stringResource(R.string.vision_settings_import_model),
                                    onClick = { modelPicker.launch(arrayOf("*/*")) },
                                    accentColor = colors.accentCyan,
                                    modifier = Modifier.weight(1f),
                                    height = 34.dp,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            SkeuoTactileButton(
                                label = stringResource(R.string.vision_settings_reset_model),
                                onClick = {
                                    pendingLabelsUri = null
                                    VisionModelManager(context.applicationContext).resetToDefault()
                                    app.visionCoordinatorOrNull()?.reloadActiveModel()
                                    statusFeedback = context.getString(R.string.vision_settings_model_reset)
                                },
                                accentColor = colors.ledCrimsonAlert,
                                modifier = Modifier.fillMaxWidth(),
                                height = 34.dp,
                            )
                        }
                    }
                }
            }

            if (!statusFeedback.isNullOrBlank()) {
                item {
                    Text(
                        text = statusFeedback!!,
                        style = SkeuoTypography.body.copy(fontSize = 12.sp),
                        color = colors.amberText,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReticleOverlay(color: Color) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val l = VisionRuntimeCoordinator.DEFAULT_CENTER_RETICLE.left * size.width
        val t = VisionRuntimeCoordinator.DEFAULT_CENTER_RETICLE.top * size.height
        val r = VisionRuntimeCoordinator.DEFAULT_CENTER_RETICLE.right * size.width
        val b = VisionRuntimeCoordinator.DEFAULT_CENTER_RETICLE.bottom * size.height
        val len = 28f
        val stroke = 4f

        // Four corner brackets guiding user to center the fruit/object
        drawLine(color, Offset(l, t), Offset(l + len, t), stroke)
        drawLine(color, Offset(l, t), Offset(l, t + len), stroke)

        drawLine(color, Offset(r, t), Offset(r - len, t), stroke)
        drawLine(color, Offset(r, t), Offset(r, t + len), stroke)

        drawLine(color, Offset(l, b), Offset(l + len, b), stroke)
        drawLine(color, Offset(l, b), Offset(l, b - len), stroke)

        drawLine(color, Offset(r, b), Offset(r - len, b), stroke)
        drawLine(color, Offset(r, b), Offset(r, b - len), stroke)
    }
}

@Composable
private fun SampleThumbnailChip(
    sample: VisionPrototypeSample,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    val bmp = remember(sample.thumbnailPath) {
        sample.thumbnailPath?.let { path ->
            if (File(path).exists()) BitmapFactory.decodeFile(path) else null
        }
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(64.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.bezelRecessed)
            .border(
                width = if (selected) 2.dp else 0.dp,
                color = if (selected) colors.ledCrimsonAlert else Color.Transparent,
                shape = RoundedCornerShape(8.dp),
            )
            .clickable { onClick() }
            .padding(4.dp),
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = sample.label,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(6.dp)),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.surfaceMuted),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = sample.label.take(2).uppercase(),
                    style = SkeuoTypography.microLabel,
                    color = colors.lcdDigitPrimary,
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = sample.typicalWeightGrams?.let { "${it.toInt()}g" } ?: "x",
            style = SkeuoTypography.body.copy(fontSize = 10.sp),
            color = colors.crimsonText,
            maxLines = 1,
        )
    }
}
