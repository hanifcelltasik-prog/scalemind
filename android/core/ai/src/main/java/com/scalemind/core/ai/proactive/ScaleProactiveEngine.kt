package com.scalemind.core.ai.proactive

import kotlin.math.abs

/**
 * Pure deterministic 20 Hz -> semantic event FSM with hysteresis, debounce, cooldown,
 * deduplication, anti-loop container locking, passive unknown-tare learning, and thermal dT/dt monitoring.
 */
class ScaleProactiveEngine(
    private val placedThresholdG: Float = 5.0f,
    private val emptyThresholdG: Float = 1.5f,
    private val settleDebounceMs: Long = 800L,
    private val removeDebounceMs: Long = 1000L,
    private val placedCooldownMs: Long = 6_000L,
    private val removedCooldownMs: Long = 5_000L,
    private val dedupWindowMs: Long = 30_000L,
    private val dedupDeltaG: Float = 0.8f,
    private val driftMinG: Float = 0.8f,
    private val driftMaxG: Float = 3.0f,
    private val driftHoldMs: Long = 8_000L,
    private val driftCooldownMs: Long = 60_000L,
    private val thermalCriticalCooldownMs: Long = 15_000L,
    private val thermalInfoCooldownMs: Long = 20_000L,
    private val rapidRiseRateCs: Float = 0.5f,
) {
    private enum class LoadState { EMPTY_IDLE, STABILIZING, OCCUPIED }

    // Configuration & cached Room data (volatile for safe 20 Hz reads from telemetry coroutine)
    @Volatile var autoTareMode: AutoTareMode = AutoTareMode.CONFIRM
    @Volatile var containers: List<ContainerProfileInfo> = emptyList()
    @Volatile var itemPrices: List<ItemPriceInfo> = emptyList()
    @Volatile var activeItemHint: String? = null
    @Volatile var recipeHook: ActiveRecipeHook? = null

    // Anti-loop container session lock
    @Volatile var activeContainer: ContainerProfileInfo? = null
        private set
    @Volatile var activeContainerGrossG: Float = 0f
        private set

    // FSM internal state
    private var loadState: LoadState = LoadState.EMPTY_IDLE
    private var stableStartMs: Long = 0L
    private var emptyStartMs: Long = 0L
    private var driftStartMs: Long = 0L
    private var lastPlacedEventMs: Long = 0L
    private var lastRemovedEventMs: Long = 0L
    private var lastDriftEventMs: Long = 0L
    private var lastAnnouncedWeightG: Float = Float.NaN
    private var lastAnnouncedAtMs: Long = 0L
    private var lastOccupiedWeightG: Float = 0f

    // Thermal tracking
    private var prevTempC: Float? = null
    private var prevTempMs: Long = 0L
    private var lastThermalCriticalMs: Long = 0L
    private var lastThermalInfoMs: Long = 0L

    // Passive unknown container learner: pairs of (weightGrams, count)
    private val unknownTareBuckets = mutableListOf<Pair<Float, Int>>()
    private val suggestedLearnWeights = mutableListOf<Float>()

    fun onContainerApplied(container: ContainerProfileInfo, grossWeightG: Float) {
        activeContainer = container
        activeContainerGrossG = grossWeightG
        loadState = LoadState.EMPTY_IDLE
        stableStartMs = 0L
        emptyStartMs = 0L
        lastAnnouncedWeightG = Float.NaN
    }

    fun clearActiveContainer() {
        activeContainer = null
        activeContainerGrossG = 0f
    }

    /**
     * Checks if [weightGrams] matches a saved container while no container is actively locked.
     * Used by Niaga (Live POS) to warn the cashier before pricing a gross weight that includes a bowl.
     */
    fun detectUnLockedContainerHint(weightGrams: Float): ContainerProfileInfo? {
        if (activeContainer != null || weightGrams < placedThresholdG) return null
        val matches = ContainerAndPriceMatcher.matchContainers(weightGrams, containers)
        return matches.firstOrNull()
    }

    /**
     * Forces a fresh container/object evaluation (e.g., when switching into Niaga or releasing HOLD
     * while an object is already resting stably on the scale).
     */
    fun forceEvaluateCurrent(
        weightGrams: Float,
        tempCelsius: Float?,
        isStable: Boolean,
        flowRateGs: Float,
        nowMs: Long = System.currentTimeMillis(),
    ): ProactiveEvent? {
        if (!isStable || weightGrams < placedThresholdG) return null
        lastPlacedEventMs = 0L
        lastAnnouncedWeightG = Float.NaN
        loadState = LoadState.OCCUPIED
        lastOccupiedWeightG = weightGrams
        return evaluateSettledObject(weightGrams, tempCelsius, flowRateGs, nowMs)
    }

    /**
     * Records a manual TARE press so repeated tares of an unrecognized vessel weight
     * trigger a smart suggestion to save it as a container profile at count >= 3.
     */
    fun onManualTare(previousWeightGrams: Float): ProactiveEvent.ContainerLearnSuggestion? {
        loadState = LoadState.EMPTY_IDLE
        stableStartMs = 0L
        emptyStartMs = 0L
        lastAnnouncedWeightG = Float.NaN

        if (previousWeightGrams < placedThresholdG) return null
        // Already matched to a known container? Don't suggest saving it again.
        if (ContainerAndPriceMatcher.matchContainers(previousWeightGrams, containers).isNotEmpty()) {
            return null
        }

        val tol = ContainerAndPriceMatcher.computeToleranceGrams(previousWeightGrams)
        val idx = unknownTareBuckets.indexOfFirst { abs(it.first - previousWeightGrams) <= tol }
        val newPair = if (idx >= 0) {
            val prev = unknownTareBuckets[idx]
            val avg = ((prev.first * prev.second) + previousWeightGrams) / (prev.second + 1)
            val pair = avg to (prev.second + 1)
            unknownTareBuckets[idx] = pair
            pair
        } else {
            val pair = previousWeightGrams to 1
            unknownTareBuckets.add(pair)
            pair
        }

        if (newPair.second >= 3 && suggestedLearnWeights.none { abs(it - newPair.first) <= tol }) {
            suggestedLearnWeights.add(newPair.first)
            return ProactiveEvent.ContainerLearnSuggestion(
                approxWeightGrams = newPair.first,
                tareCount = newPair.second,
            )
        }
        return null
    }

    fun reset() {
        loadState = LoadState.EMPTY_IDLE
        stableStartMs = 0L
        emptyStartMs = 0L
        driftStartMs = 0L
        lastAnnouncedWeightG = Float.NaN
        lastAnnouncedAtMs = 0L
        lastOccupiedWeightG = 0f
        prevTempC = null
        prevTempMs = 0L
        clearActiveContainer()
    }

    /**
     * Evaluates a single telemetry frame (safe at 20 Hz) and returns 0..N low-frequency semantic events.
     */
    fun onFrame(
        weightGrams: Float,
        tempCelsius: Float?,
        isStable: Boolean,
        flowRateGs: Float,
        thermalThresholdC: Float,
        nowMs: Long,
    ): List<ProactiveEvent> {
        val events = mutableListOf<ProactiveEvent>()

        // 1. Thermal state & dT/dt check (independent of load state)
        if (tempCelsius != null && tempCelsius.isFinite()) {
            evaluateThermal(tempCelsius, thermalThresholdC, nowMs)?.let { events.add(it) }
        }

        // 2. Check if locked active container was lifted off the scale (negative gross jump)
        val locked = activeContainer
        if (locked != null && activeContainerGrossG >= placedThresholdG) {
            val negThreshold = -(activeContainerGrossG * 0.7f)
            if (weightGrams <= negThreshold && isStable) {
                if (emptyStartMs == 0L) emptyStartMs = nowMs
                if (nowMs - emptyStartMs >= removeDebounceMs && (lastRemovedEventMs == 0L || nowMs - lastRemovedEventMs >= removedCooldownMs)) {
                    lastRemovedEventMs = nowMs
                    clearActiveContainer()
                    loadState = LoadState.EMPTY_IDLE
                    emptyStartMs = 0L
                    lastAnnouncedWeightG = Float.NaN
                    events.add(
                        ProactiveEvent.ObjectRemoved(
                            previousWeightGrams = lastOccupiedWeightG,
                            containerRemoved = true,
                            lastContainer = locked,
                        ),
                    )
                    return events
                }
                return events
            }
        }

        // 3. Load FSM with hysteresis & stability debounce
        when (loadState) {
            LoadState.EMPTY_IDLE -> {
                if (weightGrams >= placedThresholdG) {
                    emptyStartMs = 0L
                    driftStartMs = 0L
                    loadState = LoadState.STABILIZING
                    stableStartMs = if (isStable) nowMs else 0L
                } else if (
                    isStable &&
                    locked == null &&
                    abs(weightGrams) in driftMinG..driftMaxG
                ) {
                    if (driftStartMs == 0L) driftStartMs = nowMs
                    if (nowMs - driftStartMs >= driftHoldMs && (lastDriftEventMs == 0L || nowMs - lastDriftEventMs >= driftCooldownMs)) {
                        lastDriftEventMs = nowMs
                        driftStartMs = nowMs
                        events.add(ProactiveEvent.ZeroDriftWarning(driftGrams = weightGrams))
                    }
                } else {
                    driftStartMs = 0L
                }
            }

            LoadState.STABILIZING -> {
                if (abs(weightGrams) < emptyThresholdG) {
                    loadState = LoadState.EMPTY_IDLE
                    stableStartMs = 0L
                    return events
                }
                if (isStable) {
                    if (stableStartMs == 0L) stableStartMs = nowMs
                    if (nowMs - stableStartMs >= settleDebounceMs) {
                        loadState = LoadState.OCCUPIED
                        lastOccupiedWeightG = weightGrams
                        evaluateSettledObject(weightGrams, tempCelsius, flowRateGs, nowMs)
                            ?.let { events.add(it) }
                    }
                } else {
                    stableStartMs = 0L
                }
            }

            LoadState.OCCUPIED -> {
                if (abs(weightGrams) < emptyThresholdG) {
                    if (emptyStartMs == 0L) emptyStartMs = nowMs
                    if (nowMs - emptyStartMs >= removeDebounceMs) {
                        val prevW = lastOccupiedWeightG
                        loadState = LoadState.EMPTY_IDLE
                        emptyStartMs = 0L
                        stableStartMs = 0L
                        lastAnnouncedWeightG = Float.NaN
                        if (lastRemovedEventMs == 0L || nowMs - lastRemovedEventMs >= removedCooldownMs) {
                            lastRemovedEventMs = nowMs
                            events.add(
                                ProactiveEvent.ObjectRemoved(
                                    previousWeightGrams = prevW,
                                    containerRemoved = false,
                                    lastContainer = locked,
                                ),
                            )
                        }
                    }
                } else {
                    emptyStartMs = 0L
                    // Significant weight change while occupied (e.g., adding ingredients / swapping item)
                    if (isStable && abs(weightGrams - lastOccupiedWeightG) >= placedThresholdG) {
                        if (stableStartMs == 0L) stableStartMs = nowMs
                        if (nowMs - stableStartMs >= settleDebounceMs) {
                            lastOccupiedWeightG = weightGrams
                            stableStartMs = 0L
                            evaluateSettledObject(weightGrams, tempCelsius, flowRateGs, nowMs)
                                ?.let { events.add(it) }
                        }
                    } else if (!isStable) {
                        stableStartMs = 0L
                    }
                }
            }
        }

        return events
    }

    private fun evaluateSettledObject(
        weightGrams: Float,
        tempCelsius: Float?,
        flowRateGs: Float,
        nowMs: Long,
    ): ProactiveEvent? {
        // Phase 2 hook: let active recipe consume settled weights first
        val hook = recipeHook
        if (hook != null && hook.isRecipeActive()) {
            hook.onSettledWeight(weightGrams, tempCelsius, flowRateGs, nowMs)?.let { return it }
        }

        // Dedup & cooldown check
        val isDuplicate = !lastAnnouncedWeightG.isNaN() &&
            abs(weightGrams - lastAnnouncedWeightG) < dedupDeltaG &&
            (nowMs - lastAnnouncedAtMs) < dedupWindowMs
        if (isDuplicate || (lastPlacedEventMs != 0L && (nowMs - lastPlacedEventMs) < placedCooldownMs)) {
            return null
        }

        lastPlacedEventMs = nowMs
        lastAnnouncedWeightG = weightGrams
        lastAnnouncedAtMs = nowMs

        // Only match containers if no container is already actively locked (anti-loop!)
        if (activeContainer == null && autoTareMode != AutoTareMode.OFF) {
            val matchedContainers = ContainerAndPriceMatcher.matchContainers(weightGrams, containers)
            if (matchedContainers.isNotEmpty()) {
                val unique = matchedContainers.size == 1
                val top = matchedContainers.first()
                val shouldAuto = autoTareMode == AutoTareMode.AUTO && unique && top.autoTareEnabled
                return ProactiveEvent.ContainerDetected(
                    matched = if (unique) top else null,
                    candidates = matchedContainers.take(3),
                    grossGrams = weightGrams,
                    shouldAutoTare = shouldAuto,
                )
            }
        }

        val priceMatches = ContainerAndPriceMatcher.rankPriceCandidates(
            netGrams = weightGrams,
            items = itemPrices,
            activeItemHint = activeItemHint,
            maxResults = 3,
            nowMs = nowMs,
        )
        return ProactiveEvent.ObjectPlaced(
            weightGrams = weightGrams,
            tempCelsius = tempCelsius,
            priceMatches = priceMatches,
            containerContext = activeContainer,
            hasExplicitItemHint = !activeItemHint.isNullOrBlank(),
            hasSavedContainers = containers.isNotEmpty(),
        )
    }

    private fun evaluateThermal(
        tempC: Float,
        thresholdC: Float,
        nowMs: Long,
    ): ProactiveEvent.ThermalChange? {
        val prevT = prevTempC
        val dtMs = nowMs - prevTempMs
        val rateCs = if (prevT != null && dtMs in 200L..5_000L) {
            (tempC - prevT) / (dtMs / 1000f)
        } else {
            0f
        }
        if (prevT == null || dtMs >= 500L) {
            prevTempC = tempC
            prevTempMs = nowMs
        }

        val level = when {
            tempC >= thresholdC -> ThermalLevel.CRITICAL
            rateCs >= rapidRiseRateCs && tempC >= 35f -> ThermalLevel.RAPID_RISE
            tempC >= thresholdC - 10f -> ThermalLevel.ELEVATED
            else -> ThermalLevel.NORMAL
        }
        if (level == ThermalLevel.NORMAL) return null

        val cooldown = if (level == ThermalLevel.CRITICAL) thermalCriticalCooldownMs else thermalInfoCooldownMs
        val lastAt = if (level == ThermalLevel.CRITICAL) lastThermalCriticalMs else lastThermalInfoMs
        if (lastAt != 0L && nowMs - lastAt < cooldown) return null

        if (level == ThermalLevel.CRITICAL) lastThermalCriticalMs = nowMs else lastThermalInfoMs = nowMs
        return ProactiveEvent.ThermalChange(
            tempCelsius = tempC,
            thresholdC = thresholdC,
            level = level,
            rateCs = rateCs,
        )
    }
}
