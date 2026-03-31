package com.alpr.platesdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GccPlatePostProcessorTest {

    private val processor = GccPlatePostProcessor()

    @Test
    fun `converts Arabic digits and strips unsupported characters`() {
        val result = processor.process(
            rawText = "١٢٣-AB",
            rawConfidence = 0.9f,
            supportedCountries = setOf(GccCountry.KUWAIT, GccCountry.UAE)
        )

        assertEquals("123AB", result.sanitizedText)
        assertNotNull(result.plateNumber)
    }

    @Test
    fun `supports Arabic letters for Kuwait and generates variants`() {
        val result = processor.process(
            rawText = "١٢٣ ب ت",
            rawConfidence = 0.95f,
            supportedCountries = setOf(GccCountry.KUWAIT)
        )

        assertEquals("123BT", result.sanitizedText)
        assertFalse(result.variants.isEmpty())
        assertFalse(result.characterTokens.isEmpty())
    }

    @Test
    fun `returns null plate for blank OCR output`() {
        val result = processor.process(
            rawText = "  ",
            rawConfidence = 0.8f,
            supportedCountries = setOf(GccCountry.KUWAIT)
        )

        assertNull(result.plateNumber)
        assertEquals(0f, result.confidence)
    }

    @Test
    fun `penalizes invalid plate length`() {
        val result = processor.process(
            rawText = "A1",
            rawConfidence = 1f,
            supportedCountries = setOf(GccCountry.KUWAIT)
        )

        assertNull(result.plateNumber)
        assertEquals(0.55f, result.confidence)
    }
}
