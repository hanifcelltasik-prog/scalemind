package com.scalemind.core.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "agent_messages",
    indices = [Index("sessionId"), Index("timestampMs")],
)
data class AgentMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val role: String, // USER | ASSISTANT | TOOL | SYSTEM
    val text: String,
    val emotion: String,
    val timestampMs: Long,
)

@Entity(
    tableName = "measurement_logs",
    indices = [Index("loggedAtMs"), Index("category")],
)
data class MeasurementLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String, // GENERAL | BARISTA | CULINARY | RESIN | COUNTER
    val label: String,
    val weightGrams: Float,
    val tempCelsius: Float?,
    val note: String = "",
    val loggedAtMs: Long,
)

@Entity(tableName = "preset_skills")
data class PresetSkillEntity(
    @PrimaryKey val id: String,
    val domain: String, // BARISTA | CULINARY | RESIN | COUNTER
    val title: String,
    val payloadJson: String,
    val isBuiltIn: Boolean = false,
    val updatedAtMs: Long,
)

@Entity(
    tableName = "agent_memories",
    indices = [Index(value = ["key"], unique = true), Index("category"), Index("pinned")],
)
data class AgentMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val key: String, // normalized topic key (upsert target)
    val category: String = "CONTEXT", // PREFERENCE | HABIT | CONTEXT | RECIPE
    val content: String,
    val confidence: Float = 1.0f,
    val source: String = "USER", // USER | AI | LEARNED
    val hitCount: Int = 1,
    val pinned: Boolean = false,
    val updatedAtMs: Long,
)

@Entity(
    tableName = "agent_notes",
    indices = [Index("updatedAtMs"), Index("category"), Index("pinned")],
)
data class AgentNoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val body: String,
    val category: String = "GENERAL", // GENERAL | BARISTA | CULINARY | RESIN | IDEA
    val weightGrams: Float? = null,
    val tempCelsius: Float? = null,
    val pinned: Boolean = false,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

@Entity(
    tableName = "scale_patterns",
    indices = [Index(value = ["patternKey"], unique = true), Index("domain"), Index("sampleCount")],
)
data class ScalePatternEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val patternKey: String,
    val domain: String, // GENERAL | BARISTA | CULINARY | RESIN
    val label: String,
    val typicalWeightGrams: Float? = null,
    val typicalTempC: Float? = null,
    val typicalUnit: String? = null,
    val typicalHourOfDay: Int? = null,
    val sampleCount: Int = 1,
    val lastSeenMs: Long,
)
