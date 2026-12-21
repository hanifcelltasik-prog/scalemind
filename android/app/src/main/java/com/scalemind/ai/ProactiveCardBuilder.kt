package com.scalemind.ai

import com.scalemind.core.ai.proactive.ContainerAndPriceMatcher
import com.scalemind.core.ai.proactive.ProactiveCard
import com.scalemind.core.ai.proactive.ProactiveEvent
import com.scalemind.core.ai.proactive.QuickActionChip
import com.scalemind.core.ai.proactive.ThermalLevel
import com.scalemind.core.ui.i18n.ScaleFormatting
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Converts low-frequency semantic [ProactiveEvent]s into localized (EN/ID) interactive
 * [ProactiveCard]s with tactile quick action chips.
 */
object ProactiveCardBuilder {
    private val idGen = AtomicLong(100L)

    fun build(event: ProactiveEvent, isId: Boolean): ProactiveCard? = when (event) {
        is ProactiveEvent.ContainerDetected -> buildContainerCard(event, isId)
        is ProactiveEvent.ObjectPlaced -> buildObjectPlacedCard(event, isId)
        is ProactiveEvent.ObjectRemoved -> {
            val lastVessel = event.lastContainer
            if (event.containerRemoved && lastVessel != null) {
                ProactiveCard(
                    id = idGen.getAndIncrement(),
                    kind = "CONTAINER",
                    title = if (isId) "Wadah Diangkat" else "Container Removed",
                    body = if (isId) {
                        "${lastVessel.name} diangkat dari timbangan. Nolkan bacaan?"
                    } else {
                        "${lastVessel.name} removed from the scale. Zero display?"
                    },
                    chips = listOf(
                        QuickActionChip("zero", if (isId) "Tare ke 0" else "Tare to 0", "TARE_ZERO", isPrimary = true),
                        QuickActionChip("dismiss", if (isId) "Tutup" else "Dismiss", "DISMISS"),
                    ),
                    speakText = if (isId) "${lastVessel.name} diangkat." else "${lastVessel.name} removed.",
                )
            } else {
                null
            }
        }
        is ProactiveEvent.ThermalChange -> buildThermalCard(event, isId)
        is ProactiveEvent.ZeroDriftWarning -> ProactiveCard(
            id = idGen.getAndIncrement(),
            kind = "DRIFT",
            title = if (isId) "Geser Nol Terdeteksi" else "Zero Drift Detected",
            body = if (isId) {
                "Piringan kosong terbaca %.2f g. Tare ke 0.00 g?".format(Locale.US, event.driftGrams)
            } else {
                "Empty pan reads %.2f g. Tare to 0.00 g?".format(Locale.US, event.driftGrams)
            },
            chips = listOf(
                QuickActionChip("tare0", if (isId) "Tare ke 0" else "Tare to 0", "TARE_ZERO", isPrimary = true),
                QuickActionChip("dismiss", if (isId) "Abaikan" else "Ignore", "DISMISS"),
            ),
            weightGrams = event.driftGrams,
        )
        is ProactiveEvent.ContainerLearnSuggestion -> ProactiveCard(
            id = idGen.getAndIncrement(),
            kind = "LEARN_CONTAINER",
            title = if (isId) "Pola Wadah Baru" else "New Vessel Pattern",
            body = if (isId) {
                "Berat ~%.1f g sudah %dx di-tare. Simpan sebagai profil wadah?".format(
                    Locale.US,
                    event.approxWeightGrams,
                    event.tareCount,
                )
            } else {
                "Weight ~%.1f g was tared %dx. Save as a container profile?".format(
                    Locale.US,
                    event.approxWeightGrams,
                    event.tareCount,
                )
            },
            chips = listOf(
                QuickActionChip(
                    "save_c",
                    if (isId) "Simpan Wadah" else "Save Vessel",
                    "SAVE_CONTAINER",
                    payloadJson = JSONObject()
                        .put("name", if (isId) "Wadah %.0fg".format(Locale.US, event.approxWeightGrams) else "Bowl %.0fg".format(Locale.US, event.approxWeightGrams))
                        .put("weight_g", event.approxWeightGrams.toDouble())
                        .toString(),
                    isPrimary = true,
                ),
                QuickActionChip("dismiss", if (isId) "Nanti" else "Later", "DISMISS"),
            ),
            weightGrams = event.approxWeightGrams,
        )
        is ProactiveEvent.RecipeHint -> ProactiveCard(
            id = idGen.getAndIncrement(),
            kind = "RECIPE",
            title = event.title,
            body = event.body,
            chips = event.chips,
            speakText = event.speakText,
        )
    }

