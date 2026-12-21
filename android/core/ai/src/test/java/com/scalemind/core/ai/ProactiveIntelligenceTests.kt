package com.scalemind.core.ai

import com.scalemind.core.ai.backend.OfflineCommandBackend
import com.scalemind.core.ai.memory.AgentContextBuilder
import com.scalemind.core.ai.proactive.ActiveRecipeHook
import com.scalemind.core.ai.proactive.AutoTareMode
import com.scalemind.core.ai.proactive.ContainerAndPriceMatcher
import com.scalemind.core.ai.proactive.ContainerProfileInfo
import com.scalemind.core.ai.proactive.ItemPriceInfo
import com.scalemind.core.ai.proactive.ProactiveEvent
import com.scalemind.core.ai.proactive.ScaleProactiveEngine
import com.scalemind.core.ai.proactive.ThermalLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveIntelligenceTests {

    @Test
    fun priceParserHandlesIndonesianAndEnglishUnitsCorrectly() {
        val apple = ContainerAndPriceMatcher.parsePriceCommand("ingat harga apel Rp 38.000 per kg")
        assertNotNull(apple)
        assertEquals("Apel", apple!!.displayName)
        assertEquals(38_000L, apple.pricePerBaseUnit)
        assertEquals(1000f, apple.baseUnitGrams, 0.01f)
        assertEquals("kg", apple.baseUnitLabel)

        val mango = ContainerAndPriceMatcher.parsePriceCommand("simpan harga mangga 25rb/kg")
        assertNotNull(mango)
        assertEquals(25_000L, mango!!.pricePerBaseUnit)

        // Indonesian "ons" MUST map to 100 g, distinct from imperial "oz" (28.3495 g)
        val chiliOns = ContainerAndPriceMatcher.parsePriceCommand("ganti harga cabai jadi 12 ribu per ons")
        assertNotNull(chiliOns)
        assertEquals(12_000L, chiliOns!!.pricePerBaseUnit)
        assertEquals(100f, chiliOns.baseUnitGrams, 0.01f)
        assertEquals("ons", chiliOns.baseUnitLabel)

        val spiceOz = ContainerAndPriceMatcher.parsePriceCommand("save price saffron 50000/oz")
        assertNotNull(spiceOz)
        assertEquals(ContainerAndPriceMatcher.GRAMS_PER_OZ_IMPERIAL, spiceOz!!.baseUnitGrams, 0.01f)
        assertEquals("oz", spiceOz.baseUnitLabel)
    }

    @Test
    fun containerParserHandlesSaveListAndDelete() {
        val save = ContainerAndPriceMatcher.parseContainerCommand("simpan wadah ini sebagai mangkok putih")
        assertNotNull(save)
        assertEquals("SAVE", save!!.action)
        assertEquals("mangkok_putih", save.containerKey)

        val list = ContainerAndPriceMatcher.parseContainerCommand("daftar wadah")
        assertNotNull(list)
        assertEquals("LIST", list!!.action)

        val del = ContainerAndPriceMatcher.parseContainerCommand("hapus wadah mangkok putih")
        assertNotNull(del)
        assertEquals("DELETE", del!!.action)
        assertEquals("mangkok_putih", del.containerKey)
    }

    @Test
    fun priceEstimationAndCandidateRankingPrioritizeHintAndDetectStale() {
        val now = 100L * ContainerAndPriceMatcher.MILLIS_PER_DAY
        val apple = ItemPriceInfo(
            id = 1,
            itemKey = "apel",
            displayName = "Apel",
            pricePerBaseUnit = 38_000L,
            baseUnitGrams = 1000f,
            baseUnitLabel = "kg",
            typicalUnitWeightG = 420f,
            useCount = 2,
            updatedAtMs = now - (40L * ContainerAndPriceMatcher.MILLIS_PER_DAY),
        )
        val grape = ItemPriceInfo(
            id = 2,
            itemKey = "anggur",
            displayName = "Anggur",
            pricePerBaseUnit = 60_000L,
            baseUnitGrams = 1000f,
            baseUnitLabel = "kg",
            useCount = 10,
            updatedAtMs = now,
        )

        val est = ContainerAndPriceMatcher.estimatePrice(425f, apple, nowMs = now)
        assertEquals(16_150L, est.estimatedTotal)
        assertTrue(est.isStale)
        assertEquals(40, est.ageDays)
        assertEquals("Rp 16.150", ContainerAndPriceMatcher.formatCurrency(est.estimatedTotal, "IDR"))

        val rankedByWeight = ContainerAndPriceMatcher.rankPriceCandidates(425f, listOf(grape, apple), nowMs = now)
        assertEquals("apel", rankedByWeight.first().item.itemKey)
        assertEquals("WEIGHT_MATCH", rankedByWeight.first().confidenceReason)

        val rankedByHint = ContainerAndPriceMatcher.rankPriceCandidates(
            425f,
            listOf(grape, apple),
            activeItemHint = "anggur",
            nowMs = now,
        )
        assertEquals("anggur", rankedByHint.first().item.itemKey)
        assertEquals("SESSION_HINT", rankedByHint.first().confidenceReason)
    }

    @Test
    fun proactiveEngineDetectsContainerRespectsAntiLoopAndDetectsRemoval() {
        val engine = ScaleProactiveEngine(settleDebounceMs = 500L, removeDebounceMs = 500L, placedCooldownMs = 1000L)
        val bowl = ContainerProfileInfo(
            id = 1,
            containerKey = "mangkok_putih",
            name = "Mangkok Putih",
            tareWeightGrams = 320f,
            toleranceGrams = 4.8f,
            autoTareEnabled = true,
        )
        engine.containers = listOf(bowl)
        engine.autoTareMode = AutoTareMode.CONFIRM // Default safe 1-tap

        // Place bowl at t=1000, wait stability >= 500ms
        assertTrue(engine.onFrame(320.5f, 25f, true, 0f, 60f, 1000L).isEmpty())
        val detected = engine.onFrame(320.6f, 25f, true, 0f, 60f, 1600L)
        assertEquals(1, detected.size)
        val ev = detected.first() as ProactiveEvent.ContainerDetected
        assertEquals("Mangkok Putih", ev.matched?.name)
        assertFalse(ev.shouldAutoTare) // CONFIRM mode must not auto-tare!

        // Apply container lock & simulate TARE to 0 g -> must NOT re-trigger
        engine.onContainerApplied(bowl, 320.6f)
        assertTrue(engine.onFrame(0.0f, 25f, true, 0f, 60f, 2000L).isEmpty())

        // Put apple inside bowl (net 425g) -> triggers ObjectPlaced, NOT ContainerDetected
        engine.itemPrices = listOf(
            ItemPriceInfo(id = 1, itemKey = "apel", displayName = "Apel", pricePerBaseUnit = 38_000L, baseUnitGrams = 1000f, baseUnitLabel = "kg"),
        )
        engine.onFrame(425f, 25f, true, 0f, 60f, 3000L)
        val itemEv = engine.onFrame(425f, 25f, true, 0f, 60f, 3600L)
        assertEquals(1, itemEv.size)
        assertTrue(itemEv.first() is ProactiveEvent.ObjectPlaced)
        assertEquals("Mangkok Putih", (itemEv.first() as ProactiveEvent.ObjectPlaced).containerContext?.name)

        // Lift bowl + apple off scale -> negative gross reading clears container lock
        assertTrue(engine.onFrame(-320.6f, 25f, true, 0f, 60f, 5000L).isEmpty())
        val removed = engine.onFrame(-320.6f, 25f, true, 0f, 60f, 5600L)
        assertEquals(1, removed.size)
        val remEv = removed.first() as ProactiveEvent.ObjectRemoved
        assertTrue(remEv.containerRemoved)
        assertNull(engine.activeContainer)
    }

    @Test
    fun proactiveEngineAutoTaresOnlyWhenUniqueAndOptedIn() {
        val engine = ScaleProactiveEngine(settleDebounceMs = 300L)
        val bowlA = ContainerProfileInfo(id = 1, containerKey = "gelas_a", name = "Gelas A", tareWeightGrams = 210f, toleranceGrams = 3.2f, autoTareEnabled = true)
        val bowlB = ContainerProfileInfo(id = 2, containerKey = "gelas_b", name = "Gelas B", tareWeightGrams = 212f, toleranceGrams = 3.2f, autoTareEnabled = true)
        engine.autoTareMode = AutoTareMode.AUTO

        // Ambiguous pair -> shouldAutoTare MUST be false!
        engine.containers = listOf(bowlA, bowlB)
        engine.onFrame(211f, 25f, true, 0f, 60f, 1000L)
        val amb = engine.onFrame(211f, 25f, true, 0f, 60f, 1400L).first() as ProactiveEvent.ContainerDetected
        assertNull(amb.matched)
        assertEquals(2, amb.candidates.size)
        assertFalse(amb.shouldAutoTare)

        // Unique opted-in container -> shouldAutoTare true!
        engine.reset()
        engine.containers = listOf(bowlA)
        engine.onFrame(210.2f, 25f, true, 0f, 60f, 8000L)
        val uniq = engine.onFrame(210.2f, 25f, true, 0f, 60f, 8400L).first() as ProactiveEvent.ContainerDetected
        assertEquals("Gelas A", uniq.matched?.name)
        assertTrue(uniq.shouldAutoTare)
    }

    @Test
    fun proactiveEngineLearnsRepeatedUnknownManualTaresAtThreeSamples() {
        val engine = ScaleProactiveEngine()
        assertNull(engine.onManualTare(185.0f))
        assertNull(engine.onManualTare(186.2f))
        val suggestion = engine.onManualTare(184.5f)
        assertNotNull(suggestion)
        assertEquals(3, suggestion!!.tareCount)
        assertEquals(185.2f, suggestion.approxWeightGrams, 1.0f)
        // Should not re-suggest the same bucket immediately
        assertNull(engine.onManualTare(185.1f))
    }

    @Test
    fun proactiveEngineDetectsThermalRapidRiseAndCriticalAndSupportsRecipeHook() {
        val engine = ScaleProactiveEngine(settleDebounceMs = 200L)
        engine.recipeHook = object : ActiveRecipeHook {
            override fun isRecipeActive(): Boolean = true
            override fun onSettledWeight(netWeightGrams: Float, tempCelsius: Float?, flowRateGs: Float, timestampMs: Long) =
                ProactiveEvent.RecipeHint(title = "Bloom", body = "Reached ${netWeightGrams}g")
        }

        // First frame seeds temp=40°C
        assertTrue(engine.onFrame(15f, 40f, true, 0f, 60f, 1000L).isEmpty())
        // 1s later: 42°C (+2°C/s rapid rise) + settled recipe hint!
        val evs = engine.onFrame(15f, 42f, true, 2f, 60f, 2000L)
        assertTrue(evs.any { it is ProactiveEvent.ThermalChange && it.level == ThermalLevel.RAPID_RISE })
        assertTrue(evs.any { it is ProactiveEvent.RecipeHint && it.title == "Bloom" })

        // Critical threshold still fires cleanly
        val crit = engine.onFrame(15f, 62f, true, 0f, 60f, 2500L)
        assertTrue(crit.any { it is ProactiveEvent.ThermalChange && it.level == ThermalLevel.CRITICAL })
    }

    @Test
    fun offlineCommandBackendRoutesPriceContainerAndSafetyDenyListFirst() {
        val p = OfflineCommandBackend.parseIntent("ingat harga apel 38rb/kg", "id")
        assertEquals("price_save", p?.toolName)

        val calc = OfflineCommandBackend.parseIntent("berapa harga apel ini", "id")
        assertEquals("price_calculate_live", calc?.toolName)

        val cnt = OfflineCommandBackend.parseIntent("simpan wadah ini sebagai gelas ukur", "id")
        assertEquals("container_save_current", cnt?.toolName)

        val blocked = OfflineCommandBackend.parseIntent("kalibrasi harga apel 38rb/kg", "id")
        assertEquals("blocked", blocked?.toolName)
        assertNotNull(blocked?.blockedReason)

        // Phase 2 pluggable fallback hook works when deterministic parser returns null
        val ctx = AgentContextBuilder.buildPromptBlock(
            languageTag = "id",
            memories = emptyList(),
            patterns = emptyList(),
            notes = emptyList(),
            recentMessages = emptyList(),
            activeContainer = ContainerProfileInfo(containerKey = "bowl", name = "Mangkok", tareWeightGrams = 320f),
            topPrices = listOf(ItemPriceInfo(itemKey = "apel", displayName = "Apel", pricePerBaseUnit = 38000, baseUnitLabel = "kg")),
            activeRecipeSummary = "V60 step 2/5",
        )
        assertTrue(ctx.contains("[WADAH AKTIF]"))
        assertTrue(ctx.contains("[HARGA BARANG]"))
        assertTrue(ctx.contains("[RESEP AKTIF]"))
    }

    @Test
    fun chatPriceExtractorAndOfflineLastReplyCommandsWorkEndToEnd() {
        val chatReply = """
            Berikut perkiraan harga bahan hari ini:
            - Apel Fuji: Rp 45.000/kg
            - Bawang Merah = 4.500 per ons
            - Gula Pasir — 17rb/kg
            Catatan: seduh 15g kopi dengan 250ml air.
        """.trimIndent()

        val extracted = ContainerAndPriceMatcher.extractPriceEntriesFromText(chatReply)
        assertEquals(3, extracted.size)
        assertEquals("Apel Fuji", extracted[0].displayName)
        assertEquals(45000L, extracted[0].pricePerBaseUnit)
        assertEquals("kg", extracted[0].baseUnitLabel)
        assertEquals("Bawang Merah", extracted[1].displayName)
        assertEquals(4500L, extracted[1].pricePerBaseUnit)
        assertEquals("ons", extracted[1].baseUnitLabel)
        assertEquals(100f, extracted[1].baseUnitGrams)
        assertEquals("Gula Pasir", extracted[2].displayName)
        assertEquals(17000L, extracted[2].pricePerBaseUnit)

        val savePricesCmd = OfflineCommandBackend.parseIntent(
            input = "masukkan harga tadi ke list harga niaga",
            lang = "id",
            lastAssistantText = chatReply,
        )
        assertEquals("price_save_batch", savePricesCmd?.toolName)

        val saveNoteCmd = OfflineCommandBackend.parseIntent(
            input = "tulis hasil tadi ke catatan",
            lang = "id",
            lastAssistantText = chatReply,
        )
        assertEquals("note_save", saveNoteCmd?.toolName)
        assertTrue(saveNoteCmd!!.argsJson.contains("Apel Fuji"))
    }
}
