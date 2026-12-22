package com.scalemind.core.ui.time

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

enum class TimeZoneMode(val ianaId: String?) {
    AUTO_DEVICE(null),
    WIB("Asia/Jakarta"),
    WITA("Asia/Makassar"),
    WIT("Asia/Jayapura"),
    UTC("UTC"),
    MANUAL_OFFSET(null);

    companion object {
        fun fromName(raw: String?): TimeZoneMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: AUTO_DEVICE
    }
}

enum class HeaderClockMode {
    OFF,
    TIME_ONLY,
    DATE_TIME;

    companion object {
        fun fromName(raw: String?): HeaderClockMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: DATE_TIME
    }
}

data class AppTimeConfig(
    val timeZoneMode: TimeZoneMode = TimeZoneMode.AUTO_DEVICE,
    val manualOffsetMinutes: Int = 420,
    val use24Hour: Boolean = true,
    val showSeconds: Boolean = false,
    val headerClockMode: HeaderClockMode = HeaderClockMode.DATE_TIME,
)

/**
 * Pure-Kotlin centralized time & timezone manager (minSdk = 23 safe).
 * Eliminates raw UTC / unconfigured SimpleDateFormat mismatches across logs, calibration,
 * pattern learning, header clock, and AI prompt context.
 */
object AppTimeManager {
    @Volatile
    var currentConfig: AppTimeConfig = AppTimeConfig()

    fun resolveTimeZone(
        mode: TimeZoneMode = currentConfig.timeZoneMode,
        manualOffsetMinutes: Int = currentConfig.manualOffsetMinutes,
    ): TimeZone = when (mode) {
        TimeZoneMode.AUTO_DEVICE -> TimeZone.getDefault()
        TimeZoneMode.WIB -> TimeZone.getTimeZone("Asia/Jakarta")
        TimeZoneMode.WITA -> TimeZone.getTimeZone("Asia/Makassar")
        TimeZoneMode.WIT -> TimeZone.getTimeZone("Asia/Jayapura")
        TimeZoneMode.UTC -> TimeZone.getTimeZone("UTC")
        TimeZoneMode.MANUAL_OFFSET -> {
            val clamped = manualOffsetMinutes.coerceIn(-720, 840)
            val sign = if (clamped >= 0) "+" else "-"
            val absMin = abs(clamped)
            val h = absMin / 60
            val m = absMin % 60
            TimeZone.getTimeZone(String.format(Locale.US, "GMT%s%02d:%02d", sign, h, m))
        }
    }

    fun formatOffsetLabel(tz: TimeZone, atMs: Long = System.currentTimeMillis()): String {
        val offsetMs = tz.getOffset(atMs)
        val totalMin = offsetMs / 60_000
        val sign = if (totalMin >= 0) "+" else "-"
        val absMin = abs(totalMin)
        val h = absMin / 60
        val m = absMin % 60
        return String.format(Locale.US, "UTC%s%02d:%02d", sign, h, m)
    }

    fun shortZoneLabel(
        mode: TimeZoneMode = currentConfig.timeZoneMode,
        tz: TimeZone = resolveTimeZone(mode, currentConfig.manualOffsetMinutes),
        atMs: Long = System.currentTimeMillis(),
    ): String = when (mode) {
        TimeZoneMode.WIB -> "WIB"
        TimeZoneMode.WITA -> "WITA"
        TimeZoneMode.WIT -> "WIT"
        TimeZoneMode.UTC -> "UTC"
        TimeZoneMode.MANUAL_OFFSET -> {
            val totalMin = tz.getOffset(atMs) / 60_000
            val sign = if (totalMin >= 0) "+" else "-"
            val absMin = abs(totalMin)
            val h = absMin / 60
            val m = absMin % 60
            if (m == 0) "UTC$sign$h" else String.format(Locale.US, "UTC%s%02d:%02d", sign, h, m)
        }
        TimeZoneMode.AUTO_DEVICE -> {
            when (tz.id) {
                "Asia/Jakarta", "Asia/Pontianak" -> "WIB"
                "Asia/Makassar" -> "WITA"
                "Asia/Jayapura" -> "WIT"
                "UTC", "GMT", "Etc/UTC" -> "UTC"
                else -> {
                    val totalMin = tz.getOffset(atMs) / 60_000
                    val sign = if (totalMin >= 0) "+" else "-"
                    val absMin = abs(totalMin)
                    val h = absMin / 60
                    val m = absMin % 60
                    if (m == 0) "UTC$sign$h" else String.format(Locale.US, "UTC%s%02d:%02d", sign, h, m)
                }
            }
        }
    }

