package com.scalemind.core.ai.proactive

/**
 * Pure domain models for proactive scale events, smart item pricing, and container identification.
 * Zero Android/Room dependencies so everything is JVM unit-testable inside :core:ai.
 */

enum class AutoTareMode {
    OFF,
    CONFIRM, // Default (safe 1-tap confirmation before sending TARE)
    AUTO,    // Sends TARE automatically once uniquely matched & stable (with Undo chip)
    ;

    companion object {
        fun fromName(raw: String?): AutoTareMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: CONFIRM
    }
}

enum class ProactiveTtsMode {
    MANUAL, // Default: silent interactive card; TTS only when explicitly triggered
    AUTO,   // Speaks proactive alerts/prompts via local TTS (still respects quiet mode & mic state)
    ;

    companion object {
        fun fromName(raw: String?): ProactiveTtsMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: MANUAL
    }
}

enum class ThermalLevel {
    NORMAL,
    ELEVATED,
    RAPID_RISE,
    CRITICAL,
}

data class ItemPriceInfo(
    val id: Long = 0,
    val itemKey: String,
    val displayName: String,
    val aliases: List<String> = emptyList(),
    val pricePerBaseUnit: Long,
    val baseUnitGrams: Float = 1000f, // 1000 = /kg, 100 = /100g or /ons (ID), 1 = /g
    val baseUnitLabel: String = "kg",
    val currency: String = "IDR",
    val typicalUnitWeightG: Float? = null,
    val useCount: Int = 1,
    val updatedAtMs: Long = 0L,
)

data class PriceEstimate(
    val item: ItemPriceInfo,
    val netWeightGrams: Float,
    val estimatedTotal: Long,
    val isStale: Boolean,
    val ageDays: Int,
    val confidenceReason: String, // "SESSION_HINT" | "WEIGHT_MATCH" | "FREQUENT"
)

data class ContainerProfileInfo(
    val id: Long = 0,
    val containerKey: String,
    val name: String,
    val tareWeightGrams: Float,
    val toleranceGrams: Float = 2.0f,
    val autoTareEnabled: Boolean = false,
    val useCount: Int = 1,
    val lastUsedMs: Long = 0L,
    val source: String = "USER",
)

data class QuickActionChip(
    val id: String,
    val label: String,
    val actionType: String, // TARE_CONTAINER | UNDO_TARE | TARE_ZERO | CONFIRM_PRICE | SAVE_CONTAINER | SAVE_NOTE | ASK_ITEM | DISMISS
    val payloadJson: String = "{}",
    val isPrimary: Boolean = false,
)

data class ProactiveCard(
    val id: Long,
    val kind: String, // CONTAINER | PRICE | UNKNOWN_ITEM | THERMAL | DRIFT | LEARN_CONTAINER | RECIPE
    val title: String,
    val body: String,
    val chips: List<QuickActionChip>,
    val weightGrams: Float? = null,
    val tempCelsius: Float? = null,
    val speakText: String? = null,
    val isCritical: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis(),
)

/**
 * Extension point for Phase 2 (Interactive Recipe / Procedure Runner).
 * Returning a non-null event from [onSettledWeight] lets an active recipe intercept
 * weight/temp updates cleanly without modifying the core FSM.
 */
interface ActiveRecipeHook {
    fun isRecipeActive(): Boolean
    fun onSettledWeight(
        netWeightGrams: Float,
        tempCelsius: Float?,
        flowRateGs: Float,
        timestampMs: Long,
    ): ProactiveEvent.RecipeHint?
}

sealed interface ProactiveEvent {
    data class ContainerDetected(
        val matched: ContainerProfileInfo?,
        val candidates: List<ContainerProfileInfo>,
        val grossGrams: Float,
        val shouldAutoTare: Boolean,
    ) : ProactiveEvent

    data class ObjectPlaced(
        val weightGrams: Float,
        val tempCelsius: Float?,
        val priceMatches: List<PriceEstimate>,
        val containerContext: ContainerProfileInfo?,
        val hasExplicitItemHint: Boolean = false,
        val hasSavedContainers: Boolean = false,
    ) : ProactiveEvent

    data class ObjectRemoved(
        val previousWeightGrams: Float,
        val containerRemoved: Boolean,
        val lastContainer: ContainerProfileInfo?,
    ) : ProactiveEvent

    data class ThermalChange(
        val tempCelsius: Float,
        val thresholdC: Float,
        val level: ThermalLevel,
        val rateCs: Float,
    ) : ProactiveEvent

    data class ZeroDriftWarning(
        val driftGrams: Float,
    ) : ProactiveEvent

    data class ContainerLearnSuggestion(
        val approxWeightGrams: Float,
        val tareCount: Int,
    ) : ProactiveEvent

    data class RecipeHint(
        val title: String,
        val body: String,
        val chips: List<QuickActionChip> = emptyList(),
        val speakText: String? = null,
    ) : ProactiveEvent
}
