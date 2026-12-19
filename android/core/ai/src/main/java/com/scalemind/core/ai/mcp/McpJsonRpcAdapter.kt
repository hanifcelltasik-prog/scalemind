package com.scalemind.core.ai.mcp

import com.scalemind.core.ai.contract.AgentTool
import org.json.JSONArray
import org.json.JSONObject

sealed interface McpHandleResult {
    data class ImmediateResponse(val payloadJson: String) : McpHandleResult
    data class DispatchTool(val id: Any, val toolName: String, val argsJson: String) : McpHandleResult
    data object NoResponse : McpHandleResult
}

/**
 * JSON-RPC 2.0 adapter compliant with XiaoZhi WebSocket `type: "mcp"` payloads.
 */
class McpJsonRpcAdapter(
    private val serverName: String = "scalemind-android-mcp",
    private val serverVersion: String = "1.0.0",
) {
    fun handleIncoming(payloadJson: String, tools: List<AgentTool>): McpHandleResult {
        val obj = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return McpHandleResult.NoResponse
        val method = obj.optString("method", "")
        val id = if (obj.has("id") && !obj.isNull("id")) obj.opt("id") else null

        if (id == null) {
            // JSON-RPC notification (e.g., notifications/initialized)
            return McpHandleResult.NoResponse
        }

        return when (method) {
            "initialize" -> McpHandleResult.ImmediateResponse(buildInitializeResponse(id))
            "ping" -> McpHandleResult.ImmediateResponse(buildResultEnvelope(id, JSONObject()))
            "tools/list" -> McpHandleResult.ImmediateResponse(buildToolsListResponse(id, tools))
            "tools/call" -> {
                val params = obj.optJSONObject("params")
                val name = params?.optString("name", "").orEmpty()
                val argsObj = params?.optJSONObject("arguments") ?: JSONObject()
                if (name.isBlank()) {
                    McpHandleResult.ImmediateResponse(buildErrorEnvelope(id, -32602, "Missing tool name"))
                } else {
                    McpHandleResult.DispatchTool(id = id, toolName = name, argsJson = argsObj.toString())
                }
            }
            else -> McpHandleResult.ImmediateResponse(
                buildErrorEnvelope(id, -32601, "Method not found: $method"),
            )
        }
    }

    fun buildToolCallResult(id: Any, resultJson: String, isError: Boolean = false): String {
        val contentItem = JSONObject()
            .put("type", "text")
            .put("text", resultJson)
        val result = JSONObject()
            .put("content", JSONArray().put(contentItem))
            .put("isError", isError)
        return buildResultEnvelope(id, result)
    }

    private fun buildInitializeResponse(id: Any): String {
        val result = JSONObject()
            .put("protocolVersion", "2024-11-05")
            .put(
                "capabilities",
                JSONObject().put("tools", JSONObject().put("listChanged", false)),
            )
            .put(
                "serverInfo",
                JSONObject().put("name", serverName).put("version", serverVersion),
            )
        return buildResultEnvelope(id, result)
    }

    private fun buildToolsListResponse(id: Any, tools: List<AgentTool>): String {
        val arr = JSONArray()
        for (tool in tools) {
            val schema = runCatching { JSONObject(tool.parametersJsonSchema) }
                .getOrElse { JSONObject().put("type", "object").put("properties", JSONObject()) }
            // Normalize lowercase JSON Schema type for MCP standard
            normalizeSchemaTypesLowercase(schema)
            arr.put(
                JSONObject()
                    .put("name", tool.name)
                    .put("description", tool.description)
                    .put("inputSchema", schema),
            )
        }
        return buildResultEnvelope(id, JSONObject().put("tools", arr))
    }

    private fun normalizeSchemaTypesLowercase(node: JSONObject) {
        if (node.has("type")) {
            val t = node.optString("type")
            if (t.isNotBlank()) node.put("type", t.lowercase())
        }
        val props = node.optJSONObject("properties") ?: return
        val keys = props.keys()
        while (keys.hasNext()) {
            val child = props.optJSONObject(keys.next())
            if (child != null) normalizeSchemaTypesLowercase(child)
        }
    }

    private fun buildResultEnvelope(id: Any, result: JSONObject): String =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("result", result)
            .toString()

    private fun buildErrorEnvelope(id: Any, code: Int, message: String): String =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("error", JSONObject().put("code", code).put("message", message))
            .toString()
}
