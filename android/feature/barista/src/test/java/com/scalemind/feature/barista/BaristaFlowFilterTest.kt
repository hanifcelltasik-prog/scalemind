package com.scalemind.feature.barista

import com.scalemind.feature.barista.engine.BaristaFlowFilter
import com.scalemind.feature.barista.engine.BrewPhase
import com.scalemind.feature.barista.engine.BrewThermalZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BaristaFlowFilterTest {

    @Test
    fun `constant pour produces smooth positive flow rate`() {
        val filter = BaristaFlowFilter()
        var lastFlow = 0f
        for (i in 0..25) {
            val t = i * 50L
            val mass = (i * 0.2f) // 4.0 g/s
            lastFlow = filter.pushSample(mass, 93.0f, t).smoothedFlowRateGs
        }
        assertTrue("Expected flow near 4.0 g/s, got $lastFlow", lastFlow in 3.2f..4.6f)
    }

    @Test
    fun `duplicate timestamps are deduplicated without spikes`() {
        val filter = BaristaFlowFilter()
        for (i in 0..15) {
            filter.pushSample(i * 0.2f, 92.5f, i * 50L)
        }
        val before = filter.pushSample(3.2f, 92.5f, 800L).smoothedFlowRateGs
        val dup = filter.pushSample(3.2f, 92.5f, 800L).smoothedFlowRateGs
        assertEquals(before, dup, 0.0001f)
    }

    @Test
    fun `backward timestamp resets OLS window safely`() {
        val filter = BaristaFlowFilter()
        for (i in 0..15) {
            filter.pushSample(i * 0.3f, 92.0f, 10_000L + i * 50L)
        }
        val afterReboot = filter.pushSample(0f, 92.0f, 50L)
        assertEquals(0f, afterReboot.smoothedFlowRateGs, 0.0001f)
    }

    @Test
    fun `sanitizes NaN and infinite mass values`() {
        val filter = BaristaFlowFilter()
        filter.pushSample(10f, 93f, 100L)
        val res = filter.pushSample(Float.NaN, Float.POSITIVE_INFINITY, 150L)
        assertEquals(10f, res.massGrams, 0.001f)
        assertEquals(BrewThermalZone.NO_PROBE, res.thermalZone)
    }

    @Test
    fun `classifies thermal zones accurately`() {
        assertEquals(BrewThermalZone.NO_PROBE, BaristaFlowFilter.classifyBrewTemperature(null))
        assertEquals(BrewThermalZone.TOO_COOL, BaristaFlowFilter.classifyBrewTemperature(89.5f))
        assertEquals(BrewThermalZone.OPTIMAL, BaristaFlowFilter.classifyBrewTemperature(92.5f))
        assertEquals(BrewThermalZone.TOO_HOT, BaristaFlowFilter.classifyBrewTemperature(96.0f))
    }

    @Test
    fun `idle zero mass maps to IDLE phase`() {
        val filter = BaristaFlowFilter()
        val s = filter.pushSample(0f, null, 100L)
        assertEquals(BrewPhase.IDLE, s.phase)
    }
}
