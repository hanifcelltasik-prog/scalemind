package com.scalemind.core.ai

import com.scalemind.core.ai.backend.OfflineCommandBackend
import com.scalemind.core.ai.contract.AgentTool
import com.scalemind.core.ai.contract.ToolSafetyLevel
import com.scalemind.core.ai.contract.ToolScopeMode
import com.scalemind.core.ai.mcp.ScaleToolRegistry
import com.scalemind.core.ai.mcp.ToolScopeFilter
import com.scalemind.core.ai.memory.AgentContextBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionAiIntegrationTest {
    private fun fakeTool(name: String, safety: ToolSafetyLevel = ToolSafetyLevel.READ): AgentTool =
        object : AgentTool {
            override val name = name
            override val description = "test tool $name"
            override val parametersJsonSchema = """{"type":"object","properties":{}}"""
            override val safetyLevel = safety
            override suspend fun execute(argsJson: String): String = """{"ok":true}"""
        }

    @Test
    fun contextBuilderOmitsVisionHeaderWhenNullAndIncludesWhenActive() {
        val without = AgentContextBuilder.buildPromptBlock(
            languageTag = "id",
            memories = emptyList(),
            patterns = emptyList(),
            notes = emptyList(),
            recentMessages = emptyList(),
            activeVisionSummary = null,
        )
        assertFalse(without.contains("[VISUAL]"))
        assertFalse(without.contains("[VISION]"))

        val withVision = AgentContextBuilder.buildPromptBlock(
            languageTag = "id",
            memories = emptyList(),
            patterns = emptyList(),
            notes = emptyList(),
            recentMessages = emptyList(),
            activeVisionSummary = "model=default detections=\"bottle(0.87)\" age_ms=200",
        )
        assertTrue(withVision.contains("[VISUAL]"))
        assertTrue(withVision.contains("bottle(0.87)"))
    }

    @Test
    fun toolScopeFilterCompletelyHidesVisionToolsWhenDisabled() {
        val tools = listOf(
            fakeTool("scale_get_status"),
            fakeTool("vision_get_latest_detections"),
            fakeTool("vision_capture_snapshot"),
        )
        val disabledAll = ToolScopeFilter.selectTools(
            allTools = tools,
            mode = ToolScopeMode.ALL,
            activeCluster = "ASSISTANT",
            userQuery = "kamu lihat apa di kamera",
            visionEnabled = false,
        )
        assertEquals(listOf("scale_get_status"), disabledAll.map { it.name })

        val enabledContextual = ToolScopeFilter.selectTools(
            allTools = tools,
            mode = ToolScopeMode.CONTEXTUAL,
            activeCluster = "ASSISTANT",
            userQuery = "kamu lihat apa di kamera",
            visionEnabled = true,
        )
        assertTrue(enabledContextual.any { it.name == "vision_get_latest_detections" })
        assertTrue(enabledContextual.any { it.name == "vision_capture_snapshot" })

        val enabledCore = ToolScopeFilter.selectTools(
            allTools = tools,
            mode = ToolScopeMode.CORE,
            activeCluster = "ASSISTANT",
            userQuery = "kamu lihat apa di kamera",
            visionEnabled = true,
        )
        assertFalse(enabledCore.any { it.name == "vision_get_latest_detections" })
        assertFalse(enabledCore.any { it.name == "vision_capture_snapshot" })
    }

    @Test
    fun staticDenyListRemainsIntactWithVisionTools() {
        assertTrue(ScaleToolRegistry.isBlockedName("CAL_ZERO"))
        assertTrue(ScaleToolRegistry.isBlockedName("OTA_BEGIN"))
        assertFalse(ScaleToolRegistry.isBlockedName("vision_get_latest_detections"))
        assertFalse(ScaleToolRegistry.isBlockedName("vision_capture_snapshot"))
    }

    @Test
    fun offlineParserRecognizesVisionQuestions() {
        val intentId = OfflineCommandBackend.parseIntent("kamu lihat apa sekarang?", "id")
        assertEquals("vision_get_latest_detections", intentId?.toolName)

        val intentEn = OfflineCommandBackend.parseIntent("what do you see?", "en")
        assertEquals("vision_get_latest_detections", intentEn?.toolName)
    }
}
