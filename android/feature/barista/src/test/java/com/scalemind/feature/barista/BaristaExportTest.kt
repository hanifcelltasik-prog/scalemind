package com.scalemind.feature.barista

import com.scalemind.feature.barista.export.BaristaExportEngine
import com.scalemind.feature.barista.export.BaristaExportMetadata
import com.scalemind.feature.barista.export.BaristaFlavorCodec
import com.scalemind.feature.barista.export.BaristaTelemetryDto
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BaristaExportTest {

    private val sampleMeta = BaristaExportMetadata(
        sessionId = "abc12345-test",
        brewMode = "POUR_OVER",
        beanName = "=SUM(A1:A2)",
        beanRoastLevel = "Light",
        grinderClicks = 24f,
        waterTempCelsius = 93f,
        actualCoffeeGrams = 15f,
        actualWaterGrams = 225f,
        durationSeconds = 180,
        peakFlowGs = 4.2f,
        finalRatio = 15f,
        overallRating = 4.5f,
        ratingAcidity = 4f,
        ratingSweetness = 4.5f,
        ratingBody = 3f,
        ratingBitterness = 1f,
        ratingClarity = 4.5f,
        flavorTags = listOf("Fruity", "Floral"),
        tastingNotes = "Bright jasmine finish",
        brewedAtMs = 1_710_523_000_000L,
    )

    @Test
    fun `csv guards against formula injection and includes utf8 bom`() {
        val bytes = BaristaExportEngine.buildBrewSessionCsv(
            sampleMeta,
            listOf(BaristaTelemetryDto(1000L, 45f, 3.2f, 93f)),
        )
        assertEquals(0xEF.toByte(), bytes[0])
        assertEquals(0xBB.toByte(), bytes[1])
        assertEquals(0xBF.toByte(), bytes[2])
        val text = String(bytes, Charsets.UTF_8)
        assertTrue("Formula cell must be escaped with leading quote", text.contains("\"'=SUM(A1:A2)\""))
    }

    @Test
    fun `json export parses cleanly with expected schema`() {
        val json = BaristaExportEngine.buildBrewSessionJson(
            sampleMeta.copy(beanName = "Ethiopia Guji"),
            listOf(BaristaTelemetryDto(2000L, 60f, 3.8f, 92.5f)),
        )
        val obj = JSONObject(json)
        assertEquals("scalemind.barista.v1", obj.getString("schema"))
        assertEquals("Ethiopia Guji", obj.getString("bean_name"))
        assertEquals(1, obj.getJSONArray("telemetry").length())
    }

    @Test
    fun `flavor tag codec round trips special characters`() {
        val input = listOf("Citrus \"Bright\"", "Honey", "Cacao\\Nibs")
        val encoded = BaristaFlavorCodec.encodeTagsJson(input)
        val decoded = BaristaFlavorCodec.decodeTagsJson(encoded)
        assertEquals(input, decoded)
    }
}
