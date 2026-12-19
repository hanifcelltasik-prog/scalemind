package com.scalemind.ai

/**
 * 5-point Savitzky-Golay first-derivative ring buffer for 20 Hz telemetry (dt = 0.05s).
 * Computes smooth dm/dt flow rate in grams/second.
 */
class FlowRateEstimator(private val dtSeconds: Float = 0.05f) {
    private val buf = FloatArray(5)
    private var count = 0
    private var head = 0

    fun pushAndCompute(weightGrams: Float): Float {
        buf[head] = weightGrams
        head = (head + 1) % 5
        if (count < 5) {
            count++
            return 0f
        }
        // Oldest -> newest: y[-2], y[-1], y[0], y[1], y[2]
        val y0 = buf[head]
        val y1 = buf[(head + 1) % 5]
        val y3 = buf[(head + 3) % 5]
        val y4 = buf[(head + 4) % 5]
        // Savitzky-Golay derivative coefficients: (-2, -1, 0, +1, +2) / (10 * dt)
        val deriv = (-2f * y0 - y1 + y3 + 2f * y4) / (10f * dtSeconds)
        return if (kotlin.math.abs(deriv) < 0.08f) 0f else deriv
    }

    fun reset() {
        count = 0
        head = 0
        buf.fill(0f)
    }
}
