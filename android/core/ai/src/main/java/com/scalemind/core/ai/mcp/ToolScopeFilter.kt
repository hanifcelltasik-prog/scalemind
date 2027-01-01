package com.scalemind.core.ai.mcp

import com.scalemind.core.ai.contract.AgentTool
import com.scalemind.core.ai.contract.ToolScopeMode
import org.json.JSONObject
import java.util.Locale

/**
 * Pure-Kotlin token-saving tool selector and JSON schema compactor.
 * Reduces per-turn schema overhead from ~34 tools down to ~5-11 relevant tools
 * without weakening `ScaleToolRegistry`'s static deny-list (which always applies).
 */
object ToolScopeFilter {
    val SCALE_ALWAYS_TOOLS = setOf(
        "scale_get_status",
        "scale_tare",
        "scale_set_unit",
        "scale_hold_toggle",
        "scale_timer_control",
    )

    val CORE_TOOLS = SCALE_ALWAYS_TOOLS + setOf(
        "maker_get_thermal_risk",
        "price_calculate_live",
        "measurement_log_save",
    )

    private val COMMERCE_TOOLS = setOf(
        "price_save",
        "price_save_batch",
        "price_lookup",
        "price_calculate_live",
        "price_delete",
        "commerce_select_item",
        "commerce_cart_add",
        "commerce_cart_list",
        "commerce_cart_checkout",
        "commerce_cart_clear",
        "container_save_current",
        "container_list",
        "container_match",
        "container_delete",
    )

    private val LIBRARY_TOOLS = setOf(
        "note_save",
        "note_get",
        "note_list",
        "note_search",
        "note_update",
        "note_append",
        "note_delete",
        "memory_save",
        "memory_list",
        "memory_delete",
        "pattern_get_summary",
        "measurement_get_recent",
        "measurement_log_save",
    )

    private val BARISTA_TOOLS = setOf(
        "barista_get_brew_metrics",
        "barista_set_mode",
        "barista_configure_brew",
        "barista_brew_control",
        "barista_list_recipes",
        "barista_load_recipe",
        "barista_save_recipe",
        "barista_get_recent_sessions",
        "barista_save_session_note",
        "barista_delete_session",
        "barista_list_beans",
        "barista_save_bean",
        "barista_select_bean",
    )

    private val FORMULA_TOOLS = setOf(
        "maker_get_thermal_risk",
        "maker_calc_resin_ratio",
        "culinary_scale_bakers_formula",
        "barista_get_brew_metrics",
        "industrial_estimate_pieces",
    )

    private val RECIPE_TOOLS = setOf(
        "recipe_start_from_note",
        "recipe_control",
        "recipe_get_progress",
    )

    private val DIAG_TOOLS = setOf(
        "scale_ping",
        "scale_get_device_health",
        "scale_set_stream_rate",
        "app_navigate",
    )

    val VISION_TOOLS = setOf(
        "vision_get_latest_detections",
        "vision_capture_snapshot",
    )

    private val ASSISTANT_CORE_TOOLS = setOf(
        "maker_get_thermal_risk",
        "measurement_log_save",
        "note_save",
        "note_get",
        "note_list",
        "note_search",
        "note_update",
        "note_append",
        "price_save",
        "price_save_batch",
        "price_lookup",
        "price_calculate_live",
        "commerce_select_item",
        "commerce_cart_add",
        "commerce_cart_list",
        "memory_save",
        "memory_list",
        "app_navigate",
    )

    private val PRICE_KEYWORDS = listOf(
        "harga", "price", "rp", "rupiah", "total", "bayar", "cost", "ongkos", "kg", "ons",
        "jual", "beli", "niaga", "tarif", "daftar", "list", "barang", "item", "produk",
        "dagang", "belanja", "keranjang", "cart", "kasir", "pos", "struk", "checkout",
    )
    private val VESSEL_KEYWORDS = listOf("wadah", "mangkok", "mangkuk", "gelas", "piring", "container", "vessel", "bowl", "cup", "potong", "tare")
    private val NOTE_KEYWORDS = listOf(
        "catatan", "catat", "note", "notes", "tulis", "cari catatan", "log", "riwayat",
        "history", "simpan", "save", "memo", "rekap", "rangkum", "arsip", "pustaka", "edit",
    )
    private val MEMORY_KEYWORDS = listOf("ingat", "memori", "memory", "remember", "lupa", "forget", "pola", "pattern", "kebiasaan", "habit")
    private val BARISTA_KEYWORDS = listOf(
        "barista", "kopi", "coffee", "v60", "espresso", "pour over", "pourover", "seduh",
        "bloom", "brew", "timemore", "kalita", "aeropress", "origami", "kasuya", "hoffmann",
        "grinder", "dial in", "ekstraksi", "extraction", "tasting", "roast", "sca",
        "biji", "bean", "beans", "resting", "degas", "stok kopi", "saturasi", "pre-infusion", "replay",
    )
    private val FORMULA_KEYWORDS = listOf(
        "resin", "epoxy", "rasio", "ratio", "roti", "tepung", "flour", "baker", "resep adonan",
        "suhu", "temp", "panas", "thermal", "exotherm", "°c", "kopi", "coffee", "barista",
        "seduh", "v60", "brew", "pcs", "buah", "biji", "keping", "hitung jumlah", "piece",
    )
    private val RECIPE_KEYWORDS = listOf("resep", "recipe", "seduh", "brew", "step", "langkah", "v60", "mulai resep", "lanjut")
    private val DIAG_KEYWORDS = listOf("ping", "koneksi", "connection", "health", "diagnostik", "firmware", "stream", "hz", "rtt", "heap", "sensor", "baterai", "buka", "menu", "tab")
    private val VISION_KEYWORDS = listOf(
        "lihat", "kamera", "foto", "scan", "deteksi", "objek", "benda apa", "gambar",
        "see", "camera", "photo", "snapshot", "detect", "object", "vision", "look",
    )

