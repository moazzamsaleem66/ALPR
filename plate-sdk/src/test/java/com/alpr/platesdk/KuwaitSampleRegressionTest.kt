package com.alpr.platesdk

import com.alpr.platesdk.SyntheticScenes.BLACK
import com.alpr.platesdk.SyntheticScenes.Style
import com.alpr.platesdk.SyntheticScenes.WHITE
import com.alpr.platesdk.SyntheticScenes.YELLOW
import com.alpr.platesdk.SyntheticScenes.rgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * Sample A (white, 10-23456) and sample B (yellow, 90-23456) as synthetic stand-ins for the two reference photos:
 * scene -> image-processing localization -> rectified crop -> colors -> shape -> category, with the OCR lines supplied
 * by hand (ML Kit is not available in unit tests). They prove the chain, not accuracy on real plates.
 */
class KuwaitSampleRegressionTest {
    private val localizer = ClassicalPlateLocalizer()
    private val frontal = SyntheticScenes.rotatedRect(320f, 240f, 400f, 84.6f, 0f)

    private class Outcome(val color: PlateColor, val text: PlateColor?, val type: PlateType, val geometry: PlateGeometryMeasure)

    private fun run(style: Style): Outcome {
        val found = localizer.locate(SyntheticScenes.scene(style, frontal))
        assertNotNull("plate must be localized", found)
        found!!
        val report = PlateColorAnalysis.analyze(found.rectified)
        return Outcome(report.background, report.textColor, PlateTypeClassifier.fromGeometry(found.geometry), found.geometry)
    }

    private fun category(o: Outcome, prefix: String?, useCode: Boolean) = KuwaitPlateClassifier.classify(
        KuwaitPlateEvidence(o.color, o.text, false, o.type, if (useCode) prefix?.toInt() else null)
    ).category

    private fun lines(prefix: String, number: String) = listOf(
        OcrLine(prefix, PlateBox(60, 40, 150, 96)), OcrLine(number, PlateBox(190, 40, 470, 96))
    )

    @Test
    fun `sample A - white plate, Long, black characters, 10-23456, Private`() {
        val o = run(Style(WHITE, BLACK))
        assertEquals(PlateColor.WHITE, o.color)
        assertEquals(PlateColor.BLACK, o.text)
        assertEquals(PlateType.LONG, o.type)
        val layout = KuwaitPlateLayout.read(lines("10", "23456"))!!
        assertEquals("10-23456", layout.display)
        assertEquals(PlateCategoryType.PRIVATE, category(o, layout.prefix, useCode = false))
        assertEquals(PlateCategoryType.PRIVATE, category(o, layout.prefix, useCode = true))
    }

    @Test
    fun `sample B - yellow plate, Long, black characters, 90-23456, Public`() {
        val o = run(Style(YELLOW, BLACK))
        assertEquals(PlateColor.YELLOW, o.color)
        assertEquals(PlateColor.BLACK, o.text)
        assertEquals(PlateType.LONG, o.type)
        val layout = KuwaitPlateLayout.read(lines("90", "23456"))!!
        assertEquals("90", layout.prefix)
        assertEquals("23456", layout.registration)
        // Public from colors and layout alone: the prefix is not needed, and is not assumed to be a code.
        assertEquals(PlateCategoryType.PUBLIC, category(o, layout.prefix, useCode = false))
        assertEquals(PlateCategoryType.PUBLIC, category(o, layout.prefix, useCode = true))
    }

    @Test
    fun `sample B with dark tinted glyphs still has a character color`() {
        // Real black glyphs on yellow are dark brownish, not pure black: this used to give Unknown.
        val o = run(Style(YELLOW, rgb(70, 60, 25)))
        assertEquals(PlateColor.YELLOW, o.color)
        assertEquals(PlateColor.BLACK, o.text)
        assertEquals(PlateCategoryType.PUBLIC, category(o, null, useCode = false))
    }

    @Test
    fun `a yellow plate is never Private and a white plate is never Public, whatever the prefix`() {
        val yellow = run(Style(YELLOW, BLACK))
        val white = run(Style(WHITE, BLACK))
        // A private-range prefix contradicts yellow: Unknown rather than a guess.
        assertEquals(PlateCategoryType.UNKNOWN, category(yellow, "10", useCode = true))
        assertNotEquals(PlateCategoryType.PUBLIC, category(white, "90", useCode = true))
        assertNotEquals(PlateCategoryType.PRIVATE, category(yellow, "10", useCode = false))
    }

    @Test
    fun `prefix alone never decides a category`() {
        val unknownColors = Outcome(PlateColor.UNKNOWN, null, PlateType.UNKNOWN, PlateGeometryMeasure(4.7f, 0f, 1f))
        assertEquals(PlateCategoryType.UNKNOWN, category(unknownColors, "90", useCode = true))
        assertEquals(PlateCategoryType.UNKNOWN, category(unknownColors, "10", useCode = true))
    }

    @Test
    fun `white plate with prefix 10 and unknown shape is ambiguous between private and motorcycle`() {
        val o = Outcome(PlateColor.WHITE, PlateColor.BLACK, PlateType.UNKNOWN, PlateGeometryMeasure(4.7f, 0.3f, 1f))
        assertEquals(PlateCategoryType.UNKNOWN, category(o, "10", useCode = true))
    }

    @Test
    fun `no localizable plate means no attributes`() {
        assertEquals(null, localizer.locate(SyntheticScenes.scene(null, null)))
    }
}
