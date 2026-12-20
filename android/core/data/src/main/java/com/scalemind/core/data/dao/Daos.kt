package com.scalemind.core.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.scalemind.core.data.entity.AgentMemoryEntity
import com.scalemind.core.data.entity.AgentMessageEntity
import com.scalemind.core.data.entity.AgentNoteEntity
import com.scalemind.core.data.entity.MeasurementLogEntity
import com.scalemind.core.data.entity.PresetSkillEntity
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
