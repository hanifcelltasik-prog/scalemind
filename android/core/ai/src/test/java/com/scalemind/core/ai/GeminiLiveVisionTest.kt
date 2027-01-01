package com.scalemind.core.ai

import com.scalemind.core.ai.backend.GeminiLiveProtocolCodec
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentConfig
import com.scalemind.core.ai.contract.LiveSessionDiagnostics
import com.scalemind.core.ai.contract.LiveVisionStreamMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiLiveVisionTest {
    @Test
    fun setupIncludesTurnCoverageAndVisionRulesOnlyWhenVisionEnabled() {
        val cfgOff = AgentConfig(
            backendType = AgentBackendType.GEMINI_LIVE,
            geminiApiKey = "test-key",
            languageTag = "id",
            visionEnabled = false,
        )
        val jsonOff = JSONObject(GeminiLiveProtocolCodec.buildSetupMessage(cfgOff, emptyList()))
        val rtOff = jsonOff.getJSONObject("setup").getJSONObject("realtimeInputConfig")
        assertFalse(rtOff.has("turnCoverage"))
        val sysOff = jsonOff.getJSONObject("setup").getJSONObject("systemInstruction")
            .getJSONArray("parts").getJSONObject(0).getString("text")
        assertFalse(sysOff.contains("[ATURAN VISION LIVE]"))

        val cfgOn = cfgOff.copy(visionEnabled = true)
        val jsonOn = JSONObject(GeminiLiveProtocolCodec.buildSetupMessage(cfgOn, emptyList()))
        val rtOn = jsonOn.getJSONObject("setup").getJSONObject("realtimeInputConfig")
        assertEquals("TURN_INCLUDES_AUDIO_ACTIVITY_AND_ALL_VIDEO", rtOn.getString("turnCoverage"))
        val sysOn = jsonOn.getJSONObject("setup").getJSONObject("systemInstruction")
            .getJSONArray("parts").getJSONObject(0).getString("text")
        assertTrue(sysOn.contains("[ATURAN VISION LIVE]"))
        assertTrue(sysOn.contains("vision_capture_snapshot"))
    }

    @Test
    fun liveVisionModeParsesSafelyWithDefaultOnDemand() {
        assertEquals(LiveVisionStreamMode.ON_DEMAND, LiveVisionStreamMode.fromName(null))
        assertEquals(LiveVisionStreamMode.ON_DEMAND, LiveVisionStreamMode.fromName("invalid"))
        assertEquals(LiveVisionStreamMode.AUTO_WEIGHT, LiveVisionStreamMode.fromName("auto_weight"))
        assertEquals(LiveVisionStreamMode.CONTINUOUS_1FPS, LiveVisionStreamMode.fromName("CONTINUOUS_1FPS"))
    }

    @Test
    fun liveSessionDiagnosticsTracksVideoMetricsDefaults() {
        val d = LiveSessionDiagnostics()
        assertEquals("ON_DEMAND", d.liveVisionMode)
        assertEquals(0, d.videoFramesSent)
        assertEquals(0, d.lastVideoFrameBytes)
        assertEquals(0L, d.lastVideoFrameAtMs)
        assertEquals(0, d.videoFramesSkipped)
    }
}
