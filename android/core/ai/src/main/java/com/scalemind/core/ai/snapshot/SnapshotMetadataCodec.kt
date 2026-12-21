package com.scalemind.core.ai.snapshot

import org.json.JSONObject
import java.util.Locale

data class SnapshotMetadata(
    val timerMs: Long? = null,
    val timerFormatted: String? = null,
    val flowRateGs: Float? = null,
    val unitSymbol: String? = null,
    val vesselName: String? = null,
    val plainNote: String = "",
)

/**
 * Pure-Kotlin JSON codec storing rich Cockpit snapshot metadata (timer, flow rate, unit, vessel)
 * inside the existing `MeasurementLogEntity.note` column without requiring a Room schema bump.
 * Fully backward-compatible with legacy empty or plain-text notes.
 */
object SnapshotMetadataCodec {
    private const val VERSION = 1

    fun formatTimer(elapsedMs: Long): String {
        val safe = elapsedMs.coerceAtLeast(0L)
        val totalSec = safe / 1000L
        val hours = totalSec / 3600L
        val minutes = (totalSec % 3600L) / 60L
        val seconds = totalSec % 60L
        val tenths = (safe % 1000L) / 100L
        return if (hours > 0L) {
            String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
        }
    }

    fun encode(
        timerMs: Long? = null,
        flowRateGs: Float? = null,
        unitSymbol: String? = null,
        vesselName: String? = null,
        plainNote: String = "",
    ): String {
        val obj = JSONObject().put("v", VERSION)
        if (timerMs != null && timerMs >= 0L) {
            obj.put("timerMs", timerMs)
            obj.put("timer", formatTimer(timerMs))
        }
        if (flowRateGs != null && flowRateGs.isFinite()) {
            obj.put("flow", flowRateGs.toDouble())
        }
        if (!unitSymbol.isNullOrBlank()) {
            obj.put("unit", unitSymbol.trim())
        }
        if (!vesselName.isNullOrBlank()) {
            obj.put("vessel", vesselName.trim())
        }
        if (plainNote.isNotBlank()) {
            obj.put("note", plainNote.trim())
        }
        return obj.toString()
    }

    fun decode(rawNote: String): SnapshotMetadata {
        val trimmed = rawNote.trim()
        if (trimmed.isEmpty()) return SnapshotMetadata()
        if (!trimmed.startsWith("{")) return SnapshotMetadata(plainNote = trimmed)
        return runCatching {
            val obj = JSONObject(trimmed)
            if (!obj.has("v")) return@runCatching SnapshotMetadata(plainNote = trimmed)
            val tMs = if (obj.has("timerMs") && !obj.isNull("timerMs")) obj.optLong("timerMs") else null
            val tFmt = if (obj.has("timer") && !obj.isNull("timer")) {
                obj.optString("timer").takeIf { it.isNotBlank() }
            } else {
                tMs?.let { formatTimer(it) }
            }
            val flow = if (obj.has("flow") && !obj.isNull("flow")) {
                obj.optDouble("flow").toFloat().takeIf { it.isFinite() }
            } else {
                null
            }
            val unit = if (obj.has("unit") && !obj.isNull("unit")) obj.optString("unit").takeIf { it.isNotBlank() } else null
            val vessel = if (obj.has("vessel") && !obj.isNull("vessel")) obj.optString("vessel").takeIf { it.isNotBlank() } else null
            val note = if (obj.has("note") && !obj.isNull("note")) obj.optString("note") else ""
            SnapshotMetadata(
                timerMs = tMs,
                timerFormatted = tFmt,
                flowRateGs = flow,
                unitSymbol = unit,
                vesselName = vessel,
                plainNote = note,
            )
        }.getOrElse {
            SnapshotMetadata(plainNote = trimmed)
        }
    }
}
