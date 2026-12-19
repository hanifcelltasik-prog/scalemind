package com.scalemind.core.ai.backend

import android.util.Log
import com.scalemind.core.ai.audio.OpusCodecBridge
import com.scalemind.core.ai.audio.UnbundledOpusCodecBridge
import com.scalemind.core.ai.contract.AgentBackend
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentConfig
import com.scalemind.core.ai.contract.AgentEmotion
import com.scalemind.core.ai.contract.AgentEvent
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.AgentTool
import com.scalemind.core.ai.contract.ListenMode
import com.scalemind.core.ai.mcp.McpHandleResult
import com.scalemind.core.ai.mcp.McpJsonRpcAdapter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Protocol-compatible XiaoZhi WebSocket v1 client (`xiaozhi-esp32-server`).
 * Handles: `hello`, `listen`, `stt`, `llm` (+ `emotion`), `tts`, `abort`, and `mcp` (JSON-RPC 2.0).
 * Uses OkHttp 4.12 (API 21+); TLS 1.3 on API 23-28 is provided via Conscrypt registered in Application.
 */
class XiaozhiWebSocketBackend(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build(),
    private val opusCodec: OpusCodecBridge = UnbundledOpusCodecBridge(),
    private val mcpAdapter: McpJsonRpcAdapter = McpJsonRpcAdapter(),
) : AgentBackend {
    override val backendType: AgentBackendType = AgentBackendType.XIAOZHI_WS
    override val usesRawPcmInput: Boolean get() = opusCodec.isAvailable
    override val isReady: Boolean get() = sessionId != null && webSocket != null

    private val _events = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 128)
    override val events: Flow<AgentEvent> = _events.asSharedFlow()

    private var webSocket: WebSocket? = null
    private var sessionId: String? = null
    private var activeTools: List<AgentTool> = emptyList()
    private var pendingConfig: AgentConfig? = null

    override suspend fun connect(config: AgentConfig, tools: List<AgentTool>) {
        disconnect()
        val url = config.xiaozhiServerUrl.trim()
        if (url.isEmpty() || (!url.startsWith("ws://") && !url.startsWith("wss://"))) {
            _events.tryEmit(AgentEvent.StateChanged(AgentState.ERROR))
            _events.tryEmit(AgentEvent.Error("XiaoZhi server URL must start with ws:// or wss://"))
            return
        }
        activeTools = tools
        pendingConfig = config
        _events.tryEmit(AgentEvent.StateChanged(AgentState.THINKING))

        val reqBuilder = Request.Builder()
            .url(url)
            .addHeader("Protocol-Version", "1")
            .addHeader("Device-Id", config.deviceId)
            .addHeader("Client-Id", config.clientId)
        if (config.xiaozhiBearerToken.isNotBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer ${config.xiaozhiBearerToken}")
        }

        webSocket = client.newWebSocket(reqBuilder.build(), listener)
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            val cfg = pendingConfig ?: return
            val hello = XiaozhiProtocolCodec.buildHello(
                hasMcp = true,
                hasAec = cfg.hasHardwareAec,
                format = "opus",
            )
            webSocket.send(hello)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            handleTextFrame(text)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (!opusCodec.isAvailable) return
            val pcm = opusCodec.decodeTo24kMono(bytes.toByteArray()) ?: return
            _events.tryEmit(AgentEvent.AudioPcmOut(pcm))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val code = response?.code?.let { "HTTP $it: " }.orEmpty()
            val msg = "$code${t.message ?: "XiaoZhi WebSocket failed"}"
            runCatching { Log.w("XiaozhiWS", "Failure: $msg") }
            _events.tryEmit(AgentEvent.StateChanged(AgentState.ERROR))
            _events.tryEmit(AgentEvent.Error(msg))
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            runCatching { Log.i("XiaozhiWS", "Closed code=$code reason=$reason") }
            sessionId = null
            if (code != 1000) {
                _events.tryEmit(AgentEvent.StateChanged(AgentState.ERROR))
                _events.tryEmit(AgentEvent.Error("XiaoZhi closed ($code): $reason"))
            } else {
                _events.tryEmit(AgentEvent.StateChanged(AgentState.DISCONNECTED))
            }
        }
    }

    internal fun handleTextFrame(text: String) {
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (obj.optString("type")) {
            "hello" -> {
                sessionId = obj.optString("session_id").ifBlank { null }
                _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
                _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.HAPPY))
                if (!opusCodec.isAvailable) {
                    _events.tryEmit(
                        AgentEvent.AssistantTranscript(
                            "XiaoZhi WS terhubung (MCP aktif). Catatan: codec native libopus belum dibundel — kirim teks atau tambahkan libopus untuk audio biner.",
                        ),
                    )
                }
            }
            "stt" -> {
                val spoken = obj.optString("text", "")
                if (spoken.isNotBlank()) _events.tryEmit(AgentEvent.UserTranscript(spoken, isFinal = true))
            }
            "llm" -> {
                val emotion = AgentEmotion.fromWire(obj.optString("emotion"))
                _events.tryEmit(AgentEvent.EmotionChanged(emotion))
                val textBody = obj.optString("text", "")
                if (textBody.isNotBlank()) _events.tryEmit(AgentEvent.AssistantTranscript(textBody))
            }
            "tts" -> {
                when (obj.optString("state")) {
                    "start" -> {
                        _events.tryEmit(AgentEvent.AudioOutputStarted)
                        _events.tryEmit(AgentEvent.StateChanged(AgentState.SPEAKING))
                    }
                    "sentence_start" -> {
                        val sentence = obj.optString("text", "")
                        if (sentence.isNotBlank()) {
                            _events.tryEmit(AgentEvent.AssistantTranscript(sentence))
                            if (!opusCodec.isAvailable) {
                                _events.tryEmit(AgentEvent.SpeakTextLocally(sentence))
                            }
                        }
                    }
                    "stop" -> {
                        _events.tryEmit(AgentEvent.AudioOutputStopped)
                        _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
                    }
                }
            }
            "mcp" -> {
                val payload = obj.optJSONObject("payload")?.toString() ?: return
                when (val result = mcpAdapter.handleIncoming(payload, activeTools)) {
                    is McpHandleResult.ImmediateResponse -> enqueueRawMcpPayload(result.payloadJson)
                    is McpHandleResult.DispatchTool -> {
                        _events.tryEmit(
                            AgentEvent.ToolCallRequested(
                                callId = result.id.toString(),
                                toolName = result.toolName,
                                argsJson = result.argsJson,
                                mcpJsonRpcId = result.id,
                            ),
                        )
                    }
                    McpHandleResult.NoResponse -> Unit
                }
            }
        }
    }

    override suspend fun startListening(mode: ListenMode) {
        val sid = sessionId ?: return
        webSocket?.send(XiaozhiProtocolCodec.buildListen(sid, "start", mode))
        _events.tryEmit(AgentEvent.StateChanged(AgentState.LISTENING))
    }

    override suspend fun stopListening() {
        val sid = sessionId ?: return
        webSocket?.send(XiaozhiProtocolCodec.buildListen(sid, "stop", ListenMode.AUTO))
        _events.tryEmit(AgentEvent.StateChanged(AgentState.THINKING))
    }

    override suspend fun sendAudioPcm16(samples: ByteArray) {
        if (!opusCodec.isAvailable) return
        val opus = opusCodec.encode16kMono60ms(samples) ?: return
        webSocket?.send(opus.toByteString())
    }

    override suspend fun sendTextMessage(text: String) {
        val sid = sessionId ?: return
        _events.tryEmit(AgentEvent.UserTranscript(text, isFinal = true))
        webSocket?.send(XiaozhiProtocolCodec.buildDetectText(sid, text))
        _events.tryEmit(AgentEvent.StateChanged(AgentState.THINKING))
    }

    override suspend fun injectSystemContext(contextNote: String) {
        val sid = sessionId ?: return
        webSocket?.send(XiaozhiProtocolCodec.buildDetectText(sid, "[SENSOR_EVENT] $contextNote"))
    }

    override suspend fun sendToolResult(callId: String, toolName: String, resultJson: String) {
        val idVal: Any = callId.toLongOrNull() ?: callId
        val payload = mcpAdapter.buildToolCallResult(idVal, resultJson, isError = resultJson.contains("\"ok\":false"))
        sendRawMcpPayload(payload)
    }

    override suspend fun sendRawMcpPayload(payloadJson: String) {
        enqueueRawMcpPayload(payloadJson)
    }

    private fun enqueueRawMcpPayload(payloadJson: String) {
        val sid = sessionId ?: return
        val wrapper = JSONObject()
            .put("session_id", sid)
            .put("type", "mcp")
            .put("payload", JSONObject(payloadJson))
            .toString()
        webSocket?.send(wrapper)
    }

    override suspend fun abort(reason: String) {
        val sid = sessionId ?: return
        webSocket?.send(XiaozhiProtocolCodec.buildAbort(sid, reason))
        _events.tryEmit(AgentEvent.AudioOutputStopped)
        _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
    }

    override suspend fun disconnect() {
        webSocket?.close(1000, "Client disconnect")
        webSocket = null
        sessionId = null
        _events.tryEmit(AgentEvent.StateChanged(AgentState.DISCONNECTED))
    }
}

object XiaozhiProtocolCodec {
    fun buildHello(hasMcp: Boolean, hasAec: Boolean, format: String = "opus"): String =
        JSONObject()
            .put("type", "hello")
            .put("version", 1)
            .put("transport", "websocket")
            .put(
                "features",
                JSONObject()
                    .put("mcp", hasMcp)
                    .put("aec", hasAec),
            )
            .put(
                "audio_params",
                JSONObject()
                    .put("format", format)
                    .put("sample_rate", 16000)
                    .put("channels", 1)
                    .put("frame_duration", 60),
            )
            .toString()

    fun buildListen(sessionId: String, state: String, mode: ListenMode): String =
        JSONObject()
            .put("session_id", sessionId)
            .put("type", "listen")
            .put("state", state)
            .put("mode", mode.wireName)
            .toString()

    fun buildDetectText(sessionId: String, text: String): String =
        JSONObject()
            .put("session_id", sessionId)
            .put("type", "listen")
            .put("state", "detect")
            .put("text", text)
            .toString()

    fun buildAbort(sessionId: String, reason: String): String =
        JSONObject()
            .put("session_id", sessionId)
            .put("type", "abort")
            .put("reason", reason)
            .toString()
}
