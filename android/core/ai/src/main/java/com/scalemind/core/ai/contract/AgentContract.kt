package com.scalemind.core.ai.contract

import com.scalemind.core.ai.vendor.VendorCatalogSnapshot
import kotlinx.coroutines.flow.Flow

enum class AgentState {
    DISCONNECTED,
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
    ALERT,
    ERROR,
}

enum class AgentEmotion(val wireName: String) {
    NEUTRAL("neutral"),
    HAPPY("happy"),
    THINKING("thinking"),
    SURPRISED("surprised"),
    SAD("sad"),
    ANGRY("angry"),
    SLEEPY("sleepy"),
    ALERT("alert"),
    ;

    companion object {
        fun fromWire(raw: String?): AgentEmotion {
            val norm = raw?.trim()?.lowercase() ?: return NEUTRAL
            return when (norm) {
                "happy", "laughing", "funny", "loving", "excited", "confident", "cool", "wink" -> HAPPY
                "thinking", "confused", "curious" -> THINKING
                "surprised", "shocked" -> SURPRISED
                "sad", "crying" -> SAD
                "angry" -> ANGRY
                "sleepy", "relaxed" -> SLEEPY
                "alert", "warning", "embarrassed" -> ALERT
                else -> NEUTRAL
            }
        }
    }
}

enum class AgentBackendType {
    OFFLINE_LOCAL,
    OPENAI_COMPAT,
    GEMINI_LIVE,
    ;

    companion object {
        fun fromName(raw: String?): AgentBackendType {
            // Safe migration for installs upgraded from legacy XiaoZhi WebSocket builds.
            if (raw == "XIAOZHI_WS") return OFFLINE_LOCAL
            return entries.firstOrNull { it.name == raw } ?: OFFLINE_LOCAL
        }
    }
}

enum class ToolScopeMode {
    CORE,
    CONTEXTUAL,
    ALL,
    ;

    companion object {
        fun fromName(raw: String?): ToolScopeMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: ALL
    }
}

enum class TtsEngineMode {
    AUTO_NEURAL,
    GEMINI_NEURAL,
    LOCAL_ANDROID,
    ;

    companion object {
        fun fromName(raw: String?): TtsEngineMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: AUTO_NEURAL
    }
}

enum class ConversationStyle {
    CONCISE,
    NATURAL,
    ;

    companion object {
        fun fromName(raw: String?): ConversationStyle =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: NATURAL
    }
}

enum class VoiceInteractionMode {
    LIVE_DUPLEX,
    TURN_BASED_PTT,
    ;

    companion object {
        fun fromName(raw: String?): VoiceInteractionMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: LIVE_DUPLEX
    }
}

enum class BargeInSensitivity(
    val speechRmsThreshold: Float,
    val sustainedFrames: Int,
    val startSensitivityWire: String,
) {
    LOW(speechRmsThreshold = 0.085f, sustainedFrames = 4, startSensitivityWire = "START_SENSITIVITY_LOW"),
    MEDIUM(speechRmsThreshold = 0.055f, sustainedFrames = 3, startSensitivityWire = "START_SENSITIVITY_HIGH"),
    HIGH(speechRmsThreshold = 0.038f, sustainedFrames = 2, startSensitivityWire = "START_SENSITIVITY_HIGH"),
    ;

    companion object {
        fun fromName(raw: String?): BargeInSensitivity =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: MEDIUM
    }
}

enum class AgentErrorKind {
    NONE,
    AUTH,
    RATE_LIMIT,
    QUOTA,
    NETWORK,
    MODEL_NOT_FOUND,
    INVALID_CONFIG,
    UNKNOWN,
}

data class TokenUsageStats(
    val promptTokens: Long = 0L,
    val completionTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val requestCount: Int = 0,
    val offlineSavedCount: Int = 0,
)

data class ConnectionTestResult(
    val ok: Boolean,
    val latencyMs: Long,
    val message: String,
    val errorKind: AgentErrorKind = AgentErrorKind.NONE,
    val catalogSnapshot: VendorCatalogSnapshot? = null,
    val selectedModelFound: Boolean? = null,
)

enum class LiveVisionStreamMode {
    ON_DEMAND,
    AUTO_WEIGHT,
    CONTINUOUS_1FPS,
    ;

    companion object {
        fun fromName(raw: String?): LiveVisionStreamMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: ON_DEMAND
    }
}

data class LiveSessionDiagnostics(
    val isConnected: Boolean = false,
    val backendType: AgentBackendType = AgentBackendType.OFFLINE_LOCAL,
    val model: String = "",
    val voiceName: String = "",
    val credentialMode: String = "",
    val connectedAtMs: Long = 0L,
    val lastActivityAtMs: Long = 0L,
    val lastLatencyMs: Long = 0L,
    val turnCount: Int = 0,
    val toolCallCount: Int = 0,
    val activeToolCount: Int = 0,
    val totalToolCount: Int = 0,
    val hasHardwareAec: Boolean = false,
    val goAwayTimeLeft: String? = null,
    val lastErrorKind: AgentErrorKind = AgentErrorKind.NONE,
    val lastErrorHint: String? = null,
    val liveVisionMode: String = LiveVisionStreamMode.ON_DEMAND.name,
    val videoFramesSent: Int = 0,
    val lastVideoFrameBytes: Int = 0,
    val lastVideoFrameAtMs: Long = 0L,
    val videoFramesSkipped: Int = 0,
)

enum class ListenMode(val wireName: String) {
    AUTO("auto"),
    MANUAL("manual"),
    REALTIME("realtime"),
}

enum class ToolSafetyLevel {
    READ,
    SAFE_WRITE,
    CONFIRM_REQUIRED,
}

