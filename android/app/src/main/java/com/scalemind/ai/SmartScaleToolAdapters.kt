package com.scalemind.ai

import com.scalemind.core.ai.contract.AgentTool
import com.scalemind.core.ai.contract.ToolSafetyLevel
import com.scalemind.core.ai.memory.PatternLearnerEngine
import com.scalemind.core.data.ScaleMindDatabase
import com.scalemind.core.data.entity.AgentMemoryEntity
import com.scalemind.core.data.entity.AgentNoteEntity
import com.scalemind.core.data.entity.MeasurementLogEntity
import com.scalemind.core.scalelink.protocol.AckFrame
import com.scalemind.core.scalelink.protocol.ScaleCommand
import com.scalemind.core.scalelink.protocol.ScaleProtocolCodec
import com.scalemind.core.scalelink.transport.ScaleTransportManager
import com.scalemind.core.ui.i18n.MassUnit
import com.scalemind.core.ui.i18n.ScaleFormatting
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
                val action = runCatching { JSONObject(argsJson).optString("action", "start") }.getOrDefault("start")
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
            override val safetyLevel = ToolSafetyLevel.CONFIRM_REQUIRED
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
                val cat = args.optString("category", "CONTEXT").uppercase().ifBlank { "CONTEXT" }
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
            override val description = "Save a structured note, optionally attaching the current live weight and temperature."
            override val parametersJsonSchema =
                "{\"type\":\"OBJECT\",\"properties\":{\"title\":{\"type\":\"STRING\"},\"body\":{\"type\":\"STRING\"},\"category\":{\"type\":\"STRING\",\"description\":\"GENERAL, BARISTA, CULINARY, RESIN, or IDEA\"},\"attach_live_scale\":{\"type\":\"BOOLEAN\"}},\"required\":[\"title\",\"body\"]}"
            override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
            override suspend fun execute(argsJson: String): String {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val title = args.optString("title", "").trim().take(80)
                val body = args.optString("body", "").trim().take(1000)
                if (title.isEmpty() && body.isEmpty()) {
                    return JSONObject().put("ok", false).put("error", "EMPTY_NOTE").toString()
                }
                val finalTitle = title.ifEmpty { body.take(36) }
                val cat = args.optString("category", "GENERAL").uppercase().ifBlank { "GENERAL" }
                val attach = args.optBoolean("attach_live_scale", true)
                val s = snapshotProvider()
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
                        pinned = false,
                        createdAtMs = now,
                        updatedAtMs = now,
                    ),
                )
                if (w != null) onObservation(cat, finalTitle, w, t, s.unit.symbol)
                return JSONObject()
                    .put("ok", true)
                    .put("id", id)
                    .put("title", finalTitle)
                    .put("weight_g", w?.let { round2(it) } ?: JSONObject.NULL)
                    .put("temp_c", t?.let { round1(it) } ?: JSONObject.NULL)
                    .toString()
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

    private fun round2(v: Float): Double = (v * 100.0).roundToInt() / 100.0
    private fun round1(v: Float): Double = (v * 10.0).roundToInt() / 10.0
}
