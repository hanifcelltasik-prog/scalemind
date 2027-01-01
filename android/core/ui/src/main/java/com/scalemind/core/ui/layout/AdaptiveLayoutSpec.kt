package com.scalemind.core.ui.layout

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared responsive window-size classification for all ScaleMindAI screens.
 * Handles compact phones, short landscape phones, foldables, tablets, and split-screen.
 */
enum class WindowLayoutMode {
    /** Narrow/portrait phones or narrow split-screen panes (uses bottom nav bar). */
    COMPACT_PORTRAIT,

    /** Short wide screens such as phones in landscape (uses left NavigationRail to maximize height). */
    COMPACT_LANDSCAPE,

    /** Tablets, foldables, and large desktop/split windows (uses left NavigationRail + spacious dual-pane). */
    MEDIUM_EXPANDED,
}

data class AdaptiveLayoutSpec(
    val mode: WindowLayoutMode,
    val widthDp: Dp,
    val heightDp: Dp,
    val useNavRail: Boolean,
    val compactVertical: Boolean,
    val topBarHeight: Dp,
    val navRailWidth: Dp,
    val visionPreviewHeight: Dp,
    val avatarLandscapeHeight: Dp,
    val contentPaddingH: Dp,
)

/**
 * Pure layout-spec resolver so breakpoints can be unit-tested without an Android runtime.
 */
fun computeAdaptiveLayoutSpec(widthDp: Dp, heightDp: Dp): AdaptiveLayoutSpec {
    val isLandscapePhone = widthDp >= 560.dp && widthDp > heightDp && heightDp < 520.dp
    val isExpanded = widthDp >= 600.dp && heightDp >= 520.dp
    val mode = when {
        isLandscapePhone -> WindowLayoutMode.COMPACT_LANDSCAPE
        isExpanded -> WindowLayoutMode.MEDIUM_EXPANDED
        else -> WindowLayoutMode.COMPACT_PORTRAIT
    }
    val compactVertical = heightDp < 520.dp
    val useNavRail = mode != WindowLayoutMode.COMPACT_PORTRAIT
    return AdaptiveLayoutSpec(
        mode = mode,
        widthDp = widthDp,
        heightDp = heightDp,
        useNavRail = useNavRail,
        compactVertical = compactVertical,
        topBarHeight = when (mode) {
            WindowLayoutMode.COMPACT_LANDSCAPE -> 40.dp
            WindowLayoutMode.MEDIUM_EXPANDED -> 52.dp
            WindowLayoutMode.COMPACT_PORTRAIT -> if (heightDp < 600.dp) 48.dp else 54.dp
        },
        navRailWidth = if (mode == WindowLayoutMode.MEDIUM_EXPANDED) 76.dp else 68.dp,
        visionPreviewHeight = when {
            mode == WindowLayoutMode.COMPACT_LANDSCAPE && heightDp < 370.dp -> 84.dp
            mode == WindowLayoutMode.COMPACT_LANDSCAPE -> 96.dp
            mode == WindowLayoutMode.MEDIUM_EXPANDED -> 148.dp
            heightDp < 600.dp -> 124.dp
            else -> 156.dp
        },
        avatarLandscapeHeight = when {
            heightDp < 360.dp -> 68.dp
            heightDp < 420.dp -> 82.dp
            else -> 108.dp
        },
        contentPaddingH = if (widthDp < 360.dp) 8.dp else 12.dp,
    )
}
