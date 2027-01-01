package com.scalemind.core.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Lightweight Lucide-style stroke-based 24x24 vector icon set (0 KB external icon dependency,
 * zero emoji/dingbat, works identically on API 23-35+).
 */
object SkeuoIcons {
    private fun strokeIcon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply(block).build()

    private fun ImageVector.Builder.strokePath(d: String, width: Float = 1.85f) {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            // Simple parser supporting M, L, H, V, C, Z absolute commands for crisp compact definitions.
            val tokens = Regex("[MLHVCZmlhvcz]|-?\\d+(?:\\.\\d+)?").findAll(d).map { it.value }.toList()
            var i = 0
            var cmd = 'M'
            while (i < tokens.size) {
                val t = tokens[i]
                if (t.length == 1 && t[0].isLetter()) {
                    cmd = t[0]
                    i++
                    if (cmd == 'Z' || cmd == 'z') {
                        close()
                    }
                    continue
                }
                when (cmd) {
                    'M' -> { moveTo(tokens[i].toFloat(), tokens[i + 1].toFloat()); i += 2; cmd = 'L' }
                    'L' -> { lineTo(tokens[i].toFloat(), tokens[i + 1].toFloat()); i += 2 }
                    'H' -> { horizontalLineTo(tokens[i].toFloat()); i += 1 }
                    'V' -> { verticalLineTo(tokens[i].toFloat()); i += 1 }
                    'C' -> {
                        curveTo(
                            tokens[i].toFloat(), tokens[i + 1].toFloat(),
                            tokens[i + 2].toFloat(), tokens[i + 3].toFloat(),
                            tokens[i + 4].toFloat(), tokens[i + 5].toFloat(),
                        )
                        i += 6
                    }
                    else -> i++
                }
            }
        }
    }

    // Navigation clusters
    val Assistant: ImageVector by lazy {
        strokeIcon("Assistant") {
            strokePath("M21 15 C21 16.1 20.1 17 19 17 H7 L3 21 V5 C3 3.9 3.9 3 5 3 H19 C20.1 3 21 3.9 21 5 Z")
            strokePath("M8 9 H16 M8 13 H13")
        }
    }

    val Gauge: ImageVector by lazy {
        strokeIcon("Gauge") {
            strokePath("M12 14 L16 10")
            strokePath("M3.34 17 C2.5 15.5 2 13.8 2 12 C2 6.5 6.5 2 12 2 C17.5 2 22 6.5 22 12 C22 13.8 21.5 15.5 20.66 17")
            strokePath("M6 20 H18")
        }
    }

    val Store: ImageVector by lazy {
        strokeIcon("Store") {
            strokePath("M4 7 H20 L18.5 20 H5.5 Z")
            strokePath("M8 7 V5 C8 3.3 9.8 2 12 2 C14.2 2 16 3.3 16 5 V7")
            strokePath("M9 12 H15")
        }
    }

    val Library: ImageVector by lazy {
        strokeIcon("Library") {
            strokePath("M4 4 H9 V20 H4 Z")
            strokePath("M10 6 H14 V20 H10 Z")
            strokePath("M15 4 L20 5.5 L18 20 L13.5 18.8 Z")
        }
    }

    // Top bar & device controls
    val Bluetooth: ImageVector by lazy {
        strokeIcon("Bluetooth") {
            strokePath("M7 7 L17 17 L12 22 V2 L17 7 L7 17")
        }
    }

    val Calibration: ImageVector by lazy {
        strokeIcon("Calibration") {
            strokePath("M12 2 L20 5.5 V11.5 C20 16.5 16.5 20.5 12 22 C7.5 20.5 4 16.5 4 11.5 V5.5 Z")
            strokePath("M9 12 L11 14 L15.5 9.5")
        }
    }

    val Settings: ImageVector by lazy {
        strokeIcon("Settings") {
            strokePath("M12 15 C13.66 15 15 13.66 15 12 C15 10.34 13.66 9 12 9 C10.34 9 9 10.34 9 12 C9 13.66 10.34 15 12 15 Z")
            strokePath("M12 2 V5 M12 19 V22 M4.9 4.9 L7.1 7.1 M16.9 16.9 L19.1 19.1 M2 12 H5 M19 12 H22 M4.9 19.1 L7.1 16.9 M16.9 7.1 L19.1 4.9")
        }
    }

    // Actions & chat composer
    val Mic: ImageVector by lazy {
        strokeIcon("Mic") {
            strokePath("M12 2 C10.3 2 9 3.3 9 5 V12 C9 13.7 10.3 15 12 15 C13.7 15 15 13.7 15 12 V5 C15 3.3 13.7 2 12 2 Z")
            strokePath("M19 10 V12 C19 15.9 15.9 19 12 19 C8.1 19 5 15.9 5 12 V10")
            strokePath("M12 19 V22 M8 22 H16")
        }
    }

    val Stop: ImageVector by lazy {
        strokeIcon("Stop") {
            strokePath("M6 6 H18 V18 H6 Z")
        }
    }

    val Send: ImageVector by lazy {
        strokeIcon("Send") {
            strokePath("M22 2 L11 13")
            strokePath("M22 2 L15 22 L11 13 L2 9 Z")
        }
    }

    val Plus: ImageVector by lazy {
        strokeIcon("Plus") {
            strokePath("M12 5 V19 M5 12 H19")
        }
    }

    val Close: ImageVector by lazy {
        strokeIcon("Close") {
            strokePath("M18 6 L6 18 M6 6 L18 18")
        }
    }

    val Check: ImageVector by lazy {
        strokePathIcon("Check", "M20 6 L9 17 L4 12")
    }

    // Instrument controls
    val Tare: ImageVector by lazy {
        strokeIcon("Tare") {
            strokePath("M12 3 V12")
            strokePath("M5 12 H19 L17 20 H7 Z")
            strokePath("M9 16 H15")
        }
    }

    val Hold: ImageVector by lazy {
        strokeIcon("Hold") {
            strokePath("M6 11 H18 V21 H6 Z")
            strokePath("M8 11 V7 C8 4.8 9.8 3 12 3 C14.2 3 16 4.8 16 7 V11")
        }
    }

    val UnitSwap: ImageVector by lazy {
        strokeIcon("UnitSwap") {
            strokePath("M7 7 H20 L16 3")
            strokePath("M17 17 H4 L8 21")
        }
    }

    val Play: ImageVector by lazy {
        strokePathIcon("Play", "M6 4 L20 12 L6 20 Z")
    }

    val Pause: ImageVector by lazy {
        strokeIcon("Pause") {
            strokePath("M7 4 H10 V20 H7 Z")
            strokePath("M14 4 H17 V20 H14 Z")
        }
    }

    val Reset: ImageVector by lazy {
        strokeIcon("Reset") {
            strokePath("M3 12 C3 7 7 3 12 3 C16 3 19.4 5.5 20.6 9")
            strokePath("M21 4 V9 H16")
            strokePath("M21 12 C21 17 17 21 12 21 C8 21 4.6 18.5 3.4 15")
        }
    }

    val Flame: ImageVector by lazy {
        strokeIcon("Flame") {
            strokePath("M12 2 C15 6 19 8.5 19 13.5 C19 17.6 15.9 21 12 21 C8.1 21 5 17.6 5 13.5 C5 10.5 6.8 8 8.5 6.5 C8.5 8.5 9.8 9.5 10.5 9.5 C10.5 6.5 12 4.5 12 2 Z")
        }
    }

    val Save: ImageVector by lazy {
        strokeIcon("Save") {
            strokePath("M5 3 H17 L21 7 V19 C21 20.1 20.1 21 19 21 H5 C3.9 21 3 20.1 3 19 V5 C3 3.9 3.9 3 5 3 Z")
            strokePath("M7 3 V9 H15 V3")
            strokePath("M7 21 V14 H17 V21")
        }
    }

    val Note: ImageVector by lazy {
        strokeIcon("Note") {
            strokePath("M6 3 H18 V21 H6 Z")
            strokePath("M9 8 H15 M9 12 H15 M9 16 H12")
        }
    }

    val Pin: ImageVector by lazy {
        strokeIcon("Pin") {
            strokePath("M9 4 H15 L14 10 L17 13 V15 H7 V13 L10 10 Z")
            strokePath("M12 15 V21")
        }
    }

    val Edit: ImageVector by lazy {
        strokeIcon("Edit") {
            strokePath("M16 3 L21 8 L9 20 H4 V15 Z")
            strokePath("M14 5 L19 10")
        }
    }

    val Trash: ImageVector by lazy {
        strokeIcon("Trash") {
            strokePath("M3 6 H21")
            strokePath("M8 6 V3 H16 V6")
            strokePath("M6 6 L7 21 H17 L18 6")
            strokePath("M10 11 V17 M14 11 V17")
        }
    }

    val Search: ImageVector by lazy {
        strokeIcon("Search") {
            strokePath("M11 19 C15.4 19 19 15.4 19 11 C19 6.6 15.4 3 11 3 C6.6 3 3 6.6 3 11 C3 15.4 6.6 19 11 19 Z")
            strokePath("M21 21 L16.65 16.65")
        }
    }

    val Brain: ImageVector by lazy {
        strokeIcon("Brain") {
            strokePath("M12 4 V20")
            strokePath("M12 6 C9 3 4 5.5 5 9.5 C3 11.5 4.5 16 7.5 16 C8 19 11 20 12 20")
            strokePath("M12 6 C15 3 20 5.5 19 9.5 C21 11.5 19.5 16 16.5 16 C16 19 13 20 12 20")
        }
    }

    val Vessel: ImageVector by lazy {
        strokeIcon("Vessel") {
            strokePath("M3 9 H21 C21 15 17 19 12 19 C7 19 3 15 3 9 Z")
            strokePath("M8 19 V21 H16 V19")
        }
    }

    val Tag: ImageVector by lazy {
        strokeIcon("Tag") {
            strokePath("M3 12 V4 H11 L21 14 L13 22 Z")
            strokePath("M7.5 8.5 H7.6")
        }
    }

    val Copy: ImageVector by lazy {
        strokeIcon("Copy") {
            strokePath("M9 9 H20 V20 H9 Z")
            strokePath("M5 15 H4 V4 H15 V5")
        }
    }

    val History: ImageVector by lazy {
        strokeIcon("History") {
            strokePath("M3 12 C3 7 7 3 12 3 C17 3 21 7 21 12 C21 17 17 21 12 21 C8.5 21 5.5 19 4 16")
            strokePath("M3 4 V10 H9")
            strokePath("M12 7 V12 L15 14")
        }
    }

    val Volume: ImageVector by lazy {
        strokeIcon("Volume") {
            strokePath("M11 5 L6 9 H2 V15 H6 L11 19 Z")
            strokePath("M15.5 8.5 C16.8 9.8 16.8 14.2 15.5 15.5")
            strokePath("M18.8 5.2 C21.8 8.2 21.8 15.8 18.8 18.8")
        }
    }

    val AlertTriangle: ImageVector by lazy {
        strokeIcon("AlertTriangle") {
            strokePath("M12 3 L22 20 H2 Z")
            strokePath("M12 9 V13 M12 17 H12.01")
        }
    }

    val Star: ImageVector by lazy {
        strokeIcon("Star") {
            strokePath("M12 2 L15 8.5 L22 9.5 L17 14.5 L18.2 21.5 L12 18.2 L5.8 21.5 L7 14.5 L2 9.5 L9 8.5 Z")
        }
    }

    val Link: ImageVector by lazy {
        strokeIcon("Link") {
            strokePath("M10 13 C10.4 13.6 11 14 11.7 14.2 C13.2 14.6 14.8 14.2 15.9 13.1 L18.9 10.1 C20.4 8.6 20.4 6.1 18.9 4.6 C17.4 3.1 14.9 3.1 13.4 4.6 L11.7 6.3")
            strokePath("M14 11 C13.6 10.4 13 10 12.3 9.8 C10.8 9.4 9.2 9.8 8.1 10.9 L5.1 13.9 C3.6 15.4 3.6 17.9 5.1 19.4 C6.6 20.9 9.1 20.9 10.6 19.4 L12.3 17.7")
        }
    }

    val LocationPin: ImageVector by lazy {
        strokeIcon("LocationPin") {
            strokePath("M20 10 C20 16 12 22 12 22 C12 22 4 16 4 10 C4 5.6 7.6 2 12 2 C16.4 2 20 5.6 20 10 Z")
            strokePath("M12 13 C13.7 13 15 11.7 15 10 C15 8.3 13.7 7 12 7 C10.3 7 9 8.3 9 10 C9 11.7 10.3 13 12 13 Z")
        }
    }

    // Barista & Brewing icons (zero emoji)
    val CoffeeCup: ImageVector by lazy {
        strokeIcon("CoffeeCup") {
            strokePath("M17 8 H19 C20.7 8 22 9.3 22 11 C22 12.7 20.7 14 19 14 H17")
            strokePath("M3 8 H17 V15 C17 18.3 14.3 21 11 21 H9 C5.7 21 3 18.3 3 15 Z")
            strokePath("M7 2 V5 M11 2 V5 M14 2 V5")
        }
    }

    val PourOver: ImageVector by lazy {
        strokeIcon("PourOver") {
            strokePath("M4 4 H20 L14 11 H10 Z")
            strokePath("M10 11 L8 20 H16 L14 11")
            strokePath("M6 20 H18")
        }
    }

    val Receipt: ImageVector by lazy {
        strokeIcon("Receipt") {
            strokePath("M5 3 H19 V21 L16 19 L12 21 L8 19 L5 21 Z")
            strokePath("M8 8 H16 M8 12 H16 M8 16 H12")
        }
    }

    val LineChart: ImageVector by lazy {
        strokeIcon("LineChart") {
            strokePath("M3 3 V21 H21")
            strokePath("M6 16 L10 11 L14 14 L20 7")
        }
    }

    val TrendingUp: ImageVector by lazy {
        strokeIcon("TrendingUp") {
            strokePath("M3 17 L9 11 L13 15 L21 7")
            strokePath("M15 7 H21 V13")
        }
    }

    val Lock: ImageVector by lazy {
        strokeIcon("Lock") {
            strokePath("M5 11 H19 V21 H5 Z")
            strokePath("M8 11 V7 C8 4.8 9.8 3 12 3 C14.2 3 16 4.8 16 7 V11")
            strokePath("M12 15 V17")
        }
    }

    val Share: ImageVector by lazy {
        strokeIcon("Share") {
            strokePath("M18 8 C19.7 8 21 6.7 21 5 C21 3.3 19.7 2 18 2 C16.3 2 15 3.3 15 5 C15 6.7 16.3 8 18 8 Z")
            strokePath("M6 15 C7.7 15 9 13.7 9 12 C9 10.3 7.7 9 6 9 C4.3 9 3 10.3 3 12 C3 13.7 4.3 15 6 15 Z")
            strokePath("M18 22 C19.7 22 21 20.7 21 19 C21 17.3 19.7 16 18 16 C16.3 16 15 17.3 15 19 C15 20.7 16.3 22 18 22 Z")
            strokePath("M8.6 13.5 L15.4 17.5 M15.4 6.5 L8.6 10.5")
        }
    }

    val FileExport: ImageVector by lazy {
        strokeIcon("FileExport") {
            strokePath("M14 2 H6 C4.9 2 4 2.9 4 4 V20 C4 21.1 4.9 22 6 22 H18 C19.1 22 20 21.1 20 20 V8 Z")
            strokePath("M14 2 V8 H20")
            strokePath("M12 18 V12 M9 15 L12 12 L15 15")
        }
    }

    val VolumeOff: ImageVector by lazy {
        strokeIcon("VolumeOff") {
            strokePath("M11 5 L6 9 H2 V15 H6 L11 19 Z")
            strokePath("M22 9 L16 15 M16 9 L22 15")
        }
    }

    val StarFilled: ImageVector by lazy {
        strokeIcon("StarFilled") {
            path(
                fill = SolidColor(Color.Black),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 2f)
                lineTo(15f, 8.5f)
                lineTo(22f, 9.5f)
                lineTo(17f, 14.5f)
                lineTo(18.2f, 21.5f)
                lineTo(12f, 18.2f)
                lineTo(5.8f, 21.5f)
                lineTo(7f, 14.5f)
                lineTo(2f, 9.5f)
                lineTo(9f, 8.5f)
                close()
            }
        }
    }

    val Thermometer: ImageVector by lazy {
        strokeIcon("Thermometer") {
            strokePath("M14 14.76 V3.5 C14 2.1 13.1 1.5 12 1.5 C10.9 1.5 10 2.1 10 3.5 V14.76 C8.8 15.5 8 16.8 8 18.2 C8 20.4 9.8 22.2 12 22.2 C14.2 22.2 16 20.4 16 18.2 C16 16.8 15.2 15.5 14 14.76 Z")
            strokePath("M12 10 V18")
        }
    }

    val Sliders: ImageVector by lazy {
        strokeIcon("Sliders") {
            strokePath("M4 21 V14 M4 10 V3 M12 21 V12 M12 8 V3 M20 21 V16 M20 12 V3")
            strokePath("M1 14 H7 M9 8 H15 M17 16 H23")
        }
    }

    val ChevronDown: ImageVector by lazy {
        strokePathIcon("ChevronDown", "M6 9 L12 15 L18 9")
    }

    val ChevronUp: ImageVector by lazy {
        strokePathIcon("ChevronUp", "M18 15 L12 9 L6 15")
    }

    val Info: ImageVector by lazy {
        strokeIcon("Info") {
            strokePath("M12 22 C17.5 22 22 17.5 22 12 C22 6.5 17.5 2 12 2 C6.5 2 2 6.5 2 12 C2 17.5 6.5 22 12 22 Z")
            strokePath("M12 16 V12 M12 8 H12.01")
        }
    }

    private fun strokePathIcon(name: String, d: String): ImageVector =
        strokeIcon(name) { strokePath(d) }
}
