package com.scalemind.core.ai

import com.scalemind.core.ai.proactive.ContainerProfileInfo
import com.scalemind.core.ai.proactive.ItemPriceInfo
import com.scalemind.core.ai.proactive.ProactiveEvent
import com.scalemind.core.ai.proactive.ScaleProactiveEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NiagaSmartPromptTests {

    @Test
    fun objectPlacedMarksNoExplicitHintWhenUserHasNotSelectedItem() {
        val engine = ScaleProactiveEngine(settleDebounceMs = 300L)
        engine.itemPrices = listOf(
            ItemPriceInfo(id = 1, itemKey = "jeruk", displayName = "Jeruk", pricePerBaseUnit = 30_000, baseUnitLabel = "kg"),
            ItemPriceInfo(id = 2, itemKey = "apel", displayName = "Apel", pricePerBaseUnit = 38_000, baseUnitLabel = "kg"),
        )
        engine.containers = listOf(
            ContainerProfileInfo(id = 10, containerKey = "mangkok_putih", name = "Mangkok Putih", tareWeightGrams = 150f),
        )
        engine.activeItemHint = null

        assertTrue(engine.onFrame(450f, 25f, isStable = true, flowRateGs = 0f, thermalThresholdC = 60f, nowMs = 1000L).isEmpty())
        val events = engine.onFrame(450f, 25f, isStable = true, flowRateGs = 0f, thermalThresholdC = 60f, nowMs = 1400L)
        assertEquals(1, events.size)
        val placed = events.first() as ProactiveEvent.ObjectPlaced
        assertFalse(placed.hasExplicitItemHint)
        assertTrue(placed.hasSavedContainers)
    }

    @Test
    fun objectPlacedMarksExplicitHintOnlyAfterUserSelection() {
        val engine = ScaleProactiveEngine(settleDebounceMs = 300L)
        engine.itemPrices = listOf(
            ItemPriceInfo(id = 1, itemKey = "jeruk", displayName = "Jeruk", pricePerBaseUnit = 30_000, baseUnitLabel = "kg"),
            ItemPriceInfo(id = 2, itemKey = "apel", displayName = "Apel", pricePerBaseUnit = 38_000, baseUnitLabel = "kg"),
        )
        engine.containers = emptyList()
        engine.activeItemHint = "Apel"

        val ev = engine.forceEvaluateCurrent(300f, 25f, isStable = true, flowRateGs = 0f, nowMs = 2000L)
        val placed = ev as ProactiveEvent.ObjectPlaced
        assertTrue(placed.hasExplicitItemHint)
        assertFalse(placed.hasSavedContainers)
        assertEquals("Apel", placed.priceMatches.first().item.displayName)
    }
}
