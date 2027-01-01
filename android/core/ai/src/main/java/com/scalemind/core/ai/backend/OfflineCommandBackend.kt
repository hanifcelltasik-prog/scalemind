package com.scalemind.core.ai.backend

import com.scalemind.core.ai.contract.AgentBackend
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentConfig
import com.scalemind.core.ai.contract.AgentEmotion
import com.scalemind.core.ai.contract.AgentEvent
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.AgentTool
import com.scalemind.core.ai.contract.ListenMode
import com.scalemind.core.ai.offline.OfflineSlotExtractor
import com.scalemind.core.ai.proactive.ContainerAndPriceMatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONArray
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

    /**
     * Provides the most recent assistant message text so offline commands like
     * "catat hasil tadi" or "masukkan harga tadi ke niaga" work without cloud tokens.
     */
    var lastAssistantMessageProvider: (() -> String?)? = null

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

        val lastAssistant = lastAssistantMessageProvider?.invoke()
        val rawIntent = parseIntent(cleaned, activeLang, lastAssistant)
            ?: fallbackIntentMatcher?.invoke(cleaned, activeLang)?.let { learned ->
                if (learned.blockedReason == null && learned.argsJson.isBlank() || learned.argsJson == "{}") {
                    learned.copy(argsJson = OfflineSlotExtractor.extract(learned.toolName, cleaned, activeLang))
                } else {
                    learned
                }
            }
        val intent = rawIntent
        pendingUserIntent = intent
        if (intent == null) {
            if (onLowConfidenceDisambiguate?.invoke(cleaned, activeLang) == true) {
                return
            }
            val reply = if (isId()) {
                "Perintah offline belum dikenali. Coba: tare, berat, suhu, ganti ke oz/gram/ml, mulai timer, rasio resin 2:1, daftar harga, atau ketik 'bantuan'. Kamu juga bisa melatih frasa ini di Pustaka > Otak AI."
            } else {
                "Offline command not recognized. Try: tare, weight, temperature, switch to oz/g/ml, start timer, resin ratio 2:1, list prices, or type 'help'. You can also teach this phrase in Library > AI Brain."
            }
            emitReply(reply, AgentEmotion.NEUTRAL)
            return
        }

        if (intent.blockedReason != null) {
            emitReply(intent.blockedReason, AgentEmotion.ALERT)
            pendingUserIntent = null
            return
        }

        if (intent.toolName == "help") {
            val helpText = if (isId()) {
                "Mode offline siap membantu: tare, cek berat, cek suhu, ganti satuan (g, oz, lb, ml), hold, timer, rasio resin 2:1, rumus roti 68%, simpan atau lihat harga Niaga, kelola keranjang, simpan atau lihat catatan, memori, resep langkah demi langkah, dan cek koneksi. Latih frasa pribadimu di Pustaka menu Otak AI."
            } else {
                "Offline mode can run: tare, weight, temperature, switch unit (g, oz, lb, ml), hold, timer, resin ratio 2:1, baker's formula 68%, save or list Commerce prices, manage cart, save or list notes, memories, step-by-step recipes, and link ping. Teach custom phrases in Library > AI Brain."
            }
            emitReply(helpText, AgentEmotion.HAPPY)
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
            "note_append" -> {
                val title = obj.optString("title", "Catatan")
                if (isId()) "Isi ditambahkan ke catatan '$title'." else "Appended to note '$title'."
            }
            "note_get" -> {
                val title = obj.optString("title", "Catatan")
                val body = obj.optString("body", "")
                "$title: ${body.take(220)}"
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
            "price_save_batch" -> {
                val count = obj.optInt("saved_count", 0)
                val names = obj.optString("summary", "")
                if (isId()) {
                    "Siap, $count harga barang disimpan ke daftar Niaga${if (names.isNotBlank()) ": $names" else "."}"
                } else {
                    "Saved $count item prices to Commerce${if (names.isNotBlank()) ": $names" else "."}"
                }
            }
            "commerce_select_item" -> {
                val name = obj.optString("display_name", "")
                if (isId()) "Barang Niaga aktif: $name." else "Active Commerce item: $name."
            }
            "commerce_cart_add" -> {
                val name = obj.optString("item_name", "Item")
                val total = obj.optLong("total_amount", 0L)
                val curr = obj.optString("currency", "IDR")
                val fmt = ContainerAndPriceMatcher.formatCurrency(total, curr)
                if (isId()) "$name ($fmt) ditambahkan ke keranjang Niaga." else "Added $name ($fmt) to Commerce cart."
            }
            "commerce_cart_list" -> {
                val count = obj.optInt("count", 0)
                val sub = obj.optLong("subtotal", 0L)
                val fmt = ContainerAndPriceMatcher.formatCurrency(sub, "IDR")
                if (isId()) "Keranjang Niaga: $count item (Subtotal $fmt)." else "Commerce cart: $count items (Subtotal $fmt)."
            }
            "commerce_cart_checkout" -> {
                val count = obj.optInt("committed_count", 0)
                if (isId()) "$count transaksi keranjang disimpan ke Riwayat Niaga." else "Saved $count cart items to Commerce history."
            }
            "commerce_cart_clear" -> if (isId()) "Keranjang Niaga dikosongkan." else "Commerce cart cleared."
            "barista_get_brew_metrics" -> {
                val mode = obj.optString("mode", "POUR_OVER")
                val state = obj.optString("state", "IDLE")
                val dose = obj.optDouble("dose_g", 0.0)
                val target = obj.optDouble("target_water_g", 0.0)
                val ratio = obj.optDouble("ratio", 15.0)
                val current = obj.optDouble("current_weight_g", 0.0)
                val flow = obj.optDouble("flow_gs", 0.0)
                if (isId()) {
                    "Barista (%s | %s): %.1f/%.0f g (dosis %.1f g, 1:%.0f), flow %.1f g/s.".format(Locale.US, mode, state, current, target, dose, ratio, flow)
                } else {
                    "Barista (%s | %s): %.1f/%.0f g (dose %.1f g, 1:%.0f), flow %.1f g/s.".format(Locale.US, mode, state, current, target, dose, ratio, flow)
                }
            }
            "barista_set_mode" -> {
                val mode = obj.optString("mode", "POUR_OVER")
                if (isId()) "Mode Barista diubah ke $mode." else "Barista mode set to $mode."
            }
            "barista_configure_brew" -> {
                val dose = obj.optDouble("dose_g", 15.0)
                val target = obj.optDouble("target_water_g", 225.0)
                val ratio = obj.optDouble("ratio", 15.0)
                if (isId()) {
                    "Setelan seduh: %.1f g (1:%.1f), target air %.0f g.".format(Locale.US, dose, ratio, target)
                } else {
                    "Brew configured: %.1f g (1:%.1f), target water %.0f g.".format(Locale.US, dose, ratio, target)
                }
            }
            "barista_brew_control" -> {
                val action = obj.optString("action", "")
                val state = obj.optString("state", "")
                if (isId()) "Kontrol seduh: $action (status $state)." else "Brew control: $action (state $state)."
            }
            "barista_list_recipes" -> {
                val arr = obj.optJSONArray("recipes")
                if (arr == null || arr.length() == 0) {
                    if (isId()) "Belum ada resep Barista." else "No Barista recipes found."
                } else {
                    val names = (0 until minOf(arr.length(), 4)).joinToString(", ") {
                        arr.getJSONObject(it).optString("title")
                    }
                    if (isId()) "Tersedia ${arr.length()} resep: $names." else "Available ${arr.length()} recipes: $names."
                }
            }
            "barista_load_recipe" -> {
                val title = obj.optString("title", "")
                val dose = obj.optDouble("dose_g", 0.0)
                val water = obj.optDouble("target_water_g", 0.0)
                if (isId()) {
                    "Resep '$title' dimuat (%.0fg -> %.0fg).".format(Locale.US, dose, water)
                } else {
                    "Loaded recipe '$title' (%.0fg -> %.0fg).".format(Locale.US, dose, water)
                }
            }
            "barista_save_recipe" -> {
                val title = obj.optString("title", "")
                if (isId()) "Resep Barista '$title' tersimpan." else "Barista recipe '$title' saved."
            }
            "barista_get_recent_sessions" -> {
                val count = obj.optInt("count", 0)
                if (isId()) "Ditemukan $count riwayat seduhan Barista." else "Found $count recent Barista brew sessions."
            }
            "barista_save_session_note" -> {
                val bean = obj.optString("bean", "")
                if (isId()) "Catatan rasa '$bean' diperbarui." else "Updated tasting notes for '$bean'."
            }
            "barista_delete_session" -> if (isId()) "Sesi seduh dihapus." else "Brew session deleted."
            "barista_list_beans" -> {
                val arr = obj.optJSONArray("beans")
                if (arr == null || arr.length() == 0) {
                    if (isId()) "Stok biji kopi masih kosong." else "Coffee bean inventory is empty."
                } else {
                    val names = (0 until minOf(arr.length(), 4)).joinToString(", ") { i ->
                        val b = arr.getJSONObject(i)
                        "${b.optString("name")} (${b.optDouble("remaining_g", 0.0).toInt()}g)"
                    }
                    if (isId()) "Stok biji (${arr.length()}): $names." else "Beans (${arr.length()}): $names."
                }
            }
            "barista_save_bean" -> {
                val name = obj.optString("name", "")
                val w = obj.optDouble("weight_g", 0.0).toInt()
                if (isId()) "Biji '$name' (${w}g) ditambahkan ke stok." else "Added '$name' (${w}g) to bean inventory."
            }
            "barista_select_bean" -> {
                val name = obj.optString("name", "")
                val status = obj.optString("ageing_status", "")
                if (isId()) "Biji aktif: $name ($status)." else "Active bean: $name ($status)."
            }
            "industrial_estimate_pieces" -> {
                val pcs = obj.optInt("estimated_pieces", 0)
                if (isId()) "Perkiraan jumlah: $pcs pcs." else "Estimated count: $pcs pieces."
            }
            "app_navigate" -> {
                val tab = obj.optString("tab", "")
                if (isId()) "Membuka menu $tab." else "Opened $tab."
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
        private val NON_FAST_PATH_WORDS = setOf(
            "catat", "simpan", "tulis", "harga", "niaga", "daftar", "list", "note", "notes",
            "price", "prices", "jelaskan", "kenapa", "mengapa", "bagaimana", "apa", "siapa",
            "explain", "why", "how", "buat", "buatkan", "create", "resep", "recipe", "hasil",
            "tadi", "barusan", "protein", "kalori", "keranjang", "cart", "menu", "dari",
            "yang", "lalu", "kemudian", "setelah", "sebelum", "bandingkan", "compare",
            "analisis", "analisa", "analyze", "cari", "search", "edit", "ubah", "hapus", "delete",
        )

        /**
         * Returns true ONLY for short, unambiguous pure scale/hardware commands (or blocked safety
         * phrases) so Hybrid Offline-First never hijacks Cloud AI general questions or multi-step tasks.
         */
        fun isStrictFastPathCommand(input: String): Boolean {
            val q = input.trim().lowercase(Locale.US)
            if (q.isEmpty()) return false
            if (q.contains("kalibrasi") || q.contains("calibrate") ||
                q.contains("factory reset") || q.contains("reset pabrik") ||
                Regex("\\bota(?:_begin|_confirm)?\\b").containsMatchIn(q)
            ) {
                return true
            }
            val words = q.replace(Regex("[^a-z0-9\\s]"), " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty() || words.size > 5) return false
            if (words.any { it in NON_FAST_PATH_WORDS }) return false
            return true
        }

        fun parseIntent(
            input: String,
            lang: String = "id",
            lastAssistantText: String? = null,
        ): ParsedIntent? {
            val q = input.trim().lowercase(Locale.US)
            val isId = lang == "id" || lang == "in"

            // Help / capability guide
            if (q == "bantuan" || q == "help" || q == "menu" ||
                q.contains("apa yang bisa") || q.contains("daftar perintah") || q.contains("what can you do")
            ) {
                return ParsedIntent("help")
            }

            // Local Vision inspection intent (works offline from latest detection snapshot)
            if (q.contains("lihat apa") || q.contains("ada berapa benda") || q.contains("deteksi apa") ||
                q.contains("benda apa") || q.contains("objek apa") || q.contains("what do you see") ||
                q.contains("how many objects") || q.contains("what is on the scale")
            ) {
                return ParsedIntent("vision_get_latest_detections")
            }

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

            // Direct "save last chatbot reply to Commerce price list" command
            val wantsSaveLastPrices = (q.contains("niaga") || q.contains("daftar harga") || q.contains("list harga") || q.contains("price list")) &&
                (q.contains("tadi") || q.contains("barusan") || q.contains("di atas") || q.contains("tersebut") || q.contains("itu") || q.contains("hasil") || q.contains("those") || q.contains("last")) &&
                (q.contains("tulis") || q.contains("masukkan") || q.contains("simpan") || q.contains("catat") || q.contains("tambah") || q.contains("save") || q.contains("add") || q.contains("write"))
            if (wantsSaveLastPrices && !lastAssistantText.isNullOrBlank()) {
                val extracted = ContainerAndPriceMatcher.extractPriceEntriesFromText(lastAssistantText)
                if (extracted.isNotEmpty()) {
                    return buildBatchPriceIntent(extracted)
                }
            }

            // Direct "save last chatbot reply to Notes" command
            val wantsSaveLastNote = (q.contains("catatan") || q.contains("note")) &&
                (q.contains("tadi") || q.contains("barusan") || q.contains("di atas") || q.contains("tersebut") || q.contains("itu") || q.contains("hasil") || q.contains("jawaban") || q.contains("balasan") || q.contains("last") || q.contains("that")) &&
                (q.contains("tulis") || q.contains("masukkan") || q.contains("simpan") || q.contains("catat") || q.contains("save") || q.contains("write"))
            if (wantsSaveLastNote && !lastAssistantText.isNullOrBlank()) {
                val title = lastAssistantText.trim()
                    .lines().firstOrNull { it.isNotBlank() }.orEmpty()
                    .replace(Regex("^[#*\\-•\\s]+"), "")
                    .split(Regex("\\s+")).take(5).joinToString(" ").take(42)
                    .ifBlank { if (isId) "Hasil Asisten AI" else "AI Assistant Note" }
                return ParsedIntent(
                    toolName = "note_save",
                    argsJson = JSONObject()
                        .put("title", title)
                        .put("body", lastAssistantText.trim().take(4000))
                        .put("category", "GENERAL")
                        .put("attach_live_scale", false)
                        .toString(),
                )
            }

            // Multi-item inline price list command (e.g. "simpan harga apel 35rb/kg, jeruk 28rb/kg")
            if (q.contains("harga") || q.contains("price") || q.contains("niaga")) {
                val multi = ContainerAndPriceMatcher.extractPriceEntriesFromText(input)
                if (multi.size >= 2) {
                    return buildBatchPriceIntent(multi)
                }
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

            if (q.contains("buka barista") || q.contains("menu barista") || q.contains("open barista") ||
                q.contains("tab barista") || q == "barista"
            ) {
                return ParsedIntent("app_navigate", JSONObject().put("tab", "BARISTA").toString())
            }

            if (q.contains("mode espresso") || q.contains("set espresso") || q == "espresso") {
                return ParsedIntent("barista_set_mode", JSONObject().put("mode", "ESPRESSO").toString())
            }

            if (q.contains("mode pour over") || q.contains("mode pourover") || q.contains("mode v60") || q == "pour over") {
                return ParsedIntent("barista_set_mode", JSONObject().put("mode", "POUR_OVER").toString())
            }

            if (q.contains("mode manual")) {
                return ParsedIntent("barista_set_mode", JSONObject().put("mode", "MANUAL").toString())
            }

            if (q.contains("mulai seduh") || q.contains("start brew")) {
                return ParsedIntent("barista_brew_control", JSONObject().put("action", "start").toString())
            }

            if (q.contains("jeda seduh") || q.contains("pause brew")) {
                return ParsedIntent("barista_brew_control", JSONObject().put("action", "pause").toString())
            }

            if (q.contains("lanjut seduh") || q.contains("resume brew")) {
                return ParsedIntent("barista_brew_control", JSONObject().put("action", "resume").toString())
            }

            if (q.contains("reset seduh") || q.contains("reset brew")) {
                return ParsedIntent("barista_brew_control", JSONObject().put("action", "reset").toString())
            }

            if (q.contains("selesai seduh") || q.contains("finish brew") || q.contains("bekukan seduh")) {
                return ParsedIntent("barista_brew_control", JSONObject().put("action", "freeze").toString())
            }

            if (q.contains("status seduh") || q.contains("metrik seduh") || q.contains("brew status") || q.contains("brew metrics")) {
                return ParsedIntent("barista_get_brew_metrics")
            }

            if (q.contains("daftar resep kopi") || q.contains("lihat resep kopi") || q.contains("tampilkan resep kopi") ||
                q == "resep kopi" || q.contains("list coffee recipes") || q.contains("list brew recipes") ||
                q.contains("show coffee recipes")
            ) {
                return ParsedIntent("barista_list_recipes")
            }

            if (q.startsWith("muat resep ") || q.startsWith("load recipe ")) {
                val target = input.trim()
                    .replaceFirst(Regex("^(muat\\s+resep|load\\s+recipe)\\s+", RegexOption.IGNORE_CASE), "")
                    .trim()
                if (target.isNotEmpty()) {
                    return ParsedIntent("barista_load_recipe", JSONObject().put("query", target).toString())
                }
            }

            if (q.contains("riwayat seduh") || q.contains("riwayat kopi") || q.contains("recent brews")) {
                return ParsedIntent("barista_get_recent_sessions")
            }

            if (q.contains("daftar biji") || q.contains("stok biji") || q.contains("cek biji") ||
                q == "biji kopi" || q.contains("list beans") || q.contains("bean stock")
            ) {
                return ParsedIntent("barista_list_beans")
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

            if (q.contains("ganti ke") || q.contains("ubah ke") || q.contains("pindah ke") ||
                q.contains("ubah jadi") || q.contains("pakai satuan") || q.contains("unit") ||
                q.contains("switch to") || q.contains("satuan")
            ) {
                if (Regex("\\bons\\b").containsMatchIn(q) && !q.contains("oz") && !q.contains("ounce")) {
                    return ParsedIntent(
                        toolName = "blocked",
                        blockedReason = if (isId) {
                            "Di Indonesia 1 ons = 100 gram, berbeda dengan oz imperial (28,35 gram). Gunakan satuan gram untuk ons pasar, atau ucapkan 'ganti ke oz' untuk ounce imperial."
                        } else {
                            "Indonesian 'ons' (100 g) differs from imperial 'oz' (28.35 g). Use grams for 100 g increments, or say 'switch to oz' for imperial ounces."
                        },
                    )
                }
                val unit = when {
                    Regex("\\b(oz|ounce|ounces)\\b").containsMatchIn(q) -> "oz"
                    Regex("\\b(lb|lbs|pound|pounds|pon)\\b").containsMatchIn(q) -> "lb"
                    Regex("\\b(ml|mililiter|milliliter)\\b").containsMatchIn(q) -> "ml"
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

            if (q.startsWith("catat ") || q.startsWith("buat catatan ") || q.startsWith("tulis catatan ") ||
                q.startsWith("tulis ke catatan") || q.startsWith("simpan ke catatan") ||
                q.startsWith("take a note ") || q.startsWith("note ") || q.startsWith("save to note")
            ) {
                val body = input.trim()
                    .replaceFirst(
                        Regex("^(buat\\s+catatan|tulis\\s+ke\\s+catatan|simpan\\s+ke\\s+catatan|tulis\\s+catatan|catat|take\\s+a\\s+note|save\\s+to\\s+notes?|notes?)\\s*[:\\-]?\\s*", RegexOption.IGNORE_CASE),
                        "",
                    )
                    .trim()
                if (body.isNotEmpty()) {
                    val title = body.split(Regex("\\s+")).take(4).joinToString(" ").take(36)
                    return ParsedIntent(
                        "note_save",
                        JSONObject().put("title", title).put("body", body).put("attach_live_scale", true).toString(),
                    )
                }
            }

            if (q.contains("lihat keranjang") || q.contains("cek keranjang") || q.contains("show cart") || q.contains("list cart")) {
                return ParsedIntent("commerce_cart_list")
            }
            if (q.contains("checkout") || q.contains("simpan keranjang")) {
                return ParsedIntent("commerce_cart_checkout")
            }
            if (q.contains("kosongkan keranjang") || q.contains("clear cart")) {
                return ParsedIntent("commerce_cart_clear")
            }
            if (q.contains("tambah ke keranjang") || q.contains("masukkan ke keranjang") || q.contains("add to cart")) {
                return ParsedIntent("commerce_cart_add")
            }

            if (q.contains("pola saya") || q.contains("kebiasaan") || q.contains("my pattern") || q.contains("my habit")) {
                return ParsedIntent("pattern_get_summary")
            }

            if (q.contains("berat") || q.contains("weight") || q.contains("status") || q.contains("gram") || q.contains("timbangan")) {
                return ParsedIntent("scale_get_status")
            }

            if (q.contains("catat") || q.contains("catatan")) {
                return ParsedIntent(
                    "note_save",
                    OfflineSlotExtractor.extract("note_save", input, lang),
                )
            }

            if (q.contains("simpan") || q.contains("log")) {
                return ParsedIntent(
                    "measurement_log_save",
                    JSONObject().put("label", input.take(40)).put("category", "GENERAL").toString(),
                )
            }

            return null
        }

        private fun buildBatchPriceIntent(items: List<ContainerAndPriceMatcher.ParsedPriceInput>): ParsedIntent {
            val arr = JSONArray()
            items.forEach { p ->
                arr.put(
                    JSONObject()
                        .put("display_name", p.displayName)
                        .put("item_key", p.itemKey)
                        .put("price_per_base_unit", p.pricePerBaseUnit)
                        .put("base_unit_grams", p.baseUnitGrams.toDouble())
                        .put("base_unit_label", p.baseUnitLabel)
                        .put("currency", p.currency),
                )
            }
            return ParsedIntent("price_save_batch", JSONObject().put("items", arr).toString())
        }
    }
}