    private fun buildContainerCard(event: ProactiveEvent.ContainerDetected, isId: Boolean): ProactiveCard {
        val unique = event.matched
        if (unique != null) {
            val payload = JSONObject()
                .put("id", unique.id)
                .put("container_key", unique.containerKey)
                .put("name", unique.name)
                .put("tare_g", unique.tareWeightGrams.toDouble())
                .put("gross_g", event.grossGrams.toDouble())
                .toString()

            return if (event.shouldAutoTare) {
                ProactiveCard(
                    id = idGen.getAndIncrement(),
                    kind = "CONTAINER",
                    title = if (isId) "Auto-Tare: ${unique.name}" else "Auto-Tared: ${unique.name}",
                    body = if (isId) {
                        "Berat wadah %.1f g terdeteksi dan dinolkan otomatis.".format(Locale.US, event.grossGrams)
                    } else {
                        "Vessel %.1f g detected and auto-tared.".format(Locale.US, event.grossGrams)
                    },
                    chips = listOf(
                        QuickActionChip("undo", if (isId) "Lepas Wadah" else "Clear Vessel", "UNDO_TARE"),
                        QuickActionChip("dismiss", if (isId) "OK" else "OK", "DISMISS", isPrimary = true),
                    ),
                    weightGrams = event.grossGrams,
                    speakText = if (isId) "Auto tare ${unique.name}." else "Auto tared ${unique.name}.",
                )
            } else {
                ProactiveCard(
                    id = idGen.getAndIncrement(),
                    kind = "CONTAINER",
                    title = if (isId) "Wadah Terdeteksi: ${unique.name}" else "Vessel Detected: ${unique.name}",
                    body = if (isId) {
                        "Terbaca %.1f g (profil %.1f g). Tare otomatis?".format(Locale.US, event.grossGrams, unique.tareWeightGrams)
                    } else {
                        "Reading %.1f g (profile %.1f g). Tare now?".format(Locale.US, event.grossGrams, unique.tareWeightGrams)
                    },
                    chips = listOf(
                        QuickActionChip(
                            "tare_${unique.id}",
                            if (isId) "Tare ${unique.name}" else "Tare ${unique.name}",
                            "TARE_CONTAINER",
                            payloadJson = payload,
                            isPrimary = true,
                        ),
                        QuickActionChip(
                            "pick_item",
                            if (isId) "Ini Barang (Pilih)" else "It's an Item",
                            "OPEN_ITEM_PICKER",
                        ),
                        QuickActionChip("dismiss", if (isId) "Bukan" else "Not this", "DISMISS"),
                    ),
                    weightGrams = event.grossGrams,
                    speakText = if (isId) "Terdeteksi ${unique.name}. Tare sekarang?" else "Detected ${unique.name}. Tare now?",
                )
            }
        }

        // Ambiguous match (>1 vessel within tolerance): show 1-tap disambiguation chips
        val chips = event.candidates.map { c ->
            QuickActionChip(
                id = "pick_${c.id}",
                label = c.name,
                actionType = "TARE_CONTAINER",
                payloadJson = JSONObject()
                    .put("id", c.id)
                    .put("container_key", c.containerKey)
                    .put("name", c.name)
                    .put("tare_g", c.tareWeightGrams.toDouble())
                    .put("gross_g", event.grossGrams.toDouble())
                    .toString(),
            )
        } + listOf(
            QuickActionChip("pick_item", if (isId) "Ini Barang" else "It's an Item", "OPEN_ITEM_PICKER"),
            QuickActionChip("tare0", if (isId) "Tare Saja" else "Tare Only", "TARE_ZERO"),
        )

        return ProactiveCard(
            id = idGen.getAndIncrement(),
            kind = "CONTAINER",
            title = if (isId) "Pilih Wadah (%.1f g)".format(Locale.US, event.grossGrams) else "Choose Vessel (%.1f g)".format(Locale.US, event.grossGrams),
            body = if (isId) "Ada beberapa profil wadah dengan berat mirip." else "Multiple saved vessels match this weight.",
            chips = chips,
            weightGrams = event.grossGrams,
            speakText = if (isId) "Pilih wadah yang ditaruh di timbangan." else "Choose which vessel is on the scale.",
        )
    }

