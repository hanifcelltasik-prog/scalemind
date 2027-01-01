package com.scalemind.feature.barista.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.scalemind.core.ui.theme.LocalSkeuoColors

data class BaristaAccentPalette(
    val massCurveCyan: Color,
    val flowCurveAmber: Color,
    val flowCurveAmberText: Color,
    val peelAmber: Color,
    val peelAmberText: Color,
    val targetBandEmerald: Color,
    val ghostCurveGrey: Color,
    val coffeeLiquid: Color,
)

@Composable
fun rememberBaristaAccents(): BaristaAccentPalette {
    val skeuo = LocalSkeuoColors.current
    return if (skeuo.isDark) {
        BaristaAccentPalette(
            massCurveCyan = skeuo.accentCyan,
            flowCurveAmber = Color(0xFFFF8A3D),
            flowCurveAmberText = Color(0xFFFF9F5E),
            peelAmber = Color(0xFFFF8A3D),
            peelAmberText = Color(0xFFFF9F5E),
            targetBandEmerald = skeuo.ledEmeraldActive.copy(alpha = 0.16f),
            ghostCurveGrey = skeuo.labelEngraved.copy(alpha = 0.42f),
            coffeeLiquid = Color(0xFFB45309).copy(alpha = 0.58f),
        )
    } else {
        BaristaAccentPalette(
            massCurveCyan = skeuo.accentCyan,
            flowCurveAmber = Color(0xFFEA580C),
            flowCurveAmberText = Color(0xFF9A3412),
            peelAmber = Color(0xFFD95B00),
            peelAmberText = Color(0xFF9A3412),
            targetBandEmerald = skeuo.ledEmeraldActive.copy(alpha = 0.15f),
            ghostCurveGrey = skeuo.labelEngraved.copy(alpha = 0.40f),
            coffeeLiquid = Color(0xFF78350F).copy(alpha = 0.48f),
        )
    }
}
