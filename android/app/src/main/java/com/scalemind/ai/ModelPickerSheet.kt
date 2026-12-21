package com.scalemind.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ai.vendor.VendorCatalogSnapshot
import com.scalemind.core.ai.vendor.VendorModelCategory
import com.scalemind.core.ai.vendor.VendorModelInfo
import com.scalemind.core.ui.components.SkeuoChip
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.i18n.DynamicLocaleManager
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ModelPickerSheet(
    providerTitle: String,
    snapshot: VendorCatalogSnapshot?,
    selectedModelId: String,
    liveOnly: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onSelectModel: (VendorModelInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    var query by remember { mutableStateOf("") }
    var filterIdx by remember { mutableIntStateOf(0) } // 0=All, 1=Free, 2=Tools, 3=STT

    val allModels = remember(snapshot, liveOnly) {
        if (snapshot == null) {
            emptyList()
        } else if (liveOnly) {
            snapshot.liveModels()
        } else {
            snapshot.models.filter { it.category == VendorModelCategory.CHAT || it.category == VendorModelCategory.STT }
        }
    }
    val hasSttModels = remember(allModels) { allModels.any { it.category == VendorModelCategory.STT } }
    val hasFreeFilter = remember(allModels) { allModels.any { it.isFree } && allModels.any { !it.isFree } }
    val hasToolsFilter = remember(allModels) { allModels.any { it.supportsTools == true } && allModels.any { it.supportsTools == false } }

    val filtered = remember(allModels, query, filterIdx) {
        val q = query.trim().lowercase(Locale.US)
        allModels.filter { m ->
            val matchesFilter = when (filterIdx) {
                1 -> m.isFree
                2 -> m.supportsTools == true
                3 -> m.category == VendorModelCategory.STT
                else -> liveOnly || m.category == VendorModelCategory.CHAT
            }
            val matchesQuery = q.isEmpty() ||
                m.id.lowercase(Locale.US).contains(q) ||
                m.displayName.lowercase(Locale.US).contains(q)
            matchesFilter && matchesQuery
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.chassisBackground,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ai_picker_title, providerTitle),
                        style = SkeuoTypography.cardTitle,
                        color = colors.lcdDigitPrimary,
                    )
                    if (snapshot != null && snapshot.syncedAtMs > 0L) {
                        Text(
                            text = stringResource(
                                R.string.ai_picker_synced_fmt,
                                formatRelativeAge(snapshot.syncedAtMs, DynamicLocaleManager.isIndonesian()),
                                allModels.size,
                            ),
                            style = SkeuoTypography.microLabel,
                            color = colors.cyanText,
                        )
                    }
                }
                SkeuoTactileButton(
                    label = stringResource(if (isRefreshing) R.string.ai_btn_testing else R.string.ai_picker_refresh),
                    icon = SkeuoIcons.Reset,
                    enabled = !isRefreshing,
                    accentColor = colors.accentCyan,
                    height = 36.dp,
                    onClick = onRefresh,
                )
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.ai_picker_search), style = SkeuoTypography.body) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (hasFreeFilter || hasToolsFilter || hasSttModels) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SkeuoChip(stringResource(R.string.ai_picker_filter_all), selected = filterIdx == 0, onClick = { filterIdx = 0 })
                    if (hasFreeFilter) {
                        SkeuoChip(
                            stringResource(R.string.ai_picker_filter_free),
                            selected = filterIdx == 1,
                            accentColor = colors.ledEmeraldActive,
                            onClick = { filterIdx = 1 },
                        )
                    }
                    if (hasToolsFilter) {
                        SkeuoChip(
                            stringResource(R.string.ai_picker_filter_tools),
                            selected = filterIdx == 2,
                            accentColor = colors.accentCyan,
                            onClick = { filterIdx = 2 },
                        )
                    }
                    if (hasSttModels) {
                        SkeuoChip(
                            stringResource(R.string.ai_picker_filter_stt),
                            selected = filterIdx == 3,
                            accentColor = colors.ledAmberThermal,
                            onClick = { filterIdx = 3 },
                        )
                    }
                }
            }

            if (filtered.isEmpty()) {
                Text(
                    text = stringResource(R.string.ai_picker_empty),
                    style = SkeuoTypography.body,
                    color = colors.labelEngraved,
                    modifier = Modifier.padding(vertical = 20.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(filtered, key = { "${it.category.name}:${it.id}" }) { model ->
                        val isSelected = model.id.equals(selectedModelId.trim().removePrefix("models/"), ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isSelected) colors.ledEmeraldActive.copy(alpha = if (colors.isDark) 0.16f else 0.12f)
                                    else colors.surfaceElevated,
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (isSelected) colors.ledEmeraldActive else colors.dividerHairline,
                                    shape = RoundedCornerShape(12.dp),
                                )
                                .clickable {
                                    onSelectModel(model)
                                    onDismiss()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = model.id,
                                    style = SkeuoTypography.body.copy(
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                    color = colors.lcdDigitPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val metaParts = buildList {
                                    if (model.displayName.isNotBlank() && model.displayName != model.id) {
                                        add(model.displayName)
                                    }
                                    model.contextLength?.let { ctx ->
                                        add(if (ctx >= 1000) "${ctx / 1000}k ctx" else "$ctx ctx")
                                    }
                                }
                                if (metaParts.isNotEmpty()) {
                                    Text(
                                        text = metaParts.joinToString(" | "),
                                        style = SkeuoTypography.microLabel,
                                        color = colors.labelEngraved,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (isSelected) {
                                    ModelBadge(stringResource(R.string.ai_picker_active_badge), colors.emeraldText)
                                }
                                if (model.isDeprecated) {
                                    ModelBadge(stringResource(R.string.ai_model_deprecated_badge), colors.crimsonText)
                                } else {
                                    if (model.isFree) ModelBadge("FREE", colors.emeraldText)
                                    if (model.supportsTools == true) ModelBadge("TOOLS", colors.cyanText)
                                    if (model.category == VendorModelCategory.LIVE) ModelBadge("LIVE", colors.cyanText)
                                    if (model.category == VendorModelCategory.STT) ModelBadge("STT", colors.amberText)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun ModelBadge(text: String, color: androidx.compose.ui.graphics.Color) {
    val colors = LocalSkeuoColors.current
    Text(
        text = text,
        style = SkeuoTypography.microLabel.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = if (colors.isDark) 0.16f else 0.10f))
            .padding(horizontal = 5.dp, vertical = 2.dp),
    )
}

internal fun formatRelativeAge(timestampMs: Long, isId: Boolean): String {
    if (timestampMs <= 0L) return if (isId) "belum pernah" else "never"
    val diffSec = ((System.currentTimeMillis() - timestampMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> if (isId) "baru saja" else "just now"
        diffSec < 3600L -> if (isId) "${diffSec / 60L} mnt lalu" else "${diffSec / 60L}m ago"
        diffSec < 86400L -> if (isId) "${diffSec / 3600L} jam lalu" else "${diffSec / 3600L}h ago"
        else -> if (isId) "${diffSec / 86400L} hari lalu" else "${diffSec / 86400L}d ago"
    }
}
