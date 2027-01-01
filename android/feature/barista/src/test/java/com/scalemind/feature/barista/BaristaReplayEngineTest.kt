package com.scalemind.feature.barista

import com.scalemind.feature.barista.engine.BaristaChartPoint
import com.scalemind.feature.barista.engine.BaristaReplayEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BaristaReplayEngineTest {

    @Test
    fun `replays points at 2x speed and completes cleanly`() {
        val engine = BaristaReplayEngine()
        val pts = listOf(
            BaristaChartPoint(0L, 0f, 0f),
            BaristaChartPoint(1_000L, 20f, 3.5f),
            BaristaChartPoint(2_000L, 45f, 4.0f),
        )
        engine.start("V60 Golden", pts, speed = 2, nowRealMs = 10_000L)
        assertTrue(engine.isActive)

        val first = engine.pollDuePoints(10_600L) // +600ms real = +1200ms virtual
        assertEquals(2, first.size)
        assertTrue(engine.isActive)

        engine.togglePause(10_600L)
        assertTrue(engine.pollDuePoints(12_000L).isEmpty())

        engine.togglePause(12_000L)
        val rest = engine.pollDuePoints(12_500L) // +500ms real = +1000ms virtual -> 2200ms
        assertEquals(1, rest.size)
        assertFalse(engine.isActive)
        assertEquals(1f, engine.progressFraction(), 0.001f)
    }
}
