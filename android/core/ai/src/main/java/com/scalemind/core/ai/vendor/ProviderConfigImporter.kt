package com.scalemind.core.ai.vendor

import com.scalemind.core.ai.contract.OpenAiProviderPreset
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class ImportedProviderConfig(
    val preset: OpenAiProviderPreset,
    val baseUrl: String,
    val model: String,
    val apiKey: String,
    val detectedFormat: String,
    val geminiKeyCandidate: String? = null,
)

data class MultiImportResult(
    val items: List<ImportedProviderConfig>,
    val errorMessage: String? = null,
)

/**
 * Pure-Kotlin boundary parser for 1-tap importing of common OpenAI-compatible provider configs:
 * - JSON object or array (`baseUrl`, `apiKey`, `model`, `provider`/`presetId`, CherryStudio/OpenWebUI style)
 * - `.env` / KEY=VALUE exports (`GROQ_API_KEY`, `OPENAI_BASE_URL`, `DEEPSEEK_API_KEY`, etc.)
 * - Pasted `curl` commands (`https://...`, `Authorization: Bearer ...`, `-d '{"model":"..."}'`)
 * - Raw API key (`gsk_...`, `sk-or-...`, `AIza...`, `nvapi-...`, `xai-...`, `csk-...`) or raw URL
 */
object ProviderConfigImporter {

    fun parse(rawInput: String, isIndonesian: Boolean = true): MultiImportResult {
        val text = rawInput.trim()
        if (text.isEmpty()) {
            return MultiImportResult(
                items = emptyList(),
                errorMessage = if (isIndonesian) "Teks impor masih kosong." else "Import text is empty.",
            )
        }

        // 1. JSON Object or Array
        if (text.startsWith("{") || text.startsWith("[")) {
            val fromJson = parseJsonImport(text)
            if (fromJson.isNotEmpty()) return MultiImportResult(items = fromJson)
            return MultiImportResult(
                items = emptyList(),
                errorMessage = if (isIndonesian) "Format JSON tidak dikenali atau belum berisi URL/Key/Model." else "Unrecognized JSON format or missing URL/Key/Model.",
            )
        }

        // 2. curl command
        if (text.startsWith("curl ", ignoreCase = true) || text.contains("curl ")) {
            val fromCurl = parseCurl(text)
            if (fromCurl != null) return MultiImportResult(items = listOf(fromCurl))
        }

        // 3. .env / KEY=VALUE lines
        if (text.contains("=")) {
            val fromEnv = parseEnvLines(text)
            if (fromEnv.isNotEmpty()) return MultiImportResult(items = fromEnv)
        }

        // 4. Raw URL or Raw API Key
        val single = parseSingleToken(text)
        if (single != null) return MultiImportResult(items = listOf(single))

        return MultiImportResult(
            items = emptyList(),
            errorMessage = if (isIndonesian) {
                "Format tidak dikenali. Tempel JSON, .env, perintah curl, URL https://, atau API key."
            } else {
                "Unrecognized format. Paste JSON, .env, curl command, https:// URL, or API key."
            },
        )
    }

    fun exportSafeJson(entries: List<Triple<String, String, String>>): String {
        val arr = JSONArray()
        for ((presetId, baseUrl, model) in entries) {
            if (baseUrl.isBlank() && model.isBlank()) continue
            arr.put(
                JSONObject()
                    .put("presetId", presetId)
                    .put("baseUrl", baseUrl)
                    .put("model", model),
            )
        }
        return JSONObject()
            .put("version", 1)
            .put("providers", arr)
            .toString(2)
    }

