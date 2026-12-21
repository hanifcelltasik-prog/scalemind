package com.scalemind.core.ai.backend

import com.scalemind.core.ai.contract.AgentBackend
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentConfig
import com.scalemind.core.ai.contract.AgentEmotion
import com.scalemind.core.ai.contract.AgentEvent
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.AgentTool
import com.scalemind.core.ai.contract.ListenMode
import com.scalemind.core.ai.proactive.ContainerAndPriceMatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/**
 * Pure deterministic bilingual (EN/ID) offline backend (< 150ms latency, $0 cost, 100% offline).
 * Routes voice/text commands directly to ScaleToolRegistry and replies via local Android TextToSpeech.
 */
class OfflineCommandBackend : AgentBackend {
    override val backendType: AgentBackendType = AgentBackendType.OFFLINE_LOCAL

    private val _events = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 64)
    override val events: Flow<AgentEvent> = _events.asSharedFlow()

    private var activeLang = "id"
    private var pendingUserIntent: ParsedIntent? = null

    /**
     * Phase 2 extension hook: on-device trained intent classifier (e.g. OfflineIntentTrainer)
     * plugs in here without replacing deterministic rules or safety deny-list checks.
     */
    var fallbackIntentMatcher: ((input: String, lang: String) -> ParsedIntent?)? = null

    /**
     * Optional disambiguation hook called when the trained classifier has medium confidence
     * (active learning: prompts user with 1-tap intent chips instead of guessing blindly).
     */
    var onLowConfidenceDisambiguate: ((input: String, lang: String) -> Boolean)? = null

    override suspend fun connect(config: AgentConfig, tools: List<AgentTool>) {
        activeLang = config.languageTag
        _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
        _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.HAPPY))
        val greeting = if (isId()) {
            "Mode offline aktif. Bilang 'tare', 'berapa beratnya', 'suhu', 'ganti ke oz', atau 'timer mulai'."
        } else {
            "Offline mode ready. Say 'tare', 'weight', 'temperature', 'switch to oz', or 'start timer'."
        }
        _events.tryEmit(AgentEvent.AssistantTranscript(greeting))
    }

    override suspend fun startListening(mode: ListenMode) {
        _events.tryEmit(AgentEvent.StateChanged(AgentState.LISTENING))
        _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.SURPRISED))
    }

    override suspend fun stopListening() {
        _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
    }

    override suspend fun sendAudioPcm16(samples: ByteArray) {
        // Offline backend relies on Android SpeechRecognizer or text input rather than raw PCM streaming.
    }

    override suspend fun sendTextMessage(text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        _events.tryEmit(AgentEvent.UserTranscript(cleaned, isFinal = true))
        _events.tryEmit(AgentEvent.StateChanged(AgentState.THINKING))
        _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.THINKING))

        val intent = parseIntent(cleaned, activeLang)
            ?: fallbackIntentMatcher?.invoke(cleaned, activeLang)
        pendingUserIntent = intent
        if (intent == null) {
            if (onLowConfidenceDisambiguate?.invoke(cleaned, activeLang) == true) {
                return
            }
            val reply = if (isId()) {
                "Maaf, perintah offline belum dikenali. Coba: tare, berat, suhu, ganti ke oz/gram/ml, mulai timer, atau rasio resin 2:1."
            } else {
                "Offline command not recognized. Try: tare, weight, temperature, switch to oz/g/ml, start timer, or resin ratio 2:1."
            }
            emitReply(reply, AgentEmotion.NEUTRAL)
            return
        }

        if (intent.blockedReason != null) {
            emitReply(intent.blockedReason, AgentEmotion.ALERT)
            pendingUserIntent = null
            return
        }

        _events.tryEmit(
            AgentEvent.ToolCallRequested(
                callId = "offline-${UUID.randomUUID()}",
                toolName = intent.toolName,
                argsJson = intent.argsJson,
            ),
        )
    }

    override suspend fun injectSystemContext(contextNote: String) {
        if (contextNote.isBlank()) return
        val alert = contextNote.contains("THERMAL", ignoreCase = true) ||
            contextNote.contains("60", ignoreCase = true)
        emitReply(contextNote, if (alert) AgentEmotion.ALERT else AgentEmotion.SURPRISED)
    }

    override suspend fun sendToolResult(callId: String, toolName: String, resultJson: String) {
        val obj = runCatching { JSONObject(resultJson) }.getOrNull()
        val ok = obj?.optBoolean("ok", true) ?: true
        val reply = formatToolReply(toolName, obj, ok)
        emitReply(reply, if (ok) AgentEmotion.HAPPY else AgentEmotion.ALERT)
        pendingUserIntent = null
    }

    override suspend fun abort(reason: String) {
        _events.tryEmit(AgentEvent.AudioOutputStopped)
        _events.tryEmit(AgentEvent.StateChanged(AgentState.IDLE))
        _events.tryEmit(AgentEvent.EmotionChanged(AgentEmotion.NEUTRAL))
    }

    override suspend fun disconnect() {
        _events.tryEmit(AgentEvent.StateChanged(AgentState.DISCONNECTED))
    }

    private fun emitReply(text: String, emotion: AgentEmotion) {
        _events.tryEmit(AgentEvent.EmotionChanged(emotion))
        _events.tryEmit(AgentEvent.AssistantTranscript(text))
        _events.tryEmit(AgentEvent.SpeakTextLocally(text))
        _events.tryEmit(AgentEvent.StateChanged(if (emotion == AgentEmotion.ALERT) AgentState.ALERT else AgentState.IDLE))
    }

    private fun formatToolReply(toolName: String, obj: JSONObject?, ok: Boolean): String {
        if (!ok || obj == null) {
            val err = obj?.optString("message").orEmpty().ifBlank { obj?.optString("error").orEmpty() }
            return if (isId()) "Gagal menjalankan $toolName: $err" else "Failed to run $toolName: $err"
        }
        return when (toolName) {
            "scale_tare" -> if (isId()) "Timbangan sudah di-tare ke nol." else "Scale tared to zero."
            "scale_get_status" -> {
                val w = obj.optDouble("weight_g", 0.0)
                val unit = obj.optString("unit", "g")
                val stable = if (obj.optBoolean("stable", false)) {
                    if (isId()) "stabil" else "stable"
                } else {
                    if (isId()) "dinamis" else "moving"
                }
                val temp = if (obj.has("temp_c") && !obj.isNull("temp_c")) {
                    val t = obj.optDouble("temp_c")
                    if (isId()) ", suhu %.1f derajat".format(Locale.US, t) else ", temp %.1f C".format(Locale.US, t)
                } else ""
                val unitNote = if (unit.isNotBlank() && !unit.equals("g", ignoreCase = true)) {
                    if (isId()) " (mode $unit)" else " ($unit mode)"
                } else ""
                if (isId()) {
                    "Berat saat ini %.2f gram$unitNote, status %s%s.".format(Locale.US, w, stable, temp)
                } else {
                    "Current weight is %.2f grams$unitNote, %s%s.".format(Locale.US, w, stable, temp)
                }
            }
            "scale_set_unit" -> {
                val unit = obj.optString("unit", "g")
                if (isId()) "Satuan tampilan diubah ke $unit." else "Display unit changed to $unit."
            }
            "scale_hold_toggle" -> {
                val held = obj.optBoolean("held", false)
                if (isId()) {
                    if (held) "Layar bobot dikunci (HOLD)." else "Layar bobot kembali live."
                } else {
                    if (held) "Weight display held." else "Weight display live."
                }
            }
            "scale_timer_control" -> {
                val action = obj.optString("action", "toggle")
                if (isId()) "Timer: $action." else "Timer: $action."
            }
            "maker_get_thermal_risk" -> {
                if (obj.isNull("temp_c")) {
                    if (isId()) "Probe suhu DS18B20 tidak terpasang." else "DS18B20 thermal probe is not attached."
                } else {
                    val t = obj.optDouble("temp_c")
                    val risk = obj.optString("risk", "NORMAL")
                    if (isId()) {
                        "Suhu %.1f °C, status risiko %s.".format(Locale.US, t, risk)
                    } else {
                        "Temperature %.1f °C, risk status %s.".format(Locale.US, t, risk)
                    }
                }
            }
            "maker_calc_resin_ratio" -> {
                val a = obj.optDouble("part_a_g", 0.0)
                val b = obj.optDouble("part_b_g", 0.0)
                if (isId()) {
                    "Untuk Part A %.1f g, tambahkan Part B %.1f g.".format(Locale.US, a, b)
                } else {
                    "For Part A %.1f g, add %.1f g of Part B.".format(Locale.US, a, b)
                }
            }
            "culinary_scale_bakers_formula" -> {
                val flour = obj.optDouble("flour_g", 0.0)
                val water = obj.optDouble("water_g", 0.0)
                val salt = obj.optDouble("salt_g", 0.0)
                val yeast = obj.optDouble("yeast_g", 0.0)
                if (isId()) {
                    "Tepung %.0f g -> Air %.1f g, Garam %.1f g, Ragi %.1f g.".format(Locale.US, flour, water, salt, yeast)
                } else {
                    "Flour %.0f g -> Water %.1f g, Salt %.1f g, Yeast %.1f g.".format(Locale.US, flour, water, salt, yeast)
                }
            }
            "scale_ping" -> {
                val uptime = obj.optLong("uptime_s", -1L)
                val rate = obj.optInt("rate_hz", 20)
                val heapKb = obj.optLong("heap_free", 0L) / 1024L
                val rtt = obj.optLong("rtt_ms", -1L)
                if (uptime >= 0L) {
                    if (isId()) {
                        "Link aktif (RTT %d ms). Uptime %d dtk, rate %d Hz, heap bebas %d KB.".format(Locale.US, rtt, uptime, rate, heapKb)
                    } else {
                        "Link alive (RTT %d ms). Uptime %ds, rate %d Hz, free heap %d KB.".format(Locale.US, rtt, uptime, rate, heapKb)
                    }
                } else {
                    if (isId()) "Perintah PING terkirim ke timbangan." else "PING sent to scale."
                }
            }
            "scale_get_device_health" -> {
                val fw = obj.optString("fw", "?")
                val hx = if (obj.optBoolean("hx711", false)) "OK" else "ERR"
                val tempOk = if (obj.optBoolean("temp_ok", false)) {
                    if (isId()) "terpasang" else "attached"
                } else {
                    if (isId()) "tidak terpasang" else "detached"
                }
                val rate = obj.optInt("rate_hz", 20)
                val heapKb = obj.optLong("heap_free", 0L) / 1024L
                val part = obj.optString("part", "?")
                if (isId()) {
                    "Firmware %s (%s), HX711 %s, DS18B20 %s, rate %d Hz, heap bebas %d KB.".format(Locale.US, fw, part, hx, tempOk, rate, heapKb)
                } else {
                    "Firmware %s (%s), HX711 %s, DS18B20 %s, rate %d Hz, free heap %d KB.".format(Locale.US, fw, part, hx, tempOk, rate, heapKb)
                }
            }
            "scale_set_stream_rate" -> {
                val hz = obj.optInt("hz", 20)
                if (isId()) "Frekuensi stream diubah ke $hz Hz." else "Stream rate set to $hz Hz."
            }
            "memory_save" -> {
                val key = obj.optString("key", "")
                if (isId()) "Siap, saya simpan ke memori: $key." else "Saved to memory: $key."
            }
            "memory_list" -> {
                val arr = obj.optJSONArray("memories")
                if (arr == null || arr.length() == 0) {
                    if (isId()) "Belum ada memori tersimpan." else "No saved memories yet."
                } else {
                    val items = (0 until minOf(arr.length(), 4)).joinToString("; ") { i ->
                        val m = arr.getJSONObject(i)
                        "${m.optString("key")}: ${m.optString("content")}"
                    }
                    if (isId()) "Saya ingat ${arr.length()} hal: $items" else "I remember ${arr.length()} items: $items"
                }
            }
            "memory_delete" -> if (isId()) "Memori sudah dihapus." else "Memory deleted."
            "note_save" -> {
                val title = obj.optString("title", "Catatan")
                if (isId()) "Catatan '$title' tersimpan." else "Note '$title' saved."
            }
            "note_update" -> {
                val title = obj.optString("title", "Catatan")
                if (isId()) "Catatan '$title' diperbarui." else "Note '$title' updated."
            }
            "price_save" -> {
                val name = obj.optString("display_name", "")
                val price = obj.optLong("price_per_base_unit", 0L)
                val unit = obj.optString("base_unit_label", "kg")
                val curr = obj.optString("currency", "IDR")
                val fmt = ContainerAndPriceMatcher.formatCurrency(price, curr)
                if (isId()) "Siap, harga $name disimpan: $fmt/$unit." else "Saved price for $name: $fmt/$unit."
            }
            "price_calculate_live" -> {
                val name = obj.optString("display_name", "")
                val total = obj.optLong("estimated_total", 0L)
                val netG = obj.optDouble("net_weight_g", 0.0)
                val curr = obj.optString("currency", "IDR")
                val fmt = ContainerAndPriceMatcher.formatCurrency(total, curr)
                if (isId()) {
                    "Estimasi $name (%.1f g): %s.".format(Locale.US, netG, fmt)
                } else {
                    "Estimated $name (%.1f g): %s.".format(Locale.US, netG, fmt)
                }
            }
            "price_lookup" -> {
                val arr = obj.optJSONArray("prices")
                if (arr == null || arr.length() == 0) {
                    if (isId()) "Belum ada harga tersimpan." else "No saved item prices yet."
                } else {
                    val items = (0 until minOf(arr.length(), 4)).joinToString("; ") { i ->
                        val p = arr.getJSONObject(i)
                        val fmt = ContainerAndPriceMatcher.formatCurrency(p.optLong("price_per_base_unit", 0L), p.optString("currency", "IDR"))
                        "${p.optString("display_name")} $fmt/${p.optString("base_unit_label", "kg")}"
                    }
                    if (isId()) "Harga tersimpan: $items" else "Saved prices: $items"
                }
            }
            "price_delete" -> if (isId()) "Harga barang sudah dihapus." else "Item price deleted."
            "container_save_current" -> {
                val name = obj.optString("name", "")
                val tareG = obj.optDouble("tare_g", 0.0)
                if (isId()) {
                    "Wadah '$name' disimpan (%.1f g).".format(Locale.US, tareG)
                } else {
                    "Container '$name' saved (%.1f g).".format(Locale.US, tareG)
                }
            }
            "container_list" -> {
                val arr = obj.optJSONArray("containers")
                if (arr == null || arr.length() == 0) {
                    if (isId()) "Belum ada profil wadah tersimpan." else "No container profiles saved yet."
                } else {
                    val items = (0 until minOf(arr.length(), 4)).joinToString("; ") { i ->
                        val c = arr.getJSONObject(i)
                        "%s (%.1fg)".format(Locale.US, c.optString("name"), c.optDouble("tare_g", 0.0))
                    }
                    if (isId()) "Profil wadah: $items" else "Saved containers: $items"
                }
            }
            "container_delete" -> if (isId()) "Profil wadah sudah dihapus." else "Container profile deleted."
            "recipe_start_from_note" -> {
                val title = obj.optString("title", "Resep")
                val steps = obj.optInt("step_count", 0)
                if (isId()) "Resep '$title' dimulai ($steps langkah)." else "Recipe '$title' started ($steps steps)."
            }
            "recipe_control" -> {
                val fb = obj.optString("feedback", "")
                val status = obj.optString("status", "")
                if (fb.isNotBlank()) fb else if (isId()) "Status resep: $status." else "Recipe status: $status."
            }
            "recipe_get_progress" -> {
                val summary = obj.optString("summary", "")
                val fb = obj.optString("feedback", "")
                if (summary.isBlank()) {
                    if (isId()) "Tidak ada resep yang sedang berjalan." else "No recipe is currently running."
                } else {
                    "$summary. $fb".trim()
                }
            }
            "offline_ai_feedback" -> if (isId()) {
                "Terima kasih! AI offline sudah belajar dari koreksi kamu."
            } else {
                "Thanks! Offline AI learned from your correction."
            }
            "note_list", "note_search" -> {
                val arr = obj.optJSONArray("notes")
                if (arr == null || arr.length() == 0) {
                    if (isId()) "Tidak ada catatan ditemukan." else "No notes found."
                } else {
                    val items = (0 until minOf(arr.length(), 4)).joinToString("; ") { i ->
                        arr.getJSONObject(i).optString("title")
                    }
                    if (isId()) "Ditemukan ${arr.length()} catatan: $items" else "Found ${arr.length()} notes: $items"
                }
            }
            "pattern_get_summary" -> {
                val arr = obj.optJSONArray("patterns")
                if (arr == null || arr.length() == 0) {
                    if (isId()) "Belum cukup data pola. Simpan beberapa log timbangan dulu." else "Not enough usage data yet. Save a few scale logs first."
                } else {
                    val items = (0 until minOf(arr.length(), 3)).joinToString("; ") { i ->
                        val p = arr.getJSONObject(i)
                        "${p.optString("label")} (${p.optInt("count")}x)"
                    }
                    if (isId()) "Pola teratas: $items" else "Top patterns: $items"
                }
            }
            else -> obj.optString("summary").ifBlank { resultOrDefault(obj) }
        }
    }

    private fun resultOrDefault(obj: JSONObject): String =
        if (isId()) "Selesai: $obj" else "Done: $obj"

    private fun isId(): Boolean = activeLang == "id" || activeLang == "in"

    data class ParsedIntent(
        val toolName: String,
        val argsJson: String = "{}",
        val blockedReason: String? = null,
    )

    companion object {
        private val RATIO_REGEX = Regex("(\\d+(?:\\.\\d+)?)\\s*[:/]\\s*(\\d+(?:\\.\\d+)?)")
        private val NUMBER_REGEX = Regex("(\\d+(?:\\.\\d+)?)")

        fun parseIntent(input: String, lang: String = "id"): ParsedIntent? {
            val q = input.trim().lowercase(Locale.US)
            val isId = lang == "id" || lang == "in"

            // Safety policy: explain refusal immediately for calibration / factory reset / OTA
            if (q.contains("kalibrasi") || q.contains("calibrate") ||
                q.contains("factory reset") || q.contains("reset pabrik") ||
                Regex("\\bota(?:_begin|_confirm)?\\b").containsMatchIn(q)
            ) {
                return ParsedIntent(
                    toolName = "blocked",
                    blockedReason = if (isId) {
                        "Demi keamanan, kalibrasi, reset pabrik, dan OTA tidak boleh lewat suara. Gunakan menu Wizard Kalibrasi manual."
                    } else {
                        "For safety, calibration, factory reset, and OTA cannot run by voice. Use the manual Calibration Wizard."
                    },
                )
            }

            // Smart container & item price commands (checked BEFORE generic note/log rules)
            ContainerAndPriceMatcher.parsePriceCommand(input)?.let { parsed ->
                return ParsedIntent(
                    toolName = "price_save",
                    argsJson = JSONObject()
                        .put("display_name", parsed.displayName)
                        .put("item_key", parsed.itemKey)
                        .put("price_per_base_unit", parsed.pricePerBaseUnit)
                        .put("base_unit_grams", parsed.baseUnitGrams.toDouble())
                        .put("base_unit_label", parsed.baseUnitLabel)
                        .put("currency", parsed.currency)
                        .toString(),
                )
            }

            if (q.contains("daftar harga") || q.contains("lihat harga") || q.contains("list price") || q.contains("show price")) {
                return ParsedIntent("price_lookup")
            }

            if (q.contains("berapa harga") || q.contains("hitung harga") || q.contains("total harga") ||
                q.contains("how much") || q.contains("price of")
            ) {
                val cleanedItem = q
                    .replace(Regex("^(berapa\\s+harga|hitung\\s+harga|total\\s+harga|how\\s+much\\s+(?:is|for)|price\\s+of)\\s*"), "")
                    .replace(Regex("\\s*(ini|sekarang|now|this|\\?)$"), "")
                    .trim()
                return ParsedIntent(
                    "price_calculate_live",
                    JSONObject().put("query", cleanedItem).toString(),
                )
            }

            if (q.startsWith("hapus harga ") || q.startsWith("delete price ")) {
                val target = input.trim()
                    .replaceFirst(Regex("^(hapus\\s+harga|delete\\s+price)\\s+", RegexOption.IGNORE_CASE), "")
                    .trim()
                if (target.isNotEmpty()) {
                    return ParsedIntent("price_delete", JSONObject().put("query", target).toString())
                }
            }

            ContainerAndPriceMatcher.parseContainerCommand(input)?.let { parsed ->
                return when (parsed.action) {
                    "LIST" -> ParsedIntent("container_list")
                    "DELETE" -> ParsedIntent(
                        "container_delete",
                        JSONObject().put("container_key", parsed.containerKey).toString(),
                    )
                    else -> ParsedIntent(
                        "container_save_current",
                        JSONObject().put("name", parsed.name).put("container_key", parsed.containerKey).toString(),
                    )
                }
            }

            if (q.startsWith("mulai resep") || q.startsWith("jalankan resep") || q.startsWith("start recipe") || q.startsWith("run recipe")) {
                val target = input.trim()
                    .replaceFirst(Regex("^(?:mulai|jalankan|start|run)\\s+resep|^(?:start|run)\\s+recipe", RegexOption.IGNORE_CASE), "")
                    .trim()
                return ParsedIntent("recipe_start_from_note", JSONObject().put("query", target).toString())
            }

            if (q.contains("langkah berikutnya") || q.contains("step berikutnya") || q == "next step" || q == "next") {
                return ParsedIntent("recipe_control", JSONObject().put("action", "next").toString())
            }

            if (q.contains("ulang langkah") || q.contains("kembali langkah") || q == "previous step" || q == "prev step") {
                return ParsedIntent("recipe_control", JSONObject().put("action", "prev").toString())
            }

            if (q.contains("jeda resep") || q.contains("pause recipe")) {
                return ParsedIntent("recipe_control", JSONObject().put("action", "pause").toString())
            }

            if (q.contains("lanjut resep") || q.contains("resume recipe")) {
                return ParsedIntent("recipe_control", JSONObject().put("action", "resume").toString())
            }

            if (q.contains("selesai resep") || q.contains("stop resep") || q.contains("complete recipe")) {
                return ParsedIntent("recipe_control", JSONObject().put("action", "complete").toString())
            }

            if (q.contains("skala ") && (q.contains("x") || q.contains("kali") || q.contains("porsi"))) {
                val factor = NUMBER_REGEX.find(q)?.groupValues?.get(1)?.toDoubleOrNull()
                if (factor != null && factor in 0.2..10.0) {
                    return ParsedIntent("recipe_control", JSONObject().put("action", "scale").put("scale_factor", factor).toString())
                }
            }

            if (q.contains("progres resep") || q.contains("status resep") || q.contains("recipe progress")) {
                return ParsedIntent("recipe_get_progress")
            }

            if (q.contains("tare") || q.contains("nolkan") || q.contains("nol kan") || q == "zero" || q.contains("kosongkan")) {
                return ParsedIntent("scale_tare")
            }

            if (q.contains("hold") || q.contains("bekukan") || q.contains("kunci layar")) {
                return ParsedIntent("scale_hold_toggle")
            }

            if (q.contains("ganti ke") || q.contains("ubah ke") || q.contains("unit") || q.contains("switch to") || q.contains("satuan")) {
                val unit = when {
                    q.contains("oz") || q.contains("ounce") || q.contains("ons") -> "oz"
                    q.contains("lb") || q.contains("pound") || q.contains("pon") -> "lb"
                    q.contains("ml") -> "ml"
                    q.contains("gram") || q.contains(" g") || q.endsWith("g") -> "g"
                    else -> null
                }
                if (unit != null) {
                    return ParsedIntent("scale_set_unit", JSONObject().put("unit", unit).toString())
                }
            }

            if (q.contains("timer") || q.contains("stopwatch") || q.contains("hitung mundur")) {
                val action = when {
                    q.contains("reset") || q.contains("ulang") -> "reset"
                    q.contains("stop") || q.contains("pause") || q.contains("henti") || q.contains("jeda") -> "pause"
                    else -> "start"
                }
                return ParsedIntent("scale_timer_control", JSONObject().put("action", action).toString())
            }

            if (q.contains("resin") || q.contains("epoxy")) {
                val match = RATIO_REGEX.find(q)
                val a = match?.groupValues?.get(1)?.toDoubleOrNull() ?: 2.0
                val b = match?.groupValues?.get(2)?.toDoubleOrNull() ?: 1.0
                return ParsedIntent(
                    "maker_calc_resin_ratio",
                    JSONObject().put("ratio_a", a).put("ratio_b", b).toString(),
                )
            }

            if (q.contains("roti") || q.contains("tepung") || q.contains("baker") || q.contains("dough") || q.contains("hidrasi")) {
                val hydr = NUMBER_REGEX.find(q)?.groupValues?.get(1)?.toDoubleOrNull() ?: 68.0
                return ParsedIntent(
                    "culinary_scale_bakers_formula",
                    JSONObject().put("water_pct", hydr.coerceIn(30.0, 120.0)).toString(),
                )
            }

            if (q.contains("suhu") || q.contains("temp") || q.contains("panas") || q.contains("thermal")) {
                return ParsedIntent("maker_get_thermal_risk")
            }

            if (q.contains("ping") || q.contains("cek koneksi") || q.contains("check connection") || q.contains("link health")) {
                return ParsedIntent("scale_ping")
            }

            if (q.contains("kondisi perangkat") || q.contains("cek perangkat") || q.contains("device health") ||
                q.contains("sys info") || q.contains("sysinfo") || q.contains("firmware") || q.contains("heap")
            ) {
                return ParsedIntent("scale_get_device_health")
            }

            if (q.contains("hz") || q.contains("stream rate") || q.contains("frekuensi stream") ||
                q.contains("hemat daya") || q.contains("power save")
            ) {
                val num = NUMBER_REGEX.find(q)?.groupValues?.get(1)?.toIntOrNull()
                val hz = when {
                    num == 5 || q.contains("hemat daya") || q.contains("power save") -> 5
                    num == 10 -> 10
                    num == 20 -> 20
                    else -> 20
                }
                return ParsedIntent("scale_set_stream_rate", JSONObject().put("hz", hz).toString())
            }

            if (q.contains("apa yang kamu ingat") || q.contains("daftar memori") || q.contains("lihat memori") ||
                q.contains("what do you remember") || q.contains("show memories") || q == "memori" || q == "memory"
            ) {
                return ParsedIntent("memory_list")
            }

            if (q.startsWith("ingat ") || q.startsWith("ingat bahwa ") || q.startsWith("remember ") || q.startsWith("remember that ")) {
                val content = input.trim()
                    .replaceFirst(Regex("^(ingat\\s+bahwa|ingat|remember\\s+that|remember)\\s+", RegexOption.IGNORE_CASE), "")
                    .trim()
                if (content.isNotEmpty()) {
                    val key = content.lowercase(Locale.US).split(Regex("\\s+")).take(3).joinToString("_").take(32)
                    return ParsedIntent(
                        "memory_save",
                        JSONObject().put("key", key).put("content", content).put("category", "CONTEXT").toString(),
                    )
                }
            }

            if (q.startsWith("lupakan ") || q.startsWith("hapus memori ") || q.startsWith("forget ")) {
                val target = input.trim()
                    .replaceFirst(Regex("^(lupakan|hapus\\s+memori|forget)\\s+", RegexOption.IGNORE_CASE), "")
                    .trim()
                if (target.isNotEmpty()) {
                    return ParsedIntent("memory_delete", JSONObject().put("key", target).toString())
                }
            }

            if (q.contains("cari catatan") || q.contains("search note")) {
                val query = input.trim()
                    .replaceFirst(Regex("^(cari\\s+catatan|search\\s+notes?)\\s+", RegexOption.IGNORE_CASE), "")
                    .trim()
                return ParsedIntent("note_search", JSONObject().put("query", query).toString())
            }

            if (q.contains("lihat catatan") || q.contains("daftar catatan") || q.contains("show notes") || q.contains("list notes")) {
                return ParsedIntent("note_list")
            }

            if (q.startsWith("catat ") || q.startsWith("buat catatan ") || q.startsWith("take a note ") || q.startsWith("note ")) {
                val body = input.trim()
                    .replaceFirst(Regex("^(buat\\s+catatan|catat|take\\s+a\\s+note|notes?)\\s*[:\\-]?\\s*", RegexOption.IGNORE_CASE), "")
                    .trim()
                if (body.isNotEmpty()) {
                    val title = body.split(Regex("\\s+")).take(4).joinToString(" ").take(36)
                    return ParsedIntent(
                        "note_save",
                        JSONObject().put("title", title).put("body", body).put("attach_live_scale", true).toString(),
                    )
                }
            }

            if (q.contains("pola saya") || q.contains("kebiasaan") || q.contains("my pattern") || q.contains("my habit")) {
                return ParsedIntent("pattern_get_summary")
            }

            if (q.contains("berat") || q.contains("weight") || q.contains("status") || q.contains("gram") || q.contains("timbangan")) {
                return ParsedIntent("scale_get_status")
            }

            if (q.contains("simpan") || q.contains("catat") || q.contains("log")) {
                return ParsedIntent(
                    "measurement_log_save",
                    JSONObject().put("label", input.take(40)).put("category", "GENERAL").toString(),
                )
            }

            return null
        }
    }
}
