package com.scalemind.core.ui

import com.scalemind.core.ui.settings.PresetOverrideCodec
import com.scalemind.core.ui.settings.ScaleMindSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class ScalePresetOverridesTest {
    @Test
    fun presetOverrideCodecRoundTripsArbitraryUrlsAndModels() {
        val original = mapOf(
            "DEEPSEEK" to "https://my-proxy.local:8443/v1?tag=a=b",
            "CUSTOM" to "http://10.0.2.2:1234/v1",
        )
        val encoded = PresetOverrideCodec.encode(original)
        val decoded = PresetOverrideCodec.decode(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun scaleMindSettingsKeepsPerPresetUrlAndModelIsolated() {
        val s = ScaleMindSettings(
            openAiPresetId = "GROQ",
            openAiBaseUrl = "https://api.groq.com/openai/v1",
            openAiModel = "openai/gpt-oss-20b",
            openAiPresetUrls = mapOf(
                "GROQ" to "https://api.groq.com/openai/v1",
                "DEEPSEEK" to "https://custom.deepseek.proxy/v1",
            ),
            openAiPresetModels = mapOf(
                "GROQ" to "openai/gpt-oss-20b",
                "DEEPSEEK" to "deepseek-reasoner",
            ),
        )
        assertEquals("https://custom.deepseek.proxy/v1", s.presetBaseUrl("DEEPSEEK", "https://api.deepseek.com/v1"))
        assertEquals("deepseek-reasoner", s.presetModel("DEEPSEEK", "deepseek-chat"))
        assertEquals("https://api.mistral.ai/v1", s.presetBaseUrl("MISTRAL", "https://api.mistral.ai/v1"))
        assertEquals("mistral-small-latest", s.presetModel("MISTRAL", "mistral-small-latest"))
    }
}