    fun formatTimestamp(
        ms: Long,
        locale: Locale = Locale.getDefault(),
        config: AppTimeConfig = currentConfig,
        includeSeconds: Boolean = true,
        includeZone: Boolean = false,
    ): String {
        val tz = resolveTimeZone(config.timeZoneMode, config.manualOffsetMinutes)
        val timePattern = when {
            config.use24Hour && includeSeconds -> "HH:mm:ss"
            config.use24Hour -> "HH:mm"
            includeSeconds -> "hh:mm:ss a"
            else -> "hh:mm a"
        }
        val sdf = SimpleDateFormat("dd MMM yyyy · $timePattern", locale).apply {
            timeZone = tz
        }
        val base = sdf.format(Date(ms))
        return if (includeZone) "$base ${shortZoneLabel(config.timeZoneMode, tz, ms)}" else base
    }

    fun formatHeaderClock(
        ms: Long,
        locale: Locale = Locale.getDefault(),
        config: AppTimeConfig = currentConfig,
    ): String {
        if (config.headerClockMode == HeaderClockMode.OFF) return ""
        val tz = resolveTimeZone(config.timeZoneMode, config.manualOffsetMinutes)
        val timePattern = when {
            config.use24Hour && config.showSeconds -> "HH:mm:ss"
            config.use24Hour -> "HH:mm"
            config.showSeconds -> "hh:mm:ss a"
            else -> "hh:mm a"
        }
        val pattern = when (config.headerClockMode) {
            HeaderClockMode.OFF -> return ""
            HeaderClockMode.TIME_ONLY -> timePattern
            HeaderClockMode.DATE_TIME -> "dd MMM · $timePattern"
        }
        val sdf = SimpleDateFormat(pattern, locale).apply {
            timeZone = tz
        }
        return sdf.format(Date(ms))
    }

    fun formatAiTimeAnchor(
        ms: Long,
        locale: Locale = Locale.getDefault(),
        config: AppTimeConfig = currentConfig,
    ): String {
        val tz = resolveTimeZone(config.timeZoneMode, config.manualOffsetMinutes)
        val timePattern = if (config.use24Hour) "HH:mm" else "hh:mm a"
        val sdf = SimpleDateFormat("EEE, dd MMM yyyy · $timePattern", locale).apply {
            timeZone = tz
        }
        val zoneShort = shortZoneLabel(config.timeZoneMode, tz, ms)
        val offset = formatOffsetLabel(tz, ms)
        return "${sdf.format(Date(ms))} $zoneShort ($offset)"
    }

    fun hourOfDay(
        ms: Long,
        config: AppTimeConfig = currentConfig,
    ): Int {
        val tz = resolveTimeZone(config.timeZoneMode, config.manualOffsetMinutes)
        val cal = Calendar.getInstance(tz)
        cal.timeInMillis = ms
        return cal.get(Calendar.HOUR_OF_DAY)
    }

    fun nextDelayToTickMs(nowMs: Long, showSeconds: Boolean): Long {
        val step = if (showSeconds) 1_000L else 60_000L
        val rem = nowMs % step
        return (step - rem).coerceIn(250L, step)
    }
}
