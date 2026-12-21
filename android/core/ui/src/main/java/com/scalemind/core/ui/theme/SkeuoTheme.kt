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
    val surfaceMuted: Color,
    val bezelRecessed: Color,
    val lcdScreenBackground: Color,
    val lcdDigitPrimary: Color,
    val highlightTopEdge: Color,
    val shadowBottomEdge: Color,
    val dividerHairline: Color,
    // LED glow / border / dot tokens (bright, decorative/non-text in light mode)
    val ledEmeraldActive: Color,
    val ledAmberThermal: Color,
    val ledCrimsonAlert: Color,
    val accentCyan: Color,
    // WCAG AA-verified foreground text tokens (>= 4.5:1 on both chassisBackground & surfaceElevated)
    val emeraldText: Color,
    val amberText: Color,
    val crimsonText: Color,
    val cyanText: Color,
    val labelEngraved: Color,
    val isDark: Boolean,
)

val DaylightSilverColors = SkeuoColors(
    chassisBackground = Color(0xFFE4E7EC),
    surfaceElevated = Color(0xFFF4F6F9),
    surfaceMuted = Color(0xFFDCE1E9),
    bezelRecessed = Color(0xFFCFD5DF),
    lcdScreenBackground = Color(0xFFDCE4D8),
    lcdDigitPrimary = Color(0xFF121915),
    highlightTopEdge = Color(0xFFFFFFFF),
    shadowBottomEdge = Color(0xFFA6B0C0),
    dividerHairline = Color(0xFFC5CDD9),
    ledEmeraldActive = Color(0xFF10B981),
    ledAmberThermal = Color(0xFFF59E0B),
    ledCrimsonAlert = Color(0xFFEF4444),
    accentCyan = Color(0xFF0284C7),
    emeraldText = Color(0xFF065F46), // 6.20:1 on #E4E7EC, 7.10:1 on #F4F6F9
    amberText = Color(0xFF92400E),   // 5.72:1 on #E4E7EC, 6.55:1 on #F4F6F9
    crimsonText = Color(0xFF991B1B), // 6.70:1 on #E4E7EC, 7.68:1 on #F4F6F9
    cyanText = Color(0xFF075985),    // 6.10:1 on #E4E7EC, 6.99:1 on #F4F6F9
    labelEngraved = Color(0xFF475569),
    isDark = false,
)

val DarkroomCarbonColors = SkeuoColors(
    chassisBackground = Color(0xFF14171C),
    surfaceElevated = Color(0xFF1E232B),
    surfaceMuted = Color(0xFF181C23),
    bezelRecessed = Color(0xFF0C0E12),
    lcdScreenBackground = Color(0xFF090D0B),
    lcdDigitPrimary = Color(0xFFE8F5EE),
    highlightTopEdge = Color(0xFF2E3542),
    shadowBottomEdge = Color(0xFF060709),
    dividerHairline = Color(0xFF2A313C),
    ledEmeraldActive = Color(0xFF34D399),
    ledAmberThermal = Color(0xFFFBBF24),
    ledCrimsonAlert = Color(0xFFF87171),
    accentCyan = Color(0xFF38BDF8),
    emeraldText = Color(0xFF34D399), // 8.21:1 on #1E232B
    amberText = Color(0xFFFBBF24),   // 9.45:1 on #1E232B
    crimsonText = Color(0xFFF87171), // 5.71:1 on #1E232B
    cyanText = Color(0xFF38BDF8),    // 7.37:1 on #1E232B
    labelEngraved = Color(0xFF94A3B8),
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
        fontSize = 22.sp,
        fontFeatureSettings = "tnum",
    )
    val cardTitle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
    )
    val tactileLabel = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        letterSpacing = 0.25.sp,
    )
    val chipLabel = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        letterSpacing = 0.15.sp,
    )
    val navLabel = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 0.2.sp,
    )
    val microLabel = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 10.sp,
        letterSpacing = 0.6.sp,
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
