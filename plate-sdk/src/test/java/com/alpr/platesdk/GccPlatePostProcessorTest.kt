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
        assertEquals(0f, result.confidence)
    }

    @Test
    fun `strips Kuwait header noise and keeps numeric plate candidate`() {
        val result = processor.process(
            rawText = "KUWAIT\n10-23456",
            rawConfidence = 0.87f,
            supportedCountries = setOf(GccCountry.KUWAIT)
        )

        assertEquals("1023456", result.plateNumber)
        assertEquals(GccCountry.KUWAIT, result.country)
    }

    @Test
    fun `rejects short alpha heavy candidate without strong Kuwait signal`() {
        val result = processor.process(
            rawText = "IOZ34",
            rawConfidence = 0.9f,
            supportedCountries = setOf(GccCountry.KUWAIT)
        )

        assertNull(result.plateNumber)
        assertNull(result.country)
    }

    @Test
    fun `rejects one-letter prefix numeric candidate for Kuwait`() {
        val result = processor.process(
            rawText = "U-23456",
            rawConfidence = 0.9f,
            supportedCountries = setOf(GccCountry.KUWAIT)
        )

        assertNull(result.plateNumber)
    }

    @Test
    fun `drops noisy single letter before Kuwait numeric plate`() {
        val result = processor.process(
            rawText = "T1023456",
            rawConfidence = 0.9f,
            supportedCountries = setOf(GccCountry.KUWAIT)
        )

        assertEquals("1023456", result.plateNumber)
    }

    @Test
    fun `supports kuwait kt style short numeric plate`() {
        val result = processor.process(
            rawText = "K.T. 2935\nك.ت ٢٩٣٥",
            rawConfidence = 0.92f,
            supportedCountries = setOf(GccCountry.KUWAIT)
        )

        assertEquals("2935", result.plateNumber)
        assertEquals(GccCountry.KUWAIT, result.country)
    }

    @Test
    fun `rejects long noisy numeric candidate when kt signal exists`() {
        val result = processor.process(
            rawText = "K.T. 29351950",
            rawConfidence = 0.9f,
            supportedCountries = setOf(GccCountry.KUWAIT)
        )

        assertEquals("2935", result.plateNumber)
    }

    @Test
    fun `supports kuwait family style 5 digit numeric plate`() {
        val result = processor.process(
            rawText = "KWT F\n17608\nالكويت",
            rawConfidence = 0.9f,
            supportedCountries = setOf(GccCountry.KUWAIT)
        )

        assertEquals("17608", result.plateNumber)
        assertEquals(GccCountry.KUWAIT, result.country)
    }

    @Test
    fun `reorders mapped alpha prefix into trailing digits for kuwait family plates`() {
        val result = processor.process(
            rawText = "OM176\nKWT F",
            rawConfidence = 0.92f,
            supportedCountries = setOf(GccCountry.KUWAIT)
        )

        assertEquals("17608", result.plateNumber)
        assertEquals(GccCountry.KUWAIT, result.country)
    }

    @Test
    fun `ocr candidate scoring prefers a plate number over surrounding words`() {
        val plateScore = scoreOcrCandidate("10-23456")
        val headerScore = scoreOcrCandidate("KUWAIT")

        assertEquals(true, plateScore > headerScore)
    }
}
