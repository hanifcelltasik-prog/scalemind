package com.scalemind.ai

import com.scalemind.core.ai.contract.AgentTool
import com.scalemind.core.ai.contract.ToolSafetyLevel
import com.scalemind.core.ai.memory.PatternLearnerEngine
import com.scalemind.core.ai.proactive.ContainerAndPriceMatcher
import com.scalemind.core.ai.proactive.ContainerProfileInfo
import com.scalemind.core.ai.recipe.NoteRecipeParser
import com.scalemind.core.ai.recipe.RecipeRunnerEngine
import com.scalemind.core.data.ScaleMindDatabase
import com.scalemind.core.data.entity.AgentMemoryEntity
import com.scalemind.core.data.entity.AgentNoteEntity
import com.scalemind.core.data.entity.BaristaBeanEntity
import com.scalemind.core.data.entity.BaristaRecipeEntity
import com.scalemind.core.data.entity.BaristaRecipeStepEntity
import com.scalemind.core.data.entity.ContainerProfileEntity
import com.scalemind.core.data.entity.ItemPriceEntity
import com.scalemind.core.data.entity.MeasurementLogEntity
import com.scalemind.feature.barista.engine.BaristaBrewController
import com.scalemind.feature.barista.engine.BaristaBrewMode
import com.scalemind.feature.barista.export.BaristaFlavorCodec
import java.util.UUID
import com.scalemind.core.scalelink.protocol.AckFrame
import com.scalemind.core.scalelink.protocol.ScaleCommand
import com.scalemind.core.scalelink.protocol.ScaleProtocolCodec
import com.scalemind.core.scalelink.transport.ScaleTransportManager
import com.scalemind.core.ui.i18n.MassUnit
import com.scalemind.core.ui.i18n.ScaleFormatting
import com.scalemind.core.vision.SnapshotProfile
import com.scalemind.core.vision.VisionRuntimeCoordinator
import com.scalemind.core.vision.contract.NormalizedBox
import com.scalemind.core.vision.training.FrameQualityIssue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

data class LiveScaleSnapshot(
    val connected: Boolean,
    val weightGrams: Float,
    val tempCelsius: Float?,
    val isStable: Boolean,
    val flowRateGs: Float,
    val unit: MassUnit,
    val isHeld: Boolean,
    val timerRunning: Boolean,
    val thermalThresholdC: Float,
)

data class CommerceCartSnapshotItem(
    val id: Long,
    val itemName: String,
    val weightGrams: Float,
    val totalAmount: Long,
    val currency: String = "IDR",
)

/**
 * Binds pure :core:ai tool contracts to ESP32 transport, Room DB, and live UI controls.
 * Strictly excludes CAL_ZERO, CAL, CAL_TEMP, FACTORY_RESET, OTA_BEGIN, and OTA_CONFIRM.
 */
