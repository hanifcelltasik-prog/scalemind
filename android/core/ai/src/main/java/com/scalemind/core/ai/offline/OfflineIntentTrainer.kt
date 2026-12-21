package com.scalemind.core.ai.offline

import com.scalemind.core.ai.mcp.ScaleToolRegistry
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln

data class TrainingExample(
    val text: String,
    val intentName: String,
    val languageTag: String = "id",
    val source: String = "SEED", // SEED | USER_CORRECTION | CHAT_CONFIRM | IMPORTED
)

data class IntentCandidate(
    val intentName: String,
    val probability: Float,
)

data class IntentPrediction(
    val topIntent: String,
    val confidence: Float,
    val topCandidates: List<IntentCandidate>,
    val decision: PredictionDecision,
)

enum class PredictionDecision {
    EXECUTE,      // confidence >= executeThreshold
    DISAMBIGUATE, // disambiguateThreshold <= confidence < executeThreshold (active learning!)
    UNKNOWN,      // confidence < disambiguateThreshold
}

data class TrainerStats(
    val seedCount: Int,
    val userCount: Int,
    val totalClasses: Int,
    val vocabularySize: Int,
    val estimatedAccuracyPct: Float,
)

data class IntentDiagnostic(
    val input: String,
    val normalizedText: String,
    val blocked: Boolean,
    val prediction: IntentPrediction?,
)

/**
 * Pure-Kotlin, 100% offline on-device intent classifier & trainer (minSdk 23, $0 cost, < 15ms retrain).
 * Features: slang/stem-normalized word unigrams + word bigrams + character 3-grams (typo resilient)
 * with language-aware smoothed Multinomial Naive Bayes scoring + softmax probability calibration.
 *
 * Security invariant: ALWAYS refuses to train or predict blocked calibration/reset/OTA commands.
 */
