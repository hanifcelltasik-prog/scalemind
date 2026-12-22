package com.scalemind.ai

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.core.vision.model.VisionModelManager
import com.scalemind.core.vision.training.VisionPrototypeMatcher
import com.scalemind.core.vision.training.VisionPrototypeSample
import com.scalemind.core.vision.training.VisionPrototypeStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Lightweight offline Vision training card living inside Pustaka -> Otak AI.
 * Lets users teach custom fruit/object examples (e.g. Apel Merah, Pisang, Jeruk)
 * using HSV+shape+weight prototype vectors, AND import/reset custom .tflite models.
 */
@Composable
fun VisionTrainingSection(
    app: ScaleMindApplication,
    liveWeightGrams: Float?,
    isScaleConnected: Boolean,
) {
    val context = LocalContext.current
    val colors = LocalSkeuoColors.current
    val scope = rememberCoroutineScope()
    val settings by app.settingsStore.settings.collectAsState()

    val store = remember(context) { VisionPrototypeStore(context.applicationContext) }
    var samples by remember { mutableStateOf(store.loadAll()) }
    var labelDraft by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("BUAH") }
    var isBusy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }

    val modelPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val mgr = VisionModelManager(context.applicationContext)
        val res = mgr.importCustomModel(uri)
        if (res.isSuccess) {
            app.visionCoordinatorOrNull()?.reloadActiveModel()
            feedback = context.getString(R.string.vision_settings_model_imported)
        } else {
            feedback = res.exceptionOrNull()?.message
                ?: context.getString(R.string.vision_settings_model_import_failed)
        }
    }

    SkeuoSectionCard {
        Text(
            text = stringResource(R.string.vision_train_title),
            style = SkeuoTypography.microLabel,
            color = colors.emeraldText,
        )
        Spacer(Modifier.height(4.dp))

        if (!settings.visionEnabled) {
            Text(
                text = stringResource(R.string.vision_train_disabled_hint),
                style = SkeuoTypography.body.copy(fontSize = 12.sp),
                color = colors.labelEngraved,
            )
            return@SkeuoSectionCard
        }

        Text(
            text = stringResource(R.string.vision_train_subtitle, samples.size),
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
                    height = 34.dp,
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        SkeuoTactileButton(
            label = if (isBusy) {
                stringResource(R.string.vision_train_capturing)
            } else {
                stringResource(R.string.vision_train_capture_btn)
            },
            onClick = {
                val cleanLabel = labelDraft.trim()
                if (cleanLabel.isEmpty()) {
                    feedback = context.getString(R.string.vision_train_need_label)
                    return@SkeuoTactileButton
                }
                val hasCam = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA,
                ) == PackageManager.PERMISSION_GRANTED
                if (!hasCam) {
                    feedback = context.getString(R.string.vision_settings_perm_denied)
                    return@SkeuoTactileButton
                }
                if (isBusy) return@SkeuoTactileButton
                isBusy = true
                scope.launch {
                    try {
                        val coord = app.getOrCreateVisionCoordinator()
                        val snap = coord.latestSnapshot.value
                            ?: coord.captureFreshSnapshot(cropTopObject = true, timeoutMs = 2_000L)
                        if (snap == null) {
                            feedback = context.getString(R.string.vision_train_no_frame)
                            return@launch
                        }
                        val sig = withContext(Dispatchers.Default) {
                            VisionPrototypeMatcher.extractSignatureFromJpeg(snap.jpegBytes)
                        }
                        if (sig == null) {
                            feedback = context.getString(R.string.vision_train_no_frame)
                            return@launch
                        }
                        val weight = if (isScaleConnected && liveWeightGrams != null && liveWeightGrams > 1f) {
                            liveWeightGrams
                        } else {
                            null
                        }
                        samples = withContext(Dispatchers.IO) {
                            store.addSample(
                                VisionPrototypeSample(
                                    id = UUID.randomUUID().toString(),
                                    label = cleanLabel,
                                    category = selectedCategory,
                                    featureVector = sig,
                                    typicalWeightGrams = weight,
                                ),
                            )
                        }
                        feedback = context.getString(R.string.vision_train_saved, cleanLabel)
                        labelDraft = ""
                    } finally {
                        isBusy = false
                    }
                }
            },
            selected = isBusy,
            accentColor = colors.ledEmeraldActive,
            modifier = Modifier.fillMaxWidth(),
            height = 38.dp,
        )

        val grouped = samples.groupBy { it.label }
        if (grouped.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                grouped.forEach { (lbl, list) ->
                    val avgW = list.mapNotNull { it.typicalWeightGrams }.takeIf { it.isNotEmpty() }?.average()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = buildString {
                                append("$lbl (${list.size}x)")
                                if (avgW != null) append(" • ~${avgW.toInt()}g")
                            },
                            style = SkeuoTypography.body.copy(fontSize = 12.sp),
                            color = colors.lcdDigitPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        SkeuoTactileButton(
                            label = stringResource(R.string.vision_train_delete),
                            onClick = {
                                scope.launch(Dispatchers.IO) {
                                    val updated = store.deleteByLabel(lbl)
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

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            SkeuoTactileButton(
                label = stringResource(R.string.vision_settings_import_model),
                onClick = { modelPickerLauncher.launch(arrayOf("*/*")) },
                accentColor = colors.accentCyan,
                modifier = Modifier.weight(1f),
                height = 34.dp,
            )
            SkeuoTactileButton(
                label = stringResource(R.string.vision_train_clear_all),
                onClick = {
                    scope.launch(Dispatchers.IO) {
                        store.clearAll()
                        withContext(Dispatchers.Main) {
                            samples = emptyList()
                            feedback = context.getString(R.string.vision_train_cleared)
                        }
                    }
                },
                accentColor = colors.ledCrimsonAlert,
                modifier = Modifier.weight(1f),
                height = 34.dp,
            )
        }

        if (!feedback.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = feedback!!,
                style = SkeuoTypography.body.copy(fontSize = 12.sp),
                color = colors.amberText,
            )
        }
    }
}
