package com.scalemind.core.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlin.math.max

enum class BeanAgeingStatus {
    DEGASSING, // BLUE: freshly roasted, still resting (< minRestDays)
    OPTIMAL,   // GREEN: peak flavor window
    STALE,     // RED: past peak window (> maxPeakDays)
}

@Entity(
    tableName = "barista_beans",
    indices = [
        Index(value = ["roastDateMs"]),
        Index(value = ["updatedAtMs"]),
    ],
)
data class BaristaBeanEntity(
    @PrimaryKey val id: String,
    val name: String,
    val origin: String = "",
    val roastLevel: String = "Medium-Light",
    val roastDateMs: Long,
    val totalWeightG: Float,
    val remainingWeightG: Float,
    val storageMethod: String = "ROOM_TEMP", // ROOM_TEMP | REFRIGERATED
    val flavorNotes: String = "",
    val updatedAtMs: Long,
) {
    fun restingDays(nowMs: Long = System.currentTimeMillis()): Int {
        val deltaMs = max(0L, nowMs - roastDateMs)
        return (deltaMs / MILLIS_PER_DAY).toInt()
    }

    fun ageingStatus(nowMs: Long = System.currentTimeMillis()): BeanAgeingStatus {
        val days = restingDays(nowMs)
        val isRefrigerated = storageMethod.equals("REFRIGERATED", ignoreCase = true)
        val minRest = when {
            roastLevel.contains("light", ignoreCase = true) -> 5
            roastLevel.contains("dark", ignoreCase = true) -> 2
            else -> 3
        }
        val maxPeak = when {
            isRefrigerated -> 90
            roastLevel.contains("light", ignoreCase = true) -> 42
            roastLevel.contains("dark", ignoreCase = true) -> 21
            else -> 30
        }
        return when {
            days < minRest -> BeanAgeingStatus.DEGASSING
            days <= maxPeak -> BeanAgeingStatus.OPTIMAL
            else -> BeanAgeingStatus.STALE
        }
    }

    companion object {
        private const val MILLIS_PER_DAY = 86_400_000L
    }
}
