package com.scalemind.core.ai

import com.scalemind.core.ai.backend.GeminiLiveProtocolCodec
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentConfig
import com.scalemind.core.ai.contract.BargeInSensitivity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class GeminiLiveBargeInConfigTest {
    @Test
    fun setupMessageReflectsBargeInEnabledAndSensitivity() {
        val cfgOn = AgentConfig(
            backendType = AgentBackendType.GEMINI_LIVE,
            geminiApiKey = "test-key",
            bargeInEnabled = true,
            bargeInSensitivity = BargeInSensitivity.HIGH,
        )
        val jsonOn = JSONObject(GeminiLiveProtocolCodec.buildSetupMessage(cfgOn, emptyList()))
        val rtOn = jsonOn.getJSONObject("setup").getJSONObject("realtimeInputConfig")
        assertEquals("START_OF_ACTIVITY_INTERRUPTS", rtOn.getString("activityHandling"))
        assertEquals(
            "START_SENSITIVITY_HIGH",
            rtOn.getJSONObject("automaticActivityDetection").getString("startOfSpeechSensitivity"),
        )

        val cfgOff = cfgOn.copy(
            bargeInEnabled = false,
            bargeInSensitivity = BargeInSensitivity.LOW,
        )
        val jsonOff = JSONObject(GeminiLiveProtocolCodec.buildSetupMessage(cfgOff, emptyList()))
        val rtOff = jsonOff.getJSONObject("setup").getJSONObject("realtimeInputConfig")
        assertEquals("NO_INTERRUPTION", rtOff.getString("activityHandling"))
        assertEquals(
            "START_SENSITIVITY_LOW",
            rtOff.getJSONObject("automaticActivityDetection").getString("startOfSpeechSensitivity"),
        )
    }
}
