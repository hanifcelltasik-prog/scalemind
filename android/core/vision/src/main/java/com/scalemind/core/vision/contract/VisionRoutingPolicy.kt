package com.scalemind.core.vision.contract

/**
 * Single active owner for Vision analysis on any given moment.
 * Guarantees local ML detectors and cloud multimodal/live AI NEVER collide or poison each other.
 */
enum class VisionExecutionRoute {
    /** Vision totally disabled in Settings (zero camera, zero ML, zero memory). */
    DISABLED,

    /** Full-screen Vision Studio is open (isolated local training/testing only). */
    LOCAL_STUDIO,

    /** Offline backend active — local MobileNetV3 + EfficientDet + weight fusion owns analysis. */
    LOCAL_OFFLINE,

    /** Cloud backend configured, but currently disconnected/errored — instant local fallback. */
    LOCAL_FALLBACK,

    /** Multi-AI cloud model is text-only — send verified local detections only (never image_url). */
    LOCAL_ASSIST_FOR_TEXT,

    /** Gemini Live connected — stream clean JPEG directly via realtimeInput.video (bypass local). */
    CLOUD_LIVE_DIRECT,

    /** Multi-AI vision-capable cloud model connected — send clean JPEG via image_url (bypass local). */
    CLOUD_MULTIMODAL_DIRECT,
    ;

    val runsLocalInference: Boolean
        get() = when (this) {
            LOCAL_STUDIO, LOCAL_OFFLINE, LOCAL_FALLBACK, LOCAL_ASSIST_FOR_TEXT -> true
            DISABLED, CLOUD_LIVE_DIRECT, CLOUD_MULTIMODAL_DIRECT -> false
        }

    val sendsCleanImageToCloud: Boolean
        get() = this == CLOUD_LIVE_DIRECT || this == CLOUD_MULTIMODAL_DIRECT
}

object VisionRoutingPolicy {
    fun resolve(
        visionEnabled: Boolean,
        studioOpen: Boolean,
        backendName: String,
        isBackendConnected: Boolean,
        cloudModelId: String = "",
        cloudPresetId: String = "",
    ): VisionExecutionRoute {
        if (!visionEnabled) return VisionExecutionRoute.DISABLED
        if (studioOpen) return VisionExecutionRoute.LOCAL_STUDIO

        return when (backendName.trim().uppercase()) {
            "OFFLINE_LOCAL" -> VisionExecutionRoute.LOCAL_OFFLINE
            "GEMINI_LIVE" -> if (isBackendConnected) {
                VisionExecutionRoute.CLOUD_LIVE_DIRECT
            } else {
                VisionExecutionRoute.LOCAL_FALLBACK
            }
            "OPENAI_COMPAT" -> when {
                !isBackendConnected -> VisionExecutionRoute.LOCAL_FALLBACK
                cloudModelLikelySupportsVision(cloudModelId, cloudPresetId) ->
                    VisionExecutionRoute.CLOUD_MULTIMODAL_DIRECT
                else -> VisionExecutionRoute.LOCAL_ASSIST_FOR_TEXT
            }
            else -> VisionExecutionRoute.LOCAL_OFFLINE
        }
    }

    /**
     * Conservative heuristic distinguishing multimodal cloud models from text-only models.
     * Prevents sending image_url payloads to text-only models like llama-3.1-8b or gpt-oss-20b.
     */
    fun cloudModelLikelySupportsVision(modelId: String, presetId: String = ""): Boolean {
        val m = modelId.trim().lowercase()
        val p = presetId.trim().uppercase()
        if (m.isEmpty()) return p == "GEMINI_REST"

        // Known text-only families
        val textOnlyHints = listOf(
            "gpt-oss", "deepseek-r1", "deepseek-chat", "deepseek-coder",
            "llama-3.1", "llama-3.3", "llama3-", "mixtral", "qwq", "qwen3-coder",
            "whisper", "tts", "embed",
        )
        if (textOnlyHints.any { m.contains(it) }) return false

        // Known multimodal / vision families
        val visionHints = listOf(
            "gemini", "gemma-3", "gpt-4o", "gpt-4.1", "gpt-4-turbo", "gpt-5",
            "o4-mini", "o3", "claude-3", "claude-4", "claude-sonnet", "claude-opus",
            "qwen-vl", "qwen2.5-vl", "qwen2-vl", "pixtral", "llava", "llama-4-scout",
            "llama-4-maverick", "vision", "multimodal", "omni",
        )
        if (visionHints.any { m.contains(it) }) return true

        // Default conservative: assume Gemini REST preset supports vision, others text-only unless named
        return p == "GEMINI_REST"
    }
}
