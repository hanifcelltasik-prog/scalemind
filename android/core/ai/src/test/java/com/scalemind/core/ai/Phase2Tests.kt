package com.scalemind.core.ai

import com.scalemind.core.ai.backend.OfflineCommandBackend
import com.scalemind.core.ai.offline.OfflineIntentTrainer
import com.scalemind.core.ai.offline.PredictionDecision
import com.scalemind.core.ai.offline.TrainingExample
import com.scalemind.core.ai.recipe.NoteRecipeParser
import com.scalemind.core.ai.recipe.RecipeRunnerEngine
import com.scalemind.core.ai.recipe.RecipeSessionStatus
import com.scalemind.core.ai.recipe.RecipeStepAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase2Tests {

    @Test
    fun noteRecipeParserExtractsStepsScalingAndJsonRoundTrip() {
        val body = """
            1. Taruh server & filter, tare
            2. Tuang 15g kopi
            3. Bloom 45g air 92°C, tunggu 35 detik
            4. Tuang air hingga 150g (6 g/s)
            5. Diamkan 2 menit
        """.trimIndent()

        val steps = NoteRecipeParser.parseFromNote("V60 Gayo 1:15", body)
        assertEquals(5, steps.size)
        assertEquals(RecipeStepAction.TARE, steps[0].action)
        assertEquals(RecipeStepAction.ADD_WEIGHT, steps[1].action)
        assertEquals(15f, steps[1].targetWeightG!!, 0.01f)
        assertEquals(92f, steps[2].targetTempC!!, 0.01f)
        assertEquals(35, steps[2].durationSec)
        assertEquals(RecipeStepAction.POUR_TO_TOTAL, steps[3].action)
        assertEquals(150f, steps[3].targetWeightG!!, 0.01f)
        assertEquals(6f, steps[3].targetFlowGs!!, 0.01f)
        assertEquals(RecipeStepAction.WAIT_TIMER, steps[4].action)
        assertEquals(120, steps[4].durationSec)

        // Scaling 2x
        val scaled = steps[1].scaled(2.0f)
        assertEquals(30f, scaled.targetWeightG!!, 0.01f)

        // JSON round-trip
        val json = NoteRecipeParser.stepsToJson(steps)
        val restored = NoteRecipeParser.stepsFromJson(json)
        assertEquals(steps.size, restored.size)
        assertEquals(steps[3].action, restored[3].action)
        assertEquals(steps[3].targetWeightG!!, restored[3].targetWeightG!!, 0.01f)
    }

    @Test
    fun recipeRunnerEvaluatesWeightFlowTempTimerPauseAndNoteAppendix() {
        val body = """
            1. Tuang 15g kopi
            2. Tunggu 10 detik
            3. Tuang air hingga 100g (5 g/s) 92°C
        """.trimIndent()
        val steps = NoteRecipeParser.parseFromNote("V60 Test", body)
        val runner = RecipeRunnerEngine()
        runner.start("V60 Test", steps, noteId = 7L, currentWeightG = 0f, nowMs = 1000L, isId = true)

        // Step 1: 10g -> not met yet
        val st1a = runner.evaluateLive(10f, 25f, 1.0f, nowMs = 2000L)
        assertFalse(st1a.targetMet)
        assertTrue(st1a.feedbackText.contains("Kurang"))

        // Step 1: 15g -> target met!
        val st1b = runner.evaluateLive(15f, 25f, 0.1f, nowMs = 3000L, autoAdvance = true)
        assertTrue(st1b.targetMet)

        // Move to Step 2: WAIT_TIMER (10s)
        runner.nextStep(nowMs = 4000L)
        assertEquals(1, runner.state.value.currentStepIndex)
        runner.pauseOrResume(nowMs = 7000L) // paused after 3s
        assertEquals(RecipeSessionStatus.PAUSED, runner.state.value.status)
        runner.pauseOrResume(nowMs = 12000L) // resumed after 5s pause -> elapsed must stay ~3s
        val timerMid = runner.evaluateLive(15f, 92f, 0f, nowMs = 12500L)
        assertFalse(timerMid.targetMet)
        val timerDone = runner.evaluateLive(15f, 92f, 0f, nowMs = 20000L)
        assertTrue(timerDone.targetMet)

        // Move to Step 3: POUR_TO_TOTAL with flow & temp feedback
        runner.nextStep(nowMs = 21000L)
        val fastCold = runner.evaluateLive(50f, 85f, 9.0f, nowMs = 22000L)
        assertTrue(fastCold.feedbackText.contains("Terlalu cepat"))
        assertTrue(fastCold.feedbackText.contains("85.0°C"))

        // Complete recipe & verify note update appendix
        val done = runner.nextStep(nowMs = 25000L)
        assertEquals(RecipeSessionStatus.COMPLETED, done.status)
        val appendix = runner.buildNoteUpdateAppendix(isId = true)
        assertTrue(appendix.contains("Hasil Aktual"))
        assertTrue(appendix.contains("15.0g"))
    }

    @Test
    fun offlineIntentTrainerLearnsIncrementallyHandlesTyposAndEnforcesSafety() {
        val trainer = OfflineIntentTrainer(executeThreshold = 0.60f, disambiguateThreshold = 0.25f)
        val seeds = listOf(
            TrainingExample("nol in timbangan", "scale_tare", "id"),
            TrainingExample("buang berat mangkok", "scale_tare", "id"),
            TrainingExample("reset angka ke nol", "scale_tare", "id"),
            TrainingExample("cek bobot sekarang", "scale_get_status", "id"),
            TrainingExample("baca hasil timbang", "scale_get_status", "id"),
            TrainingExample("berapa derajat sekarang", "maker_get_thermal_risk", "id"),
            TrainingExample("airnya panas gak", "maker_get_thermal_risk", "id"),
            TrainingExample("totalnya jadi berapa", "price_calculate_live", "id"),
            TrainingExample("hitung duitnya", "price_calculate_live", "id"),
        )
        trainer.loadSeedAndUser(seeds, emptyList())
        assertTrue(trainer.getStats().seedCount == 9)
        assertTrue(trainer.getStats().totalClasses == 4)

        // Typo resilience via char 3-grams
        val typoPred = trainer.predict("trare timbngan")
        assertNotNull(typoPred)
        assertEquals("scale_tare", typoPred!!.topIntent)

        // Incremental learning from user phrasing
        val taught = trainer.addUserExample(TrainingExample("sapu piring kosong", "scale_tare", "id", "USER_CORRECTION"))
        assertTrue(taught)
        val learnedPred = trainer.predict("sapu piring kosong")
        assertNotNull(learnedPred)
        assertEquals("scale_tare", learnedPred!!.topIntent)
        assertEquals(PredictionDecision.EXECUTE, learnedPred.decision)

        // Hard safety gate: refuse to train OR predict blocked calibration/OTA/reset commands
        assertFalse(trainer.addUserExample(TrainingExample("kalibrasi sekarang", "scale_tare", "id")))
        assertFalse(trainer.addUserExample(TrainingExample("anything", "factory_reset", "id")))
        assertNull(trainer.predict("kalibrasi nol"))
        assertNull(trainer.predict("ota_begin"))

        // JSON export/import round-trip
        val exported = trainer.exportUserExamplesJson()
        assertTrue(exported.contains("sapu piring kosong"))
        trainer.resetToSeedOnly()
        assertEquals(0, trainer.getStats().userCount)
        val reimported = trainer.importExamplesJson(exported)
        assertEquals(1, reimported.size)
        assertEquals(1, trainer.getStats().userCount)
    }

    @Test
    fun offlineCommandBackendRoutesRecipeCommandsCleanly() {
        assertEquals("recipe_start_from_note", OfflineCommandBackend.parseIntent("mulai resep V60 Gayo", "id")?.toolName)
        assertEquals("recipe_control", OfflineCommandBackend.parseIntent("langkah berikutnya", "id")?.toolName)
        assertEquals("recipe_control", OfflineCommandBackend.parseIntent("skala 2x", "id")?.toolName)
        assertEquals("recipe_get_progress", OfflineCommandBackend.parseIntent("progres resep", "id")?.toolName)
    }
}
