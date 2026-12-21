package com.scalemind.core.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.scalemind.core.data.entity.AgentMemoryEntity
import com.scalemind.core.data.entity.AgentMessageEntity
import com.scalemind.core.data.entity.AgentNoteEntity
import com.scalemind.core.data.entity.ContainerProfileEntity
import com.scalemind.core.data.entity.ItemPriceEntity
import com.scalemind.core.data.entity.MeasurementLogEntity
import com.scalemind.core.data.entity.OfflineTrainingExampleEntity
import com.scalemind.core.data.entity.PresetSkillEntity
import com.scalemind.core.data.entity.RecipeSessionStateEntity
import com.scalemind.core.data.entity.ScalePatternEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AgentMessageDao {
    /**
     * Returns the NEWEST :limit messages ordered chronologically (oldest -> newest).
     */
    @Query("SELECT * FROM (SELECT * FROM agent_messages ORDER BY timestampMs DESC LIMIT :limit) ORDER BY timestampMs ASC")
    fun observeRecent(limit: Int = 100): Flow<List<AgentMessageEntity>>

    @Query("SELECT * FROM (SELECT * FROM agent_messages ORDER BY timestampMs DESC LIMIT :limit) ORDER BY timestampMs ASC")
    suspend fun getRecent(limit: Int = 50): List<AgentMessageEntity>

    @Insert
    suspend fun insert(entity: AgentMessageEntity): Long

    @Query("DELETE FROM agent_messages")
    suspend fun clearAll()
}

