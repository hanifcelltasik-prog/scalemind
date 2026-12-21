package com.scalemind.core.ui

import com.scalemind.core.ui.i18n.ScaleFormatting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScaleFormattingTest {

    @Test
    fun commerceWeightFormatsCleanlyWithoutRedundantUnitAndAutoScalesToKg() {
        assertEquals("0.0 g", ScaleFormatting.formatCommerceWeight(0f))
        assertEquals("0.0 g", ScaleFormatting.formatCommerceWeight(-0.02f))
        assertEquals("250.0 g", ScaleFormatting.formatCommerceWeight(250.0f))
        assertEquals("999.9 g", ScaleFormatting.formatCommerceWeight(999.9f))
        assertEquals("1.000 kg", ScaleFormatting.formatCommerceWeight(1000f))
        assertEquals("1.250 kg", ScaleFormatting.formatCommerceWeight(1250f))
        assertEquals("-1.250 kg", ScaleFormatting.formatCommerceWeight(-1250f))
    }

    @Test
    fun unitConversionHintOnlyAppearsForConvertedImperialUnits() {
        assertNull(ScaleFormatting.formatUnitConversionHint(125.42f, null))
        assertNull(ScaleFormatting.formatUnitConversionHint(125.42f, "g"))
        assertNull(ScaleFormatting.formatUnitConversionHint(125.42f, "ml"))

        val oz = ScaleFormatting.formatUnitConversionHint(283.49523f, "oz")
        assertEquals("OZ · 10.00 oz", oz)

        val lb = ScaleFormatting.formatUnitConversionHint(453.59237f, "lb")
        assertEquals("LB · 1.000 lb", lb)
    }
}
