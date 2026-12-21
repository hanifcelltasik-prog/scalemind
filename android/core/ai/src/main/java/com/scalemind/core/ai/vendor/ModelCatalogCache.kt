package com.scalemind.core.ai.vendor

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Persists synced vendor model catalogs and optional remote manifest metadata locally
 * so the model picker opens instantly offline and across app restarts.
 */
class ModelCatalogCache(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveSnapshot(snapshot: VendorCatalogSnapshot) {
        val key = snapshotKey(snapshot.presetId)
        val json = encodeSnapshot(snapshot)
        prefs.edit().putString(key, json).apply()
    }

    fun loadSnapshot(presetId: String): VendorCatalogSnapshot? {
        val raw = prefs.getString(snapshotKey(presetId), null) ?: return null
        return decodeSnapshot(raw)
    }

    fun saveManifest(manifest: VendorManifest) {
        val json = encodeManifest(manifest)
        prefs.edit()
            .putString(KEY_MANIFEST, json)
            .putLong(KEY_MANIFEST_TS, manifest.fetchedAtMs)
            .apply()
    }

    fun loadManifest(): VendorManifest? {
        val raw = prefs.getString(KEY_MANIFEST, null) ?: return null
        return VendorManifestClient.parseManifest(raw, fetchedAtMs = prefs.getLong(KEY_MANIFEST_TS, 0L))
    }

    fun findManifestEntry(presetId: String): VendorManifestEntry? {
        val target = presetId.trim().uppercase(Locale.US)
        return loadManifest()?.entries?.firstOrNull { it.presetId.equals(target, ignoreCase = true) }
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    private fun snapshotKey(presetId: String): String =
        "$KEY_SNAPSHOT_PREFIX${presetId.trim().uppercase(Locale.US)}"

    companion object {
        private const val PREFS_NAME = "scalemind_vendor_catalog"
        private const val KEY_SNAPSHOT_PREFIX = "cat_"
        private const val KEY_MANIFEST = "manifest_json"
        private const val KEY_MANIFEST_TS = "manifest_ts"

        internal fun encodeSnapshot(snapshot: VendorCatalogSnapshot): String {
            val arr = JSONArray()
            for (m in snapshot.models) {
                val methods = JSONArray()
                m.supportedMethods.forEach { methods.put(it) }
                arr.put(
                    JSONObject()
                        .put("id", m.id)
                        .put("displayName", m.displayName)
                        .put("category", m.category.name)
                        .put("contextLength", m.contextLength ?: JSONObject.NULL)
                        .put("outputTokenLimit", m.outputTokenLimit ?: JSONObject.NULL)
                        .put("isFree", m.isFree)
                        .put("supportsTools", m.supportsTools ?: JSONObject.NULL)
                        .put("isDeprecated", m.isDeprecated)
                        .put("supportedMethods", methods),
                )
            }
            return JSONObject()
                .put("presetId", snapshot.presetId)
                .put("baseUrl", snapshot.baseUrl)
                .put("syncedAtMs", snapshot.syncedAtMs)
                .put("source", snapshot.source)
                .put("models", arr)
                .toString()
        }

        internal fun decodeSnapshot(raw: String): VendorCatalogSnapshot? = runCatching {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("models") ?: JSONArray()
            val list = ArrayList<VendorModelInfo>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim()
                if (id.isEmpty()) continue
                val methodsArr = o.optJSONArray("supportedMethods")
                val methods = buildList {
                    if (methodsArr != null) {
                        for (j in 0 until methodsArr.length()) {
                            val v = methodsArr.optString(j, "").trim()
                            if (v.isNotEmpty()) add(v)
                        }
                    }
                }
                list.add(
                    VendorModelInfo(
                        id = id,
                        displayName = o.optString("displayName", id).ifBlank { id },
                        category = VendorModelCategory.fromName(o.optString("category")),
                        contextLength = if (o.isNull("contextLength")) null else o.optInt("contextLength"),
                        outputTokenLimit = if (o.isNull("outputTokenLimit")) null else o.optInt("outputTokenLimit"),
                        isFree = o.optBoolean("isFree", false),
                        supportsTools = if (o.isNull("supportsTools")) null else o.optBoolean("supportsTools"),
                        isDeprecated = o.optBoolean("isDeprecated", false),
                        supportedMethods = methods,
                    ),
                )
            }
            VendorCatalogSnapshot(
                presetId = root.optString("presetId", ""),
                baseUrl = root.optString("baseUrl", ""),
                syncedAtMs = root.optLong("syncedAtMs", 0L),
                models = list,
                source = root.optString("source", VendorCatalogSnapshot.SOURCE_LIVE_API),
            )
        }.getOrNull()

        internal fun encodeManifest(manifest: VendorManifest): String {
            val arr = JSONArray()
            for (e in manifest.entries) {
                val dep = JSONArray()
                e.deprecatedModels.forEach { dep.put(it) }
                arr.put(
                    JSONObject()
                        .put("presetId", e.presetId)
                        .put("defaultBaseUrl", e.defaultBaseUrl ?: JSONObject.NULL)
                        .put("recommendedModel", e.recommendedModel ?: JSONObject.NULL)
                        .put("deprecatedModels", dep)
                        .put("note", e.note ?: JSONObject.NULL),
                )
            }
            return JSONObject()
                .put("version", manifest.version)
                .put("updatedAt", manifest.updatedAt)
                .put("entries", arr)
                .toString()
        }
    }
}
