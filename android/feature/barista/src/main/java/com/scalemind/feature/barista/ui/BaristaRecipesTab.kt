package com.scalemind.feature.barista.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.data.entity.BaristaRecipeEntity
import com.scalemind.core.data.entity.BaristaRecipeStepEntity
import com.scalemind.core.data.entity.BaristaRecipeWithSteps
import com.scalemind.core.ui.components.SkeuoIconButton
import com.scalemind.core.ui.components.SkeuoSectionHeader
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.feature.barista.R
import java.util.Locale
import java.util.UUID

private enum class RecipeFilter { ALL, FAVORITE, POUR_OVER, ESPRESSO, IMMERSION }

@Composable
fun BaristaRecipesTab(
    recipes: List<BaristaRecipeWithSteps>,
    activeRecipeId: String?,
    onSelectRecipe: (BaristaRecipeWithSteps) -> Unit,
    onToggleFavorite: (BaristaRecipeEntity) -> Unit,
    onSaveCustomRecipe: (BaristaRecipeEntity, List<BaristaRecipeStepEntity>) -> Unit,
    onDeleteCustomRecipe: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val accents = rememberBaristaAccents()
    var showBuilder by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(RecipeFilter.ALL) }
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }

    val filtered = remember(recipes, filter) {
        when (filter) {
            RecipeFilter.ALL -> recipes
            RecipeFilter.FAVORITE -> recipes.filter { it.recipe.isFavorite }
            RecipeFilter.POUR_OVER -> recipes.filter { it.recipe.method.equals("POUR_OVER", ignoreCase = true) }
            RecipeFilter.ESPRESSO -> recipes.filter { it.recipe.method.equals("ESPRESSO", ignoreCase = true) }
            RecipeFilter.IMMERSION -> recipes.filter { it.recipe.method.equals("IMMERSION", ignoreCase = true) }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SkeuoSectionHeader(
            title = stringResource(R.string.barista_recipes_title),
            trailing = {
                SkeuoTactileButton(
                    label = stringResource(R.string.barista_recipes_new),
                    icon = SkeuoIcons.Plus,
                    height = 36.dp,
                    horizontalPadding = 10.dp,
                    onClick = { showBuilder = true },
                    accentColor = accents.peelAmber,
                )
            },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val chips = listOf(
                RecipeFilter.ALL to stringResource(R.string.barista_recipes_filter_all),
                RecipeFilter.FAVORITE to stringResource(R.string.barista_recipes_filter_fav),
                RecipeFilter.POUR_OVER to stringResource(R.string.barista_mode_pour_over),
                RecipeFilter.ESPRESSO to stringResource(R.string.barista_mode_espresso),
                RecipeFilter.IMMERSION to "Immersion",
            )
            chips.forEach { (f, label) ->
                SkeuoTactileButton(
                    label = label,
                    selected = filter == f,
                    height = 34.dp,
                    horizontalPadding = 10.dp,
                    onClick = { filter = f },
                    accentColor = if (filter == f) accents.peelAmber else null,
                )
            }
        }

        if (filtered.isEmpty()) {
            Text(
                text = stringResource(R.string.barista_recipes_empty),
                style = SkeuoTypography.body,
                color = colors.labelEngraved,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        }

        filtered.forEach { bundle ->
            val recipe = bundle.recipe
            val isActive = recipe.id == activeRecipeId
            val isConfirmingDelete = confirmDeleteId == recipe.id
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        val r = 14.dp.toPx()
                        drawRoundRect(color = colors.surfaceElevated, cornerRadius = CornerRadius(r, r))
                        drawRoundRect(
                            color = if (isActive) colors.ledEmeraldActive else colors.dividerHairline,
                            cornerRadius = CornerRadius(r, r),
                            style = Stroke(width = if (isActive) 2.dp.toPx() else 1.dp.toPx()),
                        )
                    }
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = recipe.title,
                            style = SkeuoTypography.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                            color = colors.lcdDigitPrimary,
                        )
                        Text(
                            text = String.format(
                                Locale.US,
                                "%s | %.0fg -> %.0fg (1:%.1f) | %s",
                                recipe.method.replace('_', ' '),
                                recipe.coffeeWeightGrams,
                                recipe.targetWaterGrams,
                                recipe.targetRatio,
                                stringResource(R.string.barista_recipes_steps_count, bundle.steps.size),
                            ),
                            style = SkeuoTypography.microLabel.copy(fontSize = 10.sp),
                            color = colors.labelEngraved,
                        )
                    }
                    SkeuoIconButton(
                        icon = if (recipe.isFavorite) SkeuoIcons.StarFilled else SkeuoIcons.Star,
                        contentDescription = stringResource(R.string.barista_cd_toggle_favorite),
                        onClick = { onToggleFavorite(recipe) },
                        selected = recipe.isFavorite,
                        accentColor = if (recipe.isFavorite) colors.ledAmberThermal else null,
                        size = 38.dp,
                    )
                }

                bundle.steps.sortedBy { it.stepOrder }.forEach { step ->
                    Text(
                        text = String.format(
                            Locale.US,
                            "%02d:%02d  %s -> %.0fg (%s)",
                            step.startTimeSeconds / 60,
                            step.startTimeSeconds % 60,
                            step.title,
                            step.targetCumulativeGrams,
                            step.instruction,
                        ),
                        style = SkeuoTypography.microLabel.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Normal),
                        color = colors.lcdDigitPrimary.copy(alpha = 0.85f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SkeuoTactileButton(
                        label = if (isActive) stringResource(R.string.barista_recipes_loaded) else stringResource(R.string.barista_recipes_load),
                        icon = if (isActive) SkeuoIcons.Check else SkeuoIcons.Play,
                        selected = isActive,
                        height = 40.dp,
                        onClick = { onSelectRecipe(bundle) },
                        accentColor = if (isActive) colors.ledEmeraldActive else accents.massCurveCyan,
                        modifier = Modifier.weight(1f),
                    )
                    if (!recipe.isBuiltIn) {
                        SkeuoTactileButton(
                            label = if (isConfirmingDelete) {
                                stringResource(R.string.barista_history_delete_confirm)
                            } else {
                                stringResource(R.string.barista_recipes_delete)
                            },
                            icon = SkeuoIcons.Trash,
                            isDestructive = true,
                            height = 40.dp,
                            onClick = {
                                if (isConfirmingDelete) {
                                    onDeleteCustomRecipe(recipe.id)
                                    confirmDeleteId = null
                                } else {
                                    confirmDeleteId = recipe.id
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (showBuilder) {
        RecipeBuilderDialog(
            onDismiss = { showBuilder = false },
            onSave = { recipe, steps ->
                onSaveCustomRecipe(recipe, steps)
                showBuilder = false
            },
        )
    }
}

private data class DraftStep(
    val title: String,
    val targetGrams: String,
    val durationSec: String,
    val instruction: String,
)

@Composable
private fun RecipeBuilderDialog(
    onDismiss: () -> Unit,
    onSave: (BaristaRecipeEntity, List<BaristaRecipeStepEntity>) -> Unit,
) {
    val colors = LocalSkeuoColors.current
    var title by remember { mutableStateOf("Custom V60") }
    var method by remember { mutableStateOf("POUR_OVER") }
    var doseStr by remember { mutableStateOf("15") }
    var waterStr by remember { mutableStateOf("225") }
    val draftSteps = remember {
        mutableStateListOf(
            DraftStep("Bloom", "45", "45", "Saturate evenly"),
            DraftStep("Main Pour", "225", "90", "Steady spiral pour"),
        )
    }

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
        onDismissRequest = onDismiss,
        containerColor = colors.chassisBackground,
        title = {
            Text(
                text = stringResource(R.string.barista_builder_title),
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
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.barista_builder_name)) },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("POUR_OVER", "ESPRESSO", "IMMERSION").forEach { m ->
                        SkeuoTactileButton(
                            label = m.replace('_', ' '),
                            selected = method == m,
                            height = 36.dp,
                            horizontalPadding = 6.dp,
                            onClick = { method = m },
                            accentColor = if (method == m) colors.ledEmeraldActive else null,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = doseStr,
                        onValueChange = { if (it.all { c -> c.isDigit() || c == '.' }) doseStr = it },
                        label = { Text(stringResource(R.string.barista_builder_dose)) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = waterStr,
                        onValueChange = { if (it.all { c -> c.isDigit() || c == '.' }) waterStr = it },
                        label = { Text(stringResource(R.string.barista_builder_water)) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.weight(1f),
                    )
                }

                draftSteps.forEachIndexed { idx, step ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .drawBehind {
                                drawRoundRect(color = colors.surfaceElevated, cornerRadius = CornerRadius(10.dp.toPx()))
                            }
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedTextField(
                            value = step.title,
                            onValueChange = { draftSteps[idx] = step.copy(title = it) },
                            label = { Text(stringResource(R.string.barista_builder_stage, idx + 1)) },
                            singleLine = true,
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = step.targetGrams,
                                onValueChange = { if (it.all { c -> c.isDigit() || c == '.' }) draftSteps[idx] = step.copy(targetGrams = it) },
                                label = { Text(stringResource(R.string.barista_builder_target_g)) },
                                singleLine = true,
                                colors = fieldColors,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = step.durationSec,
                                onValueChange = { if (it.all { c -> c.isDigit() }) draftSteps[idx] = step.copy(durationSec = it) },
                                label = { Text(stringResource(R.string.barista_builder_duration_s)) },
                                singleLine = true,
                                colors = fieldColors,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                SkeuoTactileButton(
                    label = stringResource(R.string.barista_builder_add_step),
                    icon = SkeuoIcons.Plus,
                    height = 38.dp,
                    onClick = {
                        val lastTarget = draftSteps.lastOrNull()?.targetGrams?.toFloatOrNull() ?: 150f
                        draftSteps.add(
                            DraftStep(
                                "Pour ${draftSteps.size + 1}",
                                (lastTarget + 50f).toInt().toString(),
                                "30",
                                "Steady pour",
                            ),
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            SkeuoTactileButton(
                label = stringResource(R.string.barista_builder_save),
                icon = SkeuoIcons.Save,
                height = 42.dp,
                onClick = {
                    val recipeId = "custom-${UUID.randomUUID()}"
                    val dose = (doseStr.toFloatOrNull() ?: 15f).coerceAtLeast(1f)
                    val water = (waterStr.toFloatOrNull() ?: 225f).coerceAtLeast(1f)
                    var cursorSec = 0
                    val steps = draftSteps.mapIndexed { idx, d ->
                        val dur = (d.durationSec.toIntOrNull() ?: 30).coerceAtLeast(5)
                        val entity = BaristaRecipeStepEntity(
                            id = "$recipeId-step-${idx + 1}",
                            recipeId = recipeId,
                            stepOrder = idx + 1,
                            title = d.title.trim().ifBlank { "Stage ${idx + 1}" },
                            targetCumulativeGrams = (d.targetGrams.toFloatOrNull() ?: water).coerceAtLeast(1f),
                            startTimeSeconds = cursorSec,
                            durationSeconds = dur,
                            instruction = d.instruction,
                        )
                        cursorSec += dur
                        entity
                    }
                    val recipe = BaristaRecipeEntity(
                        id = recipeId,
                        title = title.trim().ifBlank { "Custom Brew" },
                        author = "User",
                        method = method,
                        coffeeWeightGrams = dose,
                        targetWaterGrams = water,
                        targetRatio = water / dose,
                        targetTimeSeconds = cursorSec.coerceAtLeast(30),
                        isFavorite = false,
                        isBuiltIn = false,
                        createdAtMs = System.currentTimeMillis(),
                    )
                    onSave(recipe, steps)
                },
                accentColor = colors.ledEmeraldActive,
            )
        },
        dismissButton = {
            SkeuoTactileButton(
                label = stringResource(R.string.barista_builder_cancel),
                height = 42.dp,
                onClick = onDismiss,
            )
        },
    )
}