@Dao
interface MeasurementLogDao {
    @Query("SELECT * FROM measurement_logs ORDER BY loggedAtMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 50): Flow<List<MeasurementLogEntity>>

    @Query("SELECT COUNT(*) FROM measurement_logs")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM measurement_logs")
    suspend fun getCount(): Int

    @Query("SELECT * FROM measurement_logs WHERE category = :category ORDER BY loggedAtMs DESC LIMIT :limit")
    fun observeByCategory(category: String, limit: Int = 150): Flow<List<MeasurementLogEntity>>

    @Query("SELECT COUNT(*) FROM measurement_logs WHERE category = :category")
    fun observeCountByCategory(category: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM measurement_logs WHERE category = :category")
    suspend fun getCountByCategory(category: String): Int

    @Query("SELECT * FROM measurement_logs WHERE category NOT IN ('PRICE', 'GENERAL') ORDER BY loggedAtMs DESC LIMIT :limit")
    fun observeOthers(limit: Int = 150): Flow<List<MeasurementLogEntity>>

    @Query("SELECT COUNT(*) FROM measurement_logs WHERE category NOT IN ('PRICE', 'GENERAL')")
    fun observeOthersCount(): Flow<Int>

    @Query("SELECT * FROM measurement_logs ORDER BY loggedAtMs DESC LIMIT :limit")
    suspend fun getRecent(limit: Int = 10): List<MeasurementLogEntity>

    @Insert
    suspend fun insert(entity: MeasurementLogEntity): Long

    @Query("DELETE FROM measurement_logs WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface PresetSkillDao {
    @Query("SELECT * FROM preset_skills ORDER BY domain ASC, title ASC")
    fun observeAll(): Flow<List<PresetSkillEntity>>

    @Query("SELECT * FROM preset_skills WHERE domain = :domain ORDER BY title ASC")
    suspend fun getByDomain(domain: String): List<PresetSkillEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<PresetSkillEntity>)
}

@Dao
interface AgentMemoryDao {
    @Query("SELECT * FROM agent_memories ORDER BY pinned DESC, confidence DESC, updatedAtMs DESC")
    fun observeAll(): Flow<List<AgentMemoryEntity>>

    @Query("SELECT * FROM agent_memories ORDER BY pinned DESC, confidence DESC, updatedAtMs DESC LIMIT :limit")
    suspend fun getTopForContext(limit: Int = 12): List<AgentMemoryEntity>

    @Query("SELECT * FROM agent_memories WHERE `key` = :key LIMIT 1")
    suspend fun getByKey(key: String): AgentMemoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AgentMemoryEntity): Long

    @Query("UPDATE agent_memories SET pinned = :pinned, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updatePin(id: Long, pinned: Boolean, updatedAtMs: Long)

    @Query("DELETE FROM agent_memories WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM agent_memories WHERE `key` = :key")
    suspend fun deleteByKey(key: String): Int
}

@Dao
interface AgentNoteDao {
    @Query("SELECT * FROM agent_notes ORDER BY pinned DESC, updatedAtMs DESC")
    fun observeAll(): Flow<List<AgentNoteEntity>>

    @Query(
        "SELECT * FROM agent_notes " +
            "WHERE title LIKE '%' || :query || '%' OR body LIKE '%' || :query || '%' OR category LIKE '%' || :query || '%' " +
            "ORDER BY pinned DESC, updatedAtMs DESC LIMIT :limit",
    )
    suspend fun search(query: String, limit: Int = 15): List<AgentNoteEntity>

    @Query("SELECT * FROM agent_notes ORDER BY pinned DESC, updatedAtMs DESC LIMIT :limit")
    suspend fun getPinnedOrRecent(limit: Int = 10): List<AgentNoteEntity>

    @Insert
    suspend fun insert(entity: AgentNoteEntity): Long

    @Query("UPDATE agent_notes SET title = :title, body = :body, category = :category, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun update(id: Long, title: String, body: String, category: String, updatedAtMs: Long)

    @Query(
        "UPDATE agent_notes SET title = :title, body = :body, category = :category, " +
            "weightGrams = :weightGrams, tempCelsius = :tempCelsius, updatedAtMs = :updatedAtMs WHERE id = :id",
    )
    suspend fun updateFull(
        id: Long,
        title: String,
        body: String,
        category: String,
        weightGrams: Float?,
        tempCelsius: Float?,
        updatedAtMs: Long,
    )

    @Query("SELECT * FROM agent_notes WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): AgentNoteEntity?

    @Query("UPDATE agent_notes SET pinned = :pinned, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updatePin(id: Long, pinned: Boolean, updatedAtMs: Long)

    @Query("DELETE FROM agent_notes WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface ScalePatternDao {
    @Query("SELECT * FROM scale_patterns ORDER BY sampleCount DESC, lastSeenMs DESC")
    fun observeAll(): Flow<List<ScalePatternEntity>>

    @Query("SELECT * FROM scale_patterns WHERE sampleCount >= :minSamples ORDER BY sampleCount DESC, lastSeenMs DESC LIMIT :limit")
    suspend fun getTopPatterns(minSamples: Int = 2, limit: Int = 8): List<ScalePatternEntity>

    @Query("SELECT * FROM scale_patterns WHERE patternKey = :patternKey LIMIT 1")
    suspend fun getByKey(patternKey: String): ScalePatternEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ScalePatternEntity): Long

    @Query("DELETE FROM scale_patterns WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface ItemPriceDao {
    @Query("SELECT * FROM item_prices ORDER BY useCount DESC, updatedAtMs DESC")
    fun observeAll(): Flow<List<ItemPriceEntity>>

    @Query("SELECT * FROM item_prices ORDER BY useCount DESC, updatedAtMs DESC")
    suspend fun getAll(): List<ItemPriceEntity>

    @Query("SELECT * FROM item_prices WHERE itemKey = :itemKey LIMIT 1")
    suspend fun getByKey(itemKey: String): ItemPriceEntity?

    @Query(
        "SELECT * FROM item_prices " +
            "WHERE itemKey LIKE '%' || :query || '%' OR displayName LIKE '%' || :query || '%' OR aliasesCsv LIKE '%' || :query || '%' " +
            "ORDER BY useCount DESC, updatedAtMs DESC LIMIT :limit",
    )
    suspend fun search(query: String, limit: Int = 10): List<ItemPriceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ItemPriceEntity): Long

    @Query("UPDATE item_prices SET useCount = useCount + 1, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun incrementUse(id: Long, updatedAtMs: Long)

    @Query(
        "UPDATE item_prices SET itemKey = :itemKey, displayName = :displayName, " +
            "pricePerBaseUnit = :pricePerBaseUnit, baseUnitGrams = :baseUnitGrams, " +
            "baseUnitLabel = :baseUnitLabel, updatedAtMs = :updatedAtMs WHERE id = :id",
    )
    suspend fun updatePrice(
        id: Long,
        itemKey: String,
        displayName: String,
        pricePerBaseUnit: Long,
        baseUnitGrams: Float,
        baseUnitLabel: String,
        updatedAtMs: Long,
    )

    @Query("DELETE FROM item_prices WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM item_prices WHERE itemKey = :itemKey")
    suspend fun deleteByKey(itemKey: String): Int
}

@Dao
interface ContainerProfileDao {
    @Query("SELECT * FROM container_profiles ORDER BY useCount DESC, lastUsedMs DESC")
    fun observeAll(): Flow<List<ContainerProfileEntity>>

    @Query("SELECT * FROM container_profiles ORDER BY useCount DESC, lastUsedMs DESC")
    suspend fun getAll(): List<ContainerProfileEntity>

    @Query("SELECT * FROM container_profiles WHERE containerKey = :containerKey LIMIT 1")
    suspend fun getByKey(containerKey: String): ContainerProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ContainerProfileEntity): Long

    @Query("UPDATE container_profiles SET autoTareEnabled = :enabled WHERE id = :id")
    suspend fun updateAutoTare(id: Long, enabled: Boolean)

    @Query(
        "UPDATE container_profiles SET containerKey = :containerKey, name = :name, " +
            "tareWeightGrams = :tareWeightGrams, toleranceGrams = :toleranceGrams, " +
            "autoTareEnabled = :autoTareEnabled, lastUsedMs = :lastUsedMs WHERE id = :id",
    )
    suspend fun updateProfile(
        id: Long,
        containerKey: String,
        name: String,
        tareWeightGrams: Float,
        toleranceGrams: Float,
        autoTareEnabled: Boolean,
        lastUsedMs: Long,
    )

    @Query("UPDATE container_profiles SET useCount = useCount + 1, lastUsedMs = :lastUsedMs WHERE id = :id")
    suspend fun incrementUse(id: Long, lastUsedMs: Long)

    @Query("DELETE FROM container_profiles WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM container_profiles WHERE containerKey = :containerKey")
    suspend fun deleteByKey(containerKey: String): Int
}

@Dao
interface OfflineTrainingDao {
    @Query("SELECT * FROM offline_training_examples ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<OfflineTrainingExampleEntity>>

    @Query("SELECT * FROM offline_training_examples ORDER BY createdAtMs ASC")
    suspend fun getAll(): List<OfflineTrainingExampleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: OfflineTrainingExampleEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<OfflineTrainingExampleEntity>)

    @Query("DELETE FROM offline_training_examples WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM offline_training_examples")
    suspend fun clearAll()
}

@Dao
interface RecipeSessionDao {
    @Query("SELECT * FROM recipe_sessions WHERE status IN ('RUNNING', 'PAUSED') ORDER BY updatedAtMs DESC LIMIT 1")
    suspend fun getActive(): RecipeSessionStateEntity?

    @Query("SELECT * FROM recipe_sessions ORDER BY updatedAtMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 10): Flow<List<RecipeSessionStateEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: RecipeSessionStateEntity): Long

    @Query("UPDATE recipe_sessions SET currentStepIndex = :stepIdx, scaleFactor = :scaleFactor, status = :status, actualLogJson = :actualLogJson, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updateProgress(
        id: Long,
        stepIdx: Int,
        scaleFactor: Float,
        status: String,
        actualLogJson: String,
        updatedAtMs: Long,
    )

    @Query("DELETE FROM recipe_sessions WHERE id = :id")
    suspend fun deleteById(id: Long)
}
