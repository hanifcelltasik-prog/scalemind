package com.scalemind.core.ai

import com.scalemind.core.ai.backend.OpenAiCompatProtocolCodec
import com.scalemind.core.ai.contract.AgentTool
import com.scalemind.core.ai.contract.OpenAiProviderPreset
import com.scalemind.core.ai.contract.ToolSafetyLevel
import com.scalemind.core.ai.mcp.ScaleToolRegistry
import com.scalemind.core.ai.mcp.ToolExecutionOutcome
import com.scalemind.core.ai.vendor.VendorCatalogClient
import com.scalemind.core.ai.vendor.VendorManifestClient
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityHardeningTests {

    @Test
    fun geminiNativeModelSyncUsesHeaderInsteadOfQueryParam() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"models":[]}"""),
            )
            server.start()
            val endpoint = server.url("/v1beta/models").toString()
            val res = VendorCatalogClient.syncGeminiNativeModels(
                apiKey = "AIzaSecretTestKey12345",
                selectedLiveModel = "",
                endpointUrl = endpoint,
            )
            assertTrue(res.ok)
            val recorded = server.takeRequest()
            assertEquals("AIzaSecretTestKey12345", recorded.getHeader("x-goog-api-key"))
            assertNull(recorded.requestUrl?.queryParameter("key"))
        }
    }

    @Test
    fun vendorManifestRejectsOversizedBodyAndRedirects() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            // 1. Redirect must not be followed
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", server.url("/other").toString()),
            )
            val redirectResult = VendorManifestClient.fetchManifest(server.url("/manifest.json").toString())
            assertTrue(redirectResult.isFailure)
            assertEquals(1, server.requestCount)

            // 2. Oversized body (> 128 KB) must fail
            val bigBody = "x".repeat(130 * 1024)
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(bigBody),
            )
            val bigResult = VendorManifestClient.fetchManifest(server.url("/big.json").toString())
            assertTrue(bigResult.isFailure)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun buildAuthorizedRequestRefusesApiKeyOverNonLocalHttp() {
        OpenAiCompatProtocolCodec.buildAuthorizedRequest(
            url = "http://example.com/v1/chat/completions",
            apiKey = "sk-test-secret",
            preset = OpenAiProviderPreset.CUSTOM,
            jsonBody = null,
        )
    }

    @Test
    fun buildAuthorizedRequestAllowsLocalHttpAndHttps() {
        val localReq = OpenAiCompatProtocolCodec.buildAuthorizedRequest(
            url = "http://10.0.2.2:11434/v1/models",
            apiKey = "local-token",
            preset = OpenAiProviderPreset.OLLAMA,
            jsonBody = null,
        )
        assertEquals("Bearer local-token", localReq.header("Authorization"))

        val httpsReq = OpenAiCompatProtocolCodec.buildAuthorizedRequest(
            url = "https://api.groq.com/openai/v1/models",
            apiKey = "gsk_123456",
            preset = OpenAiProviderPreset.GROQ,
            jsonBody = null,
        )
        assertEquals("Bearer gsk_123456", httpsReq.header("Authorization"))
    }

    @Test
    fun toolRegistryBlocksDisguisedNamesAndEnforcesPendingLimits() = runBlocking {
        assertTrue(ScaleToolRegistry.isBlockedName("cal-zero"))
        assertTrue(ScaleToolRegistry.isBlockedName("ota.begin"))
        assertTrue(ScaleToolRegistry.isBlockedName("factory-reset"))

        val registry = ScaleToolRegistry()
        val confirmTool = object : AgentTool {
            override val name = "safe_delete_item"
            override val description = "Deletes an item with confirmation"
            override val parametersJsonSchema = """{"type":"OBJECT","properties":{}}"""
            override val safetyLevel = ToolSafetyLevel.CONFIRM_REQUIRED
            override suspend fun execute(argsJson: String): String = """{"ok":true}"""
        }
        registry.register(confirmTool)

        // Blank callId denied
        val blank = registry.invoke("   ", "safe_delete_item", "{}")
        assertTrue(blank is ToolExecutionOutcome.Denied)

        // First call accepted, duplicate callId denied
        val first = registry.invoke("call-1", "safe_delete_item", "{}")
        assertTrue(first is ToolExecutionOutcome.AwaitingConfirmation)
        val dup = registry.invoke("call-1", "safe_delete_item", "{}")
        assertTrue(dup is ToolExecutionOutcome.Denied)

        // Fill remaining 15 slots, 17th must be denied
        for (i in 2..16) {
            assertTrue(registry.invoke("call-$i", "safe_delete_item", "{}") is ToolExecutionOutcome.AwaitingConfirmation)
        }
        val overflow = registry.invoke("call-17", "safe_delete_item", "{}")
        assertTrue(overflow is ToolExecutionOutcome.Denied)

        // Cancel clears slot cleanly
        val cancelled = registry.confirmAndExecute("call-1", approved = false)
        assertTrue(cancelled is ToolExecutionOutcome.Completed)
        val replay = registry.confirmAndExecute("call-1", approved = true)
        assertTrue(replay is ToolExecutionOutcome.Denied)
    }

    @Test(expected = IllegalArgumentException::class)
    fun toolRegistryRejectsInvalidCharactersInToolName() {
        val registry = ScaleToolRegistry()
        registry.register(
            object : AgentTool {
                override val name = "bad-name!"
                override val description = "Invalid"
                override val parametersJsonSchema = """{"type":"OBJECT","properties":{}}"""
                override val safetyLevel = ToolSafetyLevel.READ
                override suspend fun execute(argsJson: String): String = "{}"
            },
        )
    }

    @Test
    fun vendorManifestAllowlistStillBlocksPrivateHttp() {
        assertFalse(VendorManifestClient.isAllowedManifestUrl("http://192.168.1.10/manifest.json"))
        assertTrue(VendorManifestClient.isAllowedManifestUrl("https://example.com/manifest.json"))
        assertTrue(VendorManifestClient.isAllowedManifestUrl("http://localhost:8080/manifest.json"))
    }
}
