package com.scalemind.feature.barista.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.data.entity.BaristaSessionEntity
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.feature.barista.R
import com.scalemind.feature.barista.engine.FrozenBrewDraft
import com.scalemind.feature.barista.export.BaristaFlavorCodec
import java.util.Locale
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BaristaSensorySheet(
    draft: FrozenBrewDraft,
    onSave: (BaristaSessionEntity, deductBeanGrams: Float?) -> Unit,
    onDiscard: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    val accents = rememberBaristaAccents()

    var beanName by remember(draft) { mutableStateOf(draft.defaultBeanName.ifBlank { "Single Origin" }) }
    var roastLevel by remember(draft) { mutableStateOf("Medium-Light") }
    var grinderClicks by remember(draft) { mutableStateOf("24") }
    var overall by remember(draft) { mutableFloatStateOf(4.0f) }
    var acidity by remember(draft) { mutableFloatStateOf(4.0f) }
    var sweetness by remember(draft) { mutableFloatStateOf(4.0f) }
    var body by remember(draft) { mutableFloatStateOf(3.5f) }
    var bitterness by remember(draft) { mutableFloatStateOf(1.5f) }
    var clarity by remember(draft) { mutableFloatStateOf(4.0f) }
    var notes by remember(draft) { mutableStateOf("") }
    var deductStock by remember(draft) { mutableStateOf(draft.activeBeanId != null) }

    val flavorOptions = listOf(
        stringResource(R.string.barista_flavor_fruity),
        stringResource(R.string.barista_flavor_floral),
        stringResource(R.string.barista_flavor_nutty),
        stringResource(R.string.barista_flavor_chocolate),
        stringResource(R.string.barista_flavor_caramel),
        stringResource(R.string.barista_flavor_spicy),
    )
    val selectedTags = remember(draft) { mutableStateListOf<String>() }

    val snapshot = draft.snapshot
    val yieldGrams = snapshot.frozenWeightGrams ?: snapshot.currentWeightGrams
    val durationSec = ((snapshot.frozenElapsedMillis ?: snapshot.elapsedMillis) / 1000L).toInt()
    val ratio = if (snapshot.doseGrams > 0f) yieldGrams / snapshot.doseGrams else 0f

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = colors.accentCyan,
        unfocusedBorderColor = colors.dividerHairline,
        focusedTextColor = colors.lcdDigitPrimary,
        unfocusedTextColor = colors.lcdDigitPrimary,
        focusedLabelColor = colors.cyanText,
        unfocusedLabelColor = colors.labelEngraved,
        cursorColor = colors.accentCyan,
    )

    AlertDialog(
        onDismissRequest = onDiscard,
        containerColor = colors.chassisBackground,
        title = {
            Text(
                text = stringResource(R.string.barista_sensory_title),
                style = SkeuoTypography.cardTitle,
                color = colors.lcdDigitPrimary,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.chassisBackground)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = String.format(
                        Locale.US,
                        "%.1fg -> %.1fg (1:%.1f) | %02d:%02d | Peak %.1f g/s",
                        snapshot.doseGrams,
                        yieldGrams,
                        ratio,
                        durationSec / 60,
                        durationSec % 60,
                        draft.peakFlowGs,
                    ),
                    style = SkeuoTypography.microLabel,
                    color = colors.emeraldText,
                )

                OutlinedTextField(
                    value = beanName,
                    onValueChange = { beanName = it },
                    label = { Text(stringResource(R.string.barista_sensory_bean)) },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = roastLevel,
                        onValueChange = { roastLevel = it },
                        label = { Text(stringResource(R.string.barista_sensory_roast)) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = grinderClicks,
                        onValueChange = { raw ->
                            if (raw.all { it.isDigit() || it == '.' }) grinderClicks = raw
                        },
                        label = { Text(stringResource(R.string.barista_sensory_grinder)) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.weight(0.9f),
                    )
                }

                Text(
                    text = stringResource(R.string.barista_sensory_overall, overall),
                    style = SkeuoTypography.chipLabel,
                    color = accents.peelAmberText,
                )
                Slider(
                    value = overall,
                    onValueChange = { overall = (it * 2f).toInt() / 2f },
                    valueRange = 1f..5f,
                    colors = SliderDefaults.colors(
                        thumbColor = accents.peelAmber,
                        activeTrackColor = accents.peelAmber,
                        inactiveTrackColor = colors.bezelRecessed,
                    ),
                )

                ScaAxisSlider(stringResource(R.string.barista_sensory_acidity), acidity) { acidity = it }
                ScaAxisSlider(stringResource(R.string.barista_sensory_sweetness), sweetness) { sweetness = it }
                ScaAxisSlider(stringResource(R.string.barista_sensory_body), body) { body = it }
                ScaAxisSlider(stringResource(R.string.barista_sensory_bitterness), bitterness) { bitterness = it }
                ScaAxisSlider(stringResource(R.string.barista_sensory_clarity), clarity) { clarity = it }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(vertical = 4.dp),
                ) {
                    flavorOptions.forEach { tag ->
                        val active = selectedTags.contains(tag)
                        SkeuoTactileButton(
                            label = tag,
                            selected = active,
                            height = 36.dp,
                            horizontalPadding = 10.dp,
                            onClick = {
                                if (active) selectedTags.remove(tag) else selectedTags.add(tag)
                            },
                            accentColor = if (active) colors.ledEmeraldActive else null,
                        )
                    }
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text(stringResource(R.string.barista_sensory_notes)) },
                    minLines = 2,
                    maxLines = 4,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (draft.activeBeanId != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = deductStock,
                            onCheckedChange = { deductStock = it },
                        )
                        Text(
                            text = stringResource(R.string.barista_beans_deduct_label, snapshot.doseGrams, draft.defaultBeanName),
                            style = SkeuoTypography.microLabel,
                            color = colors.lcdDigitPrimary,
                        )
                    }
                }
            }
        },
        confirmButton = {
            SkeuoTactileButton(
                label = stringResource(R.string.barista_sensory_save),
                icon = SkeuoIcons.Save,
                height = 42.dp,
                onClick = {
                    val entity = BaristaSessionEntity(
                        id = UUID.randomUUID().toString(),
                        recipeId = draft.activeRecipeId,
                        brewMode = snapshot.mode.name,
                        beanName = beanName.trim().ifBlank { "Single Origin" },
                        beanRoastLevel = roastLevel.trim().ifBlank { null },
                        grinderClicks = grinderClicks.toFloatOrNull(),
                        waterTempCelsius = draft.avgTempCelsius,
                        actualCoffeeGrams = snapshot.doseGrams,
                        actualWaterGrams = yieldGrams,
                        durationSeconds = durationSec,
                        peakFlowGs = draft.peakFlowGs,
                        finalRatio = ratio,
                        overallRating = overall,
                        ratingAcidity = acidity,
                        ratingSweetness = sweetness,
                        ratingBody = body,
                        ratingBitterness = bitterness,
                        ratingClarity = clarity,
                        flavorTagsJson = BaristaFlavorCodec.encodeTagsJson(selectedTags.toList()),
                        tastingNotes = notes.trim(),
                        brewedAtMs = System.currentTimeMillis(),
                    )
                    onSave(entity, if (deductStock && draft.activeBeanId != null) snapshot.doseGrams else null)
                },
                accentColor = colors.ledEmeraldActive,
            )
        },
        dismissButton = {
            SkeuoTactileButton(
                label = stringResource(R.string.barista_sensory_discard),
                height = 42.dp,
                onClick = onDiscard,
            )
        },
    )
}

@Composable
private fun ScaAxisSlider(
    label: String,
    value: Float,
    onChange: (Float) -> Unit,
) {
    val colors = LocalSkeuoColors.current
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = SkeuoTypography.microLabel.copy(fontSize = 10.sp), color = colors.labelEngraved)
            Text(
                String.format(Locale.US, "%.1f", value),
                style = SkeuoTypography.microLabel.copy(fontSize = 10.sp),
                color = colors.lcdDigitPrimary,
            )
        }
        Slider(
            value = value,
            onValueChange = { onChange((it * 2f).toInt() / 2f) },
            valueRange = 0f..5f,
            colors = SliderDefaults.colors(
                thumbColor = colors.ledEmeraldActive,
                activeTrackColor = colors.ledEmeraldActive,
                inactiveTrackColor = colors.bezelRecessed,
            ),
        )
    }
}
