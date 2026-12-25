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
    private data class PendingEntry(
        val tool: AgentTool,
        val argsJson: String,
        val createdAtMs: Long,
    )

    private val tools = LinkedHashMap<String, AgentTool>()
    private val pendingConfirmations = ConcurrentHashMap<String, PendingEntry>()

    fun register(tool: AgentTool) {
        val name = tool.name.trim()
        require(VALID_TOOL_NAME_REGEX.matches(name)) {
            "Tool '$name' contains invalid characters (allowed: [a-zA-Z0-9_])."
        }
        require(!isBlockedName(name)) {
            "Tool '$name' violates safety deny-list (calibration/reset/OTA commands are forbidden for AI)."
        }
        synchronized(tools) {
            tools[name] = tool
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
            val nowMs = System.currentTimeMillis()
            pruneExpiredConfirmations(nowMs)
            val safeCallId = callId.trim()
            if (safeCallId.isEmpty()) {
                return ToolExecutionOutcome.Denied(
                    JSONObject().put("ok", false).put("error", "INVALID_CALL_ID").toString(),
                )
            }
            if (pendingConfirmations.size >= MAX_PENDING_CONFIRMATIONS) {
                return ToolExecutionOutcome.Denied(
                    JSONObject().put("ok", false).put("error", "TOO_MANY_PENDING_CONFIRMATIONS").toString(),
                )
            }
            val existing = pendingConfirmations.putIfAbsent(
                safeCallId,
                PendingEntry(tool = tool, argsJson = argsJson, createdAtMs = nowMs),
            )
            if (existing != null) {
                return ToolExecutionOutcome.Denied(
                    JSONObject().put("ok", false).put("error", "DUPLICATE_CALL_ID").toString(),
                )
            }
            return ToolExecutionOutcome.AwaitingConfirmation(
                PendingToolConfirmation(
                    callId = safeCallId,
                    toolName = tool.name,
                    argsJson = argsJson,
                    summary = "${tool.name}($argsJson)",
                ),
            )
        }

        return executeSafely(tool, argsJson)
    }

    suspend fun confirmAndExecute(callId: String, approved: Boolean): ToolExecutionOutcome {
        val nowMs = System.currentTimeMillis()
        val entry = pendingConfirmations.remove(callId.trim())
            ?: return ToolExecutionOutcome.Denied(
                JSONObject().put("ok", false).put("error", "CONFIRMATION_EXPIRED").toString(),
            )
        if (nowMs - entry.createdAtMs > CONFIRMATION_TTL_MS) {
            return ToolExecutionOutcome.Denied(
                JSONObject().put("ok", false).put("error", "CONFIRMATION_EXPIRED").toString(),
            )
        }
        if (!approved) {
            return ToolExecutionOutcome.Completed(
                JSONObject().put("ok", false).put("cancelled_by_user", true).toString(),
            )
        }
        return executeSafely(entry.tool, entry.argsJson)
    }

    private fun pruneExpiredConfirmations(nowMs: Long) {
        val it = pendingConfirmations.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (nowMs - e.value.createdAtMs > CONFIRMATION_TTL_MS) {
                it.remove()
            }
        }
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
        private const val MAX_PENDING_CONFIRMATIONS = 16
        private const val CONFIRMATION_TTL_MS = 120_000L
        private val VALID_TOOL_NAME_REGEX = Regex("^[a-zA-Z0-9_]+$")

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
            val norm = name.trim().lowercase().replace('-', '_').replace('.', '_')
            return BLOCKED_TOKENS.any { token -> norm.contains(token) } || norm == "cal" || norm.startsWith("cal_")
        }
    }
}
