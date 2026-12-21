package com.scalemind.core.ai.recipe

import com.scalemind.core.ai.proactive.ActiveRecipeHook
import com.scalemind.core.ai.proactive.ProactiveEvent
import com.scalemind.core.ai.proactive.QuickActionChip
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

enum class RecipeSessionStatus { IDLE, RUNNING, PAUSED, COMPLETED }

data class RecipeStepActual(
    val stepIndex: Int,
    val label: String,
    val actualWeightG: Float? = null,
    val actualTempC: Float? = null,
    val elapsedSec: Int = 0,
)

data class RecipeUiState(
    val sessionId: Long = 0L,
    val noteId: Long? = null,
    val title: String = "",
    val steps: List<RecipeStep> = emptyList(),
    val currentStepIndex: Int = 0,
    val scaleFactor: Float = 1.0f,
    val status: RecipeSessionStatus = RecipeSessionStatus.IDLE,
    val currentWeightG: Float = 0f,
    val currentTempC: Float? = null,
    val currentFlowGs: Float = 0f,
    val stepElapsedSec: Int = 0,
    val feedbackText: String = "",
    val progressRatio: Float = 0f,
    val targetMet: Boolean = false,
    val actuals: List<RecipeStepActual> = emptyList(),
) {
    val activeStep: RecipeStep?
        get() = steps.getOrNull(currentStepIndex)?.scaled(scaleFactor)

    val isActive: Boolean
        get() = status == RecipeSessionStatus.RUNNING || status == RecipeSessionStatus.PAUSED
}

/**
 * Pure-Kotlin interactive recipe/procedure state machine implementing [ActiveRecipeHook].
 * Tracks live weight/delta, pour flow rate (dm/dt), temperature readiness, and step timers.
 */
class RecipeRunnerEngine : ActiveRecipeHook {
    private val _state = MutableStateFlow(RecipeUiState())
    val state: StateFlow<RecipeUiState> = _state.asStateFlow()

    private var stepStartWeightG: Float = 0f
    private var stepStartedAtMs: Long = 0L
    private var pausedAtMs: Long = 0L
    private var lastAutoAdvanceMs: Long = 0L
    private var isIndonesian: Boolean = true

    fun setLanguage(isId: Boolean) {
        isIndonesian = isId
        val cur = _state.value
        val step = cur.activeStep
        if (cur.isActive && step != null) {
            _state.value = cur.copy(feedbackText = buildStepPrompt(step, isId))
        }
    }

    fun start(
        title: String,
        steps: List<RecipeStep>,
        noteId: Long? = null,
        sessionId: Long = 0L,
        scaleFactor: Float = 1.0f,
        startStepIndex: Int = 0,
        currentWeightG: Float = 0f,
        nowMs: Long = System.currentTimeMillis(),
        isId: Boolean = true,
    ) {
        if (steps.isEmpty()) return
        isIndonesian = isId
        val clampedIdx = startStepIndex.coerceIn(0, steps.lastIndex)
        stepStartWeightG = currentWeightG
        stepStartedAtMs = nowMs
        lastAutoAdvanceMs = 0L
        _state.value = RecipeUiState(
            sessionId = sessionId,
            noteId = noteId,
            title = title,
            steps = steps,
            currentStepIndex = clampedIdx,
            scaleFactor = scaleFactor.coerceIn(0.1f, 20f),
            status = RecipeSessionStatus.RUNNING,
            currentWeightG = currentWeightG,
            feedbackText = buildStepPrompt(steps[clampedIdx].scaled(scaleFactor), isId),
            progressRatio = 0f,
        )
    }

    override fun isRecipeActive(): Boolean = _state.value.status == RecipeSessionStatus.RUNNING

