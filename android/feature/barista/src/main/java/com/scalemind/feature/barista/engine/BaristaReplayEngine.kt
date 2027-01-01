package com.scalemind.feature.barista.engine

/**
 * Deterministic replay engine for "Simulated Brewing" modeled on Timemore SimulateReplayActivity.
 * Feeds archived telemetry points at 1x, 2x, or 4x speed back into the live Barista cockpit.
 */
class BaristaReplayEngine {
    private var points: List<BaristaChartPoint> = emptyList()
    private var nextIndex: Int = 0
    private var virtualElapsedMs: Long = 0L
    private var lastTickRealMs: Long = 0L

    var isActive: Boolean = false
        private set
    var isPaused: Boolean = false
        private set
    var speedMultiplier: Int = 1
        private set
    var sourceTitle: String? = null
        private set

    fun start(title: String, sourcePoints: List<BaristaChartPoint>, speed: Int = 1, nowRealMs: Long) {
        if (sourcePoints.isEmpty()) return
        sourceTitle = title
        points = sourcePoints.sortedBy { it.timestampMs }
        speedMultiplier = speed.coerceIn(1, 4)
        nextIndex = 0
        virtualElapsedMs = 0L
        lastTickRealMs = nowRealMs
        isActive = true
        isPaused = false
    }

    fun setSpeed(speed: Int) {
        speedMultiplier = speed.coerceIn(1, 4)
    }

    fun togglePause(nowRealMs: Long) {
        if (!isActive) return
        isPaused = !isPaused
        lastTickRealMs = nowRealMs
    }

    fun stop() {
        isActive = false
        isPaused = false
        points = emptyList()
        nextIndex = 0
        sourceTitle = null
        virtualElapsedMs = 0L
    }

    fun pollDuePoints(nowRealMs: Long): List<BaristaChartPoint> {
        if (!isActive || isPaused || points.isEmpty()) return emptyList()
        val deltaReal = (nowRealMs - lastTickRealMs).coerceAtLeast(0L)
        lastTickRealMs = nowRealMs
        virtualElapsedMs += deltaReal * speedMultiplier

        val due = mutableListOf<BaristaChartPoint>()
        while (nextIndex < points.size && points[nextIndex].timestampMs <= virtualElapsedMs) {
            due += points[nextIndex]
            nextIndex++
        }
        if (nextIndex >= points.size) {
            isActive = false
            isPaused = false
        }
        return due
    }

    fun progressFraction(): Float {
        if (points.isEmpty()) return 0f
        return (nextIndex.toFloat() / points.size.toFloat()).coerceIn(0f, 1f)
    }
}