    fun selectTools(
        allTools: List<AgentTool>,
        mode: ToolScopeMode,
        activeCluster: String,
        userQuery: String = "",
        recentContextText: String = "",
        visionEnabled: Boolean = false,
    ): List<AgentTool> {
        val safeTools = allTools.filterNot {
            ScaleToolRegistry.isBlockedName(it.name) ||
                (!visionEnabled && it.name in VISION_TOOLS)
        }
        return when (mode) {
            ToolScopeMode.ALL -> safeTools
            ToolScopeMode.CORE -> safeTools.filter { it.name in CORE_TOOLS }
            ToolScopeMode.CONTEXTUAL -> {
                val allowed = LinkedHashSet<String>()
                allowed.addAll(SCALE_ALWAYS_TOOLS)

                when (activeCluster.trim().uppercase(Locale.US)) {
                    "COMMERCE" -> allowed.addAll(COMMERCE_TOOLS)
                    "LIBRARY" -> {
                        allowed.addAll(LIBRARY_TOOLS)
                        allowed.addAll(RECIPE_TOOLS)
                    }
                    "COCKPIT" -> {
                        allowed.addAll(FORMULA_TOOLS)
                        allowed.add("measurement_log_save")
                    }
                    "BARISTA" -> {
                        allowed.addAll(BARISTA_TOOLS)
                        allowed.add("maker_get_thermal_risk")
                        allowed.add("app_navigate")
                    }
                    else -> {
                        allowed.addAll(ASSISTANT_CORE_TOOLS)
                    }
                }

                val q = buildString {
                    append(userQuery.trim())
                    if (recentContextText.isNotBlank()) {
                        append(' ')
                        append(recentContextText.trim())
                    }
                }.trim().lowercase(Locale.US)
                if (q.isNotEmpty()) {
                    if (PRICE_KEYWORDS.any { q.contains(it) }) {
                        allowed.addAll(COMMERCE_TOOLS.filter { it.startsWith("price_") || it.startsWith("commerce_") })
                    }
                    if (VESSEL_KEYWORDS.any { q.contains(it) }) allowed.addAll(COMMERCE_TOOLS.filter { it.startsWith("container_") })
                    if (NOTE_KEYWORDS.any { q.contains(it) }) {
                        allowed.addAll(listOf("note_save", "note_get", "note_list", "note_search", "note_update", "note_append", "note_delete", "measurement_get_recent", "measurement_log_save"))
                    }
                    if (MEMORY_KEYWORDS.any { q.contains(it) }) {
                        allowed.addAll(listOf("memory_save", "memory_list", "memory_delete", "pattern_get_summary"))
                    }
                    if (FORMULA_KEYWORDS.any { q.contains(it) }) allowed.addAll(FORMULA_TOOLS)
                    if (BARISTA_KEYWORDS.any { q.contains(it) }) allowed.addAll(BARISTA_TOOLS)
                    if (RECIPE_KEYWORDS.any { q.contains(it) }) {
                        allowed.addAll(RECIPE_TOOLS)
                        allowed.addAll(listOf("note_save", "note_get", "note_list"))
                    }
                    if (DIAG_KEYWORDS.any { q.contains(it) }) allowed.addAll(DIAG_TOOLS)
                    if (visionEnabled && VISION_KEYWORDS.any { q.contains(it) }) allowed.addAll(VISION_TOOLS)
                }

                safeTools.filter { it.name in allowed }
            }
        }
    }

    /**
     * Parses a tool JSON schema and normalizes type names (`lowercaseTypes = true` for OpenAI/JSON Schema,
     * `false` keeps uppercase for Gemini `functionDeclarations`). Recursively normalizes `properties` and array `items`.
     */
    fun normalizeSchema(
        rawSchemaJson: String,
        lowercaseTypes: Boolean,
        compact: Boolean,
    ): JSONObject {
        val fallbackType = if (lowercaseTypes) "object" else "OBJECT"
        val schema = runCatching { JSONObject(rawSchemaJson) }
            .getOrElse { JSONObject().put("type", fallbackType).put("properties", JSONObject()) }
        normalizeNode(schema, lowercaseTypes = lowercaseTypes, stripDescription = false, compactNested = compact)
        return schema
    }

    private fun normalizeNode(
        node: JSONObject,
        lowercaseTypes: Boolean,
        stripDescription: Boolean,
        compactNested: Boolean,
    ) {
        if (node.has("type")) {
            val t = node.optString("type")
            if (t.isNotBlank()) {
                node.put("type", if (lowercaseTypes) t.lowercase(Locale.US) else t.uppercase(Locale.US))
            }
        }
        if (stripDescription && node.has("description")) {
            val d = node.optString("description")
            if (d.length > 120) {
                node.put("description", d.take(117).trimEnd() + "...")
            }
        }
        val itemsObj = node.optJSONObject("items")
        if (itemsObj != null) {
            normalizeNode(
                node = itemsObj,
                lowercaseTypes = lowercaseTypes,
                stripDescription = stripDescription,
                compactNested = compactNested,
            )
        }
        val props = node.optJSONObject("properties") ?: return
        val keys = props.keys()
        while (keys.hasNext()) {
            val child = props.optJSONObject(keys.next()) ?: continue
            normalizeNode(
                node = child,
                lowercaseTypes = lowercaseTypes,
                stripDescription = compactNested,
                compactNested = compactNested,
            )
        }
    }

    fun compactDescription(description: String, compact: Boolean): String {
        val clean = description.trim()
        if (!compact || clean.length <= 180) return clean
        return clean.take(177).trimEnd() + "..."
    }
}
