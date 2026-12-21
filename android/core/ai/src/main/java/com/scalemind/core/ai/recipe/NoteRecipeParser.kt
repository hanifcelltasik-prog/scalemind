package com.scalemind.core.ai.recipe

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class RecipeStepAction {
    TARE,
    ADD_WEIGHT,
    POUR_TO_TOTAL,
    WAIT_TIMER,
    REACH_TEMP,
    MANUAL_CHECK,
}

data class RecipeStep(
    val index: Int,
    val label: String,
    val action: RecipeStepAction,
    val targetWeightG: Float? = null,
    val toleranceG: Float = 1.5f,
    val targetTempC: Float? = null,
    val durationSec: Int? = null,
    val targetFlowGs: Float? = null,
) {
    fun scaled(factor: Float): RecipeStep {
        val safeFactor = factor.coerceIn(0.1f, 20f)
        return copy(
            targetWeightG = targetWeightG?.let { ((it * safeFactor) * 10f).toInt() / 10f },
            toleranceG = toleranceG.coerceAtLeast(1.0f),
        )
    }

    fun toJson(): JSONObject = JSONObject()
        .put("index", index)
        .put("label", label)
        .put("action", action.name)
        .put("target_w", targetWeightG?.toDouble() ?: JSONObject.NULL)
        .put("tol_g", toleranceG.toDouble())
        .put("target_t", targetTempC?.toDouble() ?: JSONObject.NULL)
        .put("dur_s", durationSec ?: JSONObject.NULL)
        .put("flow_gs", targetFlowGs?.toDouble() ?: JSONObject.NULL)

    companion object {
        fun fromJson(obj: JSONObject): RecipeStep = RecipeStep(
            index = obj.optInt("index", 0),
            label = obj.optString("label", "Step"),
            action = runCatching { RecipeStepAction.valueOf(obj.optString("action")) }
                .getOrDefault(RecipeStepAction.MANUAL_CHECK),
            targetWeightG = if (obj.has("target_w") && !obj.isNull("target_w")) obj.optDouble("target_w").toFloat() else null,
            toleranceG = obj.optDouble("tol_g", 1.5).toFloat(),
            targetTempC = if (obj.has("target_t") && !obj.isNull("target_t")) obj.optDouble("target_t").toFloat() else null,
            durationSec = if (obj.has("dur_s") && !obj.isNull("dur_s")) obj.optInt("dur_s") else null,
            targetFlowGs = if (obj.has("flow_gs") && !obj.isNull("flow_gs")) obj.optDouble("flow_gs").toFloat() else null,
        )
    }
}

/**
 * Parses bilingual (EN/ID) free-form or numbered note text into structured [RecipeStep]s.
 */
object NoteRecipeParser {
    private val WEIGHT_REGEX = Regex("(\\d+(?:[.,]\\d+)?)\\s*(kg|g|gr|gram|ml)\\b", RegexOption.IGNORE_CASE)
    private val TEMP_REGEX = Regex("(\\d+(?:[.,]\\d+)?)\\s*(?:°\\s*c|c\\b|derajat|celcius|celsius)", RegexOption.IGNORE_CASE)
    private val FLOW_REGEX = Regex("(\\d+(?:[.,]\\d+)?)\\s*(?:g/s|gr/s|ml/s|g/dtk)", RegexOption.IGNORE_CASE)
    private val MIN_SEC_REGEX = Regex("(\\d{1,2}):(\\d{2})")
    private val SEC_REGEX = Regex("(\\d+)\\s*(?:detik|dtk|sec|seconds?|s\\b)", RegexOption.IGNORE_CASE)
    private val MIN_REGEX = Regex("(\\d+)\\s*(?:menit|mnt|min|minutes?)", RegexOption.IGNORE_CASE)
    private val STEP_PREFIX_REGEX = Regex("^\\s*(?:\\d+[.)\\-:]|[-*•])\\s*")

