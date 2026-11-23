package com.alpr.platesdk

import org.junit.Assert.assertEquals
import org.junit.Test

class PlateFormatterTest {

    @Test
    fun `explicit dash is preserved`() {
        assertEquals("10-23456", PlateFormatter.format("1023456", "10-23456", GccCountry.KUWAIT))
    }

    @Test
    fun `explicit separator is kept even when it is not the Kuwait 2-5 split`() {
        assertEquals("1-23456", PlateFormatter.format("123456", "KUWAIT 1-23456", GccCountry.KUWAIT))
    }

    @Test
    fun `Arabic digits and same-line space count as explicit separator`() {
        assertEquals("10-23456", PlateFormatter.format("1023456", "١٠ ٢٣٤٥٦", null))
    }

    @Test
    fun `seven digit Kuwait number without separator uses the established layout`() {
        assertEquals("10-23456", PlateFormatter.format("1023456", "1023456", GccCountry.KUWAIT))
    }

    @Test
    fun `ambiguous lengths and other countries are not formatted`() {
        assertEquals("123456", PlateFormatter.format("123456", "123456", GccCountry.KUWAIT))
        assertEquals("12345678", PlateFormatter.format("12345678", null, GccCountry.KUWAIT))
        assertEquals("1023456", PlateFormatter.format("1023456", "1023456", GccCountry.UAE))
        assertEquals("1023456", PlateFormatter.format("1023456", "1023456", null))
    }

    @Test
    fun `digits on different lines are not treated as one separated number`() {
        assertEquals("1023456", PlateFormatter.format("1023456", "10\n23456", null))
    }

    @Test
    fun `plates with letters and empty input pass through`() {
        assertEquals("KT123", PlateFormatter.format("KT123", "KT-123", GccCountry.KUWAIT))
        assertEquals(null, PlateFormatter.format(null, "10-23456", GccCountry.KUWAIT))
    }
}

class PlateFormatterPrefixTest {
    @org.junit.Test
    fun `prefix of a display number`() {
        org.junit.Assert.assertEquals(10, PlateFormatter.prefixOf("10-23456"))
        org.junit.Assert.assertNull(PlateFormatter.prefixOf("1023456"))
        org.junit.Assert.assertNull(PlateFormatter.prefixOf(null))
    }
}
