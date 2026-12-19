package com.scalemind.core.ai

import com.scalemind.core.ai.backend.GeminiLiveBackend
import com.scalemind.core.ai.backend.GeminiLiveProtocolCodec
import com.scalemind.core.ai.backend.OfflineCommandBackend
import com.scalemind.core.ai.backend.XiaozhiProtocolCodec
import com.scalemind.core.ai.backend.XiaozhiWebSocketBackend
import com.scalemind.core.ai.contract.AgentConfig
import com.scalemind.core.ai.contract.AgentEmotion
import com.scalemind.core.ai.contract.AgentEvent
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.AgentTool
import com.scalemind.core.ai.contract.ToolSafetyLevel
import com.scalemind.core.ai.mcp.McpHandleResult
import com.scalemind.core.ai.mcp.McpJsonRpcAdapter
import com.scalemind.core.ai.mcp.ScaleToolRegistry
import com.scalemind.core.ai.mcp.ToolExecutionOutcome
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeTool(
    override val name: String,
    override val safetyLevel: ToolSafetyLevel = ToolSafetyLevel.READ,
    private val response: String = "{\"ok\":true}",
) : AgentTool {
    override val description: String = "Fake tool $name"
    override val parametersJsonSchema: String = "{\"type\":\"OBJECT\",\"properties\":{}}"
    override suspend fun execute(argsJson: String): String = response
}

class CoreAiUnitTests {
    @Test(expected = IllegalArgumentException::class)
    fun registryRejectsCalibrationToolRegistration() {
        val reg = ScaleToolRegistry()
        reg.register(FakeTool("scale_calibrate_span"))
    }

    @Test
    fun registryBlocksDangerousToolsAtInvocation() = runTest {
        val reg = ScaleToolRegistry()
        val res = reg.invoke("1", "factory_reset", "{}")
        assertTrue(res is ToolExecutionOutcome.Denied)
        assertTrue((res as ToolExecutionOutcome.Denied).errorJson.contains("BLOCKED_BY_SAFETY_POLICY"))

        val ota = reg.invoke("2", "ota_begin", "{}")
        assertTrue(ota is ToolExecutionOutcome.Denied)
    }

    @Test
    fun registryRequiresConfirmationForConfirmRequiredTools() = runTest {
        val reg = ScaleToolRegistry()
        reg.register(FakeTool("measurement_log_save", ToolSafetyLevel.CONFIRM_REQUIRED, "{\"ok\":true,\"id\":7}"))

        val pending = reg.invoke("c1", "measurement_log_save", "{\"label\":\"V60\"}")
        assertTrue(pending is ToolExecutionOutcome.AwaitingConfirmation)

        val done = reg.confirmAndExecute("c1", approved = true)
        assertTrue(done is ToolExecutionOutcome.Completed)
        assertTrue((done as ToolExecutionOutcome.Completed).resultJson.contains("\"id\":7"))
    }

    @Test
    fun mcpAdapterHandlesInitializeListAndCall() {
        val adapter = McpJsonRpcAdapter()
        val tools = listOf(FakeTool("scale_get_status"))

        val initRes = adapter.handleIncoming("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}", tools)
        assertTrue(initRes is McpHandleResult.ImmediateResponse)
        val initJson = JSONObject((initRes as McpHandleResult.ImmediateResponse).payloadJson)
        assertEquals("2024-11-05", initJson.getJSONObject("result").getString("protocolVersion"))

        val listRes = adapter.handleIncoming("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}", tools)
        assertTrue(listRes is McpHandleResult.ImmediateResponse)
        val listJson = JSONObject((listRes as McpHandleResult.ImmediateResponse).payloadJson)
        assertEquals("scale_get_status", listJson.getJSONObject("result").getJSONArray("tools").getJSONObject(0).getString("name"))
        assertEquals(
            "object",
            listJson.getJSONObject("result").getJSONArray("tools").getJSONObject(0).getJSONObject("inputSchema").getString("type"),
        )

        val callRes = adapter.handleIncoming(
            "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"scale_get_status\",\"arguments\":{}}}",
            tools,
        )
        assertTrue(callRes is McpHandleResult.DispatchTool)
        assertEquals("scale_get_status", (callRes as McpHandleResult.DispatchTool).toolName)
    }

