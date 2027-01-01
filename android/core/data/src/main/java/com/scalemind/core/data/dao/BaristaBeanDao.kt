package com.scalemind.core.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.scalemind.core.data.entity.BaristaBeanEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BaristaBeanDao {
    @Query("SELECT * FROM barista_beans ORDER BY updatedAtMs DESC")
    fun observeAll(): Flow<List<BaristaBeanEntity>>

    @Query("SELECT * FROM barista_beans ORDER BY updatedAtMs DESC")
    suspend fun getAll(): List<BaristaBeanEntity>

    @Query("SELECT * FROM barista_beans WHERE id = :beanId LIMIT 1")
    suspend fun getById(beanId: String): BaristaBeanEntity?

    @Query("SELECT * FROM barista_beans WHERE name LIKE '%' || :query || '%' OR origin LIKE '%' || :query || '%' ORDER BY updatedAtMs DESC")
    suspend fun search(query: String): List<BaristaBeanEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(bean: BaristaBeanEntity)

    @Query(
        "UPDATE barista_beans SET remainingWeightG = CASE " +
            "WHEN remainingWeightG - :usedGrams < 0 THEN 0 " +
            "ELSE remainingWeightG - :usedGrams END, " +
            "updatedAtMs = :updatedAtMs WHERE id = :beanId",
    )
    suspend fun deductWeight(beanId: String, usedGrams: Float, updatedAtMs: Long): Int

    @Query("DELETE FROM barista_beans WHERE id = :beanId")
    suspend fun deleteById(beanId: String): Int
}
