package com.scalemind.core.vision

import com.scalemind.core.vision.contract.VisionExecutionRoute
import com.scalemind.core.vision.contract.VisionRoutingPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionRoutingPolicyTest {
    @Test
    fun disabledOverridesEverything() {
        val r = VisionRoutingPolicy.resolve(
            visionEnabled = false,
            studioOpen = true,
            backendName = "GEMINI_LIVE",
            isBackendConnected = true,
        )
        assertEquals(VisionExecutionRoute.DISABLED, r)
        assertFalse(r.runsLocalInference)
        assertFalse(r.sendsCleanImageToCloud)
    }

    @Test
    fun studioOpenAlwaysRoutesToLocalStudio() {
        val r = VisionRoutingPolicy.resolve(
            visionEnabled = true,
            studioOpen = true,
            backendName = "GEMINI_LIVE",
            isBackendConnected = true,
        )
        assertEquals(VisionExecutionRoute.LOCAL_STUDIO, r)
        assertTrue(r.runsLocalInference)
        assertFalse(r.sendsCleanImageToCloud)
    }

    @Test
    fun offlineBackendUsesLocalOffline() {
        val r = VisionRoutingPolicy.resolve(
            visionEnabled = true,
            studioOpen = false,
            backendName = "OFFLINE_LOCAL",
            isBackendConnected = true,
        )
        assertEquals(VisionExecutionRoute.LOCAL_OFFLINE, r)
        assertTrue(r.runsLocalInference)
    }

    @Test
    fun geminiLiveConnectedBypassesLocalInference() {
        val r = VisionRoutingPolicy.resolve(
            visionEnabled = true,
            studioOpen = false,
            backendName = "GEMINI_LIVE",
            isBackendConnected = true,
        )
        assertEquals(VisionExecutionRoute.CLOUD_LIVE_DIRECT, r)
        assertFalse(r.runsLocalInference)
        assertTrue(r.sendsCleanImageToCloud)
    }

    @Test
    fun geminiLiveDisconnectedFallsBackLocally() {
        val r = VisionRoutingPolicy.resolve(
            visionEnabled = true,
            studioOpen = false,
            backendName = "GEMINI_LIVE",
            isBackendConnected = false,
        )
        assertEquals(VisionExecutionRoute.LOCAL_FALLBACK, r)
        assertTrue(r.runsLocalInference)
    }

    @Test
    fun openAiCompatSplitsVisionVsTextOnlyModels() {
        val visionRoute = VisionRoutingPolicy.resolve(
            visionEnabled = true,
            studioOpen = false,
            backendName = "OPENAI_COMPAT",
            isBackendConnected = true,
            cloudModelId = "gpt-4o-mini",
            cloudPresetId = "OPENAI",
        )
        assertEquals(VisionExecutionRoute.CLOUD_MULTIMODAL_DIRECT, visionRoute)
        assertFalse(visionRoute.runsLocalInference)
        assertTrue(visionRoute.sendsCleanImageToCloud)

        val textRoute = VisionRoutingPolicy.resolve(
            visionEnabled = true,
            studioOpen = false,
            backendName = "OPENAI_COMPAT",
            isBackendConnected = true,
            cloudModelId = "openai/gpt-oss-20b",
            cloudPresetId = "GROQ",
        )
        assertEquals(VisionExecutionRoute.LOCAL_ASSIST_FOR_TEXT, textRoute)
        assertTrue(textRoute.runsLocalInference)
        assertFalse(textRoute.sendsCleanImageToCloud)
    }
}