    override fun onSettledWeight(
        netWeightGrams: Float,
        tempCelsius: Float?,
        flowRateGs: Float,
        timestampMs: Long,
    ): ProactiveEvent.RecipeHint? {
        val cur = _state.value
        if (cur.status != RecipeSessionStatus.RUNNING) return null
        val step = cur.activeStep ?: return null

        val evaluated = evaluateLive(netWeightGrams, tempCelsius, flowRateGs, timestampMs, autoAdvance = true)
        return if (evaluated.targetMet && timestampMs - lastAutoAdvanceMs < 200L) {
            ProactiveEvent.RecipeHint(
                title = if (isIndonesian) "Langkah Selesai" else "Step Complete",
                body = evaluated.feedbackText,
                chips = listOf(
                    QuickActionChip("next", if (isIndonesian) "Lanjut" else "Next", "RECIPE_NEXT", isPrimary = true),
                    QuickActionChip("pause", if (isIndonesian) "Jeda" else "Pause", "RECIPE_PAUSE"),
                ),
                speakText = evaluated.feedbackText,
            )
        } else if (step.targetFlowGs != null && flowRateGs > step.targetFlowGs * 1.35f) {
            ProactiveEvent.RecipeHint(
                title = cur.title,
                body = evaluated.feedbackText,
                speakText = evaluated.feedbackText,
            )
        } else {
            null
        }
    }

    /**
     * Evaluates a live telemetry frame against the active recipe step and updates [state].
     */
    fun evaluateLive(
        weightGrams: Float,
        tempCelsius: Float?,
        flowRateGs: Float,
        nowMs: Long = System.currentTimeMillis(),
        autoAdvance: Boolean = false,
    ): RecipeUiState {
        val cur = _state.value
        if (cur.status != RecipeSessionStatus.RUNNING) return cur
        val step = cur.activeStep ?: return cur

        val elapsedSec = ((nowMs - stepStartedAtMs).coerceAtLeast(0L) / 1000L).toInt()
        var progress = 0f
        var met = false
        var feedback = ""

        when (step.action) {
            RecipeStepAction.TARE -> {
                met = abs(weightGrams) <= 1.0f
                progress = if (met) 1f else 0f
                feedback = if (met) {
                    if (isIndonesian) "Timbangan sudah nol. Siap lanjut." else "Scale zeroed. Ready for next step."
                } else {
                    if (isIndonesian) "Tekan Tare untuk menolkan wadah (%.1f g).".format(Locale.US, weightGrams)
                    else "Press Tare to zero vessel (%.1f g).".format(Locale.US, weightGrams)
                }
            }
            RecipeStepAction.ADD_WEIGHT, RecipeStepAction.POUR_TO_TOTAL -> {
                val target = step.targetWeightG ?: 0f
                val measured = if (step.action == RecipeStepAction.POUR_TO_TOTAL) {
                    weightGrams
                } else {
                    (weightGrams - stepStartWeightG).coerceAtLeast(0f)
                }
                progress = if (target > 0f) (measured / target).coerceIn(0f, 1.25f) else 0f
                val diff = target - measured
                met = abs(diff) <= step.toleranceG
                val flowHint = when {
                    step.targetFlowGs != null && flowRateGs > step.targetFlowGs * 1.35f ->
                        if (isIndonesian) " • Terlalu cepat (%.1f g/s)!".format(Locale.US, flowRateGs)
                        else " • Too fast (%.1f g/s)!".format(Locale.US, flowRateGs)
                    else -> ""
                }
                val tempHint = when {
                    step.targetTempC != null && tempCelsius != null && tempCelsius < step.targetTempC - 3f ->
                        if (isIndonesian) " • Suhu %.1f°C (<%.0f°C)".format(Locale.US, tempCelsius, step.targetTempC)
                        else " • Temp %.1f°C (<%.0f°C)".format(Locale.US, tempCelsius, step.targetTempC)
                    else -> ""
                }
                feedback = when {
                    met -> if (isIndonesian) "Pas %.1f / %.1f g!".format(Locale.US, measured, target) else "Target met %.1f / %.1f g!".format(Locale.US, measured, target)
                    diff > 0f -> if (isIndonesian) "Kurang %.1f g (%.1f / %.1f g)%s%s".format(Locale.US, diff, measured, target, flowHint, tempHint)
                    else "Add %.1f g more (%.1f / %.1f g)%s%s".format(Locale.US, diff, measured, target, flowHint, tempHint)
                    else -> if (isIndonesian) "Kelebihan %.1f g (%.1f / %.1f g)".format(Locale.US, -diff, measured, target)
                    else "Over by %.1f g (%.1f / %.1f g)".format(Locale.US, -diff, measured, target)
                }
            }
            RecipeStepAction.WAIT_TIMER -> {
                val targetSec = (step.durationSec ?: 30).coerceAtLeast(1)
                progress = (elapsedSec.toFloat() / targetSec.toFloat()).coerceIn(0f, 1f)
                met = elapsedSec >= targetSec
                val rem = (targetSec - elapsedSec).coerceAtLeast(0)
                feedback = if (met) {
                    if (isIndonesian) "Timer ${targetSec}s selesai!" else "Timer ${targetSec}s done!"
                } else {
                    if (isIndonesian) "Tunggu %d dtk lagi (%d/%d dtk)".format(rem, elapsedSec, targetSec)
                    else "Wait %ds more (%d/%ds)".format(rem, elapsedSec, targetSec)
                }
            }
            RecipeStepAction.REACH_TEMP -> {
                val targetT = step.targetTempC ?: 90f
                val t = tempCelsius
                if (t == null) {
                    feedback = if (isIndonesian) "Probe suhu tidak terpasang (target %.0f°C).".format(Locale.US, targetT)
                    else "Temp probe detached (target %.0f°C).".format(Locale.US, targetT)
                } else {
                    progress = (t / targetT.coerceAtLeast(1f)).coerceIn(0f, 1.2f)
                    met = abs(targetT - t) <= 1.5f
                    feedback = when {
                        met -> if (isIndonesian) "Suhu siap: %.1f°C!".format(Locale.US, t) else "Temp ready: %.1f°C!".format(Locale.US, t)
                        t < targetT -> if (isIndonesian) "Suhu %.1f / %.0f°C (kurang %.1f°C)".format(Locale.US, t, targetT, targetT - t)
                        else "Temp %.1f / %.0f°C (need +%.1f°C)".format(Locale.US, t, targetT, targetT - t)
                        else -> if (isIndonesian) "Suhu %.1f°C (di atas target %.0f°C)".format(Locale.US, t, targetT)
                        else "Temp %.1f°C (above %.0f°C)".format(Locale.US, t, targetT)
                    }
                }
            }
            RecipeStepAction.MANUAL_CHECK -> {
                feedback = step.label
                progress = 0f
                met = false
            }
        }

        val updated = cur.copy(
            currentWeightG = weightGrams,
            currentTempC = tempCelsius,
            currentFlowGs = flowRateGs,
            stepElapsedSec = elapsedSec,
            progressRatio = progress.coerceIn(0f, 1f),
            targetMet = met,
            feedbackText = feedback,
        )
        _state.value = updated

        if (autoAdvance && met && step.action != RecipeStepAction.MANUAL_CHECK) {
            lastAutoAdvanceMs = nowMs
        }
        return updated
    }

