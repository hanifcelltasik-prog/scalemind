package com.scalemind.ai

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.core.vision.training.VisionPrototypeStore

/**
 * Clean summary launcher card living inside Pustaka -> Otak AI.
 * Launches the dedicated full-screen `VisionStudioScreen` so training always has a live camera preview.
 */
@Composable
fun VisionTrainingSection(
    app: ScaleMindApplication,
    onOpenStudio: () -> Unit,
) {
    val context = LocalContext.current
    val colors = LocalSkeuoColors.current
    val settings by app.settingsStore.settings.collectAsState()
    val samples = remember(settings.visionEnabled) {
        VisionPrototypeStore(context.applicationContext).loadAll()
    }
    val classCount = remember(samples) { samples.groupBy { it.label.lowercase() }.size }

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
        } else {
            Text(
                text = stringResource(R.string.vision_studio_card_summary, classCount, samples.size),
                style = SkeuoTypography.body.copy(fontSize = 12.sp),
                color = colors.lcdDigitPrimary,
            )
            Spacer(Modifier.height(8.dp))
            SkeuoTactileButton(
                label = stringResource(R.string.vision_studio_open_btn),
                onClick = onOpenStudio,
                accentColor = colors.ledEmeraldActive,
                modifier = Modifier.fillMaxWidth(),
                height = 38.dp,
            )
        }
    }
}
