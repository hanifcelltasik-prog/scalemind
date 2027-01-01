package com.scalemind.feature.barista.ui

import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.scalemind.core.data.entity.BaristaBeanEntity
import com.scalemind.core.data.entity.BeanAgeingStatus
import com.scalemind.core.ui.components.SkeuoSectionHeader
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.feature.barista.R
import java.util.Locale
import java.util.UUID

@Composable
fun BaristaBeansTab(
    beans: List<BaristaBeanEntity>,
    activeBeanId: String?,
    onSelectBean: (BaristaBeanEntity?) -> Unit,
    onSaveBean: (BaristaBeanEntity) -> Unit,
    onDeleteBean: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val accents = rememberBaristaAccents()
    var showAddDialog by remember { mutableStateOf(false) }
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SkeuoSectionHeader(
            title = stringResource(R.string.barista_beans_title),
            trailing = {
                SkeuoTactileButton(
                    label = stringResource(R.string.barista_beans_add),
                    icon = SkeuoIcons.Plus,
                    height = 36.dp,
                    accentColor = accents.peelAmber,
                    onClick = { showAddDialog = true },
                )
            },
        )

        if (beans.isEmpty()) {
            Text(
                text = stringResource(R.string.barista_beans_empty),
                style = SkeuoTypography.body,
                color = colors.labelEngraved,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }

        beans.forEach { bean ->
            val isActive = bean.id == activeBeanId
            val ageing = bean.ageingStatus()
            val ageingColor = when (ageing) {
                BeanAgeingStatus.DEGASSING -> colors.accentCyan
                BeanAgeingStatus.OPTIMAL -> colors.ledEmeraldActive
                BeanAgeingStatus.STALE -> colors.ledCrimsonAlert
            }
            val ageingTextColor = when (ageing) {
                BeanAgeingStatus.DEGASSING -> colors.cyanText
                BeanAgeingStatus.OPTIMAL -> colors.emeraldText
                BeanAgeingStatus.STALE -> colors.crimsonText
            }
            val ageingLabel = when (ageing) {
                BeanAgeingStatus.DEGASSING -> stringResource(R.string.barista_beans_status_degassing)
                BeanAgeingStatus.OPTIMAL -> stringResource(R.string.barista_beans_status_optimal)
                BeanAgeingStatus.STALE -> stringResource(R.string.barista_beans_status_stale)
            }
            val confirming = confirmDeleteId == bean.id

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
                            text = bean.name,
                            style = SkeuoTypography.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                            color = colors.lcdDigitPrimary,
                        )
                        Text(
                            text = listOfNotNull(
                                bean.origin.takeIf { it.isNotBlank() },
                                bean.roastLevel,
                                stringResource(R.string.barista_beans_days_fmt, bean.restingDays()),
                            ).joinToString(" | "),
                            style = SkeuoTypography.microLabel.copy(fontSize = 10.sp),
                            color = colors.labelEngraved,
                        )
                    }
                    Text(
                        text = ageingLabel,
                        style = SkeuoTypography.microLabel.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                        color = ageingTextColor,
                        modifier = Modifier
                            .drawBehind {
                                drawRoundRect(
                                    color = ageingColor.copy(alpha = 0.16f),
                                    cornerRadius = CornerRadius(8.dp.toPx()),
                                )
                            }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }

                Text(
                    text = String.format(
                        Locale.US,
                        "%s | %s",
                        stringResource(R.string.barista_beans_stock_fmt, bean.remainingWeightG, bean.totalWeightG),
                        if (bean.storageMethod.equals("REFRIGERATED", ignoreCase = true)) {
                            stringResource(R.string.barista_beans_storage_fridge)
                        } else {
                            stringResource(R.string.barista_beans_storage_room)
                        },
                    ),
                    style = SkeuoTypography.microLabel,
                    color = colors.lcdDigitPrimary.copy(alpha = 0.85f),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SkeuoTactileButton(
                        label = stringResource(if (isActive) R.string.barista_beans_active else R.string.barista_beans_select),
                        icon = if (isActive) SkeuoIcons.Check else SkeuoIcons.CoffeeCup,
                        selected = isActive,
                        height = 38.dp,
                        accentColor = if (isActive) colors.ledEmeraldActive else accents.massCurveCyan,
                        onClick = { onSelectBean(if (isActive) null else bean) },
                        modifier = Modifier.weight(1f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(if (confirming) R.string.barista_history_delete_confirm else R.string.barista_history_delete),
                        icon = SkeuoIcons.Trash,
                        isDestructive = true,
                        height = 38.dp,
                        onClick = {
                            if (confirming) {
                                onDeleteBean(bean.id)
                                if (isActive) onSelectBean(null)
                                confirmDeleteId = null
                            } else {
                                confirmDeleteId = bean.id
                            }
                        },
                    )
                }
            }
        }
    }

    if (showAddDialog) {
        AddBeanDialog(
            onDismiss = { showAddDialog = false },
            onSave = { entity ->
                onSaveBean(entity)
                showAddDialog = false
            },
        )
    }
}

@Composable
private fun AddBeanDialog(
    onDismiss: () -> Unit,
    onSave: (BaristaBeanEntity) -> Unit,
) {
    val colors = LocalSkeuoColors.current
    var name by remember { mutableStateOf("") }
    var origin by remember { mutableStateOf("") }
    var roast by remember { mutableStateOf("Medium-Light") }
    var weightStr by remember { mutableStateOf("250") }
    var refrigerated by remember { mutableStateOf(false) }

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
                text = stringResource(R.string.barista_beans_add),
                style = SkeuoTypography.cardTitle,
                color = colors.lcdDigitPrimary,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.chassisBackground),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.barista_beans_name)) },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = origin,
                    onValueChange = { origin = it },
                    label = { Text(stringResource(R.string.barista_beans_origin)) },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = roast,
                        onValueChange = { roast = it },
                        label = { Text(stringResource(R.string.barista_beans_roast)) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.weight(1.2f),
                    )
                    OutlinedTextField(
                        value = weightStr,
                        onValueChange = { if (it.all { c -> c.isDigit() || c == '.' }) weightStr = it },
                        label = { Text(stringResource(R.string.barista_beans_weight)) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.weight(0.9f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.barista_beans_storage_room),
                        selected = !refrigerated,
                        height = 36.dp,
                        onClick = { refrigerated = false },
                        accentColor = if (!refrigerated) colors.ledEmeraldActive else null,
                        modifier = Modifier.weight(1f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.barista_beans_storage_fridge),
                        selected = refrigerated,
                        height = 36.dp,
                        onClick = { refrigerated = true },
                        accentColor = if (refrigerated) colors.accentCyan else null,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
        confirmButton = {
            SkeuoTactileButton(
                label = stringResource(R.string.barista_sensory_save),
                icon = SkeuoIcons.Save,
                height = 42.dp,
                accentColor = colors.ledEmeraldActive,
                onClick = {
                    val weight = (weightStr.toFloatOrNull() ?: 250f).coerceIn(10f, 5000f)
                    val now = System.currentTimeMillis()
                    onSave(
                        BaristaBeanEntity(
                            id = "bean-${UUID.randomUUID()}",
                            name = name.trim().ifBlank { "House Blend" },
                            origin = origin.trim(),
                            roastLevel = roast.trim().ifBlank { "Medium" },
                            roastDateMs = now,
                            totalWeightG = weight,
                            remainingWeightG = weight,
                            storageMethod = if (refrigerated) "REFRIGERATED" else "ROOM_TEMP",
                            updatedAtMs = now,
                        ),
                    )
                },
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
