package com.scalemind.core.ai.vendor

import com.scalemind.core.ai.contract.OpenAiProviderPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Optional remote JSON manifest sync for updating vendor base URLs, recommended models,
 * and deprecated model warnings without shipping a new APK.
 * Security: never sends API keys, enforces HTTPS (except localhost/10.0.2.2), and caps payload size.
 */
object VendorManifestClient {
    private const val MAX_MANIFEST_BYTES = 128 * 1024

    suspend fun fetchManifest(rawUrl: String): Result<VendorManifest> =
        fetchManifest(rawUrl = rawUrl, baseClient = OkHttpClient())

    suspend fun fetchManifest(
        rawUrl: String,
        baseClient: OkHttpClient,
    ): Result<VendorManifest> = withContext(Dispatchers.IO) {
        val url = rawUrl.trim()
        if (!isAllowedManifestUrl(url)) {
            return@withContext Result.failure(
                IllegalArgumentException("Manifest URL must use https:// (http:// allowed only for localhost/10.0.2.2)."),
            )
        }
        val client = baseClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        val req = Request.Builder()
            .url(url)
            .addHeader("Accept", "application/json")
            .get()
            .build()
        runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code}")
                }
                val body = resp.body ?: throw IllegalStateException("Empty manifest body")
                val declaredLength = body.contentLength()
                if (declaredLength > MAX_MANIFEST_BYTES) {
                    throw IllegalStateException("Manifest exceeds 128 KB limit")
                }
                val bytes = readBytesWithLimit(body.byteStream(), MAX_MANIFEST_BYTES)
                val text = bytes.toString(Charsets.UTF_8)
                parseManifest(text, fetchedAtMs = System.currentTimeMillis())
                    ?: throw IllegalStateException("Invalid manifest JSON schema")
            }
        }
    }

    internal fun readBytesWithLimit(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalStateException("Manifest exceeds 128 KB limit")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    fun isAllowedManifestUrl(rawUrl: String): Boolean {
        val url = rawUrl.trim()
        if (url.isEmpty()) return false
        if (url.startsWith("https://", ignoreCase = true)) return true
        if (url.startsWith("http://", ignoreCase = true)) {
            val host = runCatching { URI(url).host?.lowercase(Locale.US) }.getOrNull() ?: return false
            return host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2"
        }
        return false
    }

    fun parseManifest(rawJson: String, fetchedAtMs: Long = System.currentTimeMillis()): VendorManifest? = runCatching {
        val root = JSONObject(rawJson)
        val version = root.optInt("version", -1)
        if (version <= 0) return null
        val updatedAt = root.optString("updatedAt", "").trim()
        val arr = root.optJSONArray("entries") ?: return null
        val entries = ArrayList<VendorManifestEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val presetId = o.optString("presetId", "").trim().uppercase(Locale.US)
            if (presetId.isEmpty()) continue
            val rawBase = if (o.isNull("defaultBaseUrl")) "" else o.optString("defaultBaseUrl", "").trim()
            val safeBase = rawBase.takeIf { it.isNotEmpty() }?.let { OpenAiProviderPreset.normalizeBaseUrl(it).ifEmpty { null } }
            val recModel = if (o.isNull("recommendedModel")) null else o.optString("recommendedModel", "").trim().ifEmpty { null }
            val depArr = o.optJSONArray("deprecatedModels")
            val depList = buildList {
                if (depArr != null) {
                    for (j in 0 until depArr.length()) {
                        val d = depArr.optString(j, "").trim()
                        if (d.isNotEmpty()) add(d)
                    }
                }
            }
            val note = if (o.isNull("note")) null else o.optString("note", "").trim().ifEmpty { null }
            entries.add(
                VendorManifestEntry(
                    presetId = presetId,
                    defaultBaseUrl = safeBase,
                    recommendedModel = recModel,
                    deprecatedModels = depList,
                    note = note,
                ),
            )
        }
        VendorManifest(version = version, updatedAt = updatedAt, entries = entries, fetchedAtMs = fetchedAtMs)
    }.getOrNull()

    fun sampleTemplateJson(): String = JSONObject()
        .put("version", 1)
        .put("updatedAt", "2026-12-21")
        .put(
            "entries",
            JSONArray()
                .put(
                    JSONObject()
                        .put("presetId", "GROQ")
                        .put("defaultBaseUrl", "https://api.groq.com/openai/v1")
                        .put("recommendedModel", "openai/gpt-oss-20b")
                        .put("deprecatedModels", JSONArray().put("llama-3.3-70b-versatile"))
                        .put("note", "Free tier LPU"),
                )
                .put(
                    JSONObject()
                        .put("presetId", "OPENROUTER_FREE")
                        .put("defaultBaseUrl", "https://openrouter.ai/api/v1")
                        .put("recommendedModel", "openrouter/free")
                        .put("deprecatedModels", JSONArray())
                        .put("note", "Auto-routes to free tool-calling models"),
                )
                .put(
                    JSONObject()
                        .put("presetId", "GEMINI_REST")
                        .put("defaultBaseUrl", "https://generativelanguage.googleapis.com/v1beta/openai")
                        .put("recommendedModel", "gemini-3.8-flash")
                        .put("deprecatedModels", JSONArray()),
                ),
        )
        .toString(2)
}
