package com.scalemind.core.ai

import com.scalemind.core.ai.audio.GeminiNeuralTtsClient
import com.scalemind.core.ai.audio.SentenceSpeechBuffer
import com.scalemind.core.ai.backend.GeminiLiveBackend
import com.scalemind.core.ai.backend.GeminiLiveProtocolCodec
import com.scalemind.core.ai.backend.OfflineCommandBackend
import com.scalemind.core.ai.backend.OpenAiCompatBackend
import com.scalemind.core.ai.backend.OpenAiCompatProtocolCodec
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentConfig
import com.scalemind.core.ai.contract.AgentEmotion
import com.scalemind.core.ai.contract.AgentErrorKind
import com.scalemind.core.ai.contract.AgentEvent
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.AgentTool
import com.scalemind.core.ai.contract.OpenAiProviderPreset
import com.scalemind.core.ai.contract.ToolScopeMode
import com.scalemind.core.ai.contract.ToolSafetyLevel
import com.scalemind.core.ai.mcp.ScaleToolRegistry
import com.scalemind.core.ai.mcp.ToolExecutionOutcome
import com.scalemind.core.ai.mcp.ToolScopeFilter
import com.scalemind.core.ai.vendor.ProviderConfigImporter
import com.scalemind.core.ai.vendor.VendorCatalogClient
import com.scalemind.core.ai.vendor.VendorCompatibilityProfile
import com.scalemind.core.ai.vendor.VendorManifestClient
import com.scalemind.core.ai.vendor.VendorModelCategory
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
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun backendTypeMigratesLegacyXiaozhiToOffline() {
        assertEquals(AgentBackendType.OFFLINE_LOCAL, AgentBackendType.fromName("XIAOZHI_WS"))
        assertEquals(AgentBackendType.OPENAI_COMPAT, AgentBackendType.fromName("OPENAI_COMPAT"))
        assertEquals(AgentBackendType.GEMINI_LIVE, AgentBackendType.fromName("GEMINI_LIVE"))
        assertEquals(AgentBackendType.OFFLINE_LOCAL, AgentBackendType.fromName("UNKNOWN"))
    }

    @Test
    fun openAiPresetUrlNormalizationAndCleartextWarning() {
        assertEquals("https://api.groq.com/openai/v1", OpenAiProviderPreset.normalizeBaseUrl("https://api.groq.com/openai/v1/"))
        assertEquals("https://api.meta.ai/v1", OpenAiProviderPreset.normalizeBaseUrl("https://api.meta.ai/v1/chat/completions"))
        assertEquals("", OpenAiProviderPreset.normalizeBaseUrl("ftp://invalid.host/v1"))

        assertFalse(OpenAiProviderPreset.isCleartextLanUrl("http://localhost:11434/v1"))
        assertFalse(OpenAiProviderPreset.isCleartextLanUrl("http://10.0.2.2:11434/v1"))
        assertFalse(OpenAiProviderPreset.isCleartextLanUrl("https://192.168.1.5:11434/v1"))
        assertTrue(OpenAiProviderPreset.isCleartextLanUrl("http://192.168.1.5:11434/v1"))
    }

    @Test
    fun toolScopeFilterReducesSchemaCountByClusterAndKeyword() {
        val sampleTools = listOf(
            "scale_get_status", "scale_tare", "scale_set_unit", "scale_hold_toggle", "scale_timer_control",
            "maker_get_thermal_risk", "maker_calc_resin_ratio", "culinary_scale_bakers_formula",
            "price_save", "price_lookup", "price_calculate_live", "container_save_current", "container_list",
            "note_save", "note_list", "memory_save", "memory_list", "recipe_control", "scale_ping",
            "measurement_log_save", "cal_zero",
        ).map { FakeTool(it) }

        val core = ToolScopeFilter.selectTools(sampleTools, ToolScopeMode.CORE, "ASSISTANT")
        assertEquals(8, core.size)
        assertFalse(core.any { it.name == "cal_zero" })

        val commerce = ToolScopeFilter.selectTools(sampleTools, ToolScopeMode.CONTEXTUAL, "COMMERCE")
        assertTrue(commerce.any { it.name == "price_save" })
        assertTrue(commerce.any { it.name == "container_list" })
        assertFalse(commerce.any { it.name == "maker_calc_resin_ratio" })

        val resinQuery = ToolScopeFilter.selectTools(sampleTools, ToolScopeMode.CONTEXTUAL, "ASSISTANT", "hitung rasio resin 2:1")
        assertTrue(resinQuery.any { it.name == "maker_calc_resin_ratio" })

        val all = ToolScopeFilter.selectTools(sampleTools, ToolScopeMode.ALL, "ASSISTANT")
        assertFalse(all.any { it.name == "cal_zero" })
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
    fun openAiCompatBackendCompletesToolCallLoopAndTracksUsage() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "choices": [{
                    "message": {
                      "role": "assistant",
                      "content": null,
                      "tool_calls": [{
                        "id": "tc_1",
                        "type": "function",
                        "function": { "name": "scale_get_status", "arguments": "{}" }
                      }]
                    }
                  }],
                  "usage": { "prompt_tokens": 120, "completion_tokens": 18, "total_tokens": 138 }
                }
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "choices": [{
                    "message": { "role": "assistant", "content": "Berat saat ini 150 gram." }
                  }],
                  "usage": { "prompt_tokens": 150, "completion_tokens": 12, "total_tokens": 162 }
                }
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            val backend = OpenAiCompatBackend(logger = {})
            val cfg = AgentConfig(
                backendType = AgentBackendType.OPENAI_COMPAT,
                openAiPresetId = "CUSTOM",
                openAiBaseUrl = baseUrl,
                openAiModel = "test-model",
                lowTokenMode = true,
                toolScopeMode = ToolScopeMode.CORE,
            )
            backend.connect(cfg, listOf(FakeTool("scale_get_status")))

            val tcDef = async(start = CoroutineStart.UNDISPATCHED) {
                backend.events.first { it is AgentEvent.ToolCallRequested }
            }
            val usageDef = async(start = CoroutineStart.UNDISPATCHED) {
                backend.events.first { it is AgentEvent.TokenUsageRecorded }
            }
            backend.sendTextMessage("berapa berat sekarang?")
            val tc = tcDef.await() as AgentEvent.ToolCallRequested
            val u1 = usageDef.await() as AgentEvent.TokenUsageRecorded
            assertEquals("scale_get_status", tc.toolName)
            assertEquals(138L, u1.totalTokens)

            val replyDef = async(start = CoroutineStart.UNDISPATCHED) {
                backend.events.first { it is AgentEvent.AssistantTranscript }
            }
            backend.sendToolResult(tc.callId, tc.toolName, "{\"ok\":true,\"weight_g\":150}")
            val reply = replyDef.await() as AgentEvent.AssistantTranscript
            assertTrue(reply.text.contains("150 gram"))

            val req1 = JSONObject(server.takeRequest().body.readUtf8())
            assertEquals(OpenAiCompatBackend.LOW_TOKEN_MAX_OUTPUT, req1.getInt("max_tokens"))
            val req2 = JSONObject(server.takeRequest().body.readUtf8())
            assertEquals("tool", req2.getJSONArray("messages").let { it.getJSONObject(it.length() - 1) }.getString("role"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun openAiCompatBackendSetsExplicitMaxTokensAndHandles429RetryAfter() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .addHeader("Retry-After", "12")
                .setBody("{\"error\":{\"message\":\"Rate limit exceeded\"}}"),
        )
        server.start()
        try {
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            val backend = OpenAiCompatBackend(logger = {})
            val cfg = AgentConfig(
                backendType = AgentBackendType.OPENAI_COMPAT,
                openAiPresetId = "CUSTOM",
                openAiBaseUrl = baseUrl,
                openAiModel = "qwen-3.8-27b",
                lowTokenMode = true,
            )
            backend.connect(cfg, listOf(FakeTool("scale_get_status")))

            val errDef = async(start = CoroutineStart.UNDISPATCHED) {
                backend.events.first { it is AgentEvent.Error }
            }
            backend.sendTextMessage("halo")
            val err = errDef.await() as AgentEvent.Error
            assertEquals(AgentErrorKind.RATE_LIMIT, err.kind)
            assertEquals(12, err.retryAfterSeconds)

            val sent = JSONObject(server.takeRequest().body.readUtf8())
            assertEquals(OpenAiCompatBackend.LOW_TOKEN_MAX_OUTPUT, sent.getInt("max_tokens"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun openAiCompatBackendSanitizesInvalidToolArgsAndCapsRounds() = runTest {
        assertEquals("{}", OpenAiCompatProtocolCodec.sanitizeToolArguments("not-json{"))
        val compressed = OpenAiCompatProtocolCodec.truncateToolResult("a".repeat(900), 120)
        assertTrue(compressed.length <= 140)
        assertTrue(compressed.contains("truncated"))

        val server = MockWebServer()
        repeat(OpenAiCompatBackend.MAX_TOOL_ROUNDS) { idx ->
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "choices": [{
                        "message": {
                          "role": "assistant",
                          "tool_calls": [{
                            "id": "loop_$idx",
                            "type": "function",
                            "function": { "name": "scale_get_status", "arguments": "broken-json" }
                          }]
                        }
                      }]
                    }
                    """.trimIndent(),
                ),
            )
        }
        server.start()
        try {
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            val backend = OpenAiCompatBackend(logger = {})
            backend.connect(
                AgentConfig(
                    backendType = AgentBackendType.OPENAI_COMPAT,
                    openAiPresetId = "CUSTOM",
                    openAiBaseUrl = baseUrl,
                    openAiModel = "loop-model",
                ),
                listOf(FakeTool("scale_get_status")),
            )

            var lastToolCall: AgentEvent.ToolCallRequested? = null
            val startTcDef = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.ToolCallRequested } }
            backend.sendTextMessage("status")
            lastToolCall = startTcDef.await() as AgentEvent.ToolCallRequested
            assertEquals("{}", lastToolCall.argsJson)

            for (round in 1 until OpenAiCompatBackend.MAX_TOOL_ROUNDS) {
                val nextTcDef = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.ToolCallRequested } }
                backend.sendToolResult(lastToolCall!!.callId, lastToolCall.toolName, "{\"ok\":true}")
                lastToolCall = nextTcDef.await() as AgentEvent.ToolCallRequested
            }

            // Final tool result hits cap and summarizes locally without hanging.
            val doneDef = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.AssistantTranscript } }
            backend.sendToolResult(lastToolCall!!.callId, lastToolCall.toolName, "{\"ok\":true,\"weight_g\":42}")
            val summary = doneDef.await() as AgentEvent.AssistantTranscript
            assertTrue(summary.text.contains("42"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun openAiCompatTestConnectionReportsLatencyAndAuthError() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("{\"data\":[]}"))
        server.enqueue(MockResponse().setResponseCode(401).setBody("{\"error\":{\"message\":\"Invalid API key\"}}"))
        server.start()
        try {
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            val okCfg = AgentConfig(
                backendType = AgentBackendType.OPENAI_COMPAT,
                openAiPresetId = "CUSTOM",
                openAiBaseUrl = baseUrl,
                openAiModel = "llama3.2",
                languageTag = "id",
            )
            val okRes = OpenAiCompatProtocolCodec.testConnection(okCfg)
            assertTrue(okRes.ok)
            assertTrue(okRes.latencyMs >= 1L)

            val badRes = OpenAiCompatProtocolCodec.testConnection(okCfg.copy(openAiApiKey = "bad-key"))
            assertFalse(badRes.ok)
            assertEquals(AgentErrorKind.AUTH, badRes.errorKind)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun geminiLiveUsesCompactFilteredToolsWhenLowTokenModeEnabled() {
        val tools = listOf(
            FakeTool("scale_get_status"),
            FakeTool("scale_tare"),
            FakeTool("maker_calc_resin_ratio"),
            FakeTool("price_delete"),
        )
        val cfg = AgentConfig(
            geminiModel = "gemini-3.8-live",
            lowTokenMode = true,
            toolScopeMode = ToolScopeMode.CORE,
            activeClusterName = "ASSISTANT",
        )
        val setup = JSONObject(GeminiLiveProtocolCodec.buildSetupMessage(cfg, tools)).getJSONObject("setup")
        val decls = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        assertEquals(2, decls.length())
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
            backend.events.take(4).toList()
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

    @Test
    fun vendorCatalogParsesGeminiNativeAndSplitsLiveVsRest() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "models": [
                    {
                      "name": "models/gemini-3.8-live",
                      "displayName": "Gemini 3.8 Live",
                      "inputTokenLimit": 131072,
                      "outputTokenLimit": 8192,
                      "supportedGenerationMethods": ["bidiGenerateContent"]
                    },
                    {
                      "name": "models/gemini-4-hydrogen",
                      "displayName": "Gemini 4 Hydrogen",
                      "inputTokenLimit": 1048576,
                      "outputTokenLimit": 8192,
                      "supportedGenerationMethods": ["generateContent", "streamGenerateContent"]
                    },
                    {
                      "name": "models/text-embedding-004",
                      "displayName": "Embedding",
                      "supportedGenerationMethods": ["embedContent", "generateContent"]
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val res = VendorCatalogClient.syncGeminiNativeModels(
                apiKey = "test-key",
                selectedLiveModel = "gemini-3.8-live",
                endpointUrl = server.url("/v1beta/models").toString(),
            )
            assertTrue(res.ok)
            assertEquals(true, res.selectedLiveModelFound)
            assertEquals(1, res.liveSnapshot!!.liveModels().size)
            assertEquals("gemini-3.8-live", res.liveSnapshot!!.liveModels()[0].id)
            assertEquals(1, res.restSnapshot!!.chatModels().size)
            assertEquals("gemini-4-hydrogen", res.restSnapshot!!.chatModels()[0].id)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun vendorCatalogFiltersGroqModelsAndFlagsMissingSelectedModel() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "data": [
                    { "id": "openai/gpt-oss-20b", "context_window": 131072 },
                    { "id": "whisper-large-v3-turbo" },
                    { "id": "meta-llama/llama-prompt-guard-2-22m" },
                    { "id": "canopylabs/orpheus-v1-english" }
                  ]
                }
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val res = VendorCatalogClient.syncModels(
                preset = OpenAiProviderPreset.GROQ,
                configuredBaseUrl = server.url("/openai/v1").toString().trimEnd('/'),
                apiKey = "gsk_test",
                selectedModel = "llama-3.3-70b-versatile",
                languageTag = "id",
            )
            assertTrue(res.ok)
            assertEquals(false, res.selectedModelFound)
            val snap = res.snapshot!!
            assertEquals(1, snap.chatModels().size)
            assertEquals("openai/gpt-oss-20b", snap.chatModels()[0].id)
            assertEquals(1, snap.sttModels().size)
            assertEquals("whisper-large-v3-turbo", snap.sttModels()[0].id)
            assertTrue(res.message.contains("llama-3.3-70b-versatile"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun vendorCatalogParsesOpenRouterFreeAndToolSupport() {
        val raw = """
            {
              "data": [
                {
                  "id": "nvidia/nemotron-free:free",
                  "name": "Nemotron Free",
                  "context_length": 131072,
                  "pricing": { "prompt": "0", "completion": "0" },
                  "supported_parameters": ["tools", "temperature"]
                },
                {
                  "id": "vendor/paid-model",
                  "name": "Paid Model",
                  "pricing": { "prompt": "0.000001", "completion": "0.000002" },
                  "supported_parameters": ["temperature"]
                }
              ]
            }
        """.trimIndent()
        val parsed = VendorCatalogClient.parseOpenAiModelsResponse(raw, OpenAiProviderPreset.OPENROUTER_FREE)
        assertEquals(2, parsed.size)
        assertTrue(parsed[0].isFree)
        assertEquals(true, parsed[0].supportsTools)
        assertEquals(VendorModelCategory.CHAT, parsed[0].category)
        assertFalse(parsed[1].isFree)
        assertEquals(false, parsed[1].supportsTools)
    }

    @Test
    fun vendorCatalogSupportsOllamaApiTagsFallback() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(404).setBody("not found"))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{ "models": [{ "name": "llama3.2:latest" }, { "name": "qwen2.5:7b" }] }""",
            ),
        )
        server.start()
        try {
            val base = server.url("/v1").toString().trimEnd('/')
            val res = VendorCatalogClient.syncModels(
                preset = OpenAiProviderPreset.OLLAMA,
                configuredBaseUrl = base,
                apiKey = "",
                selectedModel = "llama3.2:latest",
                languageTag = "en",
            )
            assertTrue(res.ok)
            assertEquals(true, res.selectedModelFound)
            assertEquals(2, res.snapshot!!.chatModels().size)
            assertEquals("OLLAMA_TAGS", res.snapshot!!.source)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun geminiRestProfileRetriesWithoutTokenLimitOn400AndParsesArrayContent() = runTest {
        val profile = VendorCompatibilityProfile.forPreset(OpenAiProviderPreset.GEMINI_REST)
        assertEquals("gemini-3.8-flash", profile.normalizeModelForRequest("models/gemini-3.8-flash"))

        val thinkingBody = JSONObject(
            OpenAiCompatProtocolCodec.buildChatRequestBody(
                model = "models/gemini-4-hydrogen",
                messages = JSONArray().put(JSONObject().put("role", "user").put("content", "hi")),
                tools = JSONArray(),
                maxTokens = 256,
                profile = profile,
            ),
        )
        assertEquals("gemini-4-hydrogen", thinkingBody.getString("model"))
        assertFalse(thinkingBody.has("max_tokens"))

        val arrayParsed = OpenAiCompatProtocolCodec.parseChatResponse(
            """
            {
              "choices": [{
                "message": {
                  "role": "assistant",
                  "content": [{ "type": "text", "text": "Halo " }, { "type": "text", "text": "ScaleMind!" }]
                }
              }],
              "usage": { "prompt_tokens": 10, "completion_tokens": 5, "total_tokens": 15 }
            }
            """.trimIndent(),
        )
        assertEquals("Halo ScaleMind!", arrayParsed?.content)

        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(400).setBody("{\"error\":{\"message\":\"Unsupported parameter: max_tokens\"}}"))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"role":"assistant","content":"Retry OK"}}],"usage":{"prompt_tokens":8,"completion_tokens":4,"total_tokens":12}}""",
            ),
        )
        server.start()
        try {
            val backend = OpenAiCompatBackend(logger = {})
            backend.connect(
                AgentConfig(
                    backendType = AgentBackendType.OPENAI_COMPAT,
                    openAiPresetId = OpenAiProviderPreset.GEMINI_REST.id,
                    openAiBaseUrl = server.url("/v1beta/openai").toString().trimEnd('/'),
                    openAiApiKey = "AIzaTest",
                    openAiModel = "gemini-2.5-flash",
                ),
                emptyList(),
            )
            val replyDef = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.AssistantTranscript } }
            backend.sendTextMessage("test")
            assertEquals("Retry OK", (replyDef.await() as AgentEvent.AssistantTranscript).text)
            val firstReq = JSONObject(server.takeRequest().body.readUtf8())
            val secondReq = JSONObject(server.takeRequest().body.readUtf8())
            assertTrue(firstReq.has("max_tokens"))
            assertFalse(secondReq.has("max_tokens"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun vendorManifestRejectsCleartextAndMalformedJson() {
        assertFalse(VendorManifestClient.isAllowedManifestUrl("http://example.com/manifest.json"))
        assertTrue(VendorManifestClient.isAllowedManifestUrl("https://example.com/manifest.json"))
        assertTrue(VendorManifestClient.isAllowedManifestUrl("http://localhost:8080/manifest.json"))
        assertEquals(null, VendorManifestClient.parseManifest("{broken"))

        val parsed = VendorManifestClient.parseManifest(VendorManifestClient.sampleTemplateJson())
        assertNotNull(parsed)
        assertEquals(1, parsed!!.version)
        assertTrue(parsed.entries.any { it.presetId == "GROQ" && it.deprecatedModels.contains("llama-3.3-70b-versatile") })
    }

    @Test
    fun geminiLiveDiagnosticsTracksTurnsToolCallsAndGoAway() = runTest {
        val backend = GeminiLiveBackend(base64Encoder = { "" }, base64Decoder = { ByteArray(0) }, logger = {})
        val d1Def = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.DiagnosticsUpdated } }
        backend.handleServerMessage("{\"setupComplete\":{}}")
        val d1 = (d1Def.await() as AgentEvent.DiagnosticsUpdated).diagnostics
        assertTrue(d1.isConnected)
        assertTrue(d1.connectedAtMs > 0L)

        val d2Def = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.DiagnosticsUpdated } }
        backend.handleServerMessage("{\"goAway\":{\"timeLeft\":\"30s\"}}")
        val d2 = (d2Def.await() as AgentEvent.DiagnosticsUpdated).diagnostics
        assertEquals("30s", d2.goAwayTimeLeft)

        val d3Def = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.DiagnosticsUpdated } }
        backend.handleServerMessage("{\"toolCall\":{\"functionCalls\":[{\"id\":\"c1\",\"name\":\"scale_tare\",\"args\":{}}]}}")
        val d3 = (d3Def.await() as AgentEvent.DiagnosticsUpdated).diagnostics
        assertEquals(1, d3.toolCallCount)

        val d4Def = async(start = CoroutineStart.UNDISPATCHED) { backend.events.first { it is AgentEvent.DiagnosticsUpdated } }
        backend.handleServerMessage("{\"serverContent\":{\"turnComplete\":true}}")
        val d4 = (d4Def.await() as AgentEvent.DiagnosticsUpdated).diagnostics
        assertEquals(1, d4.turnCount)
    }

    @Test
    fun sentenceSpeechBufferSplitsSentencesAndSanitizesMarkdown() {
        val buf = SentenceSpeechBuffer()
        // Decimal "15.5 g" must NOT trigger a split prematurely, and markdown must be stripped.
        assertEquals(emptyList<String>(), buf.append("**Berat** saat ini `15.5 g`"))
        val firstBatch = buf.append(". Timbangan sudah stabil! ")
        assertEquals(listOf("Berat saat ini 15.5 g."), firstBatch)
        val remaining = buf.flush()
        assertEquals("Timbangan sudah stabil!", remaining)
    }

    @Test
    fun openAiCompatSseStreamsTranscriptAndAccumulatesToolCalls() = runTest {
        val server = okhttp3.mockwebserver.MockWebServer()
        // Turn 1: SSE chunked tool call with index=0 split across 3 SSE events
        server.enqueue(
            okhttp3.mockwebserver.MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/event-stream; charset=utf-8")
                .setBody(
                    "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\",\"tool_calls\":[{\"index\":0,\"id\":\"call_sse_1\",\"function\":{\"name\":\"scale_\",\"arguments\":\"\"}}]}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"name\":\"tare\",\"arguments\":\"{\\\"confirm\\\"\"}}]}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\":true}\"}}]}}],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":6,\"total_tokens\":18}}\n\n" +
                        "data: [DONE]\n\n",
                ),
        )
        // Turn 2: SSE streamed multi-sentence reply
        server.enqueue(
            okhttp3.mockwebserver.MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/event-stream; charset=utf-8")
                .setBody(
                    "data: {\"choices\":[{\"delta\":{\"content\":\"Timbangan sudah dinolkan sekarang. \"}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"content\":\"Silakan letakkan wadah di atasnya!\"}}],\"usage\":{\"prompt_tokens\":20,\"completion_tokens\":14,\"total_tokens\":34}}\n\n" +
                        "data: [DONE]\n\n",
                ),
        )
        server.start()
        try {
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            val backend = OpenAiCompatBackend(logger = {})
            val tareTool = object : AgentTool {
                override val name = "scale_tare"
                override val description = "Tare scale"
                override val parametersJsonSchema = """{"type":"object"}"""
                override val safetyLevel = ToolSafetyLevel.SAFE_WRITE
                override suspend fun execute(argsJson: String): String = """{"ok":true}"""
            }
            backend.connect(
                AgentConfig(
                    backendType = AgentBackendType.OPENAI_COMPAT,
                    languageTag = "id",
                    openAiPresetId = OpenAiProviderPreset.GROQ.id,
                    openAiBaseUrl = baseUrl,
                    openAiApiKey = "gsk_test_key",
                    openAiModel = "llama-3.1-8b-instant",
                    sseStreamingEnabled = true,
                ),
                listOf(tareTool),
            )

            val toolDef = async(start = CoroutineStart.UNDISPATCHED) {
                backend.events.first { it is AgentEvent.ToolCallRequested }
            }
            backend.sendTextMessage("Tolong tare")
            val toolEvt = toolDef.await() as AgentEvent.ToolCallRequested
            assertEquals("call_sse_1", toolEvt.callId)
            assertEquals("scale_tare", toolEvt.toolName)
            assertEquals("{\"confirm\":true}", toolEvt.argsJson)

            val eventsCollected = mutableListOf<AgentEvent>()
            val collectorJob = async(start = CoroutineStart.UNDISPATCHED) {
                backend.events.collect { ev ->
                    eventsCollected.add(ev)
                    if (ev is AgentEvent.SpeakSentence && ev.isFinalSegment) {
                        throw kotlinx.coroutines.CancellationException("done")
                    }
                }
            }
            backend.sendToolResult("call_sse_1", "scale_tare", """{"ok":true}""")
            runCatching { collectorJob.await() }

            val deltas = eventsCollected.filterIsInstance<AgentEvent.AssistantTranscript>().filter { it.append }
            assertEquals("Timbangan sudah dinolkan sekarang. Silakan letakkan wadah di atasnya!", deltas.joinToString("") { it.text })
            val sentences = eventsCollected.filterIsInstance<AgentEvent.SpeakSentence>()
            assertTrue(sentences.any { it.text == "Timbangan sudah dinolkan sekarang." && !it.isFinalSegment })
            assertTrue(sentences.any { it.text == "Silakan letakkan wadah di atasnya!" && it.isFinalSegment })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun openAiCompatSseFallsBackToJsonOn400StreamError() = runTest {
        val server = okhttp3.mockwebserver.MockWebServer()
        server.enqueue(
            okhttp3.mockwebserver.MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":{"message":"Unsupported parameter: stream_options"}}"""),
        )
        server.enqueue(
            okhttp3.mockwebserver.MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody(
                    """{"choices":[{"message":{"role":"assistant","content":"Berat 50 gram."}}],"usage":{"prompt_tokens":8,"completion_tokens":4,"total_tokens":12}}""",
                ),
        )
        server.start()
        try {
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            val backend = OpenAiCompatBackend(logger = {})
            backend.connect(
                AgentConfig(
                    backendType = AgentBackendType.OPENAI_COMPAT,
                    languageTag = "id",
                    openAiPresetId = OpenAiProviderPreset.GROQ.id,
                    openAiBaseUrl = baseUrl,
                    openAiApiKey = "gsk_test",
                    openAiModel = "llama-3.1-8b-instant",
                    sseStreamingEnabled = true,
                ),
                emptyList(),
            )
            val replyDef = async(start = CoroutineStart.UNDISPATCHED) {
                backend.events.first { it is AgentEvent.AssistantTranscript }
            }
            backend.sendTextMessage("Cek berat")
            val reply = (replyDef.await() as AgentEvent.AssistantTranscript).text
            assertEquals("Berat 50 gram.", reply)

            val req1 = org.json.JSONObject(server.takeRequest().body.readUtf8())
            val req2 = org.json.JSONObject(server.takeRequest().body.readUtf8())
            assertTrue(req1.optBoolean("stream", false))
            assertFalse(req2.optBoolean("stream", false))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun geminiNeuralTtsParsesSsePcm24kAudioChunksAndEmotionStyle() = runTest {
        val samplePcm = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val encoded = java.util.Base64.getEncoder().encodeToString(samplePcm)
        val server = okhttp3.mockwebserver.MockWebServer()
        server.enqueue(
            okhttp3.mockwebserver.MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/event-stream")
                .setBody(
                    "data: {\"event_type\":\"step.delta\",\"delta\":{\"type\":\"audio\",\"data\":\"$encoded\"}}\n\n" +
                        "data: [DONE]\n\n",
                ),
        )
        server.start()
        try {
            val client = GeminiNeuralTtsClient(
                base64Decoder = { java.util.Base64.getDecoder().decode(it) },
                endpointUrl = server.url("/v1beta/interactions").toString(),
                logger = {},
            )
            val chunks = mutableListOf<ByteArray>()
            val ok = client.streamToPcm24k(
                text = "Berat **120 gram** sudah siap.",
                apiKey = "AIzaTestKey1234",
                model = GeminiNeuralTtsClient.DEFAULT_MODEL,
                voiceName = "Aoede",
                emotion = AgentEmotion.HAPPY,
                isIndonesian = true,
                onPcmChunk = { chunks.add(it) },
            )
            assertTrue(ok)
            assertEquals(1, chunks.size)
            assertEquals(4, chunks[0].size)

            val recorded = server.takeRequest()
            assertEquals("AIzaTestKey1234", recorded.getHeader("x-goog-api-key"))
            val bodyJson = org.json.JSONObject(recorded.body.readUtf8())
            assertEquals("gemini-3.8-flash-lite-tts", bodyJson.optString("model"))
            assertEquals("audio/l16", bodyJson.optJSONObject("response_format")?.optString("mime_type"))
            val style = bodyJson
                .optJSONArray("input")
                ?.optJSONObject(0)
                ?.optJSONArray("content")
                ?.optJSONObject(0)
                ?.optJSONArray("annotations")
                ?.optJSONObject(0)
                ?.optString("style")
            assertEquals("ramah, hangat, ceria, dan alami", style)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun providerConfigImporterParsesJsonEnvCurlAndRawKeyPrefixes() {
        val jsonRes = ProviderConfigImporter.parse(
            """{"baseUrl":"https://api.deepseek.com/v1","apiKey":"sk-ds-123456","model":"deepseek-chat"}""",
            isIndonesian = false,
        )
        assertEquals(1, jsonRes.items.size)
        assertEquals(OpenAiProviderPreset.DEEPSEEK, jsonRes.items[0].preset)
        assertEquals("deepseek-chat", jsonRes.items[0].model)

        val envRes = ProviderConfigImporter.parse(
            """
            GROQ_API_KEY=gsk_example_secret_123456
            OPENAI_BASE_URL=https://api.mistral.ai/v1
            OPENAI_API_KEY=mistral_secret_key
            """.trimIndent(),
            isIndonesian = true,
        )
        assertTrue(envRes.items.any { it.preset == OpenAiProviderPreset.GROQ && it.apiKey == "gsk_example_secret_123456" })
        assertTrue(envRes.items.any { it.preset == OpenAiProviderPreset.MISTRAL && it.apiKey == "mistral_secret_key" })

        val curlRes = ProviderConfigImporter.parse(
            """curl https://openrouter.ai/api/v1/chat/completions -H "Authorization: Bearer sk-or-v1-abc12345" -d '{"model":"meta-llama/llama-3.3-70b-instruct:free"}'""",
            isIndonesian = false,
        )
        assertEquals(1, curlRes.items.size)
        assertEquals(OpenAiProviderPreset.OPENROUTER_FREE, curlRes.items[0].preset)
        assertEquals("sk-or-v1-abc12345", curlRes.items[0].apiKey)

        val geminiKeyRes = ProviderConfigImporter.parse("AIzaSample12345", isIndonesian = true)
        assertEquals(1, geminiKeyRes.items.size)
        assertEquals(OpenAiProviderPreset.GEMINI_REST, geminiKeyRes.items[0].preset)
        assertEquals("AIzaSample12345", geminiKeyRes.items[0].geminiKeyCandidate)

        val exported = ProviderConfigImporter.exportSafeJson(
            listOf(Triple("GROQ", "https://api.groq.com/openai/v1", "llama-3.1-8b-instant")),
        )
        assertFalse(exported.contains("apiKey"))
        assertTrue(exported.contains("https://api.groq.com/openai/v1"))
    }

    @Test
    fun providerPresetCatalogCoversPopularProvidersAndKeyDetection() {
        assertEquals(18, OpenAiProviderPreset.entries.size)
        assertEquals(4, OpenAiProviderPreset.QUICK_PINNED.size)
        assertEquals(OpenAiProviderPreset.GROQ, OpenAiProviderPreset.detectByApiKey("gsk_test_12345678"))
        assertEquals(OpenAiProviderPreset.OPENROUTER_FREE, OpenAiProviderPreset.detectByApiKey("sk-or-v1-999999"))
        assertEquals(OpenAiProviderPreset.GEMINI_REST, OpenAiProviderPreset.detectByApiKey("AIzaTestKey9876"))
        assertEquals(OpenAiProviderPreset.NVIDIA_NIM, OpenAiProviderPreset.detectByApiKey("nvapi-abcdefg12345"))
        assertEquals(OpenAiProviderPreset.XAI, OpenAiProviderPreset.detectByApiKey("xai-1234567890"))
        assertEquals(OpenAiProviderPreset.CEREBRAS, OpenAiProviderPreset.detectByApiKey("csk-1234567890"))
        assertEquals(OpenAiProviderPreset.DEEPSEEK, OpenAiProviderPreset.matchByBaseUrl("https://api.deepseek.com/v1"))
        assertEquals(OpenAiProviderPreset.OLLAMA, OpenAiProviderPreset.matchByBaseUrl("http://localhost:11434/v1"))
    }

    @Test
    fun geminiLiveDeclaresAllSafeToolsInContextualAndAllModes() {
        val tools = listOf(
            FakeTool("scale_get_status"),
            FakeTool("note_save"),
            FakeTool("price_save"),
            FakeTool("price_save_batch"),
            FakeTool("commerce_cart_add"),
            FakeTool("cal_zero"),
        )
        val contextualCfg = AgentConfig(
            geminiModel = "gemini-4-live",
            toolScopeMode = ToolScopeMode.CONTEXTUAL,
            activeClusterName = "ASSISTANT",
        )
        val setup = JSONObject(GeminiLiveProtocolCodec.buildSetupMessage(contextualCfg, tools)).getJSONObject("setup")
        val decls = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        val names = (0 until decls.length()).map { decls.getJSONObject(it).getString("name") }
        assertTrue(names.contains("note_save"))
        assertTrue(names.contains("price_save"))
        assertTrue(names.contains("price_save_batch"))
        assertTrue(names.contains("commerce_cart_add"))
        assertFalse(names.contains("cal_zero"))
    }

    @Test
    fun openAiCompatInjectSystemContextPreservesFullContextAndCluster() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"role":"assistant","content":"Siap"}}]}""",
            ),
        )
        server.start()
        try {
            val backend = OpenAiCompatBackend(logger = {})
            backend.connect(
                AgentConfig(
                    backendType = AgentBackendType.OPENAI_COMPAT,
                    openAiPresetId = "CUSTOM",
                    openAiBaseUrl = server.url("/v1").toString().trimEnd('/'),
                    openAiModel = "test-model",
                    memoryContext = "[HARGA BARANG] Apel: Rp 38.000/kg",
                    sseStreamingEnabled = false,
                ),
                listOf(FakeTool("note_save"), FakeTool("price_save_batch")),
            )
            backend.injectSystemContext("[MEMORY_UPDATED]\npref: kopi")
            backend.injectSystemContext("[CLUSTER]COMMERCE")
            val replyDef = async(start = CoroutineStart.UNDISPATCHED) {
                backend.events.first { it is AgentEvent.AssistantTranscript }
            }
            backend.sendTextMessage("halo")
            replyDef.await()
            val reqBody = JSONObject(server.takeRequest().body.readUtf8())
            val systemPrompt = reqBody.getJSONArray("messages").getJSONObject(0).getString("content")
            assertTrue(systemPrompt.contains("Apel: Rp 38.000/kg"))
            assertTrue(systemPrompt.contains("pref: kopi"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun strictFastPathDoesNotHijackGeneralOrSaveQueries() {
        assertTrue(OfflineCommandBackend.isStrictFastPathCommand("tare"))
        assertTrue(OfflineCommandBackend.isStrictFastPathCommand("berapa beratnya"))
        assertTrue(OfflineCommandBackend.isStrictFastPathCommand("kalibrasi ulang"))
        assertFalse(OfflineCommandBackend.isStrictFastPathCommand("Berapa gram protein dalam 100 gram dada ayam?"))
        assertFalse(OfflineCommandBackend.isStrictFastPathCommand("Catat berat dan suhu sekarang ke catatan"))
        assertFalse(OfflineCommandBackend.isStrictFastPathCommand("Masukkan harga apel tadi ke menu niaga"))
        assertFalse(OfflineCommandBackend.isStrictFastPathCommand("Jelaskan kenapa suhu timbangan naik"))
    }

    @Test
    fun toolScopeFilterNormalizesArrayItemSchemasForBatchTools() {
        val batchSchema = """
            {"type":"OBJECT","properties":{"items":{"type":"ARRAY","items":{"type":"OBJECT","properties":{"display_name":{"type":"STRING"}}}}}}
        """.trimIndent()
        val openAiNormalized = ToolScopeFilter.normalizeSchema(batchSchema, lowercaseTypes = true, compact = false)
        assertEquals("object", openAiNormalized.getString("type"))
        val itemsArr = openAiNormalized.getJSONObject("properties").getJSONObject("items")
        assertEquals("array", itemsArr.getString("type"))
        assertEquals("object", itemsArr.getJSONObject("items").getString("type"))
        assertEquals("string", itemsArr.getJSONObject("items").getJSONObject("properties").getJSONObject("display_name").getString("type"))
    }
}
