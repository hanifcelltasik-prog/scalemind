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
import com.scalemind.core.ai.memory.AgentContextBuilder
import com.scalemind.core.ai.memory.MemoryItem
import com.scalemind.core.ai.memory.NoteItem
import com.scalemind.core.ai.memory.PatternItem
import com.scalemind.core.ai.memory.PatternLearnerEngine
import com.scalemind.core.ai.contract.TranscriptEntry
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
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

        assertTrue(reg.invoke("3", "set_loadcell", "{}") is ToolExecutionOutcome.Denied)
        assertTrue(reg.invoke("4", "cal_status", "{}") is ToolExecutionOutcome.Denied)
        assertTrue(reg.invoke("5", "set_filter", "{}") is ToolExecutionOutcome.Denied)
        assertTrue(reg.invoke("6", "nvs_status", "{}") is ToolExecutionOutcome.Denied)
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

    @Test
    fun geminiLiveHandlesBinaryWebSocketFrames() = runTest {
        val backend = GeminiLiveBackend(base64Encoder = { "" }, base64Decoder = { byteArrayOf(1, 2, 3, 4) }, logger = {})
        val setupDef = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.StateChanged } }
        backend.handleIncomingBinary("{\"setupComplete\":{}}".encodeUtf8())
        assertEquals(AgentState.IDLE, (setupDef.await() as AgentEvent.StateChanged).state)

        val audioDef = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.AudioPcmOut } }
        val payload = "{\"serverContent\":{\"outputTranscription\":{\"text\":\"Halo!\"},\"modelTurn\":{\"parts\":[{\"inlineData\":{\"mimeType\":\"audio/pcm;rate=24000\",\"data\":\"AQIDBA==\"}}]},\"turnComplete\":true}}"
        backend.handleIncomingBinary(payload.encodeUtf8())
        assertEquals(4, (audioDef.await() as AgentEvent.AudioPcmOut).pcm24kMonoLe.size)
    }

    @Test
    fun geminiLiveHandlesCombinedToolCallAndServerContent() = runTest {
        val backend = GeminiLiveBackend(base64Encoder = { "" }, base64Decoder = { ByteArray(0) }, logger = {})
        val eventsDef = async(start = CoroutineStart.UNDISPATCHED) {
            backend.events.take(3).toList()
        }
        val combined = """
            {
              "toolCall": { "functionCalls": [{ "id": "t1", "name": "scale_get_status", "args": {} }] },
              "serverContent": { "outputTranscription": { "text": "Checking weight..." } }
            }
        """.trimIndent()
        backend.handleServerMessage(combined)
        val emitted = eventsDef.await()
        assertTrue(emitted.any { it is AgentEvent.ToolCallRequested })
        assertTrue(emitted.any { it is AgentEvent.AssistantTranscript && it.text == "Checking weight..." })
    }

    @Test
    fun geminiLiveEphemeralTokenUsesConstrainedEndpointAndEncodesCredential() {
        val ephUrl = GeminiLiveProtocolCodec.buildEndpointUrl("auth_tokens/abc+def=1", isEphemeralToken = true)
        assertTrue(ephUrl.contains("BidiGenerateContentConstrained?access_token="))
        assertTrue(ephUrl.contains("auth_tokens%2Fabc%2Bdef%3D1"))

        val keyUrl = GeminiLiveProtocolCodec.buildEndpointUrl("AIza key+test", isEphemeralToken = false)
        assertTrue(keyUrl.contains("BidiGenerateContent?key="))
        assertTrue(keyUrl.contains("AIza+key%2Btest"))
    }

    @Test
    fun geminiLiveSurfacesNonNormalCloseCodeAsError() = runTest {
        val backend = GeminiLiveBackend(logger = {})
        val errDef = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.Error } }
        backend.handleSocketClosed(1008, "API key not valid")
        val err = errDef.await() as AgentEvent.Error
        assertTrue(err.message.contains("1008"))
        assertTrue(err.message.contains("API key not valid"))
    }

    @Test
    fun geminiLiveParsesInteractionStatusAndErrorPayload() = runTest {
        val backend = GeminiLiveBackend(logger = {})
        val errDef = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.Error } }
        backend.handleServerMessage("{\"error\":{\"code\":400,\"message\":\"Invalid model\"}}")
        val err = errDef.await() as AgentEvent.Error
        assertTrue(err.message.contains("400"))
        assertTrue(err.message.contains("Invalid model"))

        val idleDef = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.StateChanged } }
        backend.handleServerMessage("{\"serverContent\":{\"interactionStatus\":\"IDLE\",\"turnComplete\":true}}")
        assertEquals(AgentState.IDLE, (idleDef.await() as AgentEvent.StateChanged).state)

        val progDef = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.StateChanged } }
        backend.handleServerMessage("{\"serverContent\":{\"interactionStatus\":\"IN_PROGRESS\"}}")
        assertEquals(AgentState.THINKING, (progDef.await() as AgentEvent.StateChanged).state)
    }

    @Test
    fun geminiLiveStartListeningBeforeSetupEmitsError() = runTest {
        val backend = GeminiLiveBackend(logger = {})
        val errDef = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.Error } }
        backend.startListening(com.scalemind.core.ai.contract.ListenMode.AUTO)
        assertTrue((errDef.await() as AgentEvent.Error).message.contains("still connecting"))
    }

    @Test
    fun geminiLiveHandlesInactivityCloseGracefully() = runTest {
        val backend = GeminiLiveBackend(logger = {})
        val eventsDef = async(start = CoroutineStart.UNDISPATCHED) { backend.events.take(3).toList() }
        backend.handleSocketClosed(1008, "Session closed due to client inactivity.")
        val emitted = eventsDef.await()
        assertTrue(emitted.any { it is AgentEvent.StateChanged && it.state == AgentState.DISCONNECTED })
        assertTrue(emitted.none { it is AgentEvent.Error })
        assertTrue(emitted.any { it is AgentEvent.AssistantTranscript })
    }

    @Test
    fun contextBuilderRespectsMaxCharsAndPrioritizesPinnedMemories() {
        val memories = listOf(
            MemoryItem(key = "low", content = "least important", confidence = 0.2f, pinned = false, updatedAtMs = 1L),
            MemoryItem(key = "fav_v60", content = "15g coffee 1:15 ratio 92C", confidence = 1.0f, pinned = true, updatedAtMs = 2L),
        )
        val patterns = listOf(
            PatternItem(patternKey = "barista:v60", domain = "BARISTA", label = "V60", typicalWeightGrams = 15.2f, typicalTempC = 92.0f, typicalHourOfDay = 8, sampleCount = 4),
            PatternItem(patternKey = "one_off", domain = "GENERAL", label = "Once", sampleCount = 1),
        )
        val notes = listOf(
            NoteItem(title = "Bean batch A", body = "Sweet acidity at 92C", weightGrams = 15.0f, tempCelsius = 92.0f, pinned = true),
        )
        val msgs = listOf(
            TranscriptEntry(1L, TranscriptEntry.Role.USER, "berapa beratnya"),
            TranscriptEntry(2L, TranscriptEntry.Role.ASSISTANT, "15.00 gram"),
        )
        val block = AgentContextBuilder.buildPromptBlock("id", memories, patterns, notes, msgs, maxChars = 420)
        assertTrue(block.length <= 420)
        assertTrue(block.contains("fav_v60"))
        assertTrue(block.contains("V60"))
        assertTrue(block.contains("Bean batch A"))
        assertTrue(block.contains("pagi"))
        assertTrue(!block.contains("Once"))
    }

    @Test
    fun patternLearnerComputesRunningAverageAndPromotesAfterThreeSamples() {
        val r1 = PatternLearnerEngine.applyObservation(
            existing = null,
            obs = PatternLearnerEngine.Observation("barista:v60", "BARISTA", "V60", weightGrams = 14f, tempCelsius = 90f, hourOfDay = 7),
        )
        assertEquals(1, r1.updatedPattern.sampleCount)
        assertEquals(null, r1.promotedMemory)

        val r2 = PatternLearnerEngine.applyObservation(
            existing = r1.updatedPattern,
            obs = PatternLearnerEngine.Observation("barista:v60", "BARISTA", "V60", weightGrams = 16f, tempCelsius = 92f, hourOfDay = 9),
        )
        assertEquals(2, r2.updatedPattern.sampleCount)
        assertEquals(15.0f, r2.updatedPattern.typicalWeightGrams!!, 0.01f)
        assertEquals(null, r2.promotedMemory)

        val r3 = PatternLearnerEngine.applyObservation(
            existing = r2.updatedPattern,
            obs = PatternLearnerEngine.Observation("barista:v60", "BARISTA", "V60", weightGrams = 15f, tempCelsius = 94f, hourOfDay = 8),
        )
        assertEquals(3, r3.updatedPattern.sampleCount)
        assertEquals(15.0f, r3.updatedPattern.typicalWeightGrams!!, 0.01f)
        assertEquals(92.0f, r3.updatedPattern.typicalTempC!!, 0.01f)
        assertNotNull(r3.promotedMemory)
        assertEquals("LEARNED", r3.promotedMemory!!.source)
    }

    @Test
    fun patternLearnerNeverOverwritesUserPinnedMemory() {
        val existingPattern = PatternItem(patternKey = "barista:v60", domain = "BARISTA", label = "V60", sampleCount = 3)
        val userPinned = MemoryItem(key = "pattern:barista:v60", content = "Custom user note", source = "USER", pinned = true)
        val result = PatternLearnerEngine.applyObservation(
            existing = existingPattern,
            obs = PatternLearnerEngine.Observation("barista:v60", "BARISTA", "V60", weightGrams = 18f),
            existingMemory = userPinned,
        )
        assertEquals(4, result.updatedPattern.sampleCount)
        assertEquals(null, result.promotedMemory)
    }

    @Test
    fun offlineIntentParserHandlesMemoryNotesAndPatterns() {
        assertEquals("memory_save", OfflineCommandBackend.parseIntent("ingat saya suka v60 15 gram")?.toolName)
        assertEquals("memory_save", OfflineCommandBackend.parseIntent("remember I prefer ounces", lang = "en")?.toolName)
        assertEquals("memory_list", OfflineCommandBackend.parseIntent("apa yang kamu ingat")?.toolName)
        assertEquals("memory_delete", OfflineCommandBackend.parseIntent("lupakan v60")?.toolName)
        assertEquals("note_save", OfflineCommandBackend.parseIntent("catat hasil seduh pagi ini")?.toolName)
        assertEquals("note_list", OfflineCommandBackend.parseIntent("lihat catatan")?.toolName)
        assertEquals("note_search", OfflineCommandBackend.parseIntent("cari catatan kopi")?.toolName)
        assertEquals("pattern_get_summary", OfflineCommandBackend.parseIntent("pola saya")?.toolName)
        // Calibration safety refusal remains untouched
        assertNotNull(OfflineCommandBackend.parseIntent("kalibrasi ulang")?.blockedReason)
    }
}
