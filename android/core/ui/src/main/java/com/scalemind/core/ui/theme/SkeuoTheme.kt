package com.scalemind.core.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

enum class InstrumentThemeMode {
    DAYLIGHT_SILVER,
    DARKROOM_CARBON,
}

@Immutable
data class SkeuoColors(
    val chassisBackground: Color,
    val surfaceElevated: Color,
    val bezelRecessed: Color,
    val lcdScreenBackground: Color,
    val lcdDigitPrimary: Color,
    val highlightTopEdge: Color,
    val shadowBottomEdge: Color,
    val ledEmeraldActive: Color,
    val ledAmberThermal: Color,
    val ledCrimsonAlert: Color,
    val labelEngraved: Color,
    val accentCyan: Color,
    val isDark: Boolean,
)

val DaylightSilverColors = SkeuoColors(
    chassisBackground = Color(0xFFE4E7EC),
    surfaceElevated = Color(0xFFF4F6F9),
    bezelRecessed = Color(0xFFCFD5DF),
    lcdScreenBackground = Color(0xFFDCE4D8),
    lcdDigitPrimary = Color(0xFF121915),
    highlightTopEdge = Color(0xFFFFFFFF),
    shadowBottomEdge = Color(0xFFA6B0C0),
    ledEmeraldActive = Color(0xFF10B981),
    ledAmberThermal = Color(0xFFF59E0B),
    ledCrimsonAlert = Color(0xFFEF4444),
    labelEngraved = Color(0xFF475569),
    accentCyan = Color(0xFF0284C7),
    isDark = false,
)

val DarkroomCarbonColors = SkeuoColors(
    chassisBackground = Color(0xFF14171C),
    surfaceElevated = Color(0xFF1E232B),
    bezelRecessed = Color(0xFF0C0E12),
    lcdScreenBackground = Color(0xFF090D0B),
    lcdDigitPrimary = Color(0xFFE8F5EE),
    highlightTopEdge = Color(0xFF2E3542),
    shadowBottomEdge = Color(0xFF060709),
    ledEmeraldActive = Color(0xFF34D399),
    ledAmberThermal = Color(0xFFFBBF24),
    ledCrimsonAlert = Color(0xFFF87171),
    labelEngraved = Color(0xFF94A3B8),
    accentCyan = Color(0xFF38BDF8),
    isDark = true,
)

val LocalSkeuoColors = staticCompositionLocalOf { DaylightSilverColors }

object SkeuoTypography {
    val weightPrimary = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 56.sp,
        fontFeatureSettings = "tnum",
        letterSpacing = (-1.5).sp,
    )
    val readoutSecondary = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        fontFeatureSettings = "tnum",
    )
    val tactileLabel = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        letterSpacing = 1.1.sp,
    )
    val microLabel = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 10.sp,
        letterSpacing = 0.8.sp,
    )
    val body = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    )
}

@Composable
fun ScaleMindSkeuoTheme(
    mode: InstrumentThemeMode = InstrumentThemeMode.DARKROOM_CARBON,
    content: @Composable () -> Unit,
) {
    val skeuo = if (mode == InstrumentThemeMode.DAYLIGHT_SILVER) DaylightSilverColors else DarkroomCarbonColors
    val m3 = if (skeuo.isDark) {
        darkColorScheme(
            background = skeuo.chassisBackground,
            surface = skeuo.surfaceElevated,
            primary = skeuo.ledEmeraldActive,
            secondary = skeuo.accentCyan,
            error = skeuo.ledCrimsonAlert,
            onBackground = skeuo.lcdDigitPrimary,
            onSurface = skeuo.lcdDigitPrimary,
        )
    } else {
        lightColorScheme(
            background = skeuo.chassisBackground,
            surface = skeuo.surfaceElevated,
            primary = skeuo.ledEmeraldActive,
            secondary = skeuo.accentCyan,
            error = skeuo.ledCrimsonAlert,
            onBackground = skeuo.lcdDigitPrimary,
            onSurface = skeuo.lcdDigitPrimary,
        )
    }
    CompositionLocalProvider(LocalSkeuoColors provides skeuo) {
        MaterialTheme(colorScheme = m3, content = content)
    }
}
