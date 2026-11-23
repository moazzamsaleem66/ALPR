package com.alpr.platesdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KuwaitPlateClassifierTest {

    private fun classify(
        background: PlateColor?,
        text: PlateColor? = null,
        band: Boolean = false,
        shape: PlateType = PlateType.UNKNOWN,
        code: Int? = null,
        arabic: String? = null,
        english: String? = null
    ) = KuwaitPlateClassifier.classify(KuwaitPlateEvidence(background, text, band, shape, code, arabic, english)).category

    @Test
    fun `private white plate with black text and a long shape`() {
        assertEquals(PlateCategoryType.PRIVATE, classify(PlateColor.WHITE, PlateColor.BLACK, shape = PlateType.LONG))
    }

    @Test
    fun `color alone never decides`() {
        for (color in PlateColor.values()) {
            assertEquals("background only: $color", PlateCategoryType.UNKNOWN, classify(color))
        }
    }

    @Test
    fun `unknown or missing background is unknown`() {
        assertEquals(PlateCategoryType.UNKNOWN, classify(null, PlateColor.BLACK, shape = PlateType.LONG))
        assertEquals(PlateCategoryType.UNKNOWN, classify(PlateColor.UNKNOWN, PlateColor.BLACK, shape = PlateType.LONG))
    }

    @Test
    fun `white black with unknown shape is ambiguous between private and motorcycle`() {
        assertEquals(PlateCategoryType.UNKNOWN, classify(PlateColor.WHITE, PlateColor.BLACK))
    }

    @Test
    fun `square white plate is a motorcycle, not private`() {
        assertEquals(PlateCategoryType.MOTORCYCLE, classify(PlateColor.WHITE, PlateColor.BLACK, shape = PlateType.MOTORCYCLE))
    }

    @Test
    fun `printed Arabic motorcycle word identifies a motorcycle plate`() {
        assertEquals(PlateCategoryType.MOTORCYCLE, classify(PlateColor.WHITE, PlateColor.BLACK, arabic = "دراجة"))
    }

    @Test
    fun `diplomatic needs the red band`() {
        assertEquals(PlateCategoryType.DIPLOMATIC, classify(PlateColor.WHITE, PlateColor.BLUE, band = true, shape = PlateType.STANDARD))
        assertEquals(PlateCategoryType.DIPLOMATIC, classify(PlateColor.WHITE, PlateColor.BLUE, band = true, english = "CD"))
        // Same colors without the band are not diplomatic.
        assertNotEquals(PlateCategoryType.DIPLOMATIC, classify(PlateColor.WHITE, PlateColor.BLUE, band = false, shape = PlateType.STANDARD))
    }

    private fun assertNotEquals(unexpected: Any, actual: Any) = assertTrue("unexpected $actual", unexpected != actual)

    @Test
    fun `yellow plate is public, not a sub-type, unless its code says so`() {
        assertEquals(PlateCategoryType.PUBLIC, classify(PlateColor.YELLOW, PlateColor.BLACK, shape = PlateType.STANDARD))
        assertEquals(PlateCategoryType.PUBLIC, classify(PlateColor.YELLOW, PlateColor.BLACK, shape = PlateType.STANDARD, code = 90))
        assertEquals(PlateCategoryType.TAXI, classify(PlateColor.YELLOW, PlateColor.BLACK, shape = PlateType.STANDARD, code = 93))
        assertEquals(PlateCategoryType.PUBLIC_BUS, classify(PlateColor.YELLOW, PlateColor.BLACK, shape = PlateType.STANDARD, code = 92))
        assertEquals(PlateCategoryType.PUBLIC_TRANSPORT, classify(PlateColor.YELLOW, PlateColor.BLACK, shape = PlateType.STANDARD, code = 91))
        assertEquals(PlateCategoryType.PUBLIC_GOODS_EXPORT, classify(PlateColor.YELLOW, PlateColor.BLACK, shape = PlateType.STANDARD, code = 95))
    }

    @Test
    fun `a private-range code contradicts yellow`() {
        assertEquals(PlateCategoryType.UNKNOWN, classify(PlateColor.YELLOW, PlateColor.BLACK, shape = PlateType.STANDARD, code = 12))
    }

    @Test
    fun `police black and white, with and without the printed word`() {
        assertEquals(PlateCategoryType.POLICE, classify(PlateColor.BLACK, PlateColor.WHITE, shape = PlateType.STANDARD, english = "POLICE"))
        assertEquals(PlateCategoryType.POLICE, classify(PlateColor.BLACK, PlateColor.WHITE, shape = PlateType.STANDARD, arabic = "شرطة"))
        assertEquals(PlateCategoryType.POLICE_MOTORCYCLE, classify(PlateColor.BLACK, PlateColor.WHITE, shape = PlateType.MOTORCYCLE, english = "POLICE"))
    }

    @Test
    fun `printed text naming another variant blocks a color match`() {
        assertEquals(PlateCategoryType.UNKNOWN, classify(PlateColor.WHITE, PlateColor.BLACK, shape = PlateType.LONG, english = "POLICE"))
    }

    @Test
    fun `every documented color variant resolves when its cues are present`() {
        val cases = listOf(
            Triple(PlateColor.BLUE, PlateColor.BLACK, PlateCategoryType.GOVERNMENT) to "GOVERNMENT",
            Triple(PlateColor.BEIGE, PlateColor.BLACK, PlateCategoryType.ARMY) to "ARMY",
            Triple(PlateColor.RED, PlateColor.BLACK, PlateCategoryType.FIRE_SERVICE) to "FIRE",
        )
        for ((k, text) in cases) {
            assertEquals(k.third.name, k.third, classify(k.first, k.second, shape = PlateType.STANDARD, english = text))
        }
    }

    @Test
    fun `variants with no documented text or code need color text color and shape to agree`() {
        val noText = mapOf(
            PlateCategoryType.COMMERCIAL to PlateColor.PINK,
            PlateCategoryType.TEMPORARY_CUSTOMS to PlateColor.PURPLE,
            PlateCategoryType.CONSTRUCTION to PlateColor.ORANGE,
            PlateCategoryType.EXPORT to PlateColor.GREEN
        )
        for ((category, background) in noText) {
            val spec = KuwaitPlateSpecs.all.first { it.category == category }
            val shape = spec.shapes.first()
            assertEquals(category.name, category, classify(background, spec.textColor, shape = shape))
            assertEquals("${category.name} color only", PlateCategoryType.UNKNOWN, classify(background))
        }
    }

    @Test
    fun `national guard is yellow on green and distinct from export`() {
        val spec = KuwaitPlateSpecs.all.first { it.category == PlateCategoryType.NATIONAL_GUARD }
        assertEquals(PlateColor.GREEN, spec.background)
        assertEquals(PlateColor.YELLOW, spec.textColor)
        assertEquals(
            PlateCategoryType.NATIONAL_GUARD,
            classify(PlateColor.GREEN, PlateColor.YELLOW, shape = spec.shapes.first())
        )
        assertEquals(
            PlateCategoryType.EXPORT,
            classify(PlateColor.GREEN, PlateColor.BLACK, shape = KuwaitPlateSpecs.all.first { it.category == PlateCategoryType.EXPORT }.shapes.first())
        )
    }

    @Test
    fun `emiri bureau and emiri guard are indistinguishable without more evidence`() {
        val bureau = KuwaitPlateSpecs.all.first { it.category == PlateCategoryType.EMIRI_BUREAU }
        val guard = KuwaitPlateSpecs.all.first { it.category == PlateCategoryType.EMIRI_GUARD }
        assertEquals(bureau.background, guard.background)
        assertEquals(PlateCategoryType.UNKNOWN, classify(bureau.background, bureau.textColor, shape = bureau.shapes.first()))
    }

    @Test
    fun `confidence is reported only for a decision`() {
        val decided = KuwaitPlateClassifier.classify(KuwaitPlateEvidence(PlateColor.WHITE, PlateColor.BLACK, false, PlateType.LONG))
        assertNotNull(decided.confidence)
        assertTrue(decided.confidence!! in 0f..1f)
        assertNull(KuwaitPlateClassifier.classify(KuwaitPlateEvidence(PlateColor.WHITE, null, false, PlateType.UNKNOWN)).confidence)
    }
}
