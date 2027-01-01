package com.scalemind.core.data.seed

import com.scalemind.core.data.dao.BaristaRecipeDao
import com.scalemind.core.data.entity.BaristaRecipeEntity
import com.scalemind.core.data.entity.BaristaRecipeStepEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class SeededBaristaRecipeBundle(
    val recipe: BaristaRecipeEntity,
    val steps: List<BaristaRecipeStepEntity>,
)

object BaristaRecipeSeeder {
    private val seedMutex = Mutex()

    @Volatile
    private var seededInProcess = false

    suspend fun ensureSeeded(dao: BaristaRecipeDao) {
        if (seededInProcess) return
        seedMutex.withLock {
            if (seededInProcess) return
            if (dao.countRecipes() == 0) {
                builtInRecipes().forEach { bundle ->
                    dao.saveRecipeWithSteps(bundle.recipe, bundle.steps)
                }
            }
            seededInProcess = true
        }
    }

    fun builtInRecipes(seedTimestampMs: Long = 1_710_523_000_000L): List<SeededBaristaRecipeBundle> = listOf(
        recipe(
            id = "preset-kasuya-4-6",
            title = "Tetsu Kasuya 4:6 V60",
            author = "ScaleMind Presets",
            method = "POUR_OVER",
            coffeeG = 20f,
            waterG = 300f,
            timeSec = 210,
            tempC = 92f,
            favorite = true,
            seedTimestampMs = seedTimestampMs,
            steps = listOf(
                step("preset-kasuya-4-6", 1, "Bloom / Sweetness", 60f, 0, 45, "Pour 60g gently to saturate all grounds"),
                step("preset-kasuya-4-6", 2, "Second Pour (40%)", 120f, 45, 45, "Pour +60g to 120g total for acidity balance"),
                step("preset-kasuya-4-6", 3, "Third Pour", 180f, 90, 45, "Pour +60g to 180g total"),
                step("preset-kasuya-4-6", 4, "Fourth Pour", 240f, 135, 35, "Pour +60g to 240g total"),
                step("preset-kasuya-4-6", 5, "Final Pour & Drawdown", 300f, 170, 40, "Top up to 300g and allow clean drawdown"),
            ),
        ),
        recipe(
            id = "preset-hoffmann-v60",
            title = "James Hoffmann Ultimate V60",
            author = "ScaleMind Presets",
            method = "POUR_OVER",
            coffeeG = 15f,
            waterG = 250f,
            timeSec = 210,
            tempC = 93f,
            favorite = true,
            seedTimestampMs = seedTimestampMs,
            steps = listOf(
                step("preset-hoffmann-v60", 1, "Bloom & Swirl", 45f, 0, 45, "Pour 45g (3x dose) and swirl gently"),
                step("preset-hoffmann-v60", 2, "First Main Pour (60%)", 150f, 45, 30, "Steady spiral pour to 150g by 01:15"),
                step("preset-hoffmann-v60", 3, "Final Pour (100%)", 250f, 75, 30, "Slow spiral pour to 250g by 01:45"),
                step("preset-hoffmann-v60", 4, "Stir & Drawdown", 250f, 105, 105, "Gentle clockwise stir and swirl, finish by 03:30"),
            ),
        ),
        recipe(
            id = "preset-origami",
            title = "Origami Dripper",
            author = "ScaleMind Presets",
            method = "POUR_OVER",
            coffeeG = 16f,
            waterG = 240f,
            timeSec = 150,
            tempC = 92f,
            favorite = false,
            seedTimestampMs = seedTimestampMs,
            steps = listOf(
                step("preset-origami", 1, "Bloom", 40f, 0, 35, "Pour 40g in tight center spiral"),
                step("preset-origami", 2, "Center Pour", 140f, 35, 35, "Pour +100g maintaining steady 4.0 g/s flow"),
                step("preset-origami", 3, "Final Pour & Drawdown", 240f, 70, 80, "Finish to 240g and let drain cleanly"),
            ),
        ),
        recipe(
            id = "preset-kalita-185",
            title = "Kalita Wave 185",
            author = "ScaleMind Presets",
            method = "POUR_OVER",
            coffeeG = 18f,
            waterG = 288f,
            timeSec = 195,
            tempC = 93f,
            favorite = false,
            seedTimestampMs = seedTimestampMs,
            steps = listOf(
                step("preset-kalita-185", 1, "Bloom", 45f, 0, 40, "Saturate flat bed evenly with 45g"),
                step("preset-kalita-185", 2, "Pulse 1", 130f, 40, 35, "Gentle concentric circles to 130g"),
                step("preset-kalita-185", 3, "Pulse 2", 210f, 75, 35, "Maintain water level to 210g"),
                step("preset-kalita-185", 4, "Final Pulse & Drain", 288f, 110, 85, "Reach 288g target (1:16) and drawdown"),
            ),
        ),
        recipe(
            id = "preset-aeropress",
            title = "AeroPress Standard",
            author = "ScaleMind Presets",
            method = "IMMERSION",
            coffeeG = 14f,
            waterG = 210f,
            timeSec = 120,
            tempC = 91f,
            favorite = false,
            seedTimestampMs = seedTimestampMs,
            steps = listOf(
                step("preset-aeropress", 1, "Full Pour", 210f, 0, 20, "Pour 210g water quickly over 14g medium-fine"),
                step("preset-aeropress", 2, "Steep", 210f, 20, 70, "Insert plunger slightly to create vacuum seal"),
                step("preset-aeropress", 3, "Press", 210f, 90, 30, "Swirl and press gently for 30s"),
            ),
        ),
        recipe(
            id = "preset-espresso-1-2",
            title = "Espresso Classic 1:2",
            author = "ScaleMind Presets",
            method = "ESPRESSO",
            coffeeG = 18f,
            waterG = 36f,
            timeSec = 28,
            tempC = 93f,
            favorite = true,
            seedTimestampMs = seedTimestampMs,
            steps = listOf(
                step("preset-espresso-1-2", 1, "Pre-Infusion & First Drip", 4f, 0, 8, "Auto-tare cup; wait for first drip and initial 4g"),
                step("preset-espresso-1-2", 2, "Extraction Window", 36f, 8, 20, "Steady 1.5 g/s syrupy flow to 36g yield"),
            ),
        ),
        recipe(
            id = "preset-espresso-1-25",
            title = "Espresso Modern 1:2.5",
            author = "ScaleMind Presets",
            method = "ESPRESSO",
            coffeeG = 18f,
            waterG = 45f,
            timeSec = 30,
            tempC = 94f,
            favorite = false,
            seedTimestampMs = seedTimestampMs,
            steps = listOf(
                step("preset-espresso-1-25", 1, "Pre-Infusion", 5f, 0, 8, "Saturate light-roast puck until first drips"),
                step("preset-espresso-1-25", 2, "Extended Yield", 45f, 8, 22, "Pull clean bright extraction to 45g"),
            ),
        ),
    )

    private fun recipe(
        id: String,
        title: String,
        author: String,
        method: String,
        coffeeG: Float,
        waterG: Float,
        timeSec: Int,
        tempC: Float,
        favorite: Boolean,
        seedTimestampMs: Long,
        steps: List<BaristaRecipeStepEntity>,
    ) = SeededBaristaRecipeBundle(
        recipe = BaristaRecipeEntity(
            id = id,
            title = title,
            author = author,
            method = method,
            coffeeWeightGrams = coffeeG,
            targetWaterGrams = waterG,
            targetRatio = waterG / coffeeG,
            targetTimeSeconds = timeSec,
            waterTempCelsius = tempC,
            isFavorite = favorite,
            isBuiltIn = true,
            createdAtMs = seedTimestampMs,
        ),
        steps = steps,
    )

    private fun step(
        recipeId: String,
        order: Int,
        title: String,
        targetG: Float,
        startSec: Int,
        durationSec: Int,
        instruction: String,
    ) = BaristaRecipeStepEntity(
        id = "$recipeId-step-$order",
        recipeId = recipeId,
        stepOrder = order,
        title = title,
        targetCumulativeGrams = targetG,
        startTimeSeconds = startSec,
        durationSeconds = durationSec,
        instruction = instruction,
    )
}
