package com.scalemind.feature.barista.engine

enum class BaristaVoiceCue {
    MODE_MANUAL,
    MODE_POUR_OVER,
    MODE_ESPRESSO,
    COUNTDOWN_TICK,
    COUNTDOWN_COMPLETE,
    HAND_READY,
    HAND_STABLE,
    HAND_WAIT_POUR,
    HAND_NEAR,
    HAND_REACHED,
    HAND_EXCEEDED,
    HAND_FAST_FINISH,
    ESPRESSO_READY,
    ESPRESSO_SATURATION_STARTED,
    ESPRESSO_SATURATION_SLOW,
    ESPRESSO_NEAR,
    ESPRESSO_REACHED,
    ESPRESSO_EXCEEDED,
    BREW_FINISHED,
}

/**
 * Zero-bloat contextual brew cue advisor modeled on Timemore Black Mirror v2.8.1's
 * 17 BrewVoiceCue events — emits one-shot EN/ID coaching events via TTS/beep/haptics
 * instead of shipping 68 binary MP3 assets.
 */
class BaristaCueAdvisor {
    private val emitted = HashSet<BaristaVoiceCue>()

    fun reset() {
        emitted.clear()
    }

    fun evaluate(snapshot: BrewFsmSnapshot, targetDurationSeconds: Int = 180): List<BaristaVoiceCue> {
        val out = mutableListOf<BaristaVoiceCue>()
        val target = snapshot.targetWaterGrams
        val current = snapshot.currentWeightGrams
        val progress = if (target > 1f) current / target else 0f

        when (snapshot.state) {
            BaristaBrewState.DOSING -> emitOnce(
                if (snapshot.mode == BaristaBrewMode.ESPRESSO) BaristaVoiceCue.ESPRESSO_READY else BaristaVoiceCue.HAND_READY,
                out,
            )
            BaristaBrewState.ARMED -> emitOnce(
                if (snapshot.mode == BaristaBrewMode.ESPRESSO) BaristaVoiceCue.ESPRESSO_READY else BaristaVoiceCue.HAND_WAIT_POUR,
                out,
            )
            BaristaBrewState.SATURATING -> {
                emitOnce(BaristaVoiceCue.ESPRESSO_SATURATION_STARTED, out)
                if (snapshot.saturationSlowWarning) {
                    emitOnce(BaristaVoiceCue.ESPRESSO_SATURATION_SLOW, out)
                }
            }
            BaristaBrewState.BREWING -> {
                if (snapshot.mode == BaristaBrewMode.ESPRESSO) {
                    if (progress >= 0.85f) emitOnce(BaristaVoiceCue.ESPRESSO_NEAR, out)
                    if (target > 1f && current >= target - 1.5f) emitOnce(BaristaVoiceCue.ESPRESSO_REACHED, out)
                    if (progress >= 1.08f) emitOnce(BaristaVoiceCue.ESPRESSO_EXCEEDED, out)
                } else if (snapshot.mode == BaristaBrewMode.POUR_OVER) {
                    if (progress >= 0.90f) emitOnce(BaristaVoiceCue.HAND_NEAR, out)
                    if (target > 1f && current >= target - 2.0f) emitOnce(BaristaVoiceCue.HAND_REACHED, out)
                    if (progress >= 1.05f) emitOnce(BaristaVoiceCue.HAND_EXCEEDED, out)
                    val elapsedSec = snapshot.elapsedMillis / 1000L
                    val fastAvgFlow = elapsedSec >= 10L && (current / elapsedSec.toFloat()) > 6.5f
                    val finishedTooEarly = target > 1f && progress >= 0.98f && elapsedSec < (targetDurationSeconds / 2L)
                    if (fastAvgFlow || finishedTooEarly) {
                        emitOnce(BaristaVoiceCue.HAND_FAST_FINISH, out)
                    }
                }
            }
            BaristaBrewState.AUTO_FREEZE -> emitOnce(BaristaVoiceCue.BREW_FINISHED, out)
            else -> Unit
        }
        return out
    }

