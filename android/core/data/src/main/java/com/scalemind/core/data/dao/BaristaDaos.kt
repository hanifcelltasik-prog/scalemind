package com.scalemind.core.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.scalemind.core.data.entity.BaristaRecipeEntity
import com.scalemind.core.data.entity.BaristaRecipeStepEntity
import com.scalemind.core.data.entity.BaristaRecipeWithSteps
import com.scalemind.core.data.entity.BaristaSessionEntity
import com.scalemind.core.data.entity.BaristaTelemetryPointEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BaristaRecipeDao {
    @Transaction
    @Query("SELECT * FROM barista_recipes ORDER BY isFavorite DESC, isBuiltIn DESC, createdAtMs DESC")
    fun observeAllRecipesWithSteps(): Flow<List<BaristaRecipeWithSteps>>

    @Transaction
    @Query("SELECT * FROM barista_recipes ORDER BY isFavorite DESC, isBuiltIn DESC, createdAtMs DESC")
    suspend fun getAllRecipesWithSteps(): List<BaristaRecipeWithSteps>

    @Transaction
    @Query("SELECT * FROM barista_recipes WHERE id = :recipeId")
    suspend fun getRecipeWithSteps(recipeId: String): BaristaRecipeWithSteps?

    @Transaction
    @Query("SELECT * FROM barista_recipes WHERE title LIKE '%' || :query || '%' OR method LIKE '%' || :query || '%' ORDER BY isFavorite DESC, isBuiltIn DESC, createdAtMs DESC")
    suspend fun searchRecipes(query: String): List<BaristaRecipeWithSteps>

    @Query("SELECT COUNT(*) FROM barista_recipes")
    suspend fun countRecipes(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRecipe(recipe: BaristaRecipeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSteps(steps: List<BaristaRecipeStepEntity>)

    @Query("DELETE FROM barista_recipe_steps WHERE recipeId = :recipeId")
    suspend fun deleteStepsForRecipe(recipeId: String)

    @Transaction
    suspend fun saveRecipeWithSteps(recipe: BaristaRecipeEntity, steps: List<BaristaRecipeStepEntity>) {
        upsertRecipe(recipe)
        deleteStepsForRecipe(recipe.id)
        if (steps.isNotEmpty()) {
            upsertSteps(steps)
        }
    }

    @Query("UPDATE barista_recipes SET isFavorite = :favorite WHERE id = :recipeId")
    suspend fun setFavorite(recipeId: String, favorite: Boolean)

    @Query("DELETE FROM barista_recipes WHERE id = :recipeId AND isBuiltIn = 0")
    suspend fun deleteCustomRecipe(recipeId: String): Int
}

@Dao
interface BaristaSessionDao {
    @Query("SELECT * FROM barista_brew_sessions ORDER BY brewedAtMs DESC LIMIT :limit")
    fun observeRecentSessions(limit: Int = 50): Flow<List<BaristaSessionEntity>>

    @Query("SELECT * FROM barista_brew_sessions ORDER BY brewedAtMs DESC LIMIT :limit")
    suspend fun getRecentSessions(limit: Int = 20): List<BaristaSessionEntity>

    @Query("SELECT * FROM barista_brew_sessions ORDER BY brewedAtMs DESC LIMIT 1")
    suspend fun getLatestSession(): BaristaSessionEntity?

    @Query("SELECT * FROM barista_brew_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSessionById(sessionId: String): BaristaSessionEntity?

    @Query("SELECT * FROM barista_telemetry_points WHERE sessionId = :sessionId ORDER BY timestampMs ASC")
    suspend fun getTelemetryForSession(sessionId: String): List<BaristaTelemetryPointEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: BaristaSessionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTelemetryPoints(points: List<BaristaTelemetryPointEntity>)

    @Transaction
    suspend fun saveSessionWithTelemetry(
        session: BaristaSessionEntity,
        points: List<BaristaTelemetryPointEntity>,
    ) {
        insertSession(session)
        if (points.isNotEmpty()) {
            insertTelemetryPoints(points)
        }
    }

    @Query(
        "UPDATE barista_brew_sessions SET overallRating = :overallRating, " +
            "flavorTagsJson = :flavorTagsJson, tastingNotes = :tastingNotes WHERE id = :sessionId",
    )
    suspend fun updateSessionNotesAndRating(
        sessionId: String,
        overallRating: Float,
        flavorTagsJson: String,
        tastingNotes: String,
    ): Int

    @Query("DELETE FROM barista_brew_sessions WHERE id = :sessionId")
    suspend fun deleteSession(sessionId: String): Int
}
