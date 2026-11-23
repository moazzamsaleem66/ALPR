package com.alpr.platesdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlateTextExtractorTest {

    @Test
    fun `number only has no identifying text`() {
        val t = PlateTextExtractor.extract("10 23456")
        assertNull(t.arabic)
        assertNull(t.english)
    }

    @Test
    fun `arabic and english words are separated and digits dropped`() {
        val t = PlateTextExtractor.extract("دولة الكويت\nKUWAIT\n10 23456\nشرطة POLICE")
        assertEquals("دولة الكويت شرطة", t.arabic)
        assertEquals("KUWAIT POLICE", t.english)
    }

    @Test
    fun `dotted abbreviations survive`() {
        assertEquals("CD", PlateTextExtractor.extract("C.D 12345").english)
    }

    @Test
    fun `null and blank`() {
        assertNull(PlateTextExtractor.extract(null).arabic)
        assertNull(PlateTextExtractor.extract("  ").english)
    }
}
