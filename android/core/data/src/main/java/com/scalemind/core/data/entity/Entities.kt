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

@Entity(
    tableName = "item_prices",
    indices = [Index(value = ["itemKey"], unique = true), Index("useCount"), Index("updatedAtMs")],
)
data class ItemPriceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val itemKey: String,
    val displayName: String,
    val aliasesCsv: String = "",
    val pricePerBaseUnit: Long, // Minor/whole currency unit (e.g. 38000 for Rp 38.000)
    val baseUnitGrams: Float = 1000f, // 1000f = /kg, 100f = /100g or /ons (ID), 1f = /g
    val baseUnitLabel: String = "kg", // kg | 100g | ons | g
    val currency: String = "IDR",
    val typicalUnitWeightG: Float? = null,
    val useCount: Int = 1,
    val updatedAtMs: Long,
)

@Entity(
    tableName = "container_profiles",
    indices = [Index(value = ["containerKey"], unique = true), Index("tareWeightGrams"), Index("useCount")],
)
data class ContainerProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val containerKey: String,
    val name: String,
    val tareWeightGrams: Float,
    val toleranceGrams: Float = 2.0f,
    val autoTareEnabled: Boolean = false,
    val useCount: Int = 1,
    val lastUsedMs: Long,
    val source: String = "USER", // USER | LEARNED
)

@Entity(
    tableName = "offline_training_examples",
    indices = [Index(value = ["normalizedText", "languageTag"], unique = true), Index("intentName"), Index("source")],
)
data class OfflineTrainingExampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val normalizedText: String,
    val intentName: String,
    val languageTag: String = "id",
    val source: String = "USER_CORRECTION", // USER_CORRECTION | CHAT_CONFIRM | IMPORTED
    val createdAtMs: Long,
)

@Entity(
    tableName = "recipe_sessions",
    indices = [Index("status"), Index("updatedAtMs")],
)
data class RecipeSessionStateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val noteId: Long? = null,
    val title: String,
    val stepsJson: String,
    val currentStepIndex: Int = 0,
    val scaleFactor: Float = 1.0f,
    val status: String = "RUNNING", // RUNNING | PAUSED | COMPLETED
    val actualLogJson: String = "[]",
    val startedAtMs: Long,
    val updatedAtMs: Long,
)
