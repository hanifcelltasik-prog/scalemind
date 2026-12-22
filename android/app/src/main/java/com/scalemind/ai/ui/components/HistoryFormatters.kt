package com.scalemind.ai.ui.components

import com.scalemind.core.ui.time.AppTimeManager
import java.util.Locale

object HistoryFormatters {
    fun formatTimestamp(ms: Long, locale: Locale = Locale.getDefault()): String =
        AppTimeManager.formatTimestamp(ms = ms, locale = locale, includeSeconds = true, includeZone = true)

    fun formatShortNumber(seqNumber: Int): String = "#$seqNumber"
}
