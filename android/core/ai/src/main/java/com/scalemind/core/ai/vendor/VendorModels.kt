package com.scalemind.core.ai.vendor

import com.scalemind.core.ai.contract.AgentErrorKind

enum class VendorModelCategory {
    CHAT,
    LIVE,
    STT,
    OTHER,
    ;

    companion object {
        fun fromName(raw: String?): VendorModelCategory =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: CHAT
    }
}

data class VendorModelInfo(
    val id: String,
    val displayName: String,
    val category: VendorModelCategory,
    val contextLength: Int? = null,
    val outputTokenLimit: Int? = null,
    val isFree: Boolean = false,
    val supportsTools: Boolean? = null,
    val isDeprecated: Boolean = false,
    val supportedMethods: List<String> = emptyList(),
)

data class VendorCatalogSnapshot(
    val presetId: String,
    val baseUrl: String,
    val syncedAtMs: Long,
    val models: List<VendorModelInfo>,
    val source: String = SOURCE_LIVE_API,
) {
    fun chatModels(): List<VendorModelInfo> =
        models.filter { it.category == VendorModelCategory.CHAT }

    fun liveModels(): List<VendorModelInfo> =
        models.filter { it.category == VendorModelCategory.LIVE }

    fun sttModels(): List<VendorModelInfo> =
        models.filter { it.category == VendorModelCategory.STT }

    companion object {
        const val SOURCE_LIVE_API = "LIVE_API"
        const val SOURCE_OLLAMA_TAGS = "OLLAMA_TAGS"
        const val SOURCE_MANIFEST = "MANIFEST"
        const val GEMINI_LIVE_KEY = "GEMINI_LIVE"
    }
}

data class VendorSyncResult(
    val ok: Boolean,
    val latencyMs: Long,
    val message: String,
    val snapshot: VendorCatalogSnapshot? = null,
    val selectedModelFound: Boolean? = null,
    val errorKind: AgentErrorKind = AgentErrorKind.NONE,
)

data class GeminiDualSyncResult(
    val ok: Boolean,
    val latencyMs: Long,
    val message: String,
    val liveSnapshot: VendorCatalogSnapshot? = null,
    val restSnapshot: VendorCatalogSnapshot? = null,
    val selectedLiveModelFound: Boolean? = null,
    val errorKind: AgentErrorKind = AgentErrorKind.NONE,
)

data class VendorManifestEntry(
    val presetId: String,
    val defaultBaseUrl: String? = null,
    val recommendedModel: String? = null,
    val deprecatedModels: List<String> = emptyList(),
    val note: String? = null,
)

data class VendorManifest(
    val version: Int,
    val updatedAt: String,
    val entries: List<VendorManifestEntry>,
    val fetchedAtMs: Long = System.currentTimeMillis(),
)
