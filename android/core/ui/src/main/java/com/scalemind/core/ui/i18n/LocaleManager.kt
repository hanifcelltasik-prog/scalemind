package com.scalemind.core.ui.i18n

import android.speech.tts.TextToSpeech
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.text.NumberFormat
import java.util.Locale

enum class MassUnit(val symbol: String) {
    GRAMS("g"),
    OUNCES("oz"),
    POUNDS("lb"),
    MILLILITERS("ml"),
    ;

    fun next(): MassUnit = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromNameOrSymbol(raw: String): MassUnit? {
            val norm = raw.trim().lowercase(Locale.US)
            return when (norm) {
                "g", "gr", "gram", "grams", "gramme" -> GRAMS
                "oz", "ounce", "ounces", "ons" -> OUNCES
                "lb", "lbs", "pound", "pounds", "pon" -> POUNDS
                "ml", "milliliter", "milliliters", "mililiter" -> MILLILITERS
                else -> null
            }
        }
    }
}

object ScaleFormatting {
    fun convertFromGrams(grams: Float, unit: MassUnit): Float = when (unit) {
        MassUnit.GRAMS -> grams
        MassUnit.MILLILITERS -> grams
        MassUnit.OUNCES -> grams / 28.349523f
        MassUnit.POUNDS -> grams / 453.59237f
    }

    fun formatWeight(grams: Float, unit: MassUnit, locale: Locale = Locale.getDefault()): String {
        val converted = convertFromGrams(grams, unit)
        val nf = NumberFormat.getNumberInstance(locale).apply {
            val decimals = if (unit == MassUnit.POUNDS) 3 else 2
            minimumFractionDigits = decimals
            maximumFractionDigits = decimals
            isGroupingUsed = false
        }
        return nf.format(converted.toDouble())
    }

    fun formatTemperature(celsius: Float, locale: Locale = Locale.getDefault()): String {
        val nf = NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = 1
            maximumFractionDigits = 1
            isGroupingUsed = false
        }
        return "${nf.format(celsius.toDouble())} °C"
    }
}

object DynamicLocaleManager {
    fun setLanguage(languageTag: String) {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(languageTag))
    }

    fun activeLanguageTag(): String {
        val appLocales = AppCompatDelegate.getApplicationLocales()
        return if (!appLocales.isEmpty) {
            appLocales[0]?.language ?: Locale.getDefault().language
        } else {
            Locale.getDefault().language
        }
    }

    fun isIndonesian(languageTag: String = activeLanguageTag()): Boolean =
        languageTag == "in" || languageTag == "id"

    fun syncTextToSpeechLocale(tts: TextToSpeech?, languageTag: String = activeLanguageTag()): Int {
        if (tts == null) return TextToSpeech.LANG_NOT_SUPPORTED
        val target = if (isIndonesian(languageTag)) Locale("id", "ID") else Locale.US
        return tts.setLanguage(target)
    }
}
