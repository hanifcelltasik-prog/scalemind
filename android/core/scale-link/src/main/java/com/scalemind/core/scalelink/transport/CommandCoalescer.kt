package com.scalemind.core.scalelink.transport

import com.scalemind.core.scalelink.protocol.ScaleCommand

enum class CommandDispatchDecision {
    SEND,
    COALESCED_DUPLICATE,
}

/**
 * Lightweight, pure-Kotlin command coalescer inspired by Timemore Black Mirror's BleCommandQueue.
 * - Drops rapid duplicate TARE commands within [tareCooldownMs] so double-taps or auto-tare races
 *   do not spam the ESP32 SPP/BLE link.
 * - Drops identical consecutive StreamRate commands sent within [streamRateCooldownMs].
 * - Treats destructive/calibration commands as barriers that clear recent cooldowns.
 */
class CommandCoalescer(
    private val tareCooldownMs: Long = 200L,
    private val streamRateCooldownMs: Long = 300L,
) {
    private val lock = Any()
    private var lastTareAtMs: Long = Long.MIN_VALUE
    private var lastStreamRateHz: Int = -1
    private var lastStreamRateAtMs: Long = Long.MIN_VALUE

    fun evaluate(command: ScaleCommand, nowMs: Long): CommandDispatchDecision = synchronized(lock) {
        when (command) {
            is ScaleCommand.Tare -> {
                if (lastTareAtMs != Long.MIN_VALUE && (nowMs - lastTareAtMs) in 0L until tareCooldownMs) {
                    return CommandDispatchDecision.COALESCED_DUPLICATE
                }
                lastTareAtMs = nowMs
                CommandDispatchDecision.SEND
            }
            is ScaleCommand.StreamRate -> {
                if (command.hz == lastStreamRateHz &&
                    lastStreamRateAtMs != Long.MIN_VALUE &&
                    (nowMs - lastStreamRateAtMs) in 0L until streamRateCooldownMs
                ) {
                    return CommandDispatchDecision.COALESCED_DUPLICATE
                }
                lastStreamRateHz = command.hz
                lastStreamRateAtMs = nowMs
                CommandDispatchDecision.SEND
            }
            is ScaleCommand.CalibrateZero,
            is ScaleCommand.Calibrate,
            is ScaleCommand.CalibrateTemperature,
            is ScaleCommand.FactoryReset,
            is ScaleCommand.OtaBegin,
            is ScaleCommand.OtaConfirm,
            -> {
                // Barrier commands reset transient coalescing windows
                lastTareAtMs = Long.MIN_VALUE
                lastStreamRateHz = -1
                lastStreamRateAtMs = Long.MIN_VALUE
                CommandDispatchDecision.SEND
            }
            else -> CommandDispatchDecision.SEND
        }
    }

    fun reset() = synchronized(lock) {
        lastTareAtMs = Long.MIN_VALUE
        lastStreamRateHz = -1
        lastStreamRateAtMs = Long.MIN_VALUE
    }
}