    fun nextStep(nowMs: Long = System.currentTimeMillis()): RecipeUiState {
        val cur = _state.value
        if (!cur.isActive) return cur
        val recordedActual = RecipeStepActual(
            stepIndex = cur.currentStepIndex,
            label = cur.activeStep?.label.orEmpty(),
            actualWeightG = cur.currentWeightG,
            actualTempC = cur.currentTempC,
            elapsedSec = cur.stepElapsedSec,
        )
        val newActuals = cur.actuals.filterNot { it.stepIndex == cur.currentStepIndex } + recordedActual
        return if (cur.currentStepIndex >= cur.steps.lastIndex) {
            cur.copy(
                status = RecipeSessionStatus.COMPLETED,
                actuals = newActuals,
                progressRatio = 1f,
                feedbackText = if (isIndonesian) "Resep selesai! Siap simpan ke catatan." else "Recipe complete! Ready to update note.",
            ).also { _state.value = it }
        } else {
            val nextIdx = cur.currentStepIndex + 1
            stepStartWeightG = cur.currentWeightG
            stepStartedAtMs = nowMs
            cur.copy(
                currentStepIndex = nextIdx,
                stepElapsedSec = 0,
                progressRatio = 0f,
                targetMet = false,
                status = RecipeSessionStatus.RUNNING,
                actuals = newActuals,
                feedbackText = buildStepPrompt(cur.steps[nextIdx].scaled(cur.scaleFactor), isIndonesian),
            ).also { _state.value = it }
        }
    }

