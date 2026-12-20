package com.scalemind.core.ai.contract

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
    XIAOZHI_WS,
    GEMINI_LIVE,
    ;

    companion object {
        fun fromName(raw: String?): AgentBackendType =
            entries.firstOrNull { it.name == raw } ?: OFFLINE_LOCAL
    }
}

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

data class AgentConfig(
    val backendType: AgentBackendType = AgentBackendType.OFFLINE_LOCAL,
    val languageTag: String = "id",
    val xiaozhiServerUrl: String = "",
    val xiaozhiBearerToken: String = "",
    val geminiApiKey: String = "",
    val geminiUseEphemeralToken: Boolean = false,
    val geminiModel: String = "gemini-4-live",
    val geminiVoiceName: String = "Aoede",
    val deviceId: String = "scalemind-android",
    val clientId: String = "scalemind-app",
    val hasHardwareAec: Boolean = false,
    val systemPrompt: String = "",
    val memoryContext: String = "",
)

sealed interface AgentEvent {
    data class StateChanged(val state: AgentState) : AgentEvent
    data class EmotionChanged(val emotion: AgentEmotion) : AgentEvent
    data class UserTranscript(val text: String, val isFinal: Boolean = true) : AgentEvent
    data class AssistantTranscript(val text: String, val append: Boolean = false) : AgentEvent
    data class SpeakTextLocally(val text: String) : AgentEvent
    data class AudioPcmOut(val pcm24kMonoLe: ByteArray) : AgentEvent
    data object AudioOutputStarted : AgentEvent
    data object AudioOutputStopped : AgentEvent
    data class ToolCallRequested(
        val callId: String,
        val toolName: String,
        val argsJson: String,
        val mcpJsonRpcId: Any? = null,
    ) : AgentEvent
    data class McpRawOutbound(val payloadJson: String) : AgentEvent
    data class Error(val message: String, val recoverable: Boolean = true) : AgentEvent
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
    suspend fun injectSystemContext(contextNote: String)
    suspend fun sendToolResult(callId: String, toolName: String, resultJson: String)
    suspend fun sendRawMcpPayload(payloadJson: String) {}
    suspend fun abort(reason: String)
    suspend fun disconnect()
}