    private fun emitOnce(cue: BaristaVoiceCue, out: MutableList<BaristaVoiceCue>) {
        if (emitted.add(cue)) {
            out += cue
        }
    }

    companion object {
        fun spokenText(cue: BaristaVoiceCue, isId: Boolean): String = if (isId) {
            when (cue) {
                BaristaVoiceCue.MODE_MANUAL -> "Mode manual."
                BaristaVoiceCue.MODE_POUR_OVER -> "Mode pour-over."
                BaristaVoiceCue.MODE_ESPRESSO -> "Mode espresso."
                BaristaVoiceCue.COUNTDOWN_TICK -> ""
                BaristaVoiceCue.COUNTDOWN_COMPLETE -> "Mulai tuang air."
                BaristaVoiceCue.HAND_READY -> "Siap menakar dosis kopi."
                BaristaVoiceCue.HAND_STABLE -> "Dosis stabil."
                BaristaVoiceCue.HAND_WAIT_POUR -> "Dosis terkunci. Tuang air untuk mulai."
                BaristaVoiceCue.HAND_NEAR -> "Mendekati target air."
                BaristaVoiceCue.HAND_REACHED -> "Target air tercapai."
                BaristaVoiceCue.HAND_EXCEEDED -> "Melebihi target air."
                BaristaVoiceCue.HAND_FAST_FINISH -> "Laju tuang terlalu cepat."
                BaristaVoiceCue.ESPRESSO_READY -> "Letakkan cangkir espresso."
                BaristaVoiceCue.ESPRESSO_SATURATION_STARTED -> "Pre-infusion dimulai."
                BaristaVoiceCue.ESPRESSO_SATURATION_SLOW -> "Saturasi lambat, periksa kehalusan gilingan."
                BaristaVoiceCue.ESPRESSO_NEAR -> "Mendekati target yield."
                BaristaVoiceCue.ESPRESSO_REACHED -> "Target yield tercapai."
                BaristaVoiceCue.ESPRESSO_EXCEEDED -> "Yield melebihi target."
                BaristaVoiceCue.BREW_FINISHED -> "Seduhan selesai."
            }
        } else {
            when (cue) {
                BaristaVoiceCue.MODE_MANUAL -> "Manual mode."
                BaristaVoiceCue.MODE_POUR_OVER -> "Pour-over mode."
                BaristaVoiceCue.MODE_ESPRESSO -> "Espresso mode."
                BaristaVoiceCue.COUNTDOWN_TICK -> ""
                BaristaVoiceCue.COUNTDOWN_COMPLETE -> "Ready to pour."
                BaristaVoiceCue.HAND_READY -> "Ready to weigh coffee dose."
                BaristaVoiceCue.HAND_STABLE -> "Dose stabilized."
                BaristaVoiceCue.HAND_WAIT_POUR -> "Dose locked. Pour water to start."
                BaristaVoiceCue.HAND_NEAR -> "Approaching target water."
                BaristaVoiceCue.HAND_REACHED -> "Target water reached."
                BaristaVoiceCue.HAND_EXCEEDED -> "Exceeded target water."
                BaristaVoiceCue.HAND_FAST_FINISH -> "Pour rate is very fast."
                BaristaVoiceCue.ESPRESSO_READY -> "Place espresso cup to auto-tare."
                BaristaVoiceCue.ESPRESSO_SATURATION_STARTED -> "Pre-infusion started."
                BaristaVoiceCue.ESPRESSO_SATURATION_SLOW -> "Slow saturation detected. Check grind size."
                BaristaVoiceCue.ESPRESSO_NEAR -> "Approaching target yield."
                BaristaVoiceCue.ESPRESSO_REACHED -> "Target yield reached."
                BaristaVoiceCue.ESPRESSO_EXCEEDED -> "Yield exceeded target."
                BaristaVoiceCue.BREW_FINISHED -> "Brew complete."
            }
        }
    }
}
