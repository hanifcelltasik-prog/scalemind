package com.scalemind.core.ai.offline

import org.json.JSONObject
import java.util.Locale

/**
 * Pure-Kotlin structured argument/slot extractor for offline intents predicted by
 * [OfflineIntentTrainer] (or confirmed via active learning disambiguation chips).
 * Ensures trained intents never execute with blank `{}` arguments when parameters exist.
 */
object OfflineSlotExtractor {
    private val RATIO_REGEX = Regex("(\\d+(?:[.,]\\d+)?)\\s*(?::|/|banding|to)\\s*(\\d+(?:[.,]\\d+)?)", RegexOption.IGNORE_CASE)
    private val NUMBER_REGEX = Regex("(\\d+(?:[.,]\\d+)?)")

    fun extract(intentName: String, input: String, lang: String = "id"): String {
        val raw = input.trim()
        val q = raw.lowercase(Locale.US)
        val obj = JSONObject()

        when (intentName) {
            "scale_set_unit" -> {
                // Intentionally exclude Indonesian "ons" (100 g) from imperial "oz" (28.35 g)
                val unit = when {
                    Regex("\\b(oz|ounce|ounces)\\b").containsMatchIn(q) -> "oz"
                    Regex("\\b(lb|lbs|pound|pounds|pon)\\b").containsMatchIn(q) -> "lb"
                    Regex("\\b(ml|mililiter|milliliter|milliliters)\\b").containsMatchIn(q) -> "ml"
                    Regex("\\b(g|gr|gram|grams)\\b").containsMatchIn(q) -> "g"
                    else -> null
                }
                if (unit != null) obj.put("unit", unit)
            }

            "scale_timer_control" -> {
                val action = when {
                    q.contains("reset") || q.contains("ulang") || q.contains("nol") -> "reset"
                    q.contains("pause") || q.contains("stop") || q.contains("jeda") || q.contains("henti") || q.contains("berhenti") -> "pause"
                    else -> "start"
                }
                obj.put("action", action)
            }

            "scale_set_stream_rate" -> {
                val num = NUMBER_REGEX.find(q)?.groupValues?.get(1)?.replace(',', '.')?.toIntOrNull()
                val hz = when {
                    num == 5 || q.contains("hemat") || q.contains("save") || q.contains("low") -> 5
                    num == 10 || q.contains("sedang") || q.contains("medium") -> 10
                    else -> 20
                }
                obj.put("hz", hz)
            }

            "recipe_control" -> {
                when {
                    q.contains("skala") || q.contains("scale") || q.contains("porsi") || Regex("\\d+(?:[.,]\\d+)?\\s*x\\b").containsMatchIn(q) -> {
                        val factor = NUMBER_REGEX.find(q)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
                        if (factor != null && factor in 0.2..10.0) {
                            obj.put("action", "scale").put("scale_factor", factor)
                        } else {
                            obj.put("action", "next")
                        }
                    }
                    q.contains("ulang") || q.contains("kembali") || q.contains("sebelum") || q.contains("prev") || q.contains("back") -> obj.put("action", "prev")
                    q.contains("jeda") || q.contains("pause") || q.contains("tahan") -> obj.put("action", "pause")
                    q.contains("selesai") || q.contains("stop") || q.contains("complete") || q.contains("akhiri") -> obj.put("action", "complete")
                    q.contains("lanjut resep") || q.contains("resume") -> obj.put("action", "resume")
                    else -> obj.put("action", "next")
                }
            }

            "recipe_start_from_note" -> {
                val cleaned = raw
                    .replaceFirst(Regex("^(?:mulai|jalankan|buka|start|run)\\s+(?:resep|recipe)\\s*", RegexOption.IGNORE_CASE), "")
                    .trim()
                if (cleaned.isNotEmpty()) obj.put("query", cleaned)
            }

            "maker_calc_resin_ratio" -> {
                val m = RATIO_REGEX.find(q)
                val a = m?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull() ?: 2.0
                val b = m?.groupValues?.get(2)?.replace(',', '.')?.toDoubleOrNull() ?: 1.0
                obj.put("ratio_a", a).put("ratio_b", b)
            }

            "culinary_scale_bakers_formula" -> {
                val pct = NUMBER_REGEX.find(q)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull() ?: 68.0
                obj.put("water_pct", pct.coerceIn(30.0, 120.0))
            }

            "barista_get_brew_metrics" -> {
                val ratioMatch = RATIO_REGEX.find(q)
                if (ratioMatch != null) {
                    val b = ratioMatch.groupValues[2].replace(',', '.').toDoubleOrNull() ?: 15.0
                    obj.put("ratio", b.coerceIn(1.0, 30.0))
                }
                val doseMatch = Regex("(\\d+(?:[.,]\\d+)?)\\s*(?:g|gr|gram)\\b", RegexOption.IGNORE_CASE).find(q)
                doseMatch?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()?.let {
                    if (it in 1.0..200.0) obj.put("coffee_dose_g", it)
                }
            }

            "industrial_estimate_pieces" -> {
                val num = NUMBER_REGEX.find(q)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
                if (num != null && num > 0.0) {
                    if (q.contains("sampel") || q.contains("sample") || q.contains("isi ") || q.contains("pcs") || q.contains("buah") || q.contains("biji")) {
                        obj.put("sample_count", num.toInt().coerceAtLeast(1))
                    } else {
                        obj.put("unit_weight_g", num)
                    }
                }
            }

            "price_calculate_live", "commerce_select_item" -> {
                val query = raw
                    .replaceFirst(
                        Regex("^(?:berapa\\s+harga|hitung\\s+harga|total\\s+harga|pilih\\s+barang|pilih|select|how\\s+much\\s+(?:is|for)|price\\s+of)\\s*", RegexOption.IGNORE_CASE),
                        "",
                    )
                    .replace(Regex("\\s*(?:ini|sekarang|now|this|ya|dong|\\?)$", RegexOption.IGNORE_CASE), "")
                    .trim()
                if (query.isNotEmpty() && query.split(Regex("\\s+")).size <= 4) {
                    obj.put("query", query)
                }
            }

            "note_save" -> {
                val body = raw
                    .replaceFirst(
                        Regex("^(?:tolong\\s+)?(?:buat\\s+catatan|tulis\\s+ke\\s+catatan|simpan\\s+ke\\s+catatan|catat|note|save\\s+note)\\s*[:\\-]?\\s*", RegexOption.IGNORE_CASE),
                        "",
                    )
                    .trim()
                    .ifBlank { raw }
                val title = body.split(Regex("\\s+")).take(4).joinToString(" ").take(36)
                val cat = when {
                    q.contains("kopi") || q.contains("v60") || q.contains("barista") || q.contains("seduh") -> "BARISTA"
                    q.contains("resin") || q.contains("epoxy") -> "RESIN"
                    q.contains("roti") || q.contains("tepung") || q.contains("resep") || q.contains("masak") -> "CULINARY"
                    else -> "GENERAL"
                }
                obj.put("title", title).put("body", body).put("category", cat).put("attach_live_scale", true)
            }

            "note_search" -> {
                val query = raw
                    .replaceFirst(Regex("^(?:cari\\s+catatan|search\\s+notes?)\\s*", RegexOption.IGNORE_CASE), "")
                    .trim()
                if (query.isNotEmpty()) obj.put("query", query)
            }

            "app_navigate" -> {
                val tab = when {
                    q.contains("niaga") || q.contains("kasir") || q.contains("commerce") || q.contains("pos") || q.contains("harga") -> "COMMERCE"
                    q.contains("pustaka") || q.contains("library") || q.contains("catatan") || q.contains("notes") || q.contains("otak") -> "LIBRARY"
                    q.contains("kokpit") || q.contains("cockpit") || q.contains("timbangan") || q.contains("scale") -> "COCKPIT"
                    else -> "ASSISTANT"
                }
                obj.put("tab", tab)
            }
        }
        return obj.toString()
    }
}
