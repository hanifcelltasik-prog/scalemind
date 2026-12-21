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
import androidx.compose.material3.TextButton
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
import com.scalemind.core.ai.contract.OpenAiProviderPreset
import com.scalemind.core.ai.contract.ProviderGroup
import com.scalemind.core.ui.components.SkeuoChip
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProviderDirectorySheet(
    activePreset: OpenAiProviderPreset,
    hasSavedKey: (OpenAiProviderPreset) -> Boolean,
    onSelectPreset: (OpenAiProviderPreset) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    var query by remember { mutableStateOf("") }
    var filterIdx by remember { mutableIntStateOf(0) } // 0=All, 1=Free, 2=Popular, 3=Local

    val filtered = remember(query, filterIdx) {
        val q = query.trim().lowercase(Locale.US)
        OpenAiProviderPreset.entries.filter { p ->
            val matchesFilter = when (filterIdx) {
                1 -> p.isFreeTier
                2 -> p.group == ProviderGroup.POPULAR
                3 -> p.isLocal
                else -> true
            }
            val matchesQuery = q.isEmpty() ||
                p.displayName.lowercase(Locale.US).contains(q) ||
                p.id.lowercase(Locale.US).contains(q) ||
                p.defaultBaseUrl.lowercase(Locale.US).contains(q) ||
                p.defaultModel.lowercase(Locale.US).contains(q)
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
                Text(
                    text = stringResource(R.string.ai_provider_directory_title),
                    style = SkeuoTypography.cardTitle,
                    color = colors.lcdDigitPrimary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismiss) {
                    Text(
                        text = stringResource(R.string.settings_close),
                        style = SkeuoTypography.microLabel,
                        color = colors.cyanText,
                    )
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.ai_provider_directory_search)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SkeuoChip(
                    label = stringResource(R.string.ai_provider_filter_all),
                    selected = filterIdx == 0,
                    accentColor = colors.accentCyan,
                    onClick = { filterIdx = 0 },
                )
                SkeuoChip(
                    label = stringResource(R.string.ai_provider_filter_free),
                    selected = filterIdx == 1,
                    accentColor = colors.ledEmeraldActive,
                    onClick = { filterIdx = 1 },
                )
                SkeuoChip(
                    label = stringResource(R.string.ai_provider_filter_popular),
                    selected = filterIdx == 2,
                    accentColor = colors.accentCyan,
                    onClick = { filterIdx = 2 },
                )
                SkeuoChip(
                    label = stringResource(R.string.ai_provider_filter_local),
                    selected = filterIdx == 3,
                    accentColor = colors.ledAmberThermal,
                    onClick = { filterIdx = 3 },
                )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(filtered, key = { it.id }) { preset ->
                    val isSelected = preset == activePreset
                    val saved = hasSavedKey(preset)
                    val tierText = when {
                        preset.isLocal -> stringResource(R.string.ai_provider_badge_local)
                        preset.isFreeTier -> stringResource(R.string.ai_provider_badge_free)
                        preset == OpenAiProviderPreset.CUSTOM -> ""
                        else -> stringResource(R.string.ai_provider_badge_paid)
                    }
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
                                onSelectPreset(preset)
                                onDismiss()
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = preset.displayName,
                                    style = SkeuoTypography.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                                    color = colors.lcdDigitPrimary,
                                )
                                if (tierText.isNotEmpty()) {
                                    Text(
                                        text = tierText,
                                        style = SkeuoTypography.microLabel,
                                        color = if (preset.isFreeTier || preset.isLocal) colors.emeraldText else colors.amberText,
                                    )
                                }
                                if (saved) {
                                    Text(
                                        text = stringResource(R.string.ai_provider_key_saved_badge),
                                        style = SkeuoTypography.microLabel,
                                        color = colors.cyanText,
                                    )
                                }
                            }
                            if (preset.defaultBaseUrl.isNotEmpty()) {
                                Text(
                                    text = preset.defaultBaseUrl,
                                    style = SkeuoTypography.microLabel.copy(fontFamily = FontFamily.Monospace),
                                    color = colors.labelEngraved,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (preset.defaultModel.isNotEmpty()) {
                                Text(
                                    text = preset.defaultModel,
                                    style = SkeuoTypography.microLabel.copy(fontFamily = FontFamily.Monospace),
                                    color = colors.cyanText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
