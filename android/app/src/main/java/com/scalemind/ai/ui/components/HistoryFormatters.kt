package com.scalemind.ai.ui.components

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object HistoryFormatters {
    fun formatTimestamp(ms: Long, locale: Locale = Locale.getDefault()): String {
        val pattern = "dd MMM yyyy · HH:mm:ss"
        return SimpleDateFormat(pattern, locale).format(Date(ms))
    }

    fun formatShortNumber(seqNumber: Int): String = "#$seqNumber"
}
