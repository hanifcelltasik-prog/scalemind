package com.scalemind.feature.barista.engine

import kotlin.math.abs

data class CoachStage(
    val stepOrder: Int,
    val title: String,
    val targetCumulativeGrams: Float,
    val startTimeSeconds: Int,
    val durationSeconds: Int,
    val instruction: String,
)

sealed interface CoachCueEvent {
    data class PreStageTransition(val upcomingStage: CoachStage, val secondsUntilStart: Int) : CoachCueEvent
    data class TargetMassReached(val stage: CoachStage) : CoachCueEvent
}

data class BrewCoachStatus(
    val activeStage: CoachStage?,
    val nextStage: CoachStage?,
    val isWithinTargetWindow: Boolean,
    val remainingStageSeconds: Int,
    val cues: List<CoachCueEvent>,
)

/**
 * Tracks multi-stage pouring recipes, detects ±2.0 g target compliance,
 * and emits one-shot cue events 3 seconds prior to each stage transition.
 */
class BrewCoachEngine(
    private val stages: List<CoachStage>,
    private val targetToleranceGrams: Float = 2.0f,
    private val preTransitionLeadSeconds: Int = 3,
) {
    private val sortedStages = stages.sortedBy { it.stepOrder }
    private val emittedPreTransitionSteps = HashSet<Int>()
    private val emittedTargetReachedSteps = HashSet<Int>()

    fun reset() {
        emittedPreTransitionSteps.clear()
        emittedTargetReachedSteps.clear()
    }

    fun evaluate(elapsedSeconds: Int, currentMassGrams: Float): BrewCoachStatus {
        if (sortedStages.isEmpty()) {
            return BrewCoachStatus(
                activeStage = null,
                nextStage = null,
                isWithinTargetWindow = false,
                remainingStageSeconds = 0,
                cues = emptyList(),
            )
        }

        val activeIdx = sortedStages.indexOfLast { elapsedSeconds >= it.startTimeSeconds }
            .takeIf { it >= 0 } ?: 0
        val activeStage = sortedStages[activeIdx]
        val nextStage = sortedStages.getOrNull(activeIdx + 1)

        val stageEnd = activeStage.startTimeSeconds + activeStage.durationSeconds
        val remainingSeconds = (stageEnd - elapsedSeconds).coerceAtLeast(0)
        val withinTarget = abs(currentMassGrams - activeStage.targetCumulativeGrams) <= targetToleranceGrams

        val cues = mutableListOf<CoachCueEvent>()
        if (nextStage != null) {
            val secUntilNext = nextStage.startTimeSeconds - elapsedSeconds
            if (secUntilNext in 1..preTransitionLeadSeconds &&
                emittedPreTransitionSteps.add(nextStage.stepOrder)
            ) {
                cues += CoachCueEvent.PreStageTransition(nextStage, secUntilNext)
            }
        }
        if (withinTarget && emittedTargetReachedSteps.add(activeStage.stepOrder)) {
            cues += CoachCueEvent.TargetMassReached(activeStage)
        }

        return BrewCoachStatus(
            activeStage = activeStage,
            nextStage = nextStage,
            isWithinTargetWindow = withinTarget,
            remainingStageSeconds = remainingSeconds,
            cues = cues,
        )
    }
}