    fun previousStep(nowMs: Long = System.currentTimeMillis()): RecipeUiState {
        val cur = _state.value
        if (!cur.isActive || cur.currentStepIndex <= 0) return cur
        val prevIdx = cur.currentStepIndex - 1
        stepStartWeightG = cur.currentWeightG
        stepStartedAtMs = nowMs
        return cur.copy(
            currentStepIndex = prevIdx,
            stepElapsedSec = 0,
            progressRatio = 0f,
            targetMet = false,
            feedbackText = buildStepPrompt(cur.steps[prevIdx].scaled(cur.scaleFactor), isIndonesian),
        ).also { _state.value = it }
    }

    fun pauseOrResume(nowMs: Long = System.currentTimeMillis()): RecipeUiState {
        val cur = _state.value
        return when (cur.status) {
            RecipeSessionStatus.RUNNING -> {
                pausedAtMs = nowMs
                cur.copy(status = RecipeSessionStatus.PAUSED).also { _state.value = it }
            }
            RecipeSessionStatus.PAUSED -> {
                val pauseDur = (nowMs - pausedAtMs).coerceAtLeast(0L)
                stepStartedAtMs += pauseDur
                cur.copy(status = RecipeSessionStatus.RUNNING).also { _state.value = it }
            }
            else -> cur
        }
    }

    fun setScaleFactor(factor: Float): RecipeUiState {
        val cur = _state.value
        if (!cur.isActive) return cur
        val safe = factor.coerceIn(0.1f, 20f)
        val scaledStep = cur.steps.getOrNull(cur.currentStepIndex)?.scaled(safe)
        return cur.copy(
            scaleFactor = safe,
            feedbackText = scaledStep?.let { buildStepPrompt(it, isIndonesian) } ?: cur.feedbackText,
        ).also { _state.value = it }
    }

    fun stop(): RecipeUiState {
        val next = RecipeUiState()
        _state.value = next
        return next
    }

    fun buildPromptSummary(isId: Boolean = isIndonesian): String? {
        val cur = _state.value
        if (!cur.isActive) return null
        val step = cur.activeStep ?: return null
        return if (isId) {
            "${cur.title} (${cur.currentStepIndex + 1}/${cur.steps.size}): ${step.label} [skala ${cur.scaleFactor}x]"
        } else {
            "${cur.title} (${cur.currentStepIndex + 1}/${cur.steps.size}): ${step.label} [scale ${cur.scaleFactor}x]"
        }
    }

    fun buildNoteUpdateAppendix(isId: Boolean = isIndonesian): String {
        val cur = _state.value
        val header = if (isId) "\n--- Hasil Aktual (${cur.scaleFactor}x) ---" else "\n--- Actual Log (${cur.scaleFactor}x) ---"
        val lines = cur.actuals.map { a ->
            val meta = buildList {
                a.actualWeightG?.let { add(String.format(Locale.US, "%.1fg", it)) }
                a.actualTempC?.let { add(String.format(Locale.US, "%.1f°C", it)) }
                if (a.elapsedSec > 0) add("${a.elapsedSec}s")
            }.joinToString("/")
            "- ${a.label.take(32)}: $meta"
        }
        return (listOf(header) + lines).joinToString("\n")
    }

    fun actualsToJson(): String {
        val arr = JSONArray()
        _state.value.actuals.forEach { a ->
            arr.put(
                JSONObject()
                    .put("idx", a.stepIndex)
                    .put("label", a.label)
                    .put("w", a.actualWeightG?.toDouble() ?: JSONObject.NULL)
                    .put("t", a.actualTempC?.toDouble() ?: JSONObject.NULL)
                    .put("s", a.elapsedSec),
            )
        }
        return arr.toString()
    }

    private fun buildStepPrompt(step: RecipeStep, isId: Boolean): String = buildString {
        append(step.label)
        step.targetWeightG?.let { append(String.format(Locale.US, " (target %.1fg)", it)) }
        step.targetTempC?.let { append(String.format(Locale.US, " @ %.0f°C", it)) }
        step.durationSec?.let { append(if (isId) " • ${it} dtk" else " • ${it}s") }
    }
}