    fun parseFromNote(title: String, body: String): List<RecipeStep> {
        val rawLines = body
            .replace("\r\n", "\n")
            .split(Regex("\\n+|;+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val segments = if (rawLines.size == 1 && rawLines.first().contains(",")) {
            rawLines.first().split(Regex(",\\s*(?=[a-zA-Z0-9])")).map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            rawLines
        }

        val steps = segments.mapIndexedNotNull { idx, raw ->
            val cleaned = raw.replaceFirst(STEP_PREFIX_REGEX, "").trim()
            if (cleaned.isEmpty()) return@mapIndexedNotNull null
            parseSingleStep(idx, cleaned)
        }

        return if (steps.isNotEmpty()) {
            steps.mapIndexed { i, s -> s.copy(index = i) }
        } else {
            listOf(
                RecipeStep(
                    index = 0,
                    label = title.ifBlank { body.take(40) },
                    action = RecipeStepAction.MANUAL_CHECK,
                ),
            )
        }
    }

    private fun parseSingleStep(idx: Int, text: String): RecipeStep {
        val q = text.lowercase(Locale.US)
        val weightMatch = WEIGHT_REGEX.find(text)
        val weightG = weightMatch?.let { m ->
            val num = m.groupValues[1].replace(',', '.').toFloatOrNull() ?: return@let null
            val unit = m.groupValues[2].lowercase(Locale.US)
            if (unit == "kg") num * 1000f else num
        }
        val tempC = TEMP_REGEX.find(text)?.groupValues?.get(1)?.replace(',', '.')?.toFloatOrNull()
        val flowGs = FLOW_REGEX.find(text)?.groupValues?.get(1)?.replace(',', '.')?.toFloatOrNull()
        val durationSec = parseDurationSeconds(text)

        val isTare = q.contains("tare") || q.contains("nolkan") || q.contains("zero")
        val isTotal = q.contains("hingga") || q.contains("sampai") || q.contains("total") ||
            q.contains("up to") || q.contains("to ") || q.contains("reach ")
        val isWait = q.contains("tunggu") || q.contains("diamkan") || q.contains("wait") ||
            q.contains("rest") || q.contains("hold") || q.contains("selesai di")

        val action = when {
            isTare && weightG == null -> RecipeStepAction.TARE
            weightG != null && isTotal -> RecipeStepAction.POUR_TO_TOTAL
            weightG != null -> RecipeStepAction.ADD_WEIGHT
            tempC != null -> RecipeStepAction.REACH_TEMP
            durationSec != null && (isWait || q.contains("bloom")) -> RecipeStepAction.WAIT_TIMER
            durationSec != null -> RecipeStepAction.WAIT_TIMER
            else -> RecipeStepAction.MANUAL_CHECK
        }

        val tolG = if (weightG != null) maxOf(1.5f, weightG * 0.02f) else 1.5f
        return RecipeStep(
            index = idx,
            label = text.take(80),
            action = action,
            targetWeightG = weightG,
            toleranceG = tolG,
            targetTempC = tempC,
            durationSec = durationSec,
            targetFlowGs = flowGs,
        )
    }

    private fun parseDurationSeconds(text: String): Int? {
        MIN_SEC_REGEX.find(text)?.let { m ->
            val min = m.groupValues[1].toIntOrNull() ?: 0
            val sec = m.groupValues[2].toIntOrNull() ?: 0
            return (min * 60) + sec
        }
        MIN_REGEX.find(text)?.let { m ->
            val min = m.groupValues[1].toIntOrNull() ?: return@let null
            return min * 60
        }
        SEC_REGEX.find(text)?.let { m ->
            return m.groupValues[1].toIntOrNull()
        }
        return null
    }

    fun stepsToJson(steps: List<RecipeStep>): String {
        val arr = JSONArray()
        steps.forEach { arr.put(it.toJson()) }
        return arr.toString()
    }

    fun stepsFromJson(json: String): List<RecipeStep> {
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { RecipeStep.fromJson(it) }
        }
    }
}
