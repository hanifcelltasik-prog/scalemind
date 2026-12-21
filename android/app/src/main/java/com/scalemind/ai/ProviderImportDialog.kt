package com.scalemind.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ai.vendor.ImportedProviderConfig
import com.scalemind.core.ai.vendor.ProviderConfigImporter
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.i18n.DynamicLocaleManager
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProviderImportDialog(
    onApply: (items: List<ImportedProviderConfig>, reuseGeminiKey: Boolean) -> Unit,
    buildSafeExportJson: () -> String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = LocalSkeuoColors.current
    val isId = DynamicLocaleManager.isIndonesian()
    var rawText by remember { mutableStateOf("") }
    var reuseGeminiKey by remember { mutableStateOf(true) }

    val parsed = remember(rawText, isId) {
        if (rawText.isBlank()) null else ProviderConfigImporter.parse(rawText, isId)
    }
    val hasGeminiCandidate = parsed?.items?.any { !it.geminiKeyCandidate.isNullOrBlank() } == true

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
                    text = stringResource(R.string.ai_provider_import_title),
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

            Text(
                text = stringResource(R.string.ai_provider_import_hint),
                style = SkeuoTypography.microLabel,
                color = colors.labelEngraved,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SkeuoTactileButton(
                    label = stringResource(R.string.ai_provider_import_paste),
                    icon = SkeuoIcons.Edit,
                    accentColor = colors.accentCyan,
                    height = 36.dp,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        if (clip.isNotBlank()) {
                            rawText = clip
                        }
                    },
                )
                SkeuoTactileButton(
                    label = stringResource(R.string.ai_provider_import_export),
                    icon = SkeuoIcons.Copy,
                    accentColor = colors.ledEmeraldActive,
                    height = 36.dp,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val exported = buildSafeExportJson()
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("scalemind_providers.json", exported))
                        Toast.makeText(context, context.getString(R.string.ai_provider_export_copied), Toast.LENGTH_SHORT).show()
                    },
                )
            }

            OutlinedTextField(
                value = rawText,
                onValueChange = { rawText = it },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        text = """{"baseUrl":"https://api.groq.com/openai/v1","apiKey":"gsk_..."}""",
                        style = SkeuoTypography.microLabel.copy(fontFamily = FontFamily.Monospace),
                    )
                },
            )

            if (parsed != null && !parsed.errorMessage.isNullOrBlank()) {
                Text(
                    text = parsed.errorMessage.orEmpty(),
                    style = SkeuoTypography.microLabel,
                    color = colors.crimsonText,
                )
            }

            if (parsed != null && parsed.items.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(parsed.items) { item ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.surfaceElevated)
                                .border(1.dp, colors.ledEmeraldActive.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.ai_provider_import_detected, item.preset.displayName, item.detectedFormat),
                                style = SkeuoTypography.body.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                                color = colors.emeraldText,
                            )
                            if (item.baseUrl.isNotBlank()) {
                                Text(
                                    text = item.baseUrl,
                                    style = SkeuoTypography.microLabel.copy(fontFamily = FontFamily.Monospace),
                                    color = colors.labelEngraved,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (item.model.isNotBlank()) {
                                Text(
                                    text = "Model: ${item.model}",
                                    style = SkeuoTypography.microLabel.copy(fontFamily = FontFamily.Monospace),
                                    color = colors.cyanText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (item.apiKey.isNotBlank()) {
                                val masked = if (item.apiKey.length > 8) "****${item.apiKey.takeLast(4)}" else "****"
                                Text(
                                    text = "API Key: $masked",
                                    style = SkeuoTypography.microLabel.copy(fontFamily = FontFamily.Monospace),
                                    color = colors.lcdDigitPrimary,
                                )
                            }
                        }
                    }
                }

                if (hasGeminiCandidate) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = reuseGeminiKey,
                            onCheckedChange = { reuseGeminiKey = it },
                        )
                        Text(
                            text = stringResource(R.string.ai_provider_import_reuse_gemini),
                            style = SkeuoTypography.microLabel,
                            color = colors.lcdDigitPrimary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            SkeuoTactileButton(
                label = stringResource(R.string.ai_provider_import_apply, parsed?.items?.size ?: 0),
                icon = SkeuoIcons.Check,
                selected = parsed != null && parsed.items.isNotEmpty(),
                enabled = parsed != null && parsed.items.isNotEmpty(),
                accentColor = colors.ledEmeraldActive,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val items = parsed?.items.orEmpty()
                    if (items.isNotEmpty()) {
                        onApply(items, reuseGeminiKey)
                        onDismiss()
                    }
                },
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}