    private fun parseJsonImport(raw: String): List<ImportedProviderConfig> {
        val out = mutableListOf<ImportedProviderConfig>()
        if (raw.startsWith("[")) {
            val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { obj -> parseJsonObject(obj)?.let(out::add) }
            }
            return out
        }
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        val providersArr = root.optJSONArray("providers") ?: root.optJSONArray("entries")
        if (providersArr != null) {
            for (i in 0 until providersArr.length()) {
                providersArr.optJSONObject(i)?.let { obj -> parseJsonObject(obj)?.let(out::add) }
            }
            if (out.isNotEmpty()) return out
        }
        parseJsonObject(root)?.let(out::add)
        return out
    }

    private fun parseJsonObject(obj: JSONObject): ImportedProviderConfig? {
        val rawPreset = firstNonEmpty(obj, "presetId", "preset", "provider", "id", "name")
        val rawUrl = firstNonEmpty(obj, "baseUrl", "base_url", "apiBase", "api_base", "url", "endpoint", "host")
        val rawKey = firstNonEmpty(obj, "apiKey", "api_key", "key", "token", "bearerToken")
        val rawModel = firstNonEmpty(obj, "model", "defaultModel", "recommendedModel", "modelId", "model_id")

        if (rawUrl.isEmpty() && rawKey.isEmpty() && rawModel.isEmpty()) return null

        val normUrl = OpenAiProviderPreset.normalizeBaseUrl(rawUrl)
        val preset = resolvePreset(rawPreset, normUrl, rawKey)
        val finalUrl = normUrl.ifEmpty { preset.defaultBaseUrl }
        val finalModel = rawModel.ifEmpty { preset.defaultModel }
        val geminiCandidate = if (rawKey.startsWith("AIza")) rawKey else null

        return ImportedProviderConfig(
            preset = preset,
            baseUrl = finalUrl,
            model = finalModel,
            apiKey = rawKey,
            detectedFormat = "JSON",
            geminiKeyCandidate = geminiCandidate,
        )
    }

    private fun parseCurl(raw: String): ImportedProviderConfig? {
        val urlMatch = Regex("https?://[^\\s\"'\\\\]+").find(raw)?.value.orEmpty()
        val normUrl = OpenAiProviderPreset.normalizeBaseUrl(urlMatch)

        val bearerMatch = Regex("Authorization:\\s*Bearer\\s+([^\\s\"'\\\\]+)", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.getOrNull(1).orEmpty()
        val googMatch = Regex("x-goog-api-key:\\s*([^\\s\"'\\\\]+)", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.getOrNull(1).orEmpty()
        val apiKey = bearerMatch.ifBlank { googMatch }.trim().trim('$')

        val modelMatch = Regex("\"model\"\\s*:\\s*\"([^\"]+)\"").find(raw)?.groupValues?.getOrNull(1).orEmpty()
        if (normUrl.isEmpty() && apiKey.isEmpty() && modelMatch.isEmpty()) return null

        val preset = resolvePreset("", normUrl, apiKey)
        return ImportedProviderConfig(
            preset = preset,
            baseUrl = normUrl.ifEmpty { preset.defaultBaseUrl },
            model = modelMatch.ifEmpty { preset.defaultModel },
            apiKey = if (apiKey.startsWith("YOUR_") || apiKey.contains("_KEY")) "" else apiKey,
            detectedFormat = "cURL",
            geminiKeyCandidate = if (apiKey.startsWith("AIza")) apiKey else null,
        )
    }

    private fun parseEnvLines(raw: String): List<ImportedProviderConfig> {
        val env = LinkedHashMap<String, String>()
        for (line in raw.lines()) {
            val clean = line.trim().removePrefix("export ").trim()
            if (clean.isEmpty() || clean.startsWith("#")) continue
            val eq = clean.indexOf('=')
            if (eq <= 0) continue
            val k = clean.substring(0, eq).trim().uppercase(Locale.US)
            val v = clean.substring(eq + 1).trim().trim('"', '\'')
            if (v.isNotEmpty()) env[k] = v
        }
        if (env.isEmpty()) return emptyList()

        val found = mutableListOf<ImportedProviderConfig>()
        val explicitBase = OpenAiProviderPreset.normalizeBaseUrl(
            env["OPENAI_BASE_URL"] ?: env["OPENAI_API_BASE"] ?: env["BASE_URL"] ?: "",
        )
        val explicitModel = env["OPENAI_MODEL"] ?: env["MODEL"] ?: env["LLM_MODEL"] ?: ""

        val keyToPreset = listOf(
            "GROQ_API_KEY" to OpenAiProviderPreset.GROQ,
            "OPENROUTER_API_KEY" to OpenAiProviderPreset.OPENROUTER_FREE,
            "GEMINI_API_KEY" to OpenAiProviderPreset.GEMINI_REST,
            "GOOGLE_API_KEY" to OpenAiProviderPreset.GEMINI_REST,
            "CEREBRAS_API_KEY" to OpenAiProviderPreset.CEREBRAS,
            "MISTRAL_API_KEY" to OpenAiProviderPreset.MISTRAL,
            "NVIDIA_API_KEY" to OpenAiProviderPreset.NVIDIA_NIM,
            "SAMBANOVA_API_KEY" to OpenAiProviderPreset.SAMBANOVA,
            "DEEPSEEK_API_KEY" to OpenAiProviderPreset.DEEPSEEK,
            "TOGETHER_API_KEY" to OpenAiProviderPreset.TOGETHER,
            "FIREWORKS_API_KEY" to OpenAiProviderPreset.FIREWORKS,
            "SILICONFLOW_API_KEY" to OpenAiProviderPreset.SILICONFLOW,
            "XAI_API_KEY" to OpenAiProviderPreset.XAI,
            "META_API_KEY" to OpenAiProviderPreset.META_MUSE,
            "MODEL_API_KEY" to OpenAiProviderPreset.META_MUSE,
        )

        val hasNamedVendorKeys = keyToPreset.any { (envName, _) -> !env[envName].isNullOrBlank() }
        for ((envName, preset) in keyToPreset) {
            val kVal = env[envName]?.trim().orEmpty()
            if (kVal.isNotEmpty()) {
                found.add(
                    ImportedProviderConfig(
                        preset = preset,
                        baseUrl = if (!hasNamedVendorKeys && explicitBase.isNotEmpty()) explicitBase else preset.defaultBaseUrl,
                        model = explicitModel.ifEmpty { preset.defaultModel },
                        apiKey = kVal,
                        detectedFormat = ".env",
                        geminiKeyCandidate = if (preset == OpenAiProviderPreset.GEMINI_REST || kVal.startsWith("AIza")) kVal else null,
                    ),
                )
            }
        }

        val genericOpenAiKey = env["OPENAI_API_KEY"] ?: env["API_KEY"] ?: ""
        if (genericOpenAiKey.isNotEmpty() || (found.isEmpty() && (explicitBase.isNotEmpty() || explicitModel.isNotEmpty()))) {
            val p = resolvePreset("", explicitBase, genericOpenAiKey)
            if (found.none { it.preset == p && it.apiKey == genericOpenAiKey }) {
                found.add(
                    ImportedProviderConfig(
                        preset = p,
                        baseUrl = explicitBase.ifEmpty { p.defaultBaseUrl },
                        model = explicitModel.ifEmpty { p.defaultModel },
                        apiKey = genericOpenAiKey,
                        detectedFormat = ".env",
                        geminiKeyCandidate = if (genericOpenAiKey.startsWith("AIza")) genericOpenAiKey else null,
                    ),
                )
            }
        }
        return found
    }

    private fun parseSingleToken(raw: String): ImportedProviderConfig? {
        val clean = raw.trim().trim('"', '\'')
        if (clean.contains('\n')) return null
        val normUrl = OpenAiProviderPreset.normalizeBaseUrl(clean)
        if (normUrl.isNotEmpty()) {
            val preset = OpenAiProviderPreset.matchByBaseUrl(normUrl) ?: OpenAiProviderPreset.CUSTOM
            return ImportedProviderConfig(
                preset = preset,
                baseUrl = normUrl,
                model = preset.defaultModel,
                apiKey = "",
                detectedFormat = "URL",
            )
        }
        val detectedByKey = OpenAiProviderPreset.detectByApiKey(clean)
        if (detectedByKey != null) {
            return ImportedProviderConfig(
                preset = detectedByKey,
                baseUrl = detectedByKey.defaultBaseUrl,
                model = detectedByKey.defaultModel,
                apiKey = clean,
                detectedFormat = "API Key (${detectedByKey.displayName})",
                geminiKeyCandidate = if (clean.startsWith("AIza")) clean else null,
            )
        }
        return null
    }

    private fun resolvePreset(
        rawName: String,
        normUrl: String,
        rawKey: String,
    ): OpenAiProviderPreset {
        if (rawName.isNotBlank()) {
            val upper = rawName.trim().uppercase(Locale.US).replace("-", "_").replace(" ", "_")
            OpenAiProviderPreset.entries.firstOrNull {
                it.id == upper || it.displayName.equals(rawName.trim(), ignoreCase = true)
            }?.let { return it }
            when {
                upper.contains("OPENROUTER") -> return OpenAiProviderPreset.OPENROUTER_FREE
                upper.contains("GEMINI") -> return OpenAiProviderPreset.GEMINI_REST
                upper.contains("NVIDIA") -> return OpenAiProviderPreset.NVIDIA_NIM
                upper.contains("LMSTUDIO") || upper.contains("LM_STUDIO") -> return OpenAiProviderPreset.LM_STUDIO
                upper.contains("MUSE") || upper.contains("META") -> return OpenAiProviderPreset.META_MUSE
                upper.contains("CLOUDFLARE") -> return OpenAiProviderPreset.CLOUDFLARE
            }
        }
        OpenAiProviderPreset.matchByBaseUrl(normUrl)?.let { return it }
        OpenAiProviderPreset.detectByApiKey(rawKey)?.let { return it }
        return OpenAiProviderPreset.CUSTOM
    }

    private fun firstNonEmpty(obj: JSONObject, vararg keys: String): String {
        for (k in keys) {
            if (!obj.has(k) || obj.isNull(k)) continue
            val v = obj.optString(k, "").trim()
            if (v.isNotEmpty()) return v
        }
        return ""
    }
}
