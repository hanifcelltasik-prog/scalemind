package com.scalemind.core.ai

import com.scalemind.core.ai.audio.OfflineSpeechNormalizer
import com.scalemind.core.ai.audio.OfflineTtsVoiceSelector
import com.scalemind.core.ai.audio.OfflineVoiceOption
import com.scalemind.core.ai.backend.OfflineCommandBackend
import com.scalemind.core.ai.contract.AgentEmotion
import com.scalemind.core.ai.offline.OfflineIntentTrainer
import com.scalemind.core.ai.offline.OfflineSlotExtractor
import com.scalemind.core.ai.offline.PredictionDecision
import com.scalemind.core.ai.offline.TrainingExample
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineUpgradeTests {

    @Test
    fun offlineSpeechNormalizerExpandsIndonesianAndEnglishUnitsAndProsody() {
        val idSpoken = OfflineSpeechNormalizer.normalize(
            raw = "**Berat** 125.42 g, suhu 92.5 °C, harga Rp 45.000/kg, rasio 1:15, laju 4.2 g/s.",
            isIndonesian = true,
        )
        assertFalse(idSpoken.contains("**"))
        assertTrue(idSpoken.contains("125 koma 4 gram"))
        assertTrue(idSpoken.contains("92 koma 5 derajat celsius"))
        assertTrue(idSpoken.contains("45 ribu rupiah per kilogram"))
        assertTrue(idSpoken.contains("1 banding 15"))
        assertTrue(idSpoken.contains("4 koma 2 gram per detik"))

        val enSpoken = OfflineSpeechNormalizer.normalize(
            raw = "Current load 15.0 g, temp 88.5 °C, RTT 18 ms.",
            isIndonesian = false,
        )
        assertTrue(enSpoken.contains("15 grams"))
        assertTrue(enSpoken.contains("88.5 degrees celsius"))
        assertTrue(enSpoken.contains("18 milliseconds"))

        val (alertRate, alertPitch) = OfflineSpeechNormalizer.prosodyForEmotion(AgentEmotion.ALERT, 1.0f, 1.0f, true)
        val (neutralRate, neutralPitch) = OfflineSpeechNormalizer.prosodyForEmotion(AgentEmotion.NEUTRAL, 1.0f, 1.0f, true)
        assertTrue(alertRate > neutralRate)
        assertTrue(alertPitch > neutralPitch)

        val (flatRate, flatPitch) = OfflineSpeechNormalizer.prosodyForEmotion(AgentEmotion.ALERT, 1.1f, 0.95f, false)
        assertEquals(1.1f, flatRate, 0.001f)
        assertEquals(0.95f, flatPitch, 0.001f)
    }

    @Test
    fun offlineTtsVoiceSelectorFiltersNetworkVoicesAndRanksQuality() {
        val voices = listOf(
            OfflineVoiceOption("id-net", "Net HQ", "id-ID", quality = 500, latency = 200, isOffline = false),
            OfflineVoiceOption("id-low", "Low", "id-ID", quality = 200, latency = 100, isOffline = true),
            OfflineVoiceOption("id-hq", "High", "id-ID", quality = 400, latency = 150, isOffline = true),
            OfflineVoiceOption("en-hq", "En High", "en-US", quality = 400, latency = 100, isOffline = true),
        )
        val rankedId = OfflineTtsVoiceSelector.rankOfflineCandidates(voices, "id")
        assertEquals(2, rankedId.size)
        assertEquals("id-hq", rankedId[0].name)

        val rankedPref = OfflineTtsVoiceSelector.rankOfflineCandidates(voices, "id", preferredVoiceName = "id-low")
        assertEquals("id-low", rankedPref[0].name)
    }

    @Test
    fun offlineSlotExtractorExtractsStructuredArgsAndProtectsOnsVsOz() {
        val resin = JSONObject(OfflineSlotExtractor.extract("maker_calc_resin_ratio", "rasio epoxy 3 banding 1"))
        assertEquals(3.0, resin.getDouble("ratio_a"), 0.01)
        assertEquals(1.0, resin.getDouble("ratio_b"), 0.01)

        val ons = JSONObject(OfflineSlotExtractor.extract("scale_set_unit", "ganti satuan ke ons"))
        assertFalse(ons.has("unit")) // Indonesian ons (100g) must NOT map to imperial oz (28.35g)

        val oz = JSONObject(OfflineSlotExtractor.extract("scale_set_unit", "ganti satuan ke ounce"))
        assertEquals("oz", oz.getString("unit"))

        val scale = JSONObject(OfflineSlotExtractor.extract("recipe_control", "skala 2x"))
        assertEquals("scale", scale.getString("action"))
        assertEquals(2.0, scale.getDouble("scale_factor"), 0.01)

        val nav = JSONObject(OfflineSlotExtractor.extract("app_navigate", "buka menu niaga"))
        assertEquals("COMMERCE", nav.getString("tab"))

        val timer = JSONObject(OfflineSlotExtractor.extract("scale_timer_control", "jeda timer sebentar"))
        assertEquals("pause", timer.getString("action"))

        val brew = JSONObject(OfflineSlotExtractor.extract("barista_get_brew_metrics", "seduh 18g rasio 1:16"))
        assertEquals(18.0, brew.getDouble("coffee_dose_g"), 0.01)
        assertEquals(16.0, brew.getDouble("ratio"), 0.01)
    }

    @Test
    fun offlineIntentTrainerSupportsSlangCrudDiagnoseAndSafePhrases() {
        val trainer = OfflineIntentTrainer(executeThreshold = 0.58f, disambiguateThreshold = 0.25f)
        val seeds = listOf(
            TrainingExample("nol in timbangan", "scale_tare", "id"),
            TrainingExample("buang berat mangkuk", "scale_tare", "id"),
            TrainingExample("cek bobot skrg", "scale_get_status", "id"),
            TrainingExample("brp beratnya", "scale_get_status", "id"),
            TrainingExample("airnya panas gak", "maker_get_thermal_risk", "id"),
            TrainingExample("cek suhu probe", "maker_get_thermal_risk", "id"),
            TrainingExample("read current weight", "scale_get_status", "en"),
            TrainingExample("is water hot", "maker_get_thermal_risk", "en"),
        )
        trainer.loadSeedAndUser(seeds, emptyList())

        // Slang normalization matches smoothly
        val pred = trainer.predict("airnya udah panas ga", "id")
        assertNotNull(pred)
        assertEquals("maker_get_thermal_risk", pred!!.topIntent)

        // Harmless word containing "flash" is NOT falsely blocked, while real blocked commands stay blocked
        assertFalse(OfflineIntentTrainer.isBlockedPhrase("catat flashcard kopi"))
        assertTrue(OfflineIntentTrainer.isBlockedPhrase("kalibrasi ulang"))
        assertTrue(OfflineIntentTrainer.isBlockedPhrase("factory_reset"))
        assertNull(trainer.predict("kalibrasi nol", "id"))

        // Add, diagnose, then remove user example
        assertTrue(trainer.addUserExample(TrainingExample("sapu flashcard mangkok", "scale_tare", "id", "USER_CORRECTION")))
        val diag = trainer.diagnose("sapu flashcard mangkok", "id")
        assertFalse(diag.blocked)
        assertEquals("scale_tare", diag.prediction?.topIntent)
        assertEquals(PredictionDecision.EXECUTE, diag.prediction?.decision)
        assertEquals(1, trainer.getStats().userCount)

        assertTrue(trainer.removeUserExample("sapu flashcard mangkok", "id"))
        assertEquals(0, trainer.getStats().userCount)

        // Expanded teachable catalog replaces old 7-intent limit
        assertTrue(OfflineIntentTrainer.TEACHABLE_INTENTS.size >= 20)
        assertTrue(OfflineIntentTrainer.TEACHABLE_INTENTS.contains("price_save"))
        assertTrue(OfflineIntentTrainer.TEACHABLE_INTENTS.contains("commerce_cart_add"))
    }

    @Test
    fun offlineCommandBackendHandlesOnsClarificationHelpAndCatatRouting() {
        val onsIntent = OfflineCommandBackend.parseIntent("ganti ke ons", "id")
        assertEquals("blocked", onsIntent?.toolName)
        assertTrue(onsIntent?.blockedReason?.contains("100 gram") == true)

        val helpIntent = OfflineCommandBackend.parseIntent("bantuan", "id")
        assertEquals("help", helpIntent?.toolName)

        val catatResep = OfflineCommandBackend.parseIntent("tolong catat resep kopi v60", "id")
        assertEquals("note_save", catatResep?.toolName)
        assertTrue(catatResep!!.argsJson.contains("BARISTA"))

        assertEquals("app_navigate", OfflineCommandBackend.parseIntent("buka barista", "id")?.toolName)
        assertEquals("barista_set_mode", OfflineCommandBackend.parseIntent("mode espresso", "id")?.toolName)
        assertEquals("barista_get_brew_metrics", OfflineCommandBackend.parseIntent("status seduh", "id")?.toolName)
        assertEquals("barista_list_recipes", OfflineCommandBackend.parseIntent("daftar resep kopi", "id")?.toolName)
        assertEquals("barista_load_recipe", OfflineCommandBackend.parseIntent("muat resep hoffmann", "id")?.toolName)
        assertEquals("barista_brew_control", OfflineCommandBackend.parseIntent("mulai seduh", "id")?.toolName)
    }
}
