package com.scalemind.feature.barista.export

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.FileProvider
import com.scalemind.core.data.entity.BaristaSessionEntity
import com.scalemind.core.data.entity.BaristaTelemetryPointEntity
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

object BaristaShareCardRenderer {
    fun renderAndSharePng(
        context: Context,
        session: BaristaSessionEntity,
        points: List<BaristaTelemetryPointEntity>,
        isDarkTheme: Boolean,
    ): Result<Unit> = runCatching {
        val bitmap = renderShareCardBitmap(session, points, isDarkTheme)
        val outFile = try {
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            File(exportDir, "barista_${session.id.take(8)}.png").also { file ->
                FileOutputStream(file).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                }
            }
        } finally {
            bitmap.recycle()
        }
        shareExportFile(context, outFile, "image/png")
    }

    fun writeAndShareTextFile(
        context: Context,
        filename: String,
        mimeType: String,
        bytes: ByteArray,
    ): Result<Unit> = runCatching {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val outFile = File(exportDir, filename)
        FileOutputStream(outFile).use { fos ->
            fos.write(bytes)
        }
        shareExportFile(context, outFile, mimeType)
    }

    private fun shareExportFile(context: Context, file: File, mimeType: String) {
        val authority = "${context.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, file.name).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun renderShareCardBitmap(
        session: BaristaSessionEntity,
        points: List<BaristaTelemetryPointEntity>,
        isDarkTheme: Boolean,
    ): Bitmap {
        val w = 1080
        val h = 1350
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val bgColor = if (isDarkTheme) 0xFF0E1116.toInt() else 0xFFE6EAF0.toInt()
        val cardColor = if (isDarkTheme) 0xFF171C24.toInt() else 0xFFF7F9FC.toInt()
        val panelColor = if (isDarkTheme) 0xFF0B0E12.toInt() else 0xFFEAEFF5.toInt()
        val textPrimary = if (isDarkTheme) 0xFFF2F6FA.toInt() else 0xFF111820.toInt()
        val textMuted = if (isDarkTheme) 0xFF93A1B3.toInt() else 0xFF526071.toInt()
        val amber = if (isDarkTheme) 0xFFFF8A3D.toInt() else 0xFFD95B00.toInt()
        val cyan = if (isDarkTheme) 0xFF38BDF8.toInt() else 0xFF0284C7.toInt()
        val grid = if (isDarkTheme) 0x3393A1B3.toInt() else 0x33526071.toInt()

        canvas.drawColor(bgColor)

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cardColor }
        canvas.drawRoundRect(RectF(48f, 48f, w - 48f, h - 48f), 32f, 32f, cardPaint)

        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = amber
            textSize = 28f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        canvas.drawText("SCALEMIND · BARISTA BREW LOG", 92f, 128f, brandPaint)

        val beanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textPrimary
            textSize = 52f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(session.beanName.take(26), 92f, 200f, beanPaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textMuted
            textSize = 28f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        val durText = String.format(Locale.US, "%02d:%02d", session.durationSeconds / 60, session.durationSeconds % 60)
        canvas.drawText(
            String.format(
                Locale.US,
                "%s | %.1fg -> %.1fg (1:%.1f) | %s",
                session.brewMode,
                session.actualCoffeeGrams,
                session.actualWaterGrams,
                session.finalRatio,
                durText,
            ),
            92f,
            256f,
            subPaint,
        )

        // Chart panel
        val chartRect = RectF(92f, 310f, w - 92f, 770f)
        val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = panelColor }
        canvas.drawRoundRect(chartRect, 20f, 20f, panelPaint)

        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = grid
            strokeWidth = 2f
        }
        for (i in 1..3) {
            val y = chartRect.top + (chartRect.height() * (i / 4f))
            canvas.drawLine(chartRect.left + 20f, y, chartRect.right - 20f, y, gridPaint)
        }

        if (points.size >= 2) {
            val maxT = points.last().timestampMs.coerceAtLeast(10_000L).toFloat()
            val maxW = (points.maxOfOrNull { it.weightGrams } ?: 250f).coerceAtLeast(50f)
            val maxF = 10f

            val massPath = Path()
            val flowPath = Path()
            val padX = 28f
            val padY = 32f
            val innerW = chartRect.width() - padX * 2f
            val innerH = chartRect.height() - padY * 2f

            points.forEachIndexed { idx, p ->
                val x = chartRect.left + padX + ((p.timestampMs / maxT).coerceIn(0f, 1f) * innerW)
                val yM = chartRect.bottom - padY - ((p.weightGrams / maxW).coerceIn(0f, 1f) * innerH)
                val yF = chartRect.bottom - padY - ((p.flowRateGs / maxF).coerceIn(0f, 1f) * innerH)
                if (idx == 0) {
                    massPath.moveTo(x, yM)
                    flowPath.moveTo(x, yF)
                } else {
                    massPath.lineTo(x, yM)
                    flowPath.lineTo(x, yF)
                }
            }

            canvas.drawPath(
                massPath,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = cyan
                    strokeWidth = 6f
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                },
            )
            canvas.drawPath(
                flowPath,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = amber
                    strokeWidth = 4.5f
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                },
            )
        }

        val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 24f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        legendPaint.color = cyan
        canvas.drawText("MASS (g)", 92f, 822f, legendPaint)
        legendPaint.color = amber
        canvas.drawText(String.format(Locale.US, "FLOW (PEAK %.1f g/s)", session.peakFlowGs), 280f, 822f, legendPaint)

        // Metrics block
        val statLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textMuted
            textSize = 24f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val statValuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textPrimary
            textSize = 44f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText("RATING", 92f, 905f, statLabelPaint)
        canvas.drawText(String.format(Locale.US, "%.1f / 5.0", session.overallRating), 92f, 958f, statValuePaint)

        canvas.drawText("TEMP", 430f, 905f, statLabelPaint)
        canvas.drawText(
            session.waterTempCelsius?.let { String.format(Locale.US, "%.1f C", it) } ?: "--",
            430f,
            958f,
            statValuePaint,
        )

        canvas.drawText("GRINDER", 720f, 905f, statLabelPaint)
        canvas.drawText(
            session.grinderClicks?.let { String.format(Locale.US, "%.1f clk", it) } ?: "--",
            720f,
            958f,
            statValuePaint,
        )

        // Tasting summary
        val tags = BaristaFlavorCodec.decodeTagsJson(session.flavorTagsJson)
        if (tags.isNotEmpty()) {
            val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = amber
                textSize = 28f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            canvas.drawText(tags.joinToString(" | ").take(54), 92f, 1050f, tagPaint)
        }

        if (session.tastingNotes.isNotBlank()) {
            val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textPrimary
                textSize = 28f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            canvas.drawText(session.tastingNotes.take(64), 92f, 1110f, notePaint)
        }

        val scaLine = String.format(
            Locale.US,
            "ACD %.1f   SWT %.1f   BDY %.1f   BIT %.1f   CLR %.1f",
            session.ratingAcidity,
            session.ratingSweetness,
            session.ratingBody,
            session.ratingBitterness,
            session.ratingClarity,
        )
        canvas.drawText(scaLine, 92f, 1210f, subPaint)

        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textMuted
            textSize = 22f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        canvas.drawText("ScaleMind AI · Samsara HomeLab", 92f, 1265f, footerPaint)

        return bitmap
    }
}
