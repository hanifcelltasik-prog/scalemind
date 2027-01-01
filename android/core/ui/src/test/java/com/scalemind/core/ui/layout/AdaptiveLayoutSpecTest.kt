package com.scalemind.core.ui.layout

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveLayoutSpecTest {
    @Test
    fun compactPhonesUseBottomNav() {
        val small = computeAdaptiveLayoutSpec(320.dp, 568.dp)
        assertEquals(WindowLayoutMode.COMPACT_PORTRAIT, small.mode)
        assertFalse(small.useNavRail)
        assertEquals(8.dp, small.contentPaddingH)

        val std = computeAdaptiveLayoutSpec(393.dp, 851.dp)
        assertEquals(WindowLayoutMode.COMPACT_PORTRAIT, std.mode)
        assertFalse(std.useNavRail)
        assertEquals(156.dp, std.visionPreviewHeight)
    }

    @Test
    fun landscapePhoneUsesNavigationRailAndCompactHeights() {
        // 2340x1080 @ 440dpi ~ 850x392dp usable
        val land = computeAdaptiveLayoutSpec(850.dp, 392.dp)
        assertEquals(WindowLayoutMode.COMPACT_LANDSCAPE, land.mode)
        assertTrue(land.useNavRail)
        assertTrue(land.compactVertical)
        assertEquals(40.dp, land.topBarHeight)
        assertEquals(96.dp, land.visionPreviewHeight)
        assertEquals(82.dp, land.avatarLandscapeHeight)
    }

    @Test
    fun tabletUsesExpandedNavigationRail() {
        val tabPort = computeAdaptiveLayoutSpec(768.dp, 1024.dp)
        assertEquals(WindowLayoutMode.MEDIUM_EXPANDED, tabPort.mode)
        assertTrue(tabPort.useNavRail)
        assertEquals(76.dp, tabPort.navRailWidth)

        val tabLand = computeAdaptiveLayoutSpec(1280.dp, 800.dp)
        assertEquals(WindowLayoutMode.MEDIUM_EXPANDED, tabLand.mode)
        assertTrue(tabLand.useNavRail)
    }
}
