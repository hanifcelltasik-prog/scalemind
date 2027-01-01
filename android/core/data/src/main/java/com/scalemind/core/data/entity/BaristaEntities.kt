package com.scalemind.core.data.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(tableName = "barista_recipes")
data class BaristaRecipeEntity(
    @PrimaryKey val id: String,
    val title: String,
    val author: String,
    val method: String, // POUR_OVER | ESPRESSO | IMMERSION
    val coffeeWeightGrams: Float,
    val targetWaterGrams: Float,
    val targetRatio: Float,
    val targetTimeSeconds: Int,
    val grinderModel: String? = null,
    val grinderClicks: Float? = null,
    val waterTempCelsius: Float? = null,
    val isFavorite: Boolean = false,
    val isBuiltIn: Boolean = false,
    val createdAtMs: Long,
)

@Entity(
    tableName = "barista_recipe_steps",
    foreignKeys = [
        ForeignKey(
            entity = BaristaRecipeEntity::class,
            parentColumns = ["id"],
            childColumns = ["recipeId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["recipeId"])],
)
data class BaristaRecipeStepEntity(
    @PrimaryKey val id: String,
    val recipeId: String,
    val stepOrder: Int,
    val title: String,
    val targetCumulativeGrams: Float,
    val startTimeSeconds: Int,
    val durationSeconds: Int,
    val instruction: String,
)

data class BaristaRecipeWithSteps(
    @Embedded val recipe: BaristaRecipeEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "recipeId",
    )
    val steps: List<BaristaRecipeStepEntity>,
)

@Entity(
    tableName = "barista_brew_sessions",
    foreignKeys = [
        ForeignKey(
            entity = BaristaRecipeEntity::class,
            parentColumns = ["id"],
            childColumns = ["recipeId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["brewedAtMs"]),
        Index(value = ["recipeId"]),
    ],
)
data class BaristaSessionEntity(
    @PrimaryKey val id: String,
    val recipeId: String? = null,
    val brewMode: String, // MANUAL | POUR_OVER | ESPRESSO
    val beanName: String,
    val beanOrigin: String? = null,
    val beanRoastLevel: String? = null,
    val grinderModel: String? = null,
    val grinderClicks: Float? = null,
    val waterTempCelsius: Float? = null,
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
    val flavorTagsJson: String,
    val tastingNotes: String,
    val brewedAtMs: Long,
)

@Entity(
    tableName = "barista_telemetry_points",
    foreignKeys = [
        ForeignKey(
            entity = BaristaSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["sessionId", "timestampMs"])],
)
data class BaristaTelemetryPointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: String,
    val timestampMs: Long,
    val weightGrams: Float,
    val flowRateGs: Float,
    val temperatureCelsius: Float? = null,
)