interface AgentTool {
    val name: String
    val description: String
    val parametersJsonSchema: String
    val safetyLevel: ToolSafetyLevel
    suspend fun execute(argsJson: String): String
}

data class PendingToolConfirmation(
    val callId: String,
    val toolName: String,
    val argsJson: String,
    val summary: String,
)

data class TranscriptEntry(
    val id: Long,
    val role: Role,
    val text: String,
    val emotion: AgentEmotion = AgentEmotion.NEUTRAL,
    val timestampMs: Long = System.currentTimeMillis(),
) {
    enum class Role { USER, ASSISTANT, TOOL, SYSTEM }
}

data class ImageAttachment(
    val jpegBytes: ByteArray,
    val mimeType: String = "image/jpeg",
    val width: Int,
    val height: Int,
    val source: String = "camera_snapshot",
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ImageAttachment) return false
        return mimeType == other.mimeType &&
            width == other.width &&
            height == other.height &&
            source == other.source &&
            jpegBytes.contentEquals(other.jpegBytes)
    }

    override fun hashCode(): Int {
        var result = jpegBytes.contentHashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + source.hashCode()
        return result
    }
}

data class AgentConfig(
    val backendType: AgentBackendType = AgentBackendType.OFFLINE_LOCAL,
    val languageTag: String = "id",
    val openAiPresetId: String = OpenAiProviderPreset.GROQ.id,
    val openAiBaseUrl: String = "",
    val openAiApiKey: String = "",
    val openAiModel: String = "",
    val groqApiKeyForStt: String = "",
    val geminiApiKey: String = "",
    val geminiUseEphemeralToken: Boolean = false,
    val geminiModel: String = "gemini-4-live",
    val geminiVoiceName: String = "Aoede",
    val lowTokenMode: Boolean = false,
    val toolScopeMode: ToolScopeMode = ToolScopeMode.ALL,
    val hybridOfflineFirst: Boolean = true,
    val autoFallbackOffline: Boolean = true,
    val groqWhisperSttEnabled: Boolean = false,
    val sseStreamingEnabled: Boolean = true,
    val ttsEngineMode: TtsEngineMode = TtsEngineMode.AUTO_NEURAL,
    val geminiTtsModel: String = "gemini-3.8-flash-lite-tts",
    val conversationStyle: ConversationStyle = ConversationStyle.NATURAL,
    val activeClusterName: String = "ASSISTANT",
    val hasHardwareAec: Boolean = false,
    val systemPrompt: String = "",
    val memoryContext: String = "",
    val visionEnabled: Boolean = false,
    val liveVisionMode: LiveVisionStreamMode = LiveVisionStreamMode.ON_DEMAND,
    val bargeInEnabled: Boolean = true,
    val voiceInteractionMode: VoiceInteractionMode = VoiceInteractionMode.LIVE_DUPLEX,
    val bargeInSensitivity: BargeInSensitivity = BargeInSensitivity.MEDIUM,
    val useCommunicationAudioRoute: Boolean = true,
)

sealed interface AgentEvent {
    data class StateChanged(val state: AgentState) : AgentEvent
    data class EmotionChanged(val emotion: AgentEmotion) : AgentEvent
    data class UserTranscript(val text: String, val isFinal: Boolean = true) : AgentEvent
    data class AssistantTranscript(val text: String, val append: Boolean = false) : AgentEvent
    data class SpeakTextLocally(val text: String) : AgentEvent
    data class SpeakSentence(
        val text: String,
        val emotion: AgentEmotion = AgentEmotion.NEUTRAL,
        val isFinalSegment: Boolean = false,
    ) : AgentEvent
    data class AudioPcmOut(val pcm24kMonoLe: ByteArray) : AgentEvent
    data object AudioOutputStarted : AgentEvent
    data object AudioOutputStopped : AgentEvent
    data class ToolCallRequested(
        val callId: String,
        val toolName: String,
        val argsJson: String,
        val mcpJsonRpcId: Any? = null,
    ) : AgentEvent
    data class TokenUsageRecorded(
        val promptTokens: Long,
        val completionTokens: Long,
        val totalTokens: Long,
    ) : AgentEvent
    data class DiagnosticsUpdated(val diagnostics: LiveSessionDiagnostics) : AgentEvent
    data class Error(
        val message: String,
        val recoverable: Boolean = true,
        val kind: AgentErrorKind = AgentErrorKind.UNKNOWN,
        val retryAfterSeconds: Int? = null,
    ) : AgentEvent
}

interface AgentBackend {
    val backendType: AgentBackendType
    val events: Flow<AgentEvent>
    val usesRawPcmInput: Boolean get() = false
    val isReady: Boolean get() = true
    suspend fun connect(config: AgentConfig, tools: List<AgentTool>)
    suspend fun startListening(mode: ListenMode)
    suspend fun stopListening()
    suspend fun sendAudioPcm16(samples: ByteArray)
    suspend fun sendTextMessage(text: String)
    suspend fun sendMultimodalMessage(
        text: String,
        attachments: List<ImageAttachment> = emptyList(),
    ) = sendTextMessage(text)
    suspend fun sendImageJpegFrame(jpegBytes: ByteArray, mimeType: String = "image/jpeg") {}
    suspend fun sendImageJpegFrameChecked(
        jpegBytes: ByteArray,
        mimeType: String = "image/jpeg",
        forceImmediate: Boolean = false,
    ): Boolean {
        sendImageJpegFrame(jpegBytes, mimeType)
        return false
    }
    suspend fun injectSystemContext(contextNote: String)
    suspend fun sendToolResult(callId: String, toolName: String, resultJson: String)
    suspend fun abort(reason: String)
    suspend fun disconnect()
}
