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
