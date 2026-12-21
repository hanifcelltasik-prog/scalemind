package com.scalemind.core.ai.vendor

import com.scalemind.core.ai.backend.OpenAiCompatProtocolCodec
import com.scalemind.core.ai.contract.AgentErrorKind
import com.scalemind.core.ai.contract.OpenAiProviderPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Queries real vendor model catalogs so users only pick models that actually exist on their account:
 * - Gemini native `GET /v1beta/models` (dual-syncs `GEMINI_LIVE` + `GEMINI_REST`)
 * - OpenRouter `GET /api/v1/models?supported_parameters=tools` (detects free models + tool support)
 * - Groq / Cerebras / Meta Muse / Custom `GET {baseUrl}/models` (classifies chat vs whisper STT)
 * - Ollama `GET {baseUrl}/models` with automatic fallback to native `GET {origin}/api/tags`
 */
object VendorCatalogClient {
    const val GEMINI_NATIVE_MODELS_URL = "https://generativelanguage.googleapis.com/v1beta/models"

    suspend fun syncModels(
        preset: OpenAiProviderPreset,
        configuredBaseUrl: String,
        apiKey: String,
        selectedModel: String,
        languageTag: String = "id",
        baseClient: OkHttpClient = OkHttpClient(),
        deprecatedModels: Set<String> = emptySet(),
        geminiNativeEndpoint: String = GEMINI_NATIVE_MODELS_URL,
    ): VendorSyncResult = withContext(Dispatchers.IO) {
        val isId = languageTag == "id" || languageTag == "in"
        val cleanKey = apiKey.trim()
        val resolvedBase = OpenAiProviderPreset.resolveBaseUrl(preset, configuredBaseUrl)
        val normalizedSelected = VendorCompatibilityProfile.forPreset(preset).normalizeModelForRequest(selectedModel)

        if (preset == OpenAiProviderPreset.GEMINI_REST) {
            if (cleanKey.isEmpty()) {
                return@withContext VendorSyncResult(
                    ok = false,
                    latencyMs = 0L,
                    message = if (isId) "API Key Gemini masih kosong." else "Gemini API key is empty.",
                    errorKind = AgentErrorKind.AUTH,
                )
            }
            val dual = syncGeminiNativeModels(
                apiKey = cleanKey,
                selectedLiveModel = "",
                selectedRestModel = normalizedSelected,
                languageTag = languageTag,
                baseClient = baseClient,
                endpointUrl = geminiNativeEndpoint,
                deprecatedModels = deprecatedModels,
            )
            val restSnap = dual.restSnapshot
            val found = if (restSnap != null && normalizedSelected.isNotEmpty()) {
                restSnap.chatModels().any { it.id.equals(normalizedSelected, ignoreCase = true) }
            } else {
                null
            }
            val msg = if (dual.ok && restSnap != null) {
                val count = restSnap.chatModels().size
                if (found == false) {
                    if (isId) {
                        "Tersinkron ($count model, ${dual.latencyMs} ms), tapi '$normalizedSelected' tidak ada di akun."
                    } else {
                        "Synced ($count models, ${dual.latencyMs} ms), but '$normalizedSelected' is unavailable."
                    }
                } else {
                    if (isId) {
                        "Terhubung ke Gemini REST ($count model, ${dual.latencyMs} ms)"
                    } else {
                        "Connected to Gemini REST ($count models, ${dual.latencyMs} ms)"
                    }
                }
            } else {
                dual.message
            }
            return@withContext VendorSyncResult(
                ok = dual.ok,
                latencyMs = dual.latencyMs,
                message = msg,
                snapshot = restSnap,
                selectedModelFound = found,
                errorKind = dual.errorKind,
            )
        }

        if (resolvedBase.isEmpty()) {
            return@withContext VendorSyncResult(
                ok = false,
                latencyMs = 0L,
                message = if (isId) "Base URL belum diisi atau tidak valid." else "Base URL is missing or invalid.",
                errorKind = AgentErrorKind.INVALID_CONFIG,
            )
        }
        if (preset.apiKeyRequired && cleanKey.isEmpty()) {
            return@withContext VendorSyncResult(
                ok = false,
                latencyMs = 0L,
                message = if (isId) "API Key ${preset.displayName} kosong." else "${preset.displayName} API key is empty.",
                errorKind = AgentErrorKind.AUTH,
            )
        }

        val client = baseClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()

        val startMs = System.currentTimeMillis()
        if (!preset.supportsModelsEndpoint) {
            return@withContext pingChatEndpointOnly(client, preset, resolvedBase, cleanKey, normalizedSelected, isId, startMs)
        }

        val modelsUrl = if (preset == OpenAiProviderPreset.OPENROUTER_FREE) {
            "$resolvedBase/models?supported_parameters=tools"
        } else {
            "$resolvedBase/models"
        }
        val req = OpenAiCompatProtocolCodec.buildAuthorizedRequest(
            url = modelsUrl,
            apiKey = cleanKey,
            preset = preset,
            jsonBody = null,
        )

        try {
            client.newCall(req).execute().use { resp ->
                val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    if (preset == OpenAiProviderPreset.OLLAMA && (resp.code == 404 || resp.code == 405)) {
                        return@withContext fetchOllamaTagsFallback(client, resolvedBase, normalizedSelected, isId, startMs)
                    }
                    val err = OpenAiCompatProtocolCodec.classifyHttpError(resp.code, raw, resp.header("Retry-After")?.trim()?.toIntOrNull())
                    return@withContext VendorSyncResult(
                        ok = false,
                        latencyMs = latency,
                        message = err.message,
                        errorKind = err.kind,
                    )
                }

                var parsed = parseOpenAiModelsResponse(raw, preset, deprecatedModels)
                var source = VendorCatalogSnapshot.SOURCE_LIVE_API
                if (parsed.isEmpty() && preset == OpenAiProviderPreset.OLLAMA) {
                    return@withContext fetchOllamaTagsFallback(client, resolvedBase, normalizedSelected, isId, startMs)
                }
                val snap = VendorCatalogSnapshot(
                    presetId = preset.id,
                    baseUrl = resolvedBase,
                    syncedAtMs = System.currentTimeMillis(),
                    models = parsed,
                    source = source,
                )
                val chatList = snap.chatModels()
                val found = if (normalizedSelected.isNotEmpty() && chatList.isNotEmpty()) {
                    chatList.any { it.id.equals(normalizedSelected, ignoreCase = true) }
                } else {
                    null
                }
                val msg = when {
                    found == false -> if (isId) {
                        "Tersinkron (${chatList.size} model, ${latency} ms), tapi '$normalizedSelected' tidak tersedia."
                    } else {
                        "Synced (${chatList.size} models, ${latency} ms), but '$normalizedSelected' is unavailable."
                    }
                    chatList.isEmpty() -> if (isId) {
                        "Terhubung ke ${preset.displayName} (${latency} ms)."
                    } else {
                        "Connected to ${preset.displayName} (${latency} ms)."
                    }
                    else -> if (isId) {
                        "Terhubung ke ${preset.displayName} (${chatList.size} model, ${latency} ms)"
                    } else {
                        "Connected to ${preset.displayName} (${chatList.size} models, ${latency} ms)"
                    }
                }
                VendorSyncResult(
                    ok = true,
                    latencyMs = latency,
                    message = msg,
                    snapshot = snap,
                    selectedModelFound = found,
                )
            }
        } catch (e: Exception) {
            val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            VendorSyncResult(
                ok = false,
                latencyMs = latency,
                message = e.message ?: if (isId) "Gagal terhubung ke server." else "Failed to reach server.",
                errorKind = AgentErrorKind.NETWORK,
            )
        }
    }

    /**
     * Queries Gemini's native `/v1beta/models` endpoint once to populate both Live (`bidiGenerateContent`)
     * and REST (`generateContent`) model catalogs with full metadata.
     */
    suspend fun syncGeminiNativeModels(
        apiKey: String,
        selectedLiveModel: String,
        selectedRestModel: String = "",
        languageTag: String = "id",
        baseClient: OkHttpClient = OkHttpClient(),
        endpointUrl: String = GEMINI_NATIVE_MODELS_URL,
        deprecatedModels: Set<String> = emptySet(),
    ): GeminiDualSyncResult = withContext(Dispatchers.IO) {
        val isId = languageTag == "id" || languageTag == "in"
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext GeminiDualSyncResult(
                ok = false,
                latencyMs = 0L,
                message = if (isId) "API Key Gemini masih kosong." else "Gemini API key is empty.",
                errorKind = AgentErrorKind.AUTH,
            )
        }

        val sep = if (endpointUrl.contains("?")) "&" else "?"
        val encodedKey = URLEncoder.encode(cleanKey, "UTF-8")
        val url = "$endpointUrl${sep}key=$encodedKey&pageSize=100"
        val client = baseClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder().url(url).get().build()
        val startMs = System.currentTimeMillis()

        try {
            client.newCall(req).execute().use { resp ->
                val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = OpenAiCompatProtocolCodec.classifyHttpError(resp.code, raw, resp.header("Retry-After")?.trim()?.toIntOrNull())
                    return@withContext GeminiDualSyncResult(
                        ok = false,
                        latencyMs = latency,
                        message = err.message,
                        errorKind = err.kind,
                    )
                }

                val now = System.currentTimeMillis()
                val (liveModels, restModels) = parseGeminiNativeModels(raw, deprecatedModels)
                val liveSnap = VendorCatalogSnapshot(
                    presetId = VendorCatalogSnapshot.GEMINI_LIVE_KEY,
                    baseUrl = endpointUrl,
                    syncedAtMs = now,
                    models = liveModels,
                    source = VendorCatalogSnapshot.SOURCE_LIVE_API,
                )
                val restSnap = VendorCatalogSnapshot(
                    presetId = OpenAiProviderPreset.GEMINI_REST.id,
                    baseUrl = OpenAiProviderPreset.GEMINI_REST.defaultBaseUrl,
                    syncedAtMs = now,
                    models = restModels,
                    source = VendorCatalogSnapshot.SOURCE_LIVE_API,
                )
                val normLive = selectedLiveModel.trim().removePrefix("models/")
                val foundLive = if (normLive.isNotEmpty() && liveModels.isNotEmpty()) {
                    liveModels.any { it.id.equals(normLive, ignoreCase = true) }
                } else {
                    null
                }
                val msg = if (foundLive == false) {
                    if (isId) {
                        "Tersinkron (${liveModels.size} Live, ${restModels.size} REST, ${latency} ms), tapi '$normLive' tidak ada."
                    } else {
                        "Synced (${liveModels.size} Live, ${restModels.size} REST, ${latency} ms), but '$normLive' not found."
                    }
                } else {
                    if (isId) {
                        "Gemini OK (${liveModels.size} Live, ${restModels.size} REST, ${latency} ms)"
                    } else {
                        "Gemini OK (${liveModels.size} Live, ${restModels.size} REST, ${latency} ms)"
                    }
                }
                GeminiDualSyncResult(
                    ok = true,
                    latencyMs = latency,
                    message = msg,
                    liveSnapshot = liveSnap,
                    restSnapshot = restSnap,
                    selectedLiveModelFound = foundLive,
                )
            }
        } catch (e: Exception) {
            val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            GeminiDualSyncResult(
                ok = false,
                latencyMs = latency,
                message = e.message ?: if (isId) "Gagal menghubungi Gemini API." else "Failed to reach Gemini API.",
                errorKind = AgentErrorKind.NETWORK,
            )
        }
    }

    internal fun parseGeminiNativeModels(
        rawJson: String,
        deprecatedModels: Set<String> = emptySet(),
    ): Pair<List<VendorModelInfo>, List<VendorModelInfo>> {
        val liveList = mutableListOf<VendorModelInfo>()
        val restList = mutableListOf<VendorModelInfo>()
        val arr = runCatching { JSONObject(rawJson).optJSONArray("models") }.getOrNull() ?: return liveList to restList
        val depLower = deprecatedModels.map { it.lowercase(Locale.US) }.toSet()

        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val rawName = o.optString("name", "").trim()
            val id = rawName.removePrefix("models/").trim()
            if (id.isEmpty()) continue
            val display = o.optString("displayName", id).ifBlank { id }
            val inputLimit = if (o.has("inputTokenLimit")) o.optInt("inputTokenLimit") else null
            val outputLimit = if (o.has("outputTokenLimit")) o.optInt("outputTokenLimit") else null
            val methodsArr = o.optJSONArray("supportedGenerationMethods")
            val methods = buildList {
                if (methodsArr != null) {
                    for (j in 0 until methodsArr.length()) {
                        val m = methodsArr.optString(j, "").trim()
                        if (m.isNotEmpty()) add(m)
                    }
                }
            }
            val idLower = id.lowercase(Locale.US)
            val isDeprecated = idLower in depLower
            val isExcluded = idLower.contains("embedding") ||
                idLower.contains("imagen") ||
                idLower.contains("veo") ||
                idLower.contains("aqa") ||
                idLower.contains("tts") ||
                idLower.contains("chirp")

            if (methods.any { it.equals("bidiGenerateContent", ignoreCase = true) } && !isExcluded) {
                liveList.add(
                    VendorModelInfo(
                        id = id,
                        displayName = display,
                        category = VendorModelCategory.LIVE,
                        contextLength = inputLimit,
                        outputTokenLimit = outputLimit,
                        isFree = true,
                        supportsTools = true,
                        isDeprecated = isDeprecated,
                        supportedMethods = methods,
                    ),
                )
            }
            if (methods.any { it.equals("generateContent", ignoreCase = true) } && !isExcluded && !idLower.contains("live")) {
                restList.add(
                    VendorModelInfo(
                        id = id,
                        displayName = display,
                        category = VendorModelCategory.CHAT,
                        contextLength = inputLimit,
                        outputTokenLimit = outputLimit,
                        isFree = true,
                        supportsTools = true,
                        isDeprecated = isDeprecated,
                        supportedMethods = methods,
                    ),
                )
            }
        }
        return liveList.sortedBy { it.id } to restList.sortedBy { it.id }
    }

    internal fun parseOpenAiModelsResponse(
        rawJson: String,
        preset: OpenAiProviderPreset,
        deprecatedModels: Set<String> = emptySet(),
    ): List<VendorModelInfo> {
        val arr = runCatching {
            val root = JSONObject(rawJson)
            root.optJSONArray("data") ?: root.optJSONArray("models")
        }.getOrNull() ?: return emptyList()

        val depLower = deprecatedModels.map { it.lowercase(Locale.US) }.toSet()
        val results = ArrayList<VendorModelInfo>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "").trim()
            if (id.isEmpty()) continue
            val idLower = id.lowercase(Locale.US)
            val display = o.optString("name", id).ifBlank { id }
            val ctx = when {
                o.has("context_length") && !o.isNull("context_length") -> o.optInt("context_length")
                o.has("context_window") && !o.isNull("context_window") -> o.optInt("context_window")
                else -> null
            }

            val pricingObj = o.optJSONObject("pricing")
            val isZeroPriced = pricingObj?.let { p ->
                val pr = p.optString("prompt", "").toDoubleOrNull()
                val cp = p.optString("completion", "").toDoubleOrNull()
                pr == 0.0 && cp == 0.0
            } == true
            val isFree = when (preset) {
                OpenAiProviderPreset.OPENROUTER_FREE -> idLower.endsWith(":free") || idLower == "openrouter/free" || isZeroPriced
                OpenAiProviderPreset.GROQ,
                OpenAiProviderPreset.CEREBRAS,
                OpenAiProviderPreset.MISTRAL,
                OpenAiProviderPreset.NVIDIA_NIM,
                OpenAiProviderPreset.SAMBANOVA,
                OpenAiProviderPreset.OLLAMA,
                OpenAiProviderPreset.LM_STUDIO,
                -> true
                else -> isZeroPriced
            }

            val supportedParams = o.optJSONArray("supported_parameters")
            val supportsTools: Boolean? = if (supportedParams != null) {
                (0 until supportedParams.length()).any { supportedParams.optString(it).equals("tools", ignoreCase = true) }
            } else {
                null
            }

            val category = classifyOpenAiModel(idLower, preset)
            results.add(
                VendorModelInfo(
                    id = id,
                    displayName = display,
                    category = category,
                    contextLength = ctx,
                    isFree = isFree,
                    supportsTools = supportsTools,
                    isDeprecated = idLower in depLower,
                ),
            )
        }
        return results.sortedWith(
            compareByDescending<VendorModelInfo> { it.isFree }
                .thenBy { it.category.ordinal }
                .thenBy { it.id },
        )
    }

    private fun classifyOpenAiModel(idLower: String, preset: OpenAiProviderPreset): VendorModelCategory = when {
        idLower.contains("whisper") || idLower.contains("transcribe") -> VendorModelCategory.STT
        idLower.contains("embed") ||
            idLower.contains("tts") ||
            idLower.contains("orpheus") ||
            idLower.contains("prompt-guard") ||
            idLower.contains("safeguard") ||
            idLower.contains("rerank") ||
            idLower.contains("moderation") ||
            idLower.contains("dall-e") ||
            idLower.contains("imagen") -> VendorModelCategory.OTHER
        preset == OpenAiProviderPreset.GROQ && idLower.contains("guard") -> VendorModelCategory.OTHER
        else -> VendorModelCategory.CHAT
    }

    private fun fetchOllamaTagsFallback(
        client: OkHttpClient,
        baseUrl: String,
        selectedModel: String,
        isId: Boolean,
        startMs: Long,
    ): VendorSyncResult {
        val origin = runCatching {
            val u = URI(baseUrl)
            "${u.scheme}://${u.authority}"
        }.getOrNull() ?: return VendorSyncResult(
            ok = false,
            latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L),
            message = if (isId) "URL Ollama tidak valid." else "Invalid Ollama URL.",
            errorKind = AgentErrorKind.INVALID_CONFIG,
        )

        val req = Request.Builder().url("$origin/api/tags").get().build()
        return client.newCall(req).execute().use { resp ->
            val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val err = OpenAiCompatProtocolCodec.classifyHttpError(resp.code, raw)
                return@use VendorSyncResult(ok = false, latencyMs = latency, message = err.message, errorKind = err.kind)
            }
            val modelsArr = runCatching { JSONObject(raw).optJSONArray("models") }.getOrNull() ?: JSONArray()
            val list = ArrayList<VendorModelInfo>(modelsArr.length())
            for (i in 0 until modelsArr.length()) {
                val o = modelsArr.optJSONObject(i) ?: continue
                val id = o.optString("name", o.optString("model", "")).trim()
                if (id.isEmpty()) continue
                list.add(
                    VendorModelInfo(
                        id = id,
                        displayName = id,
                        category = VendorModelCategory.CHAT,
                        isFree = true,
                    ),
                )
            }
            val snap = VendorCatalogSnapshot(
                presetId = OpenAiProviderPreset.OLLAMA.id,
                baseUrl = baseUrl,
                syncedAtMs = System.currentTimeMillis(),
                models = list,
                source = VendorCatalogSnapshot.SOURCE_OLLAMA_TAGS,
            )
            val found = if (selectedModel.isNotEmpty() && list.isNotEmpty()) {
                list.any { it.id.equals(selectedModel, ignoreCase = true) }
            } else {
                null
            }
            VendorSyncResult(
                ok = true,
                latencyMs = latency,
                message = if (isId) {
                    "Terhubung ke Ollama (${list.size} model lokal, ${latency} ms)"
                } else {
                    "Connected to Ollama (${list.size} local models, ${latency} ms)"
                },
                snapshot = snap,
                selectedModelFound = found,
            )
        }
    }

    private fun pingChatEndpointOnly(
        client: OkHttpClient,
        preset: OpenAiProviderPreset,
        baseUrl: String,
        apiKey: String,
        model: String,
        isId: Boolean,
        startMs: Long,
    ): VendorSyncResult {
        val msgs = JSONArray().put(JSONObject().put("role", "user").put("content", "hi"))
        val body = OpenAiCompatProtocolCodec.buildChatRequestBody(
            model = model,
            messages = msgs,
            tools = JSONArray(),
            maxTokens = 4,
            profile = VendorCompatibilityProfile.forPreset(preset),
        )
        val req = OpenAiCompatProtocolCodec.buildAuthorizedRequest(
            url = "$baseUrl/chat/completions",
            apiKey = apiKey,
            preset = preset,
            jsonBody = body,
        )
        return try {
            client.newCall(req).execute().use { resp ->
                val latency = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    VendorSyncResult(
                        ok = true,
                        latencyMs = latency,
                        message = if (isId) {
                            "Terhubung ke ${preset.displayName} (${latency} ms)"
                        } else {
                            "Connected to ${preset.displayName} (${latency} ms)"
                        },
                    )
                } else {
                    val err = OpenAiCompatProtocolCodec.classifyHttpError(resp.code, raw, resp.header("Retry-After")?.trim()?.toIntOrNull())
                    VendorSyncResult(ok = false, latencyMs = latency, message = err.message, errorKind = err.kind)
                }
            }
        } catch (e: Exception) {
            VendorSyncResult(
                ok = false,
                latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L),
                message = e.message ?: if (isId) "Gagal menghubungi endpoint." else "Failed to reach endpoint.",
                errorKind = AgentErrorKind.NETWORK,
            )
        }
    }
}