class OfflineIntentTrainer(
    private val executeThreshold: Float = 0.62f,
    private val disambiguateThreshold: Float = 0.30f,
    private val smoothingAlpha: Double = 0.55,
) {
    private val seedExamples = mutableListOf<TrainingExample>()
    private val userExamples = mutableListOf<TrainingExample>()

    // Compiled model state (swapped atomically after train())
    @Volatile private var classDocCounts: Map<String, Int> = emptyMap()
    @Volatile private var classLangDocCounts: Map<String, Map<String, Int>> = emptyMap()
    @Volatile private var classTokenCounts: Map<String, Map<String, Double>> = emptyMap()
    @Volatile private var classTotalTokens: Map<String, Double> = emptyMap()
    @Volatile private var vocab: Set<String> = emptySet()
    @Volatile private var totalDocs: Int = 0
    @Volatile private var lastStats: TrainerStats = TrainerStats(0, 0, 0, 0, 0f)

    @Synchronized
    fun loadSeedAndUser(
        seeds: List<TrainingExample>,
        user: List<TrainingExample>,
    ) {
        seedExamples.clear()
        seedExamples.addAll(seeds.filter { isSafeExample(it) })
        userExamples.clear()
        userExamples.addAll(user.filter { isSafeExample(it) })
        retrainLocked()
    }

    @Synchronized
    fun addUserExample(example: TrainingExample): Boolean {
        if (!isSafeExample(example)) return false
        val norm = normalizeText(example.text)
        if (norm.isEmpty()) return false
        val langNorm = normalizeLang(example.languageTag)
        userExamples.removeAll { normalizeText(it.text) == norm && normalizeLang(it.languageTag) == langNorm }
        userExamples.add(example.copy(languageTag = langNorm))
        retrainLocked()
        return true
    }

    @Synchronized
    fun removeUserExample(text: String, languageTag: String = "id"): Boolean {
        val norm = normalizeText(text)
        val langNorm = normalizeLang(languageTag)
        val removed = userExamples.removeAll {
            normalizeText(it.text) == norm && normalizeLang(it.languageTag) == langNorm
        }
        if (removed) retrainLocked()
        return removed
    }

    @Synchronized
    fun getUserExamples(): List<TrainingExample> = userExamples.toList()

    @Synchronized
    fun perIntentCounts(): Map<String, Pair<Int, Int>> {
        val seedMap = seedExamples.groupingBy { it.intentName }.eachCount()
        val userMap = userExamples.groupingBy { it.intentName }.eachCount()
        val allKeys = (TEACHABLE_INTENTS + seedMap.keys + userMap.keys).toSortedSet()
        return allKeys.associateWith { (seedMap[it] ?: 0) to (userMap[it] ?: 0) }
    }

    @Synchronized
    fun resetToSeedOnly() {
        userExamples.clear()
        retrainLocked()
    }

    fun getStats(): TrainerStats = lastStats

    fun supportedIntents(): List<String> = (classDocCounts.keys + TEACHABLE_INTENTS).sorted()

    fun diagnose(input: String, languageTag: String = "id"): IntentDiagnostic {
        val norm = normalizeForMatching(input)
        val blocked = isBlockedPhrase(input)
        val pred = if (blocked || norm.isEmpty()) null else predict(input, languageTag)
        return IntentDiagnostic(
            input = input.trim(),
            normalizedText = norm,
            blocked = blocked,
            prediction = pred,
        )
    }

    fun predict(input: String, languageTag: String = "id"): IntentPrediction? {
        val norm = normalizeForMatching(input)
        if (norm.isEmpty()) return null
        // Hard safety gate: strict word-boundary phrase check (avoids false positives like "flashcard").
        if (isBlockedPhrase(input)) {
            return null
        }

        val docCounts = classDocCounts
        val langDocs = classLangDocCounts
        val total = totalDocs
        val vocabulary = vocab
        if (docCounts.isEmpty() || total == 0 || vocabulary.isEmpty()) return null

        val features = extractFeatures(norm)
        if (features.isEmpty()) return null
        val vocabSize = vocabulary.size.toDouble()
        val activeLang = normalizeLang(languageTag)

        val logScores = LinkedHashMap<String, Double>()
        for ((intent, count) in docCounts) {
            var score = ln((count + 1.0) / (total + docCounts.size))
            // Mild language-aware boost so short overlapping EN/ID tokens stay grounded in active locale.
            val langCount = langDocs[intent]?.get(activeLang) ?: 0
            if (langCount > 0) score += 0.32
            val tokenMap = classTokenCounts[intent].orEmpty()
            val denom = (classTotalTokens[intent] ?: 0.0) + smoothingAlpha * vocabSize
            for ((feat, tf) in features) {
                if (feat in vocabulary) {
                    val fCount = tokenMap[feat] ?: 0.0
                    score += tf * ln((fCount + smoothingAlpha) / denom)
                }
            }
            logScores[intent] = score
        }

        val maxLog = logScores.values.maxOrNull() ?: return null
        val expScores = logScores.mapValues { exp((it.value - maxLog).coerceAtLeast(-50.0)) }
        val sumExp = expScores.values.sum().coerceAtLeast(1e-12)

        val ranked = expScores.entries
            .map { IntentCandidate(it.key, (it.value / sumExp).toFloat()) }
            .sortedByDescending { it.probability }
            .take(3)

        val top = ranked.firstOrNull() ?: return null
        val decision = when {
            top.probability >= executeThreshold -> PredictionDecision.EXECUTE
            top.probability >= disambiguateThreshold -> PredictionDecision.DISAMBIGUATE
            else -> PredictionDecision.UNKNOWN
        }
        return IntentPrediction(
            topIntent = top.intentName,
            confidence = top.probability,
            topCandidates = ranked,
            decision = decision,
        )
    }

    @Synchronized
    fun exportUserExamplesJson(): String {
        val arr = JSONArray()
        userExamples.forEach { ex ->
            arr.put(
                JSONObject()
                    .put("text", ex.text)
                    .put("intent", ex.intentName)
                    .put("lang", ex.languageTag)
                    .put("source", ex.source),
            )
        }
        return JSONObject()
            .put("version", 1)
            .put("examples", arr)
            .toString(2)
    }

    @Synchronized
    fun importExamplesJson(json: String, source: String = "IMPORTED"): List<TrainingExample> {
        val imported = parseExamplesJson(json, defaultSource = source).filter { isSafeExample(it) }
        imported.forEach { ex ->
            val norm = normalizeText(ex.text)
            if (norm.isNotEmpty()) {
                userExamples.removeAll { normalizeText(it.text) == norm && it.languageTag == ex.languageTag }
                userExamples.add(ex)
            }
        }
        retrainLocked()
        return imported
    }

    private fun retrainLocked() {
        val all = ArrayList<Pair<TrainingExample, Double>>(seedExamples.size + userExamples.size)
        // Deduplicate seeds overridden by user corrections for the same normalized phrase & language.
        val userOverrideKeys = userExamples.map { normalizeText(it.text) to normalizeLang(it.languageTag) }.toSet()
        seedExamples.forEach { ex ->
            val key = normalizeText(ex.text) to normalizeLang(ex.languageTag)
            if (key !in userOverrideKeys) all.add(ex to 1.0)
        }
        // User corrections carry 2.2x weight so personal phrasing overrides generic seed phrases smoothly.
        userExamples.forEach { all.add(it to 2.2) }

        val docCounts = HashMap<String, Int>()
        val langDocCounts = HashMap<String, HashMap<String, Int>>()
        val tokenCounts = HashMap<String, HashMap<String, Double>>()
        val totalTokens = HashMap<String, Double>()
        val newVocab = HashSet<String>()

        for ((ex, weight) in all) {
            val norm = normalizeForMatching(ex.text)
            if (norm.isEmpty()) continue
            val intent = ex.intentName
            val langNorm = normalizeLang(ex.languageTag)
            docCounts[intent] = (docCounts[intent] ?: 0) + 1
            val lMap = langDocCounts.getOrPut(intent) { HashMap() }
            lMap[langNorm] = (lMap[langNorm] ?: 0) + 1
            val map = tokenCounts.getOrPut(intent) { HashMap() }
            val feats = extractFeatures(norm)
            var sum = totalTokens[intent] ?: 0.0
            for ((f, tf) in feats) {
                val weighted = tf * weight
                map[f] = (map[f] ?: 0.0) + weighted
                sum += weighted
                newVocab.add(f)
            }
            totalTokens[intent] = sum
        }

        classDocCounts = docCounts
        classLangDocCounts = langDocCounts
        classTokenCounts = tokenCounts
        classTotalTokens = totalTokens
        vocab = newVocab
        totalDocs = docCounts.values.sum()

        val accPct = computeLeaveOneOutAccuracy(all)
        lastStats = TrainerStats(
            seedCount = seedExamples.size,
            userCount = userExamples.size,
            totalClasses = docCounts.size,
            vocabularySize = newVocab.size,
            estimatedAccuracyPct = accPct,
        )
    }

    private fun computeLeaveOneOutAccuracy(weightedDocs: List<Pair<TrainingExample, Double>>): Float {
        if (weightedDocs.size < 4 || classDocCounts.size < 2) return 0f
        // Always include ALL user examples in LOO evaluation (cap only excess seeds for < 12ms runtime).
        val userPart = weightedDocs.filter { it.second > 1.5 }
        val seedCap = (220 - userPart.size).coerceAtLeast(60)
        val seedPart = weightedDocs.filter { it.second <= 1.5 }.take(seedCap)
        val docList = userPart + seedPart
        val vocabSize = vocab.size.toDouble().coerceAtLeast(1.0)
        var correct = 0
        var total = 0

        for ((ex, w) in docList) {
            val norm = normalizeForMatching(ex.text)
            if (norm.isEmpty()) continue
            val feats = extractFeatures(norm)
            if (feats.isEmpty()) continue
            val trueIntent = ex.intentName
            val activeLang = normalizeLang(ex.languageTag)
            val removedTokenSum = feats.values.sum() * w

            var bestIntent = ""
            var bestScore = Double.NEGATIVE_INFINITY
            for ((intent, docCount) in classDocCounts) {
                val adjDocs = if (intent == trueIntent) (docCount - 1) else docCount
                if (adjDocs <= 0) continue
                var score = ln((adjDocs + 1.0) / ((totalDocs - 1).coerceAtLeast(1) + classDocCounts.size))
                val langCount = (classLangDocCounts[intent]?.get(activeLang) ?: 0) - if (intent == trueIntent) 1 else 0
                if (langCount > 0) score += 0.32
                val map = classTokenCounts[intent].orEmpty()
                val baseDenom = (classTotalTokens[intent] ?: 0.0) + smoothingAlpha * vocabSize
                val denom = if (intent == trueIntent) {
                    (baseDenom - removedTokenSum).coerceAtLeast(1.0)
                } else {
                    baseDenom
                }
                for ((f, tf) in feats) {
                    val rawCount = map[f] ?: 0.0
                    val adjCount = if (intent == trueIntent) (rawCount - tf * w).coerceAtLeast(0.0) else rawCount
                    score += tf * ln((adjCount + smoothingAlpha) / denom)
                }
                if (score > bestScore) {
                    bestScore = score
                    bestIntent = intent
                }
            }
            if (bestIntent == trueIntent) correct++
            total++
        }
        return if (total == 0) 0f else (correct.toFloat() / total.toFloat()) * 100f
    }

    private fun isSafeExample(ex: TrainingExample): Boolean {
        if (ex.text.isBlank() || ex.intentName.isBlank()) return false
        if (ScaleToolRegistry.isBlockedName(ex.intentName)) return false
        if (isBlockedPhrase(ex.text)) return false
        return true
    }

    companion object {
        private val BLOCKED_PHRASE_REGEX = Regex(
            "\\b(?:kalibrasi|calibrate|calibration|factory\\s+reset|reset\\s+pabrik|ota|ota_begin|ota_confirm|cal_zero|cal_temp|cal_status|set_loadcell|set_filter|nvs_status|wipe_nvs)\\b",
        )

        private val SLANG_MAP = mapOf(
            "gak" to "tidak",
            "ga" to "tidak",
            "nggak" to "tidak",
            "ngga" to "tidak",
            "yg" to "yang",
            "brp" to "berapa",
            "dgn" to "dengan",
            "utk" to "untuk",
            "trs" to "terus",
            "skrg" to "sekarang",
            "skrng" to "sekarang",
            "tlg" to "tolong",
            "bgt" to "banget",
            "trare" to "tare",
            "mangkok" to "mangkuk",
            "dinolkan" to "nol",
            "nolkan" to "nol",
            "nolin" to "nol",
            "timbngan" to "timbangan",
            "brt" to "berat",
            "hrg" to "harga",
            "cttn" to "catatan",
            "smkn" to "semakin",
            "blm" to "belum",
            "udh" to "sudah",
            "udah" to "sudah",
            "gimana" to "bagaimana",
            "gmn" to "bagaimana",
        )

        val TEACHABLE_INTENTS = listOf(
            "scale_tare",
            "scale_get_status",
            "scale_set_unit",
            "scale_hold_toggle",
            "scale_timer_control",
            "scale_ping",
            "scale_get_device_health",
            "maker_get_thermal_risk",
            "maker_calc_resin_ratio",
            "culinary_scale_bakers_formula",
            "barista_get_brew_metrics",
            "industrial_estimate_pieces",
            "price_calculate_live",
            "price_lookup",
            "price_save",
            "commerce_cart_add",
            "commerce_cart_list",
            "commerce_cart_checkout",
            "container_list",
            "note_list",
            "note_save",
            "memory_list",
            "recipe_control",
            "recipe_get_progress",
            "app_navigate",
        )

        fun isBlockedPhrase(raw: String): Boolean {
            val norm = normalizeText(raw)
            return BLOCKED_PHRASE_REGEX.containsMatchIn(norm)
        }

        fun normalizeLang(raw: String): String {
            val l = raw.trim().lowercase(Locale.US)
            return if (l == "in" || l.startsWith("id")) "id" else "en"
        }

        fun normalizeText(raw: String): String =
            raw.trim()
                .lowercase(Locale.US)
                .replace(Regex("[^a-z0-9\\s]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()

        fun normalizeForMatching(raw: String): String {
            val base = normalizeText(raw)
            if (base.isEmpty()) return ""
            return base.split(' ')
                .filter { it.isNotEmpty() }
                .joinToString(" ") { word ->
                    SLANG_MAP[word] ?: word
                }
        }

        fun extractFeatures(normalized: String): Map<String, Double> {
            val map = HashMap<String, Double>()
            val words = normalized.split(' ').filter { it.isNotEmpty() }
            // Word unigrams (strongest signal: 1.5x)
            for (w in words) {
                val key = "w:$w"
                map[key] = (map[key] ?: 0.0) + 1.5
            }
            // Word bigrams (phrase order: 1.8x)
            for (i in 0 until words.size - 1) {
                val key = "b:${words[i]}_${words[i + 1]}"
                map[key] = (map[key] ?: 0.0) + 1.8
            }
            // Character 3-grams (typo resilience: 0.45x)
            val padded = " ${normalized.take(64)} "
            for (i in 0 until padded.length - 2) {
                val tri = padded.substring(i, i + 3)
                if (tri.isNotBlank()) {
                    val key = "c:$tri"
                    map[key] = (map[key] ?: 0.0) + 0.45
                }
            }
            return map
        }

        fun parseExamplesJson(json: String, defaultSource: String = "SEED"): List<TrainingExample> {
            val arr = runCatching {
                val trimmed = json.trim()
                if (trimmed.startsWith("[")) JSONArray(trimmed)
                else JSONObject(trimmed).getJSONArray("examples")
            }.getOrNull() ?: return emptyList()

            return (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val text = obj.optString("text", "").trim()
                val intent = obj.optString("intent", "").trim()
                if (text.isEmpty() || intent.isEmpty()) return@mapNotNull null
                TrainingExample(
                    text = text,
                    intentName = intent,
                    languageTag = obj.optString("lang", "id").ifBlank { "id" },
                    source = obj.optString("source", defaultSource).ifBlank { defaultSource },
                )
            }
        }

        fun friendlyIntentLabel(intentName: String, isId: Boolean): String = when (intentName) {
            "scale_tare" -> if (isId) "Tare / Nol" else "Tare / Zero"
            "scale_get_status" -> if (isId) "Cek Berat" else "Get Weight"
            "maker_get_thermal_risk" -> if (isId) "Cek Suhu" else "Check Temp"
            "scale_hold_toggle" -> "Hold"
            "scale_set_unit" -> if (isId) "Ganti Satuan" else "Switch Unit"
            "scale_timer_control" -> "Timer"
            "scale_get_device_health" -> if (isId) "Cek Perangkat" else "Device Health"
            "price_calculate_live" -> if (isId) "Hitung Harga" else "Calc Price"
            "price_lookup" -> if (isId) "Daftar Harga" else "List Prices"
            "price_save" -> if (isId) "Simpan Harga" else "Save Price"
            "commerce_cart_add" -> if (isId) "Masuk Keranjang" else "Add to Cart"
            "commerce_cart_list" -> if (isId) "Cek Keranjang" else "List Cart"
            "commerce_cart_checkout" -> if (isId) "Checkout Niaga" else "Checkout Cart"
            "container_list" -> if (isId) "Daftar Wadah" else "List Vessels"
            "memory_list" -> if (isId) "Lihat Memori" else "List Memory"
            "note_list" -> if (isId) "Lihat Catatan" else "List Notes"
            "note_save" -> if (isId) "Simpan Catatan" else "Save Note"
            "recipe_control" -> if (isId) "Kontrol Resep" else "Recipe Control"
            "recipe_get_progress" -> if (isId) "Progres Resep" else "Recipe Status"
            "maker_calc_resin_ratio" -> if (isId) "Rasio Resin" else "Resin Ratio"
            "culinary_scale_bakers_formula" -> if (isId) "Rumus Roti" else "Baker Formula"
            "barista_get_brew_metrics" -> if (isId) "Rasio Seduh" else "Brew Metrics"
            "industrial_estimate_pieces" -> if (isId) "Hitung Pcs" else "Count Pieces"
            "app_navigate" -> if (isId) "Buka Menu" else "Open Screen"
            "scale_ping" -> "Ping Link"
            else -> intentName
        }
    }
}