    private fun buildObjectPlacedCard(event: ProactiveEvent.ObjectPlaced, isId: Boolean): ProactiveCard {
        val weightFmt = ScaleFormatting.formatCommerceWeight(event.weightGrams)
        val vesselNote = event.containerContext?.let {
            if (isId) " (neto di ${it.name})" else " (net in ${it.name})"
        }.orEmpty()

        val bestPrice = event.priceMatches.firstOrNull()
        // Only show price confirmation when USER explicitly picked an item.
        // Never assume/guess an item name like "Apakah ini Jeruk?" from weight alone!
        if (event.hasExplicitItemHint && bestPrice != null) {
            val totalFmt = ContainerAndPriceMatcher.formatCurrency(bestPrice.estimatedTotal, bestPrice.item.currency)
            val staleNote = if (bestPrice.isStale) {
                if (isId) " • harga ${bestPrice.ageDays} hari lalu" else " • price ${bestPrice.ageDays}d old"
            } else {
                ""
            }
            val body = if (isId) {
                "Estimasi $totalFmt ($weightFmt$vesselNote)$staleNote. Catat ke keranjang?"
            } else {
                "Est. $totalFmt ($weightFmt$vesselNote)$staleNote. Add to session?"
            }
            val chips = buildList {
                add(
                    QuickActionChip(
                        id = "price_${bestPrice.item.id}",
                        label = if (isId) "Catat Sesi · $totalFmt" else "Add · $totalFmt",
                        actionType = "CONFIRM_PRICE",
                        payloadJson = JSONObject()
                            .put("item_id", bestPrice.item.id)
                            .put("display_name", bestPrice.item.displayName)
                            .put("total", bestPrice.estimatedTotal)
                            .put("currency", bestPrice.item.currency)
                            .put("weight_g", event.weightGrams.toDouble())
                            .put("temp_c", event.tempCelsius?.toDouble() ?: JSONObject.NULL)
                            .toString(),
                        isPrimary = true,
                    ),
                )
                add(QuickActionChip("swap_item", if (isId) "Ganti Barang" else "Change Item", "OPEN_ITEM_PICKER"))
                if (event.containerContext == null) {
                    add(QuickActionChip("pick_vessel", if (isId) "Pilih Wadah" else "Pick Vessel", "OPEN_VESSEL_PICKER"))
                }
                add(QuickActionChip("dismiss", if (isId) "Tutup" else "Dismiss", "DISMISS"))
            }

            return ProactiveCard(
                id = idGen.getAndIncrement(),
                kind = "PRICE",
                title = "${bestPrice.item.displayName} · $weightFmt",
                body = body,
                chips = chips,
                weightGrams = event.weightGrams,
                tempCelsius = event.tempCelsius,
                speakText = if (isId) {
                    "${bestPrice.item.displayName} $weightFmt, estimasi $totalFmt."
                } else {
                    "${bestPrice.item.displayName} $weightFmt, estimated $totalFmt."
                },
            )
        }

        val vesselCtx = event.containerContext
        val body = when {
            vesselCtx != null -> if (isId) {
                "Neto di ${vesselCtx.name}. Sedang menimbang apa?"
            } else {
                "Net in ${vesselCtx.name}. What are you weighing?"
            }
            event.hasSavedContainers -> if (isId) {
                "Sedang menimbang apa? Pilih barang atau tentukan wadah."
            } else {
                "What are you weighing? Choose an item or select a vessel."
            }
            else -> if (isId) {
                "Sedang menimbang apa? Pilih barang atau simpan sebagai wadah."
            } else {
                "What are you weighing? Choose an item or save as a vessel."
            }
        }
        val chips = buildList {
            add(QuickActionChip("pick_item", if (isId) "Pilih Barang" else "Pick Item", "OPEN_ITEM_PICKER", isPrimary = true))
            if (event.containerContext == null) {
                add(QuickActionChip("pick_vessel", if (isId) "Pilih Wadah" else "Pick Vessel", "OPEN_VESSEL_PICKER"))
                add(QuickActionChip("tare0", "Tare", "TARE_ZERO"))
            }
            add(QuickActionChip("dismiss", if (isId) "Tutup" else "Dismiss", "DISMISS"))
        }

        return ProactiveCard(
            id = idGen.getAndIncrement(),
            kind = "UNKNOWN_ITEM",
            title = if (isId) "Menimbang $weightFmt" else "Weighing $weightFmt",
            body = body,
            chips = chips,
            weightGrams = event.weightGrams,
            tempCelsius = event.tempCelsius,
            speakText = if (isId) {
                "Terdeteksi $weightFmt. Sedang menimbang apa?"
            } else {
                "Detected $weightFmt. What are you weighing?"
            },
        )
    }

    private fun buildThermalCard(event: ProactiveEvent.ThermalChange, isId: Boolean): ProactiveCard {
        val isCrit = event.level == ThermalLevel.CRITICAL
        val title = when (event.level) {
            ThermalLevel.CRITICAL -> if (isId) "PERINGATAN TERMAL!" else "THERMAL ALERT!"
            ThermalLevel.RAPID_RISE -> if (isId) "Suhu Naik Cepat" else "Rapid Temp Rise"
            else -> if (isId) "Suhu Meningkat" else "Elevated Temp"
        }
        val body = if (isId) {
            "Probe DS18B20: %.1f °C (ambang %.0f °C, laju %+.1f °C/dtk).".format(
                Locale.US,
                event.tempCelsius,
                event.thresholdC,
                event.rateCs,
            )
        } else {
            "DS18B20 probe: %.1f °C (limit %.0f °C, rate %+.1f °C/s).".format(
                Locale.US,
                event.tempCelsius,
                event.thresholdC,
                event.rateCs,
            )
        }
        return ProactiveCard(
            id = idGen.getAndIncrement(),
            kind = "THERMAL",
            title = title,
            body = body,
            chips = listOf(QuickActionChip("dismiss", "OK", "DISMISS", isPrimary = true)),
            tempCelsius = event.tempCelsius,
            speakText = body,
            isCritical = isCrit,
        )
    }
}
