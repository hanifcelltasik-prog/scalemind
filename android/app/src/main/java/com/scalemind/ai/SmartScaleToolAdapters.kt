package com.scalemind.ai

import com.scalemind.core.ai.contract.AgentTool
import com.scalemind.core.ai.contract.ToolSafetyLevel
import com.scalemind.core.data.ScaleMindDatabase
import com.scalemind.core.data.entity.MeasurementLogEntity
import com.scalemind.core.scalelink.protocol.ScaleCommand
import com.scalemind.core.scalelink.transport.ScaleTransportManager
import com.scalemind.core.ui.i18n.MassUnit
import org.json.JSONArray
import org.json.JSONObject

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
    ): List<AgentTool> = listOf(
        object : AgentTool {
            override val name = "scale_get_status"
            override val description = "Read current weight (grams and active unit), temperature (°C or null), stability, flow rate (g/s), and connection state."
            override val parametersJsonSchema = "{\"type\":\"OBJECT\",\"properties\":{}}"
            override val safetyLevel = ToolSafetyLevel.READ
            override suspend fun execute(argsJson: String): String {
                val s = snapshotProvider()
                return JSONObject()
                    .put("ok", true)
                    .put("connected", s.connected)
                    .put("weight_g", s.weightGrams.toDouble())
                    .put("unit", s.unit.symbol)
                    .put("temp_c", s.tempCelsius?.toDouble() ?: JSONObject.NULL)
                    .put("stable", s.isStable)
                    .put("flow_gs", s.flowRateGs.toDouble())
                    .put("held", s.isHeld)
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
                    t == null -> "PROBE_DETACHED"
                    t >= s.thermalThresholdC -> "CRITICAL_RUNAWAY"
                    t >= s.thermalThresholdC - 10f -> "ELEVATED"
                    else -> "NORMAL"
                }
                return JSONObject()
                    .put("ok", true)
                    .put("temp_c", t?.toDouble() ?: JSONObject.NULL)
                    .put("threshold_c", s.thermalThresholdC.toDouble())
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
                    .put("part_a_g", partA)
                    .put("part_b_g", partB)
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
                    .put("flour_g", flour)
                    .put("water_g", flour * waterPct / 100.0)
                    .put("salt_g", flour * 0.02)
                    .put("yeast_g", flour * 0.012)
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
                return JSONObject().put("ok", true).put("id", id).put("weight_g", s.weightGrams.toDouble()).toString()
            }
        },
    )
}