    @Test
    fun offlineIntentParserSupportsBilingualCommandsAndSafetyRefusal() {
        assertEquals("scale_tare", OfflineCommandBackend.parseIntent("nolkan timbangan")?.toolName)
        assertEquals("scale_tare", OfflineCommandBackend.parseIntent("tare please")?.toolName)
        assertEquals("scale_get_status", OfflineCommandBackend.parseIntent("berapa beratnya")?.toolName)
        assertEquals("scale_set_unit", OfflineCommandBackend.parseIntent("ganti ke oz")?.toolName)
        assertTrue(OfflineCommandBackend.parseIntent("ganti ke oz")!!.argsJson.contains("oz"))
        assertEquals("maker_calc_resin_ratio", OfflineCommandBackend.parseIntent("rasio resin 3:1")?.toolName)
        assertTrue(OfflineCommandBackend.parseIntent("kalibrasi ulang")!!.blockedReason != null)
        assertNotNull(OfflineCommandBackend.parseIntent("reset pabrik")?.blockedReason)
        assertTrue(OfflineCommandBackend.parseIntent("calibrate now", lang = "en")!!.blockedReason!!.contains("For safety"))
        assertEquals("scale_ping", OfflineCommandBackend.parseIntent("cek koneksi")?.toolName)
        assertEquals("scale_ping", OfflineCommandBackend.parseIntent("ping scale", lang = "en")?.toolName)
        assertEquals("scale_get_device_health", OfflineCommandBackend.parseIntent("cek kondisi perangkat timbangan")?.toolName)
        assertEquals("scale_get_device_health", OfflineCommandBackend.parseIntent("device health", lang = "en")?.toolName)
        val rate10 = OfflineCommandBackend.parseIntent("stream rate 10 hz")
        assertEquals("scale_set_stream_rate", rate10?.toolName)
        assertEquals(10, JSONObject(rate10!!.argsJson).getInt("hz"))
        val save = OfflineCommandBackend.parseIntent("hemat daya")
        assertEquals("scale_set_stream_rate", save?.toolName)
        assertEquals(5, JSONObject(save!!.argsJson).getInt("hz"))
    }

    @Test
    fun xiaozhiProtocolParsesHelloEmotionAndMcp() = runTest {
        val hello = JSONObject(XiaozhiProtocolCodec.buildHello(hasMcp = true, hasAec = true))
        assertEquals("hello", hello.getString("type"))
        assertTrue(hello.getJSONObject("features").getBoolean("mcp"))

        val backend = XiaozhiWebSocketBackend()
        val stateDeferred = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.StateChanged } }
        backend.handleTextFrame("{\"type\":\"hello\",\"session_id\":\"abc123\"}")
        val st = stateDeferred.await() as AgentEvent.StateChanged
        assertEquals(AgentState.IDLE, st.state)

        val emotionDeferred = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.EmotionChanged } }
        backend.handleTextFrame("{\"type\":\"llm\",\"emotion\":\"laughing\",\"text\":\"Halo!\"}")
        val em = emotionDeferred.await() as AgentEvent.EmotionChanged
        assertEquals(AgentEmotion.HAPPY, em.emotion)
    }

    @Test
    fun geminiLiveProtocolBuildsValidV1BetaSetupAndParsesToolCall() = runTest {
        val cfg = AgentConfig(geminiModel = "gemini-4-live", geminiVoiceName = "Aoede", languageTag = "id")
        val setupJson = JSONObject(GeminiLiveProtocolCodec.buildSetupMessage(cfg, listOf(FakeTool("scale_tare"))))
        val setup = setupJson.getJSONObject("setup")
        assertEquals("models/gemini-4-live", setup.getString("model"))
        val decl = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations").getJSONObject(0)
        assertEquals("scale_tare", decl.getString("name"))
        assertEquals("NON_BLOCKING", decl.getString("behavior"))

        val backend = GeminiLiveBackend(base64Encoder = { "" }, base64Decoder = { ByteArray(0) })
        val tcDeferred = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.ToolCallRequested } }
        backend.handleServerMessage(
            "{\"toolCall\":{\"functionCalls\":[{\"id\":\"fn1\",\"name\":\"scale_tare\",\"args\":{}}]}}",
        )
        val tc = tcDeferred.await() as AgentEvent.ToolCallRequested
        assertEquals("fn1", tc.callId)
        assertEquals("scale_tare", tc.toolName)
    }
}