object SmartScaleToolAdapters {
    fun createAll(
        snapshotProvider: () -> LiveScaleSnapshot,
        transport: ScaleTransportManager,
        database: ScaleMindDatabase,
        onSetUnit: (MassUnit) -> Unit,
        onToggleHold: () -> Boolean,
        onTimerAction: (String) -> Unit,
        onMemoryChanged: (String) -> Unit = {},
        onObservation: (domain: String, label: String, weightGrams: Float?, tempCelsius: Float?, unit: String?) -> Unit = { _, _, _, _, _ -> },
        onContainerApplied: (ContainerProfileInfo, Float) -> Unit = { _, _ -> },
        onActiveItemHint: (String?) -> Unit = {},
        recipeRunner: RecipeRunnerEngine? = null,
        baristaController: BaristaBrewController? = null,
        onRecipeChanged: () -> Unit = {},
        onTeachOfflineAi: (suspend (text: String, intentName: String) -> Boolean)? = null,
        onCommerceSelectItem: ((id: Long, displayName: String) -> Unit)? = null,
        onCommerceCartAdd: ((itemName: String, weightGrams: Float, totalAmount: Long, currency: String) -> Unit)? = null,
        onCommerceCartList: (() -> List<CommerceCartSnapshotItem>)? = null,
        onCommerceCartClear: (() -> Unit)? = null,
        onCommerceCartCheckout: (suspend () -> Int)? = null,
        onNavigateTab: ((String) -> Boolean)? = null,
        visionCoordinatorProvider: (() -> VisionRuntimeCoordinator?) = { null },
        onSendLiveFrame: (suspend (jpegBytes: ByteArray, mimeType: String) -> Boolean)? = null,
    ): List<AgentTool> = listOf(
        object : AgentTool {
            override val name = "scale_get_status"
            override val description = "Read current weight (grams and active unit), temperature (°C or null), stability, flow rate (g/s), and connection state."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val s = snapshotProvider()
                val displayVal = ScaleFormatting.convertFromGrams(s.weightGrams, s.unit)
                return JSONObject()
                    .put("ok", true)
                    .put("connected", s.connected)
                    .put("weight_g", round2(s.weightGrams))
                    .put("display_weight", round2(displayVal))
                    .put("unit", s.unit.symbol)
                    .put("temp_c", s.tempCelsius?.let { round1(it) } ?: JSONObject.NULL)
                    .put("probe_attached", s.connected && s.tempCelsius != null)
                    .put("stable", s.isStable)
                    .put("flow_gs", round2(s.flowRateGs))
                    .put("held", s.isHeld)
                    .put("timer_running", s.timerRunning)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "scale_tare"
            override val description = "Tare/zero the active scale reading via runtime offset (safe; does not modify NVS calibration)."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val sent = transport.sendCommand(ScaleCommand.Tare)
                return JSONObject().put("ok", sent).put("cmd", "TARE").toString()
            }
        },
        object : AgentTool {
            override val name = "scale_ping"
            override val description = "Check Bluetooth link health with firmware v1.1 PING and return RTT, uptime, stream rate, and free heap."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val startedAt = System.currentTimeMillis()
                val ack = sendAndAwaitAck(transport, ScaleCommand.Ping, "PING")
                val rtt = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
                if (ack == null) {
                    return JSONObject().put("ok", false).put("error", "PING_TIMEOUT").toString()
                }
                return JSONObject()
                    .put("ok", ack.ok)
                    .put("rtt_ms", rtt)
                    .put("uptime_s", ack.uptimeSeconds ?: -1L)
                    .put("rate_hz", ack.rateHz ?: 20)
                    .put("heap_free", ack.heapFreeBytes ?: 0L)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "scale_get_device_health"
            override val description = "Read ESP32 firmware diagnostics via SYS_INFO (fw version, calibration status, HX711, DS18B20 probe, stream rate, free heap, partition)."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val ack = sendAndAwaitAck(transport, ScaleCommand.SysInfo, "SYS_INFO")
                    ?: return JSONObject().put("ok", false).put("error", "SYS_INFO_TIMEOUT").toString()
                return JSONObject()
                    .put("ok", ack.ok)
                    .put("fw", ack.firmwareVersion ?: "unknown")
                    .put("cal", ack.calibrated ?: false)
                    .put("hx711", ack.hx711Ready ?: false)
                    .put("temp_ok", ack.tempOk ?: false)
                    .put("rate_hz", ack.rateHz ?: 20)
                    .put("heap_free", ack.heapFreeBytes ?: 0L)
                    .put("part", ack.partition ?: "unknown")
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "scale_set_stream_rate"
            override val description = "Set ESP32 telemetry streaming frequency (firmware v1.1): 5, 10, or 20 Hz."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"hz\":{\"type\":\"INTEGER\",\"description\":\"5, 10, or 20\"}},\"required\":[\"hz\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val hz = runCatching { JSONObject(argsJson).optInt("hz", -1) }.getOrDefault(-1)
                if (hz !in ScaleProtocolCodec.SUPPORTED_STREAM_RATES_HZ) {
                    return JSONObject().put("ok", false).put("error", "UNSUPPORTED_HZ").toString()
                }
                val sent = transport.sendCommand(ScaleCommand.StreamRate(hz))
                return JSONObject().put("ok", sent).put("hz", hz).toString()
            }
        },
        object : AgentTool {
            override val name = "scale_set_unit"
            override val description = "Change display unit to g, oz, lb, or ml."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"unit\":{\"type\":\"STRING\",\"description\":\"g, oz, lb, or ml\"}},\"required\":[\"unit\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val raw = runCatching { JSONObject(argsJson).optString("unit") }.getOrDefault("")
                val unit = MassUnit.fromNameOrSymbol(raw)
                    ?: return JSONObject().put("ok", false).put("error", "INVALID_UNIT").toString()
                onSetUnit(unit)
                return JSONObject().put("ok", true).put("unit", unit.symbol).toString()
            }
        },
        object : AgentTool {
            override val name = "scale_hold_toggle"
            override val description = "Freeze or unfreeze the current weight readout."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val nowHeld = onToggleHold()
                return JSONObject().put("ok", true).put("held", nowHeld).toString()
            }
        },
        object : AgentTool {
            override val name = "scale_timer_control"
            override val description = "Control brew/scale timer: start, pause, or reset."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"action\":{\"type\":\"STRING\",\"description\":\"start, pause, or reset\"}},\"required\":[\"action\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val action = runCatching { JSONObject(argsJson).optString("action", "start") }
                    .getOrDefault("start")
                    .trim()
                    .lowercase()
                if (action !in ALLOWED_TIMER_ACTIONS) {
                    return JSONObject()
                        .put("ok", false)
                        .put("error", "INVALID_TIMER_ACTION")
                        .toString()
                }
                onTimerAction(action)
                return JSONObject().put("ok", true).put("action", action).toString()
            }
        },
        object : AgentTool {
            override val name = "maker_get_thermal_risk"
            override val description = "Check DS18B20 probe temperature and exothermic runaway risk (> 60°C)."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val s = snapshotProvider()
                val t = s.tempCelsius
                val risk = when {
                    !s.connected -> "SCALE_DISCONNECTED"
                    t == null -> "PROBE_DETACHED"
                    t >= s.thermalThresholdC -> "CRITICAL_RUNAWAY"
                    t >= s.thermalThresholdC - 10f -> "ELEVATED"
                    else -> "NORMAL"
                }
                return JSONObject()
                    .put("ok", true)
                    .put("connected", s.connected)
                    .put("temp_c", t?.let { round1(it) } ?: JSONObject.NULL)
                    .put("threshold_c", round1(s.thermalThresholdC))
                    .put("risk", risk)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "maker_calc_resin_ratio"
            override val description = "Calculate required Part B mass from live Part A weight and A:B mixing ratio."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"ratio_a\":{\"type\":\"NUMBER\"},\"ratio_b\":{\"type\":\"NUMBER\"}}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val aRatio = args.optDouble("ratio_a", 2.0).coerceAtLeast(0.1)
                val bRatio = args.optDouble("ratio_b", 1.0).coerceAtLeast(0.1)
                val partA = snapshotProvider().weightGrams.toDouble().coerceAtLeast(0.0)
                val partB = partA * (bRatio / aRatio)
                return JSONObject()
                    .put("ok", true)
                    .put("part_a_g", round2(partA.toFloat()))
                    .put("part_b_g", round2(partB.toFloat()))
                    .put("ratio", "$aRatio:$bRatio")
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "culinary_scale_bakers_formula"
            override val description = "Scale water, salt (2%), and yeast (1.2%) from live flour weight (100%)."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"water_pct\":{\"type\":\"NUMBER\"}}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val waterPct = runCatching { JSONObject(argsJson).optDouble("water_pct", 68.0) }.getOrDefault(68.0)
                val flour = snapshotProvider().weightGrams.toDouble().coerceAtLeast(0.0)
                return JSONObject()
                    .put("ok", true)
                    .put("flour_g", round2(flour.toFloat()))
                    .put("water_g", round2((flour * waterPct / 100.0).toFloat()))
                    .put("salt_g", round2((flour * 0.02).toFloat()))
                    .put("yeast_g", round2((flour * 0.012).toFloat()))
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "measurement_get_recent"
            override val description = "Get recent saved measurement logs from Room database."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val logs = database.measurementLogDao().getRecent(5)
                val arr = JSONArray()
                logs.forEach {
                    arr.put(
                        JSONObject()
                            .put("label", it.label)
                            .put("category", it.category)
                            .put("weight_g", it.weightGrams.toDouble()),
                    )
                }
                return JSONObject().put("ok", true).put("logs", arr).toString()
            }
        },
        object : AgentTool {
            override val name = "measurement_log_save"
            override val description = "Save the current weight & temperature measurement to local Room database."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"label\":{\"type\":\"STRING\"},\"category\":{\"type\":\"STRING\"}}}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val s = snapshotProvider()
                val label = args.optString("label", "AI Log").ifBlank { "AI Log" }
                val cat = args.optString("category", "GENERAL").ifBlank { "GENERAL" }
                val id = database.measurementLogDao().insert(
                    MeasurementLogEntity(
                        category = cat,
                        label = label,
                        weightGrams = s.weightGrams,
                        tempCelsius = s.tempCelsius,
                        loggedAtMs = System.currentTimeMillis(),
                    ),
                )
                onObservation(cat, label, s.weightGrams, s.tempCelsius, s.unit.symbol)
                return JSONObject().put("ok", true).put("id", id).put("weight_g", round2(s.weightGrams)).toString()
            }
        },
        object : AgentTool {
            override val name = "memory_save"
            override val description = "Save or update a persistent user memory/preference across app restarts (e.g. favorite brew ratio, recipe, habit)."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"key\":{\"type\":\"STRING\",\"description\":\"Short topic key\"},\"content\":{\"type\":\"STRING\",\"description\":\"Fact or preference to remember\"},\"category\":{\"type\":\"STRING\",\"description\":\"PREFERENCE, HABIT, CONTEXT, or RECIPE\"}},\"required\":[\"key\",\"content\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val rawKey = args.optString("key", "").trim()
                val content = args.optString("content", "").trim().take(240)
                if (rawKey.isEmpty() || content.isEmpty()) {
                    return JSONObject().put("ok", false).put("error", "MISSING_KEY_OR_CONTENT").toString()
                }
                val key = PatternLearnerEngine.normalizeKey(rawKey)
                val rawCat = args.optString("category", "CONTEXT").trim().uppercase()
                val cat = if (rawCat in ALLOWED_MEMORY_CATEGORIES) rawCat else "CONTEXT"
                val existing = database.agentMemoryDao().getByKey(key)
                val now = System.currentTimeMillis()
                val id = database.agentMemoryDao().upsert(
                    AgentMemoryEntity(
                        id = existing?.id ?: 0,
                        key = key,
                        category = cat,
                        content = content,
                        confidence = 1.0f,
                        source = if (existing?.source == "USER") "USER" else "AI",
                        hitCount = (existing?.hitCount ?: 0) + 1,
                        pinned = existing?.pinned ?: false,
                        updatedAtMs = now,
                    ),
                )
                onMemoryChanged("$key: $content")
                return JSONObject().put("ok", true).put("id", id).put("key", key).put("content", content).toString()
            }
        },
        object : AgentTool {
            override val name = "memory_list"
            override val description = "List saved persistent memories and learned user preferences."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val list = database.agentMemoryDao().getTopForContext(15)
                val arr = JSONArray()
                list.forEach {
                    arr.put(
                        JSONObject()
                            .put("id", it.id)
                            .put("key", it.key)
                            .put("category", it.category)
                            .put("content", it.content)
                            .put("source", it.source)
                            .put("pinned", it.pinned),
                    )
                }
                return JSONObject().put("ok", true).put("memories", arr).toString()
            }
        },
        object : AgentTool {
            override val name = "memory_delete"
            override val description = "Delete a saved memory entry by key."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"key\":{\"type\":\"STRING\"}},\"required\":[\"key\"]}"
            override val safetyLevel = ToolSafetyLevel.CONFIRM_REQUIRED
            override suspend fun execute(argsJson: String): String {
                val rawKey = runCatching { JSONObject(argsJson).optString("key", "") }.getOrDefault("")
                val key = PatternLearnerEngine.normalizeKey(rawKey)
                val removed = database.agentMemoryDao().deleteByKey(key)
                return JSONObject().put("ok", removed > 0).put("key", key).put("deleted", removed).toString()
            }
        },
        object : AgentTool {
            override val name = "note_save"
            override val description = "Save a structured note directly to Library Notes (use attach_live_scale=false for general chat answers/recipes/lists)."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"title\":{\"type\":\"STRING\"},\"body\":{\"type\":\"STRING\"},\"category\":{\"type\":\"STRING\",\"description\":\"GENERAL, BARISTA, CULINARY, RESIN, or IDEA\"},\"attach_live_scale\":{\"type\":\"BOOLEAN\"},\"pinned\":{\"type\":\"BOOLEAN\"}},\"required\":[\"title\",\"body\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val title = args.optString("title", "").trim().take(80)
                val body = args.optString("body", "").trim().take(4000)
                if (title.isEmpty() && body.isEmpty()) {
                    return JSONObject().put("ok", false).put("error", "EMPTY_NOTE").toString()
                }
                val finalTitle = title.ifEmpty { body.take(36) }
                val rawCat = args.optString("category", "GENERAL").trim().uppercase()
                val cat = if (rawCat in ALLOWED_NOTE_CATEGORIES) rawCat else "GENERAL"
                val s = snapshotProvider()
                val attach = if (args.has("attach_live_scale")) {
                    args.optBoolean("attach_live_scale", false)
                } else {
                    s.connected && s.weightGrams >= 1.0f
                }
                val pinned = args.optBoolean("pinned", false)
                val w = if (attach && s.connected) s.weightGrams else null
                val t = if (attach && s.connected) s.tempCelsius else null
                val now = System.currentTimeMillis()
                val id = database.agentNoteDao().insert(
                    AgentNoteEntity(
                        title = finalTitle,
                        body = body.ifEmpty { finalTitle },
                        category = cat,
                        weightGrams = w,
                        tempCelsius = t,
                        pinned = pinned,
                        createdAtMs = now,
                        updatedAtMs = now,
                    ),
                )
                if (w != null) onObservation(cat, finalTitle, w, t, s.unit.symbol)
                onMemoryChanged("note:$finalTitle")
                return JSONObject()
                    .put("ok", true)
                    .put("id", id)
                    .put("title", finalTitle)
                    .put("category", cat)
                    .put("weight_g", w?.let { round2(it) } ?: JSONObject.NULL)
                    .put("temp_c", t?.let { round1(it) } ?: JSONObject.NULL)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "note_get"
            override val description = "Read the full, untruncated content of a saved note by numeric ID or title search query."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"id\":{\"type\":\"INTEGER\"},\"query\":{\"type\":\"STRING\"}}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val id = args.optLong("id", -1L)
                val query = args.optString("query", "").trim()
                val note = when {
                    id > 0L -> database.agentNoteDao().getById(id)
                    query.isNotEmpty() -> database.agentNoteDao().search(query, 1).firstOrNull()
                    else -> database.agentNoteDao().getPinnedOrRecent(1).firstOrNull()
                } ?: return JSONObject().put("ok", false).put("error", "NOTE_NOT_FOUND").toString()
                return JSONObject()
                    .put("ok", true)
                    .put("id", note.id)
                    .put("title", note.title)
                    .put("body", note.body)
                    .put("category", note.category)
                    .put("pinned", note.pinned)
                    .put("weight_g", note.weightGrams?.let { round2(it) } ?: JSONObject.NULL)
                    .put("temp_c", note.tempCelsius?.let { round1(it) } ?: JSONObject.NULL)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "note_append"
            override val description = "Append additional text to an existing note by ID or title query (or create it if missing)."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"id\":{\"type\":\"INTEGER\"},\"query\":{\"type\":\"STRING\"},\"title\":{\"type\":\"STRING\"},\"append_text\":{\"type\":\"STRING\"},\"category\":{\"type\":\"STRING\"}},\"required\":[\"append_text\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val id = args.optLong("id", -1L)
                val query = args.optString("query", "").trim()
                val appendText = args.optString("append_text", "").trim()
                if (appendText.isEmpty()) {
                    return JSONObject().put("ok", false).put("error", "EMPTY_APPEND_TEXT").toString()
                }
                val existing = when {
                    id > 0L -> database.agentNoteDao().getById(id)
                    query.isNotEmpty() -> database.agentNoteDao().search(query, 1).firstOrNull()
                    else -> null
                }
                val now = System.currentTimeMillis()
                return if (existing != null) {
                    val mergedBody = buildString {
                        if (existing.body.isNotBlank()) {
                            append(existing.body.trimEnd())
                            append("\n")
                        }
                        append(appendText)
                    }.take(4000)
                    database.agentNoteDao().updateFull(
                        id = existing.id,
                        title = existing.title,
                        body = mergedBody,
                        category = existing.category,
                        weightGrams = existing.weightGrams,
                        tempCelsius = existing.tempCelsius,
                        updatedAtMs = now,
                    )
                    onMemoryChanged("note:${existing.title}")
                    JSONObject().put("ok", true).put("id", existing.id).put("title", existing.title).put("created", false).toString()
                } else {
                    val title = args.optString("title", query).trim().ifBlank { appendText.take(36) }.take(80)
                    val cat = args.optString("category", "GENERAL").uppercase().ifBlank { "GENERAL" }
                    val newId = database.agentNoteDao().insert(
                        AgentNoteEntity(
                            title = title,
                            body = appendText.take(4000),
                            category = cat,
                            pinned = false,
                            createdAtMs = now,
                            updatedAtMs = now,
                        ),
                    )
                    onMemoryChanged("note:$title")
                    JSONObject().put("ok", true).put("id", newId).put("title", title).put("created", true).toString()
                }
            }
        },
        object : AgentTool {
            override val name = "note_list"
            override val description = "List pinned and recent saved notes."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val list = database.agentNoteDao().getPinnedOrRecent(10)
                val arr = JSONArray()
                list.forEach {
                    arr.put(
                        JSONObject()
                            .put("id", it.id)
                            .put("title", it.title)
                            .put("body", it.body.take(140))
                            .put("category", it.category)
                            .put("weight_g", it.weightGrams?.let { w -> round2(w) } ?: JSONObject.NULL)
                            .put("temp_c", it.tempCelsius?.let { t -> round1(t) } ?: JSONObject.NULL)
                            .put("pinned", it.pinned),
                    )
                }
                return JSONObject().put("ok", true).put("notes", arr).toString()
            }
        },
        object : AgentTool {
            override val name = "note_search"
            override val description = "Search saved notes by keyword in title, body, or category."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"query\":{\"type\":\"STRING\"}},\"required\":[\"query\"]}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val query = runCatching { JSONObject(argsJson).optString("query", "") }.getOrDefault("").trim()
                val list = database.agentNoteDao().search(query, 10)
                val arr = JSONArray()
                list.forEach {
                    arr.put(
                        JSONObject()
                            .put("id", it.id)
                            .put("title", it.title)
                            .put("body", it.body.take(140))
                            .put("category", it.category),
                    )
                }
                return JSONObject().put("ok", true).put("notes", arr).toString()
            }
        },
        object : AgentTool {
            override val name = "note_delete"
            override val description = "Delete a note by its numeric ID."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"id\":{\"type\":\"INTEGER\"}},\"required\":[\"id\"]}"
            override val safetyLevel = ToolSafetyLevel.CONFIRM_REQUIRED
            override suspend fun execute(argsJson: String): String {
                val id = runCatching { JSONObject(argsJson).optLong("id", -1L) }.getOrDefault(-1L)
                if (id <= 0L) return JSONObject().put("ok", false).put("error", "INVALID_ID").toString()
                database.agentNoteDao().deleteById(id)
                return JSONObject().put("ok", true).put("deleted_id", id).toString()
            }
        },
        object : AgentTool {
            override val name = "pattern_get_summary"
            override val description = "Return learned recurring weighing habits, preferred units, and typical weights/temperatures."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val list = database.scalePatternDao().getTopPatterns(minSamples = 1, limit = 8)
                val arr = JSONArray()
                list.forEach {
                    arr.put(
                        JSONObject()
                            .put("key", it.patternKey)
                            .put("domain", it.domain)
                            .put("label", it.label)
                            .put("typical_weight_g", it.typicalWeightGrams?.let { w -> round2(w) } ?: JSONObject.NULL)
                            .put("typical_temp_c", it.typicalTempC?.let { t -> round1(t) } ?: JSONObject.NULL)
                            .put("unit", it.typicalUnit ?: JSONObject.NULL)
                            .put("count", it.sampleCount),
                    )
                }
                return JSONObject().put("ok", true).put("patterns", arr).toString()
            }
        },
        object : AgentTool {
            override val name = "note_update"
            override val description = "Update an existing note by ID or title query, optionally attaching live weight and temperature."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"id\":{\"type\":\"INTEGER\"},\"query\":{\"type\":\"STRING\"},\"title\":{\"type\":\"STRING\"},\"body\":{\"type\":\"STRING\"},\"category\":{\"type\":\"STRING\"},\"attach_live_scale\":{\"type\":\"BOOLEAN\"}}}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val id = args.optLong("id", -1L)
                val query = args.optString("query", "").trim()
                val existing = when {
                    id > 0L -> database.agentNoteDao().getById(id)
                    query.isNotEmpty() -> database.agentNoteDao().search(query, 1).firstOrNull()
                    else -> null
                } ?: return JSONObject().put("ok", false).put("error", "NOTE_NOT_FOUND").toString()
                val title = args.optString("title", existing.title).ifBlank { existing.title }.take(80)
                val body = args.optString("body", existing.body).ifBlank { existing.body }.take(4000)
                val cat = args.optString("category", existing.category).uppercase().ifBlank { existing.category }
                val attach = args.optBoolean("attach_live_scale", false)
                val s = snapshotProvider()
                val w = if (attach && s.connected) s.weightGrams else existing.weightGrams
                val t = if (attach && s.connected) s.tempCelsius else existing.tempCelsius
                database.agentNoteDao().updateFull(existing.id, title, body, cat, w, t, System.currentTimeMillis())
                onMemoryChanged("note:$title")
                return JSONObject()
                    .put("ok", true)
                    .put("id", existing.id)
                    .put("title", title)
                    .put("weight_g", w?.let { round2(it) } ?: JSONObject.NULL)
                    .put("temp_c", t?.let { round1(it) } ?: JSONObject.NULL)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "price_save"
            override val description = "Save or update an item unit price directly in Commerce Price List (e.g. per kg, ons/100g, g, or oz)."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"display_name\":{\"type\":\"STRING\"},\"item_key\":{\"type\":\"STRING\"},\"price_per_base_unit\":{\"type\":\"INTEGER\"},\"base_unit_grams\":{\"type\":\"NUMBER\"},\"base_unit_label\":{\"type\":\"STRING\",\"description\":\"kg, ons, 100g, g, or oz\"},\"currency\":{\"type\":\"STRING\"},\"aliases\":{\"type\":\"STRING\"},\"typical_weight_g\":{\"type\":\"NUMBER\"}},\"required\":[\"display_name\",\"price_per_base_unit\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val saved = upsertPriceFromJson(args, database, onActiveItemHint)
                    ?: return JSONObject().put("ok", false).put("error", "INVALID_PRICE").toString()
                onMemoryChanged("price:${saved.getString("item_key")}")
                return saved.toString()
            }
        },
        object : AgentTool {
            override val name = "price_save_batch"
            override val description = "Save or update multiple item prices at once into the Commerce Price List (ideal for saving price lists from chat)."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"items\":{\"type\":\"ARRAY\",\"description\":\"List of item prices to save\",\"items\":{\"type\":\"OBJECT\",\"properties\":{\"display_name\":{\"type\":\"STRING\"},\"price_per_base_unit\":{\"type\":\"INTEGER\"},\"base_unit_label\":{\"type\":\"STRING\",\"description\":\"kg, ons, 100g, g, or oz\"},\"base_unit_grams\":{\"type\":\"NUMBER\"},\"currency\":{\"type\":\"STRING\"},\"aliases\":{\"type\":\"STRING\"}},\"required\":[\"display_name\",\"price_per_base_unit\"]}}},\"required\":[\"items\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val arr = args.optJSONArray("items")
                    ?: return JSONObject().put("ok", false).put("error", "MISSING_ITEMS_ARRAY").toString()
                if (arr.length() > MAX_PRICE_BATCH_ITEMS) {
                    return JSONObject()
                        .put("ok", false)
                        .put("error", "BATCH_TOO_LARGE")
                        .put("max_items", MAX_PRICE_BATCH_ITEMS)
                        .toString()
                }
                val savedArr = JSONArray()
                val names = mutableListOf<String>()
                var skipped = 0
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i)
                    if (obj == null) {
                        skipped++
                        continue
                    }
                    val saved = upsertPriceFromJson(obj, database, onActiveItemHint)
                    if (saved != null) {
                        savedArr.put(saved)
                        names.add(saved.optString("display_name"))
                    } else {
                        skipped++
                    }
                }
                if (savedArr.length() == 0) {
                    return JSONObject().put("ok", false).put("error", "NO_VALID_ITEMS").put("skipped", skipped).toString()
                }
                onMemoryChanged("prices_batch:${savedArr.length()}")
                return JSONObject()
                    .put("ok", true)
                    .put("saved_count", savedArr.length())
                    .put("skipped", skipped)
                    .put("summary", names.joinToString(", "))
                    .put("items", savedArr)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "price_lookup"
            override val description = "Search or list saved item prices from local Room database."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"query\":{\"type\":\"STRING\"}}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val query = runCatching { JSONObject(argsJson).optString("query", "") }.getOrDefault("").trim()
                val list = if (query.isEmpty()) database.itemPriceDao().getAll() else database.itemPriceDao().search(query, 10)
                val arr = JSONArray()
                list.forEach {
                    arr.put(
                        JSONObject()
                            .put("id", it.id)
                            .put("item_key", it.itemKey)
                            .put("display_name", it.displayName)
                            .put("price_per_base_unit", it.pricePerBaseUnit)
                            .put("base_unit_grams", it.baseUnitGrams.toDouble())
                            .put("base_unit_label", it.baseUnitLabel)
                            .put("currency", it.currency)
                            .put("use_count", it.useCount),
                    )
                }
                return JSONObject().put("ok", true).put("prices", arr).toString()
            }
        },
        object : AgentTool {
            override val name = "price_calculate_live"
            override val description = "Calculate total estimated price for the live net weight using saved item prices."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"query\":{\"type\":\"STRING\"}}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val query = runCatching { JSONObject(argsJson).optString("query", "") }.getOrDefault("").trim()
                val items = database.itemPriceDao().getAll().map { it.toDomain() }
                val s = snapshotProvider()
                val ranked = ContainerAndPriceMatcher.rankPriceCandidates(
                    netGrams = s.weightGrams.coerceAtLeast(0f),
                    items = items,
                    activeItemHint = query.ifBlank { null },
                    maxResults = 1,
                )
                val best = ranked.firstOrNull()
                    ?: return JSONObject().put("ok", false).put("error", "NO_MATCHING_PRICE").toString()
                if (query.isNotBlank()) onActiveItemHint(best.item.displayName)
                return JSONObject()
                    .put("ok", true)
                    .put("item_key", best.item.itemKey)
                    .put("display_name", best.item.displayName)
                    .put("net_weight_g", round2(best.netWeightGrams))
                    .put("estimated_total", best.estimatedTotal)
                    .put("currency", best.item.currency)
                    .put("is_stale", best.isStale)
                    .put("age_days", best.ageDays)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "price_delete"
            override val description = "Delete a saved item price by numeric ID, key, or display name."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"id\":{\"type\":\"INTEGER\"},\"query\":{\"type\":\"STRING\"}}}"
            override val safetyLevel = ToolSafetyLevel.CONFIRM_REQUIRED
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val id = args.optLong("id", -1L)
                val q = args.optString("query", "").trim()
                if (id > 0L) {
                    database.itemPriceDao().deleteById(id)
                    return JSONObject().put("ok", true).put("deleted", 1).put("id", id).toString()
                }
                if (q.isEmpty()) return JSONObject().put("ok", false).put("error", "MISSING_QUERY_OR_ID").toString()
                val key = PatternLearnerEngine.normalizeKey(q)
                var removed = database.itemPriceDao().deleteByKey(key)
                if (removed == 0) {
                    val match = database.itemPriceDao().search(q, 1).firstOrNull()
                    if (match != null) {
                        database.itemPriceDao().deleteById(match.id)
                        removed = 1
                    }
                }
                return JSONObject().put("ok", removed > 0).put("deleted", removed).toString()
            }
        },
        object : AgentTool {
            override val name = "commerce_select_item"
            override val description = "Select an active saved item in the Commerce (Niaga) POS calculator by ID or name query."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"id\":{\"type\":\"INTEGER\"},\"query\":{\"type\":\"STRING\"}}}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val id = args.optLong("id", -1L)
                val query = args.optString("query", "").trim()
                val all = database.itemPriceDao().getAll()
                val picked = when {
                    id > 0L -> all.firstOrNull { it.id == id }
                    query.isNotEmpty() -> {
                        val norm = PatternLearnerEngine.normalizeKey(query)
                        all.firstOrNull { it.itemKey == norm }
                            ?: all.firstOrNull { it.displayName.contains(query, ignoreCase = true) }
                            ?: database.itemPriceDao().search(query, 1).firstOrNull()
                    }
                    else -> all.firstOrNull()
                } ?: return JSONObject().put("ok", false).put("error", "ITEM_NOT_FOUND").toString()

                onActiveItemHint(picked.displayName)
                onCommerceSelectItem?.invoke(picked.id, picked.displayName)
                val s = snapshotProvider()
                val est = ContainerAndPriceMatcher.estimatePrice(s.weightGrams.coerceAtLeast(0f), picked.toDomain())
                return JSONObject()
                    .put("ok", true)
                    .put("id", picked.id)
                    .put("display_name", picked.displayName)
                    .put("price_per_base_unit", picked.pricePerBaseUnit)
                    .put("base_unit_label", picked.baseUnitLabel)
                    .put("live_weight_g", round2(s.weightGrams))
                    .put("estimated_total", est.estimatedTotal)
                    .put("currency", picked.currency)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "commerce_cart_add"
            override val description = "Add an item to the Commerce (Niaga) POS session cart using live scale weight or explicit weight/total."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"item_name\":{\"type\":\"STRING\"},\"weight_g\":{\"type\":\"NUMBER\"},\"total_amount\":{\"type\":\"INTEGER\"},\"currency\":{\"type\":\"STRING\"}}}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val addFn = onCommerceCartAdd
                    ?: return JSONObject().put("ok", false).put("error", "COMMERCE_CART_UNAVAILABLE").toString()
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val s = snapshotProvider()
                val rawName = args.optString("item_name", "").trim()
                val explicitWeight = if (args.has("weight_g") && !args.isNull("weight_g")) {
                    args.optDouble("weight_g").takeIf { it.isFinite() }?.toFloat()?.coerceIn(0f, MAX_WEIGHT_GRAMS)
                } else {
                    null
                }
                val weightG = (explicitWeight ?: s.weightGrams).takeIf { it.isFinite() }?.coerceIn(0f, MAX_WEIGHT_GRAMS) ?: 0f
                val explicitTotal = if (args.has("total_amount") && !args.isNull("total_amount")) {
                    val rawTotal = args.optLong("total_amount", -1L)
                    if (rawTotal in 0L..MAX_CART_TOTAL_AMOUNT) rawTotal else -1L
                } else {
                    -1L
                }
                val currency = args.optString("currency", "IDR").uppercase().ifBlank { "IDR" }.take(6)

                if (rawName.isNotEmpty() && explicitTotal >= 0L) {
                    addFn(rawName, weightG, explicitTotal, currency)
                    return JSONObject()
                        .put("ok", true)
                        .put("item_name", rawName)
                        .put("weight_g", round2(weightG))
                        .put("total_amount", explicitTotal)
                        .put("currency", currency)
                        .toString()
                }

                val items = database.itemPriceDao().getAll().map { it.toDomain() }
                val best = ContainerAndPriceMatcher.rankPriceCandidates(
                    netGrams = weightG.coerceAtLeast(2.1f),
                    items = items,
                    activeItemHint = rawName.ifBlank { null },
                    maxResults = 1,
                ).firstOrNull() ?: return JSONObject().put("ok", false).put("error", "NO_MATCHING_ITEM_OR_TOTAL").toString()

                val computed = ContainerAndPriceMatcher.estimatePrice(weightG, best.item)
                addFn(best.item.displayName, weightG, computed.estimatedTotal, best.item.currency)
                return JSONObject()
                    .put("ok", true)
                    .put("item_name", best.item.displayName)
                    .put("weight_g", round2(weightG))
                    .put("total_amount", computed.estimatedTotal)
                    .put("currency", best.item.currency)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "commerce_cart_list"
            override val description = "List items currently in the Commerce (Niaga) POS session cart and their subtotal."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val listFn = onCommerceCartList
                    ?: return JSONObject().put("ok", false).put("error", "COMMERCE_CART_UNAVAILABLE").toString()
                val items = listFn()
                val arr = JSONArray()
                var subtotal = 0L
                items.forEach { row ->
                    subtotal += row.totalAmount
                    arr.put(
                        JSONObject()
                            .put("id", row.id)
                            .put("item_name", row.itemName)
                            .put("weight_g", round2(row.weightGrams))
                            .put("total_amount", row.totalAmount)
                            .put("currency", row.currency),
                    )
                }
                return JSONObject()
                    .put("ok", true)
                    .put("count", items.size)
                    .put("subtotal", subtotal)
                    .put("items", arr)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "commerce_cart_checkout"
            override val description = "Commit all items in the Commerce POS session cart to persistent PRICE history logs and clear the cart."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val checkoutFn = onCommerceCartCheckout
                    ?: return JSONObject().put("ok", false).put("error", "COMMERCE_CART_UNAVAILABLE").toString()
                val committed = checkoutFn()
                return JSONObject().put("ok", true).put("committed_count", committed).toString()
            }
        },
        object : AgentTool {
            override val name = "commerce_cart_clear"
            override val description = "Clear all items from the active Commerce POS session cart."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val clearFn = onCommerceCartClear
                    ?: return JSONObject().put("ok", false).put("error", "COMMERCE_CART_UNAVAILABLE").toString()
                clearFn()
                return JSONObject().put("ok", true).toString()
            }
        },
        object : AgentTool {
            override val name = "barista_get_brew_metrics"
            override val description = "Read live Barista brew state, FSM mode, dose, yield, target water, ratio, elapsed time, flow rate, thermal zone, active recipe, and coach stage."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"coffee_dose_g\":{\"type\":\"NUMBER\"},\"ratio\":{\"type\":\"NUMBER\",\"description\":\"Water-to-coffee ratio e.g. 15 or 16\"}}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val s = snapshotProvider()
                val bState = baristaController?.state?.value
                val snap = bState?.snapshot
                val dose = if (args.has("coffee_dose_g")) {
                    args.optDouble("coffee_dose_g", 15.0).coerceAtLeast(0.5)
                } else {
                    (snap?.doseGrams ?: 15f).toDouble()
                }
                val ratio = if (args.has("ratio")) {
                    args.optDouble("ratio", 15.0).coerceIn(0.5, 40.0)
                } else {
                    (snap?.targetRatio ?: 15f).toDouble()
                }
                val targetWater = dose * ratio
                val currentG = (snap?.currentWeightGrams ?: s.weightGrams).toDouble().coerceAtLeast(0.0)
                val remainingG = (targetWater - currentG).coerceAtLeast(0.0)
                val res = JSONObject()
                    .put("ok", true)
                    .put("mode", snap?.mode?.name ?: "POUR_OVER")
                    .put("state", snap?.state?.name ?: "IDLE")
                    .put("dose_g", round2(dose.toFloat()))
                    .put("ratio", round1(ratio.toFloat()))
                    .put("live_ratio", round1(snap?.liveRatio ?: if (dose > 0.0) (currentG / dose).toFloat() else 0f))
                    .put("target_water_g", round1(targetWater.toFloat()))
                    .put("current_weight_g", round2(currentG.toFloat()))
                    .put("remaining_water_g", round1(remainingG.toFloat()))
                    .put("elapsed_s", ((snap?.elapsedMillis ?: 0L) / 1000L).toInt())
                    .put("flow_gs", round2(snap?.flowRateGs ?: s.flowRateGs))
                    .put("temp_c", s.tempCelsius?.let { round1(it) } ?: JSONObject.NULL)
                    .put("thermal_zone", bState?.thermalZone?.name ?: "NO_PROBE")
                    .put("ratio_kind", snap?.ratioKind?.name ?: "POWDER_WATER")
                    .put("saturation_s", ((snap?.saturationElapsedMillis ?: 0L) / 1000L).toInt())
                    .put("saturation_slow", snap?.saturationSlowWarning ?: false)
                    .put("countdown_s", snap?.countdownRemainingSeconds ?: JSONObject.NULL)
                    .put("active_bean", bState?.activeBeanName ?: JSONObject.NULL)
                    .put("is_replaying", bState?.isReplaying ?: false)
                    .put("last_cue", bState?.lastAdvisorCue?.name ?: JSONObject.NULL)
                    .put("active_recipe", bState?.activeRecipe?.recipe?.title ?: JSONObject.NULL)
                bState?.coachStatus?.activeStage?.let { st ->
                    res.put("active_stage", st.title)
                        .put("stage_target_g", round1(st.targetCumulativeGrams))
                        .put("stage_remaining_s", bState.coachStatus?.remainingStageSeconds ?: 0)
                }
                return res.toString()
            }
        },
        object : AgentTool {
            override val name = "barista_set_mode"
            override val description = "Switch Barista brewing mode between MANUAL, POUR_OVER, and ESPRESSO."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"mode\":{\"type\":\"STRING\",\"description\":\"MANUAL, POUR_OVER, or ESPRESSO\"}},\"required\":[\"mode\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val ctrl = baristaController
                    ?: return JSONObject().put("ok", false).put("error", "BARISTA_UNAVAILABLE").toString()
                val raw = runCatching { JSONObject(argsJson).optString("mode") }.getOrDefault("").trim().uppercase()
                val mode = when (raw) {
                    "MANUAL" -> BaristaBrewMode.MANUAL
                    "POUR_OVER", "POUROVER", "V60" -> BaristaBrewMode.POUR_OVER
                    "ESPRESSO" -> BaristaBrewMode.ESPRESSO
                    else -> return JSONObject().put("ok", false).put("error", "INVALID_MODE").toString()
                }
                ctrl.setMode(mode)
                return JSONObject().put("ok", true).put("mode", mode.name).toString()
            }
        },
        object : AgentTool {
            override val name = "barista_configure_brew"
            override val description = "Set Barista coffee dose (grams) and target brew ratio (e.g. 15 for 1:15 or 2 for espresso 1:2)."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"dose_g\":{\"type\":\"NUMBER\"},\"ratio\":{\"type\":\"NUMBER\"},\"lock_arm\":{\"type\":\"BOOLEAN\"}},\"required\":[\"dose_g\",\"ratio\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val ctrl = baristaController
                    ?: return JSONObject().put("ok", false).put("error", "BARISTA_UNAVAILABLE").toString()
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val dose = args.optDouble("dose_g", 15.0).toFloat().coerceIn(0.5f, 500f)
                val ratio = args.optDouble("ratio", 15.0).toFloat().coerceIn(0.5f, 40f)
                val lockArm = args.optBoolean("lock_arm", false)
                ctrl.configureDoseAndRatio(dose, ratio, lockAndArm = lockArm)
                val snap = ctrl.state.value.snapshot
                return JSONObject()
                    .put("ok", true)
                    .put("dose_g", round2(snap.doseGrams))
                    .put("ratio", round1(snap.targetRatio))
                    .put("target_water_g", round1(snap.targetWaterGrams))
                    .put("state", snap.state.name)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "barista_brew_control"
            override val description = "Control the Barista brew session: start, pause, resume, freeze, reset, or lock_dose."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"action\":{\"type\":\"STRING\",\"description\":\"start, pause, resume, freeze, reset, or lock_dose\"}},\"required\":[\"action\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val ctrl = baristaController
                    ?: return JSONObject().put("ok", false).put("error", "BARISTA_UNAVAILABLE").toString()
                val action = runCatching { JSONObject(argsJson).optString("action") }
                    .getOrDefault("")
                    .trim()
                    .lowercase()
                when (action) {
                    "start" -> ctrl.startBrewing()
                    "pause" -> ctrl.pauseBrewing()
                    "resume" -> ctrl.resumeBrewing()
                    "freeze", "stop", "finish" -> ctrl.stopAndFreeze()
                    "reset" -> ctrl.reset()
                    "lock_dose", "lock", "arm" -> ctrl.lockDoseAndArm()
                    else -> return JSONObject().put("ok", false).put("error", "INVALID_ACTION").toString()
                }
                return JSONObject()
                    .put("ok", true)
                    .put("action", action)
                    .put("state", ctrl.state.value.snapshot.state.name)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "barista_list_recipes"
            override val description = "List built-in and custom Barista brewing recipes (optional filter by method or favorite_only)."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"method\":{\"type\":\"STRING\",\"description\":\"POUR_OVER, ESPRESSO, or IMMERSION\"},\"favorite_only\":{\"type\":\"BOOLEAN\"}}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val methodFilter = args.optString("method").trim().uppercase().takeIf { it.isNotEmpty() }
                val favOnly = args.optBoolean("favorite_only", false)
                val all = database.baristaRecipeDao().getAllRecipesWithSteps()
                    .filter { b ->
                        (methodFilter == null || b.recipe.method.equals(methodFilter, ignoreCase = true)) &&
                            (!favOnly || b.recipe.isFavorite)
                    }
                val arr = JSONArray()
                all.take(25).forEach { b ->
                    val r = b.recipe
                    arr.put(
                        JSONObject()
                            .put("id", r.id)
                            .put("title", r.title)
                            .put("method", r.method)
                            .put("dose_g", round1(r.coffeeWeightGrams))
                            .put("water_g", round1(r.targetWaterGrams))
                            .put("ratio", round1(r.targetRatio))
                            .put("steps", b.steps.size)
                            .put("favorite", r.isFavorite),
                    )
                }
                return JSONObject().put("ok", true).put("count", all.size).put("recipes", arr).toString()
            }
        },
        object : AgentTool {
            override val name = "barista_load_recipe"
            override val description = "Load a Barista brewing recipe into the active Brew screen by recipe_id or title query."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"recipe_id\":{\"type\":\"STRING\"},\"query\":{\"type\":\"STRING\"}}}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val ctrl = baristaController
                    ?: return JSONObject().put("ok", false).put("error", "BARISTA_UNAVAILABLE").toString()
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val recipeId = args.optString("recipe_id").trim()
                val query = args.optString("query").trim()
                val bundle = when {
                    recipeId.isNotEmpty() -> database.baristaRecipeDao().getRecipeWithSteps(recipeId)
                    query.isNotEmpty() -> database.baristaRecipeDao().searchRecipes(query).firstOrNull()
                    else -> database.baristaRecipeDao().getAllRecipesWithSteps().firstOrNull()
                } ?: return JSONObject().put("ok", false).put("error", "RECIPE_NOT_FOUND").toString()
                ctrl.loadRecipe(bundle)
                val r = bundle.recipe
                return JSONObject()
                    .put("ok", true)
                    .put("recipe_id", r.id)
                    .put("title", r.title)
                    .put("method", r.method)
                    .put("dose_g", round1(r.coffeeWeightGrams))
                    .put("target_water_g", round1(r.targetWaterGrams))
                    .put("steps", bundle.steps.size)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "barista_save_recipe"
            override val description = "Create and save a custom multi-stage Barista brewing recipe."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"title\":{\"type\":\"STRING\"},\"method\":{\"type\":\"STRING\",\"description\":\"POUR_OVER, ESPRESSO, or IMMERSION\"},\"dose_g\":{\"type\":\"NUMBER\"},\"water_g\":{\"type\":\"NUMBER\"},\"steps\":{\"type\":\"ARRAY\",\"items\":{\"type\":\"OBJECT\",\"properties\":{\"title\":{\"type\":\"STRING\"},\"target_g\":{\"type\":\"NUMBER\"},\"duration_s\":{\"type\":\"INTEGER\"},\"instruction\":{\"type\":\"STRING\"}}}}},\"required\":[\"title\",\"dose_g\",\"water_g\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val title = args.optString("title").trim().ifBlank { "Custom Brew" }.take(60)
                val rawMethod = args.optString("method", "POUR_OVER").trim().uppercase()
                val method = if (rawMethod in setOf("POUR_OVER", "ESPRESSO", "IMMERSION")) rawMethod else "POUR_OVER"
                val dose = args.optDouble("dose_g", 15.0).toFloat().coerceIn(1f, 300f)
                val water = args.optDouble("water_g", 225.0).toFloat().coerceIn(1f, 5000f)
                val recipeId = "ai-${UUID.randomUUID()}"
                val stepsArr = args.optJSONArray("steps")
                var cursorSec = 0
                val steps = if (stepsArr != null && stepsArr.length() > 0) {
                    buildList {
                        for (i in 0 until minOf(stepsArr.length(), 10)) {
                            val obj = stepsArr.optJSONObject(i) ?: continue
                            val dur = obj.optInt("duration_s", 35).coerceIn(5, 600)
                            val targetG = obj.optDouble("target_g", water.toDouble()).toFloat().coerceIn(1f, 5000f)
                            add(
                                BaristaRecipeStepEntity(
                                    id = "$recipeId-step-${i + 1}",
                                    recipeId = recipeId,
                                    stepOrder = i + 1,
                                    title = obj.optString("title").trim().ifBlank { "Stage ${i + 1}" }.take(40),
                                    targetCumulativeGrams = targetG,
                                    startTimeSeconds = cursorSec,
                                    durationSeconds = dur,
                                    instruction = obj.optString("instruction").trim().ifBlank { "Steady pour" }.take(160),
                                ),
                            )
                            cursorSec += dur
                        }
                    }
                } else {
                    val bloomG = (dose * 3f).coerceAtMost(water * 0.4f)
                    cursorSec = 180
                    listOf(
                        BaristaRecipeStepEntity("$recipeId-step-1", recipeId, 1, "Bloom", bloomG, 0, 45, "Saturate grounds evenly"),
                        BaristaRecipeStepEntity("$recipeId-step-2", recipeId, 2, "Main Pour", water, 45, 135, "Pour steadily to target and let drain"),
                    )
                }
                val recipe = BaristaRecipeEntity(
                    id = recipeId,
                    title = title,
                    author = "ScaleMind AI",
                    method = method,
                    coffeeWeightGrams = dose,
                    targetWaterGrams = water,
                    targetRatio = water / dose,
                    targetTimeSeconds = cursorSec.coerceAtLeast(30),
                    isFavorite = false,
                    isBuiltIn = false,
                    createdAtMs = System.currentTimeMillis(),
                )
                database.baristaRecipeDao().saveRecipeWithSteps(recipe, steps)
                return JSONObject()
                    .put("ok", true)
                    .put("recipe_id", recipeId)
                    .put("title", title)
                    .put("method", method)
                    .put("steps", steps.size)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "barista_get_recent_sessions"
            override val description = "Get recent Barista brew sessions with SCA sensory ratings and notes for dial-in analysis."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"limit\":{\"type\":\"INTEGER\"}}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val limit = runCatching { JSONObject(argsJson).optInt("limit", 5) }.getOrDefault(5).coerceIn(1, 20)
                val sessions = database.baristaSessionDao().getRecentSessions(limit)
                val arr = JSONArray()
                sessions.forEach { ses ->
                    arr.put(
                        JSONObject()
                            .put("id", ses.id)
                            .put("bean", ses.beanName)
                            .put("mode", ses.brewMode)
                            .put("dose_g", round1(ses.actualCoffeeGrams))
                            .put("yield_g", round1(ses.actualWaterGrams))
                            .put("ratio", round1(ses.finalRatio))
                            .put("duration_s", ses.durationSeconds)
                            .put("peak_flow_gs", round1(ses.peakFlowGs))
                            .put("temp_c", ses.waterTempCelsius?.let { round1(it) } ?: JSONObject.NULL)
                            .put("rating", round1(ses.overallRating))
                            .put("acidity", round1(ses.ratingAcidity))
                            .put("sweetness", round1(ses.ratingSweetness))
                            .put("body", round1(ses.ratingBody))
                            .put("bitterness", round1(ses.ratingBitterness))
                            .put("clarity", round1(ses.ratingClarity))
                            .put("tags", JSONArray(BaristaFlavorCodec.decodeTagsJson(ses.flavorTagsJson)))
                            .put("notes", ses.tastingNotes),
                    )
                }
                return JSONObject().put("ok", true).put("count", sessions.size).put("sessions", arr).toString()
            }
        },
        object : AgentTool {
            override val name = "barista_save_session_note"
            override val description = "Update tasting notes, overall rating (1-5), and flavor tags on the latest or specified Barista brew session."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"session_id\":{\"type\":\"STRING\"},\"rating\":{\"type\":\"NUMBER\"},\"notes\":{\"type\":\"STRING\"},\"tags\":{\"type\":\"ARRAY\",\"items\":{\"type\":\"STRING\"}}}}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val reqId = args.optString("session_id").trim()
                val target = if (reqId.isNotEmpty()) {
                    database.baristaSessionDao().getSessionById(reqId)
                } else {
                    database.baristaSessionDao().getLatestSession()
                } ?: return JSONObject().put("ok", false).put("error", "SESSION_NOT_FOUND").toString()
                val newRating = if (args.has("rating")) {
                    args.optDouble("rating", target.overallRating.toDouble()).toFloat().coerceIn(1f, 5f)
                } else {
                    target.overallRating
                }
                val newNotes = if (args.has("notes")) args.optString("notes").trim().take(500) else target.tastingNotes
                val newTagsJson = if (args.has("tags")) {
                    val arr = args.optJSONArray("tags")
                    val tags = buildList {
                        if (arr != null) {
                            for (i in 0 until minOf(arr.length(), 10)) {
                                val t = arr.optString(i).trim()
                                if (t.isNotEmpty()) add(t)
                            }
                        }
                    }
                    BaristaFlavorCodec.encodeTagsJson(tags)
                } else {
                    target.flavorTagsJson
                }
                database.baristaSessionDao().updateSessionNotesAndRating(
                    sessionId = target.id,
                    overallRating = newRating,
                    flavorTagsJson = newTagsJson,
                    tastingNotes = newNotes,
                )
                return JSONObject()
                    .put("ok", true)
                    .put("session_id", target.id)
                    .put("bean", target.beanName)
                    .put("rating", round1(newRating))
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "barista_delete_session"
            override val description = "Delete a saved Barista brew session (requires manual user confirmation)."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"session_id\":{\"type\":\"STRING\"}},\"required\":[\"session_id\"]}"
            override val safetyLevel = ToolSafetyLevel.CONFIRM_REQUIRED
            override suspend fun execute(argsJson: String): String {
                val sid = runCatching { JSONObject(argsJson).optString("session_id") }.getOrDefault("").trim()
                if (sid.isEmpty()) {
                    return JSONObject().put("ok", false).put("error", "INVALID_SESSION_ID").toString()
                }
                val deleted = database.baristaSessionDao().deleteSession(sid)
                return JSONObject().put("ok", deleted > 0).put("deleted", deleted).toString()
            }
        },
        object : AgentTool {
            override val name = "barista_list_beans"
            override val description = "List saved coffee beans with remaining weight, roast level, resting days, and ageing status (DEGASSING, OPTIMAL, STALE)."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val beans = database.baristaBeanDao().getAll()
                val arr = JSONArray()
                beans.forEach { b ->
                    arr.put(
                        JSONObject()
                            .put("id", b.id)
                            .put("name", b.name)
                            .put("origin", b.origin)
                            .put("roast", b.roastLevel)
                            .put("remaining_g", round1(b.remainingWeightG))
                            .put("total_g", round1(b.totalWeightG))
                            .put("resting_days", b.restingDays())
                            .put("ageing_status", b.ageingStatus().name)
                            .put("storage", b.storageMethod),
                    )
                }
                return JSONObject().put("ok", true).put("count", beans.size).put("beans", arr).toString()
            }
        },
        object : AgentTool {
            override val name = "barista_save_bean"
            override val description = "Add a coffee bean bag to the Barista inventory to track resting days and stock."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"name\":{\"type\":\"STRING\"},\"origin\":{\"type\":\"STRING\"},\"roast_level\":{\"type\":\"STRING\"},\"weight_g\":{\"type\":\"NUMBER\"},\"storage\":{\"type\":\"STRING\",\"description\":\"ROOM_TEMP or REFRIGERATED\"}},\"required\":[\"name\",\"weight_g\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val name = args.optString("name").trim().ifBlank { "House Blend" }.take(60)
                val origin = args.optString("origin").trim().take(40)
                val roast = args.optString("roast_level", "Medium-Light").trim().take(24)
                val weight = args.optDouble("weight_g", 250.0).toFloat().coerceIn(10f, 5000f)
                val storage = if (args.optString("storage").equals("REFRIGERATED", ignoreCase = true)) {
                    "REFRIGERATED"
                } else {
                    "ROOM_TEMP"
                }
                val now = System.currentTimeMillis()
                val id = "bean-${UUID.randomUUID()}"
                database.baristaBeanDao().upsert(
                    BaristaBeanEntity(
                        id = id,
                        name = name,
                        origin = origin,
                        roastLevel = roast,
                        roastDateMs = now,
                        totalWeightG = weight,
                        remainingWeightG = weight,
                        storageMethod = storage,
                        updatedAtMs = now,
                    ),
                )
                return JSONObject().put("ok", true).put("bean_id", id).put("name", name).put("weight_g", round1(weight)).toString()
            }
        },
        object : AgentTool {
            override val name = "barista_select_bean"
            override val description = "Select an active coffee bean from inventory for the next Barista brew session."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"bean_id\":{\"type\":\"STRING\"},\"query\":{\"type\":\"STRING\"}}}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val ctrl = baristaController
                    ?: return JSONObject().put("ok", false).put("error", "BARISTA_UNAVAILABLE").toString()
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val beanId = args.optString("bean_id").trim()
                val query = args.optString("query").trim()
                val bean = when {
                    beanId.isNotEmpty() -> database.baristaBeanDao().getById(beanId)
                    query.isNotEmpty() -> database.baristaBeanDao().search(query).firstOrNull()
                    else -> database.baristaBeanDao().getAll().firstOrNull()
                } ?: return JSONObject().put("ok", false).put("error", "BEAN_NOT_FOUND").toString()
                ctrl.selectActiveBean(bean)
                return JSONObject()
                    .put("ok", true)
                    .put("bean_id", bean.id)
                    .put("name", bean.name)
                    .put("remaining_g", round1(bean.remainingWeightG))
                    .put("ageing_status", bean.ageingStatus().name)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "industrial_estimate_pieces"
            override val description = "Estimate piece count from live net weight using a known unit weight (or compute unit weight from a sample count)."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"unit_weight_g\":{\"type\":\"NUMBER\"},\"sample_count\":{\"type\":\"INTEGER\"}}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val s = snapshotProvider()
                val netG = s.weightGrams.toDouble().coerceAtLeast(0.0)
                val unitW = args.optDouble("unit_weight_g", 0.0)
                val sampleCnt = args.optInt("sample_count", 0)
                return when {
                    unitW > 0.0 -> {
                        val est = (netG / unitW).roundToInt().coerceAtLeast(0)
                        JSONObject()
                            .put("ok", true)
                            .put("net_weight_g", round2(netG.toFloat()))
                            .put("unit_weight_g", round2(unitW.toFloat()))
                            .put("estimated_pieces", est)
                            .toString()
                    }
                    sampleCnt > 0 -> {
                        val perPc = netG / sampleCnt.toDouble()
                        JSONObject()
                            .put("ok", true)
                            .put("net_weight_g", round2(netG.toFloat()))
                            .put("sample_count", sampleCnt)
                            .put("unit_weight_g", round2(perPc.toFloat()))
                            .put("estimated_pieces", sampleCnt)
                            .toString()
                    }
                    else -> JSONObject().put("ok", false).put("error", "PROVIDE_UNIT_WEIGHT_OR_SAMPLE_COUNT").toString()
                }
            }
        },
        object : AgentTool {
            override val name = "app_navigate"
            override val description = "Switch the active app screen tab: ASSISTANT, COCKPIT, COMMERCE (Niaga), or LIBRARY (Pustaka)."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"tab\":{\"type\":\"STRING\",\"description\":\"ASSISTANT, COCKPIT, COMMERCE, or LIBRARY\"}},\"required\":[\"tab\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val nav = onNavigateTab ?: return JSONObject().put("ok", false).put("error", "NAVIGATION_UNAVAILABLE").toString()
                val tab = runCatching { JSONObject(argsJson).optString("tab", "") }.getOrDefault("").trim()
                val ok = nav(tab)
                return JSONObject().put("ok", ok).put("tab", tab.uppercase()).toString()
            }
        },
        object : AgentTool {
            override val name = "container_save_current"
            override val description = "Save a named container/vessel tare profile from current scale weight OR an explicit tare_grams."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"name\":{\"type\":\"STRING\"},\"container_key\":{\"type\":\"STRING\"},\"tare_grams\":{\"type\":\"NUMBER\"},\"auto_tare\":{\"type\":\"BOOLEAN\"}},\"required\":[\"name\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val name = args.optString("name", "").trim().take(40)
                val s = snapshotProvider()
                val explicitTare = if (args.has("tare_grams") && !args.isNull("tare_grams")) {
                    args.optDouble("tare_grams", 0.0).toFloat()
                } else {
                    null
                }
                val tareWeight = explicitTare ?: if (s.connected) s.weightGrams else 0f
                if (name.isEmpty() || tareWeight < 5.0f) {
                    return JSONObject().put("ok", false).put("error", "INVALID_CONTAINER_WEIGHT").toString()
                }
                val key = PatternLearnerEngine.normalizeKey(args.optString("container_key", name).ifBlank { name })
                val autoTare = args.optBoolean("auto_tare", false)
                val existing = database.containerProfileDao().getByKey(key)
                val tol = ContainerAndPriceMatcher.computeToleranceGrams(tareWeight)
                val now = System.currentTimeMillis()
                val entity = ContainerProfileEntity(
                    id = existing?.id ?: 0,
                    containerKey = key,
                    name = name,
                    tareWeightGrams = tareWeight,
                    toleranceGrams = tol,
                    autoTareEnabled = if (args.has("auto_tare")) autoTare else (existing?.autoTareEnabled ?: false),
                    useCount = (existing?.useCount ?: 0) + 1,
                    lastUsedMs = now,
                    source = "USER",
                )
                val id = database.containerProfileDao().upsert(entity)
                val savedInfo = entity.copy(id = id).toDomain()
                if (explicitTare == null && s.connected) {
                    onContainerApplied(savedInfo, tareWeight)
                }
                return JSONObject()
                    .put("ok", true)
                    .put("id", id)
                    .put("container_key", key)
                    .put("name", name)
                    .put("tare_g", round2(tareWeight))
                    .put("tolerance_g", round2(tol))
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "container_list"
            override val description = "List saved container tare profiles."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val list = database.containerProfileDao().getAll()
                val arr = JSONArray()
                list.forEach {
                    arr.put(
                        JSONObject()
                            .put("id", it.id)
                            .put("container_key", it.containerKey)
                            .put("name", it.name)
                            .put("tare_g", round2(it.tareWeightGrams))
                            .put("auto_tare", it.autoTareEnabled)
                            .put("use_count", it.useCount),
                    )
                }
                return JSONObject().put("ok", true).put("containers", arr).toString()
            }
        },
        object : AgentTool {
            override val name = "container_match"
            override val description = "Check if the current weight matches any saved container tare profile."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val s = snapshotProvider()
                val list = database.containerProfileDao().getAll().map { it.toDomain() }
                val matches = ContainerAndPriceMatcher.matchContainers(s.weightGrams, list)
                val arr = JSONArray()
                matches.forEach {
                    arr.put(JSONObject().put("container_key", it.containerKey).put("name", it.name).put("tare_g", round2(it.tareWeightGrams)))
                }
                return JSONObject().put("ok", true).put("weight_g", round2(s.weightGrams)).put("matches", arr).toString()
            }
        },
        object : AgentTool {
            override val name = "container_delete"
            override val description = "Delete a saved container profile by key."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"container_key\":{\"type\":\"STRING\"}},\"required\":[\"container_key\"]}"
            override val safetyLevel = ToolSafetyLevel.CONFIRM_REQUIRED
            override suspend fun execute(argsJson: String): String {
                val rawKey = runCatching { JSONObject(argsJson).optString("container_key", "") }.getOrDefault("")
                val key = PatternLearnerEngine.normalizeKey(rawKey)
                val removed = database.containerProfileDao().deleteByKey(key)
                return JSONObject().put("ok", removed > 0).put("deleted", removed).toString()
            }
        },
        object : AgentTool {
            override val name = "recipe_start_from_note"
            override val description = "Start an interactive step-by-step recipe/procedure flow parsed from a saved note title or ID."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"note_id\":{\"type\":\"INTEGER\"},\"query\":{\"type\":\"STRING\"},\"scale_factor\":{\"type\":\"NUMBER\"}}}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val runner = recipeRunner ?: return JSONObject().put("ok", false).put("error", "RECIPE_ENGINE_UNAVAILABLE").toString()
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val noteId = args.optLong("note_id", -1L)
                val query = args.optString("query", "").trim()
                val scale = args.optDouble("scale_factor", 1.0).toFloat()
                val note = when {
                    noteId > 0L -> database.agentNoteDao().getById(noteId)
                    query.isNotEmpty() -> database.agentNoteDao().search(query, 1).firstOrNull()
                    else -> database.agentNoteDao().getPinnedOrRecent(1).firstOrNull()
                } ?: return JSONObject().put("ok", false).put("error", "NOTE_NOT_FOUND").toString()
                val steps = NoteRecipeParser.parseFromNote(note.title, note.body)
                val s = snapshotProvider()
                runner.start(
                    title = note.title,
                    steps = steps,
                    noteId = note.id,
                    scaleFactor = scale,
                    currentWeightG = s.weightGrams,
                )
                onRecipeChanged()
                return JSONObject()
                    .put("ok", true)
                    .put("note_id", note.id)
                    .put("title", note.title)
                    .put("step_count", steps.size)
                    .put("summary", runner.buildPromptSummary() ?: note.title)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "recipe_control"
            override val description = "Control the active recipe session: next, prev, pause, resume, scale, or complete."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"action\":{\"type\":\"STRING\"},\"scale_factor\":{\"type\":\"NUMBER\"}},\"required\":[\"action\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val runner = recipeRunner ?: return JSONObject().put("ok", false).put("error", "RECIPE_ENGINE_UNAVAILABLE").toString()
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val action = args.optString("action", "next").lowercase()
                val updated = when (action) {
                    "next", "skip" -> runner.nextStep()
                    "prev", "back", "repeat" -> runner.previousStep()
                    "pause", "resume", "toggle" -> runner.pauseOrResume()
                    "scale" -> runner.setScaleFactor(args.optDouble("scale_factor", 1.0).toFloat())
                    "complete", "stop" -> {
                        val cur = runner.state.value
                        if (cur.noteId != null && cur.actuals.isNotEmpty()) {
                            val existing = database.agentNoteDao().getById(cur.noteId!!)
                            if (existing != null) {
                                database.agentNoteDao().updateFull(
                                    id = existing.id,
                                    title = existing.title,
                                    body = (existing.body + runner.buildNoteUpdateAppendix()).take(MAX_NOTE_BODY_CHARS),
                                    category = existing.category,
                                    weightGrams = cur.currentWeightG,
                                    tempCelsius = cur.currentTempC,
                                    updatedAtMs = System.currentTimeMillis(),
                                )
                            }
                        }
                        runner.stop()
                    }
                    else -> runner.state.value
                }
                onRecipeChanged()
                return JSONObject()
                    .put("ok", true)
                    .put("status", updated.status.name)
                    .put("step_index", updated.currentStepIndex + 1)
                    .put("step_count", updated.steps.size)
                    .put("feedback", updated.feedbackText)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "recipe_get_progress"
            override val description = "Read active interactive recipe step, progress, and live target feedback."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val runner = recipeRunner ?: return JSONObject().put("ok", false).put("error", "RECIPE_ENGINE_UNAVAILABLE").toString()
                val st = runner.state.value
                return JSONObject()
                    .put("ok", true)
                    .put("status", st.status.name)
                    .put("summary", runner.buildPromptSummary() ?: "")
                    .put("feedback", st.feedbackText)
                    .put("progress_pct", (st.progressRatio * 100f).roundToInt())
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "offline_ai_feedback"
            override val description = "Teach the internal offline intent classifier with a user-corrected phrase and target tool name."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"text\":{\"type\":\"STRING\"},\"intent\":{\"type\":\"STRING\"}},\"required\":[\"text\",\"intent\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val teach = onTeachOfflineAi ?: return JSONObject().put("ok", false).put("error", "TRAINER_UNAVAILABLE").toString()
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val text = args.optString("text", "").trim()
                val intent = args.optString("intent", "").trim()
                val ok = teach(text, intent)
                return JSONObject().put("ok", ok).put("intent", intent).toString()
            }
        },
        object : AgentTool {
            override val name = "vision_get_latest_detections"
            override val description = "Read the latest on-device camera object detections (labels, confidence, normalized boxes) when Vision is enabled."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val coord = visionCoordinatorProvider()
                    ?: return JSONObject()
                        .put("ok", false)
                        .put("error", "VISION_DISABLED")
                        .put("message", "Vision is currently disabled in Settings.")
                        .toString()
                if (coord.isBypassingLocalInference) {
                    return JSONObject()
                        .put("ok", true)
                        .put("route", "CLOUD_DIRECT")
                        .put("local_inference_bypassed", true)
                        .put("hint", "Local detector is bypassed to avoid colliding with cloud/live vision. Use vision_capture_snapshot or look at the live video frame directly.")
                        .toString()
                }
                val det = coord.latestDetection.value
                    ?: return JSONObject()
                        .put("ok", true)
                        .put("available", false)
                        .put("mode", coord.config.value.mode.name)
                        .put("objects", JSONArray())
                        .toString()
                val ageMs = (System.currentTimeMillis() - det.timestampMs).coerceAtLeast(0L)
                val items = JSONArray()
                for (obj in det.objects) {
                    items.put(
                        JSONObject()
                            .put("label", obj.label)
                            .put("confidence", round2(obj.confidence))
                            .put("area_ratio", round2(obj.box.areaRatio)),
                    )
                }
                return JSONObject()
                    .put("ok", true)
                    .put("available", true)
                    .put("model", det.modelLabel)
                    .put("mode", coord.config.value.mode.name)
                    .put("age_ms", ageMs)
                    .put("count", det.objects.size)
                    .put("objects", items)
                    .toString()
            }
        },
        object : AgentTool {
            override val name = "vision_capture_snapshot"
            override val description = "Capture a fresh camera frame and deliver it directly to the live vision stream (use detail_level='high' for small text, labels, or detailed inspection)."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{\"crop_top_object\":{\"type\":\"BOOLEAN\",\"description\":\"Crop tightly around top detected object when local detector is active.\"},\"detail_level\":{\"type\":\"STRING\",\"description\":\"'standard' (512px fast) or 'high' (960px sharp for labels/text).\"},\"region\":{\"type\":\"STRING\",\"description\":\"'full' (default) or 'center' (focused center crop for small items).\"}}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val coord = visionCoordinatorProvider()
                    ?: return JSONObject()
                        .put("ok", false)
                        .put("error", "VISION_DISABLED")
                        .put("message", "Vision is currently disabled in Settings.")
                        .toString()
                val args = runCatching { JSONObject(argsJson) }.getOrNull() ?: JSONObject()
                val cropTop = args.optBoolean("crop_top_object", false)
                val detailLevel = args.optString("detail_level", "high").trim().lowercase()
                val region = args.optString("region", "full").trim().lowercase()
                val profile = if (detailLevel == "standard") {
                    SnapshotProfile.LIVE_STREAM
                } else {
                    SnapshotProfile.INSPECT_HD
                }
                val customBox = if (region == "center") {
                    NormalizedBox(0.22f, 0.22f, 0.78f, 0.78f)
                } else {
                    null
                }
                val captured = coord.captureFreshSnapshotWithEmbedding(
                    cropTopObject = cropTop && customBox == null,
                    extractEmbedding = false,
                    customBox = customBox,
                    profile = profile,
                    includeQualityCheck = true,
                    timeoutMs = 2_500L,
                )
                val snap = captured.snapshot
                    ?: return JSONObject()
                        .put("ok", false)
                        .put("captured", false)
                        .put("frame_delivered_to_live", false)
                        .put("error", "NO_FRAME_AVAILABLE")
                        .toString()

                val delivered = if (onSendLiveFrame != null) {
                    runCatching { onSendLiveFrame(snap.jpegBytes, snap.mimeType) }.getOrDefault(false)
                } else {
                    false
                }
                val scaleSnap = snapshotProvider()
                val res = JSONObject()
                    .put("ok", true)
                    .put("captured", true)
                    .put("frame_delivered_to_live", delivered)
                    .put("detail_level", if (detailLevel == "standard") "standard" else "high")
                    .put("region", if (region == "center") "center" else "full")
                    .put("width", snap.width)
                    .put("height", snap.height)
                    .put("byte_size", snap.jpegBytes.size)
                    .put("cropped", snap.croppedToTopObject)
                    .put("scale_connected", scaleSnap.connected)
                    .put("scale_weight_g", round2(scaleSnap.weightGrams))
                    .put("scale_stable", scaleSnap.isStable)
                if (scaleSnap.tempCelsius != null) {
                    res.put("scale_temp_c", round1(scaleSnap.tempCelsius))
                }
                captured.quality?.let { q ->
                    val dark = q.issue == FrameQualityIssue.TOO_DARK
                    val over = q.issue == FrameQualityIssue.OVEREXPOSED
                    val blurry = q.issue == FrameQualityIssue.BLURRY
                    res.put("lighting_ok", !dark && !over)
                    res.put("sharp_ok", !blurry)
                    res.put("quality_issue", q.issue.name)
                    when (q.issue) {
                        FrameQualityIssue.TOO_DARK -> res.put("quality_warning", "Image is dark; ask user for more light.")
                        FrameQualityIssue.OVEREXPOSED -> res.put("quality_warning", "Image is overexposed; ask user to reduce glare.")
                        FrameQualityIssue.BLURRY -> res.put("quality_warning", "Image is blurry; ask user to hold steady.")
                        FrameQualityIssue.NONE -> Unit
                    }
                }
                if (!coord.isBypassingLocalInference) {
                    val det = coord.latestDetection.value
                    val labels = JSONArray()
                    det?.objects?.take(5)?.forEach { labels.put("${it.label}(${round2(it.confidence)})") }
                    res.put("local_objects", labels)
                }
                res.put(
                    "hint",
                    if (delivered) {
                        "Fresh JPEG frame was delivered directly to the Gemini Live video stream. Inspect the visual frame directly and combine with scale_weight_g."
                    } else {
                        "Snapshot captured locally; no active Gemini Live stream accepted the frame."
                    },
                )
                return res.toString()
            }
        },
    )

    private suspend fun sendAndAwaitAck(
        transport: ScaleTransportManager,
        command: ScaleCommand,
        expectedAck: String,
        timeoutMs: Long = 1_500L,
    ): AckFrame? = coroutineScope {
        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(timeoutMs) {
                transport.acks.first { it.command == expectedAck }
            }
        }
        val sent = transport.sendCommand(command)
        if (!sent) {
            waiter.cancel()
            return@coroutineScope null
        }
        waiter.await()
    }

    private suspend fun upsertPriceFromJson(
        args: JSONObject,
        database: ScaleMindDatabase,
        onActiveItemHint: (String?) -> Unit,
    ): JSONObject? {
        val displayName = args.optString("display_name", "").trim().take(40)
        val rawPriceObj = args.opt("price_per_base_unit")
        val price = when (rawPriceObj) {
            is Number -> rawPriceObj.toLong()
            is String -> ContainerAndPriceMatcher.parsePriceAmount(rawPriceObj) ?: 0L
            else -> args.optLong("price_per_base_unit", 0L)
        }
        if (displayName.isEmpty() || price <= 0L) return null

        val itemKey = PatternLearnerEngine.normalizeKey(args.optString("item_key", displayName).ifBlank { displayName })
        if (itemKey.isEmpty()) return null
        val baseLabel = ContainerAndPriceMatcher.normalizeBaseUnitLabel(args.optString("base_unit_label", "kg"))
        val rawBaseG = if (args.has("base_unit_grams") && !args.isNull("base_unit_grams")) {
            args.optDouble("base_unit_grams", 0.0).toFloat()
        } else {
            0f
        }
        val baseGrams = if (rawBaseG > 0.01f) rawBaseG else ContainerAndPriceMatcher.inferBaseUnitGrams(baseLabel)
        val currency = args.optString("currency", "IDR").uppercase().ifBlank { "IDR" }
        val existing = database.itemPriceDao().getByKey(itemKey)
        val aliases = args.optString("aliases", existing?.aliasesCsv.orEmpty()).trim().take(120)
        val typicalW = if (args.has("typical_weight_g") && !args.isNull("typical_weight_g")) {
            args.optDouble("typical_weight_g").toFloat()
        } else {
            existing?.typicalUnitWeightG
        }
        val now = System.currentTimeMillis()
        val id = database.itemPriceDao().upsert(
            ItemPriceEntity(
                id = existing?.id ?: 0,
                itemKey = itemKey,
                displayName = displayName,
                aliasesCsv = aliases,
                pricePerBaseUnit = price,
                baseUnitGrams = baseGrams,
                baseUnitLabel = baseLabel,
                currency = currency,
                typicalUnitWeightG = typicalW,
                useCount = (existing?.useCount ?: 0) + 1,
                updatedAtMs = now,
            ),
        )
        onActiveItemHint(displayName)
        return JSONObject()
            .put("ok", true)
            .put("id", id)
            .put("item_key", itemKey)
            .put("display_name", displayName)
            .put("price_per_base_unit", price)
            .put("base_unit_grams", baseGrams.toDouble())
            .put("base_unit_label", baseLabel)
            .put("currency", currency)
    }

    private const val MAX_NOTE_BODY_CHARS = 4000
    internal const val MAX_PRICE_BATCH_ITEMS = 50
    internal const val MAX_WEIGHT_GRAMS = 500_000f
    internal const val MAX_CART_TOTAL_AMOUNT = 1_000_000_000L
    internal val ALLOWED_TIMER_ACTIONS = setOf("start", "pause", "reset")
    internal val ALLOWED_NOTE_CATEGORIES = setOf("GENERAL", "BARISTA", "CULINARY", "RESIN", "IDEA", "RECIPE", "COMMERCE")
    internal val ALLOWED_MEMORY_CATEGORIES = setOf("PREFERENCE", "HABIT", "CONTEXT", "RECIPE")

    private fun round2(v: Float): Double = (v * 100.0).roundToInt() / 100.0
    private fun round1(v: Float): Double = (v * 10.0).roundToInt() / 10.0
}
