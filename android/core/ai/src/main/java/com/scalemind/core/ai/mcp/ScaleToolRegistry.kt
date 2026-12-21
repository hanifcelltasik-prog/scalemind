package com.scalemind.core.ai.mcp

import com.scalemind.core.ai.contract.AgentTool
import com.scalemind.core.ai.contract.PendingToolConfirmation
import com.scalemind.core.ai.contract.ToolSafetyLevel
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

sealed interface ToolExecutionOutcome {
    data class Completed(val resultJson: String) : ToolExecutionOutcome
    data class AwaitingConfirmation(val request: PendingToolConfirmation) : ToolExecutionOutcome
    data class Denied(val errorJson: String) : ToolExecutionOutcome
}

/**
 * Central tool registry shared by ALL backends (Offline, OpenAI-Compat, Gemini Live).
 * Enforces a hard static deny-list protecting NVS calibration, factory reset, and OTA commands.
 */
class ScaleToolRegistry(
    private val timeoutMs: Long = 5_000L,
) {
    private val tools = LinkedHashMap<String, AgentTool>()
    private val pendingConfirmations = ConcurrentHashMap<String, Pair<AgentTool, String>>()

    fun register(tool: AgentTool) {
        require(!isBlockedName(tool.name)) {
            "Tool '${tool.name}' violates safety deny-list (calibration/reset/OTA commands are forbidden for AI)."
        }
        synchronized(tools) {
            tools[tool.name] = tool
        }
    }

    fun registerAll(list: List<AgentTool>) {
        list.forEach { register(it) }
    }

    fun allTools(): List<AgentTool> = synchronized(tools) { tools.values.toList() }

    fun getTool(name: String): AgentTool? = synchronized(tools) { tools[name] }

    suspend fun invoke(
        callId: String,
        toolName: String,
        argsJson: String,
    ): ToolExecutionOutcome {
        if (isBlockedName(toolName)) {
            return ToolExecutionOutcome.Denied(
                JSONObject()
                    .put("ok", false)
                    .put("error", "BLOCKED_BY_SAFETY_POLICY")
                    .put("message", "Calibration, factory reset, and OTA require manual physical confirmation.")
                    .toString(),
            )
        }
        val tool = getTool(toolName)
            ?: return ToolExecutionOutcome.Denied(
                JSONObject()
                    .put("ok", false)
                    .put("error", "UNKNOWN_TOOL")
                    .put("tool", toolName)
                    .toString(),
            )

        if (tool.safetyLevel == ToolSafetyLevel.CONFIRM_REQUIRED) {
            pendingConfirmations[callId] = tool to argsJson
            return ToolExecutionOutcome.AwaitingConfirmation(
                PendingToolConfirmation(
                    callId = callId,
                    toolName = tool.name,
                    argsJson = argsJson,
                    summary = "${tool.name}($argsJson)",
                ),
            )
        }

        return executeSafely(tool, argsJson)
    }

    suspend fun confirmAndExecute(callId: String, approved: Boolean): ToolExecutionOutcome {
        val entry = pendingConfirmations.remove(callId)
            ?: return ToolExecutionOutcome.Denied(
                JSONObject().put("ok", false).put("error", "CONFIRMATION_EXPIRED").toString(),
            )
        if (!approved) {
            return ToolExecutionOutcome.Completed(
                JSONObject().put("ok", false).put("cancelled_by_user", true).toString(),
            )
        }
        return executeSafely(entry.first, entry.second)
    }

    fun buildGeminiFunctionDeclarations(
        toolsSubset: List<AgentTool> = allTools(),
        compact: Boolean = false,
    ): JSONArray {
        val arr = JSONArray()
        for (tool in toolsSubset) {
            if (isBlockedName(tool.name)) continue
            val schemaObj = ToolScopeFilter.normalizeSchema(
                rawSchemaJson = tool.parametersJsonSchema,
                lowercaseTypes = false,
                compact = compact,
            )
            val decl = JSONObject()
                .put("name", tool.name)
                .put("description", ToolScopeFilter.compactDescription(tool.description, compact))
                .put("behavior", "NON_BLOCKING")
                .put("parameters", schemaObj)
            arr.put(decl)
        }
        return arr
    }

    fun buildOpenAiTools(
        toolsSubset: List<AgentTool> = allTools(),
        compact: Boolean = false,
    ): JSONArray {
        val arr = JSONArray()
        for (tool in toolsSubset) {
            if (isBlockedName(tool.name)) continue
            val schemaObj = ToolScopeFilter.normalizeSchema(
                rawSchemaJson = tool.parametersJsonSchema,
                lowercaseTypes = true,
                compact = compact,
            )
            val fn = JSONObject()
                .put("name", tool.name)
                .put("description", ToolScopeFilter.compactDescription(tool.description, compact))
                .put("parameters", schemaObj)
            arr.put(
                JSONObject()
                    .put("type", "function")
                    .put("function", fn),
            )
        }
        return arr
    }

    private suspend fun executeSafely(tool: AgentTool, argsJson: String): ToolExecutionOutcome =
        runCatching {
            withTimeout(timeoutMs) {
                ToolExecutionOutcome.Completed(tool.execute(argsJson.ifBlank { "{}" }))
            }
        }.getOrElse { err ->
            ToolExecutionOutcome.Completed(
                JSONObject()
                    .put("ok", false)
                    .put("error", err::class.java.simpleName)
                    .put("message", err.message ?: "Tool execution failed")
                    .toString(),
            )
        }

    companion object {
        private val BLOCKED_TOKENS = listOf(
            "cal_zero",
            "cal_temp",
            "cal_status",
            "calibrate",
            "set_loadcell",
            "set_filter",
            "loadcell",
            "nvs_status",
            "factory_reset",
            "ota_begin",
            "ota_confirm",
            "flash",
            "wipe_nvs",
        )

        fun isBlockedName(name: String): Boolean {
            val norm = name.trim().lowercase()
            return BLOCKED_TOKENS.any { token -> norm.contains(token) } || norm == "cal" || norm.startsWith("cal_")
        }
    }
}
