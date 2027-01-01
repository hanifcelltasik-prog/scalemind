package com.scalemind.feature.barista.export

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.Locale

data class BaristaExportMetadata(
    val sessionId: String,
    val brewMode: String,
    val beanName: String,
    val beanRoastLevel: String?,
    val grinderClicks: Float?,
    val waterTempCelsius: Float?,
    val actualCoffeeGrams: Float,
    val actualWaterGrams: Float,
    val durationSeconds: Int,
    val peakFlowGs: Float,
    val finalRatio: Float,
    val overallRating: Float,
    val ratingAcidity: Float,
    val ratingSweetness: Float,
    val ratingBody: Float,
    val ratingBitterness: Float,
    val ratingClarity: Float,
    val flavorTags: List<String>,
    val tastingNotes: String,
    val brewedAtMs: Long,
)

data class BaristaTelemetryDto(
    val timestampMs: Long,
    val weightGrams: Float,
    val flowRateGs: Float,
    val temperatureCelsius: Float?,
)

object BaristaFlavorCodec {
    fun encodeTagsJson(tags: List<String>): String {
        val arr = JSONArray()
        tags.map { it.trim() }.filter { it.isNotEmpty() }.forEach { arr.put(it) }
        return arr.toString()
    }

    fun decodeTagsJson(json: String): List<String> {
        val trimmed = json.trim()
        if (!trimmed.startsWith("[")) return emptyList()
        return runCatching {
            val arr = JSONArray(trimmed)
            buildList {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        }.getOrDefault(emptyList())
    }
}

/**
 * Dependency-free CSV & JSON exporter for Barista brew logs (no ZXing dependency).
 * Protects against Excel formula injection (=, +, -, @, tab, CR) and emits UTF-8 BOM.
 */
object BaristaExportEngine {
    fun sanitizeCsvCell(raw: String): String {
        val trimmed = raw.trimStart()
        val needsGuard = raw.isNotEmpty() && (
            raw[0] == '\t' ||
                raw[0] == '\r' ||
                (trimmed.isNotEmpty() && trimmed[0] in charArrayOf('=', '+', '-', '@'))
            )
        val guarded = if (needsGuard) "'$raw" else raw
        val escaped = guarded.replace("\"", "\"\"")
        return "\"$escaped\""
    }

    fun buildBrewSessionCsv(
        meta: BaristaExportMetadata,
        points: List<BaristaTelemetryDto>,
    ): ByteArray {
        val sb = StringBuilder()
        sb.append('\uFEFF')

        val metaHeaders = listOf(
            "session_id", "brew_mode", "bean_name", "roast_level", "grinder_clicks",
            "water_temp_c", "coffee_g", "water_g", "ratio", "duration_s", "peak_flow_gs",
            "overall_rating", "acidity", "sweetness", "body", "bitterness", "clarity",
            "flavor_tags", "tasting_notes", "brewed_at_iso",
        )
        val metaRow = listOf(
            meta.sessionId,
            meta.brewMode,
            meta.beanName,
            meta.beanRoastLevel.orEmpty(),
            meta.grinderClicks?.let { String.format(Locale.US, "%.1f", it) }.orEmpty(),
            meta.waterTempCelsius?.let { String.format(Locale.US, "%.1f", it) }.orEmpty(),
            String.format(Locale.US, "%.1f", meta.actualCoffeeGrams),
            String.format(Locale.US, "%.1f", meta.actualWaterGrams),
            String.format(Locale.US, "%.2f", meta.finalRatio),
            meta.durationSeconds.toString(),
            String.format(Locale.US, "%.2f", meta.peakFlowGs),
            String.format(Locale.US, "%.1f", meta.overallRating),
            String.format(Locale.US, "%.1f", meta.ratingAcidity),
            String.format(Locale.US, "%.1f", meta.ratingSweetness),
            String.format(Locale.US, "%.1f", meta.ratingBody),
            String.format(Locale.US, "%.1f", meta.ratingBitterness),
            String.format(Locale.US, "%.1f", meta.ratingClarity),
            meta.flavorTags.joinToString("; "),
            meta.tastingNotes,
            Instant.ofEpochMilli(meta.brewedAtMs).toString(),
        )
        sb.append(metaHeaders.joinToString(",") { sanitizeCsvCell(it) }).append("\r\n")
        sb.append(metaRow.joinToString(",") { sanitizeCsvCell(it) }).append("\r\n")
        sb.append("\r\n")

        val pointHeaders = listOf("timestamp_ms", "weight_g", "flow_gs", "temp_c")
        sb.append(pointHeaders.joinToString(",") { sanitizeCsvCell(it) }).append("\r\n")
        for (p in points) {
            val row = listOf(
                p.timestampMs.toString(),
                String.format(Locale.US, "%.2f", p.weightGrams),
                String.format(Locale.US, "%.2f", p.flowRateGs),
                p.temperatureCelsius?.let { String.format(Locale.US, "%.1f", it) }.orEmpty(),
            )
            sb.append(row.joinToString(",") { sanitizeCsvCell(it) }).append("\r\n")
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    fun buildBrewSessionJson(
        meta: BaristaExportMetadata,
        points: List<BaristaTelemetryDto>,
    ): String {
        val root = JSONObject()
            .put("schema", "scalemind.barista.v1")
            .put("session_id", meta.sessionId)
            .put("brew_mode", meta.brewMode)
            .put("bean_name", meta.beanName)
            .put("roast_level", meta.beanRoastLevel ?: JSONObject.NULL)
            .put("grinder_clicks", meta.grinderClicks?.toDouble() ?: JSONObject.NULL)
            .put("water_temp_c", meta.waterTempCelsius?.toDouble() ?: JSONObject.NULL)
            .put("actual_coffee_g", meta.actualCoffeeGrams.toDouble())
            .put("actual_water_g", meta.actualWaterGrams.toDouble())
            .put("final_ratio", meta.finalRatio.toDouble())
            .put("duration_s", meta.durationSeconds)
            .put("peak_flow_gs", meta.peakFlowGs.toDouble())
            .put("brewed_at_ms", meta.brewedAtMs)
            .put("brewed_at_iso", Instant.ofEpochMilli(meta.brewedAtMs).toString())

        val sensory = JSONObject()
            .put("overall", meta.overallRating.toDouble())
            .put("acidity", meta.ratingAcidity.toDouble())
            .put("sweetness", meta.ratingSweetness.toDouble())
            .put("body", meta.ratingBody.toDouble())
            .put("bitterness", meta.ratingBitterness.toDouble())
            .put("clarity", meta.ratingClarity.toDouble())
            .put("tags", JSONArray(meta.flavorTags))
            .put("notes", meta.tastingNotes)
        root.put("sensory", sensory)

        val arr = JSONArray()
        for (p in points) {
            arr.put(
                JSONObject()
                    .put("t_ms", p.timestampMs)
                    .put("w_g", p.weightGrams.toDouble())
                    .put("f_gs", p.flowRateGs.toDouble())
                    .put("temp_c", p.temperatureCelsius?.toDouble() ?: JSONObject.NULL),
            )
        }
        root.put("telemetry", arr)
        return root.toString(2)
    }
}
