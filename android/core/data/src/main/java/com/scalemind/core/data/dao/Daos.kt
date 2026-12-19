package com.scalemind.core.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.scalemind.core.data.entity.AgentMessageEntity
import com.scalemind.core.data.entity.MeasurementLogEntity
import com.scalemind.core.data.entity.PresetSkillEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AgentMessageDao {
    @Query("SELECT * FROM agent_messages ORDER BY timestampMs ASC LIMIT :limit")
    fun observeRecent(limit: Int = 100): Flow<List<AgentMessageEntity>>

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
