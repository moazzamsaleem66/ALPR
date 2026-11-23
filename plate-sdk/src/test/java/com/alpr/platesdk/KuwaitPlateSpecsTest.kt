package com.alpr.platesdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KuwaitPlateSpecsTest {

    @Test
    fun `documented dimensions`() {
        assertEquals(52f, KuwaitPlateSpecs.LONG.widthCm, 0f)
        assertEquals(11f, KuwaitPlateSpecs.LONG.heightCm, 0f)
        assertEquals(33.5f, KuwaitPlateSpecs.STANDARD.widthCm, 0f)
        assertEquals(15.5f, KuwaitPlateSpecs.STANDARD.heightCm, 0f)
        assertEquals(33.5f, KuwaitPlateSpecs.SMALL.widthCm, 0f)
        assertEquals(8.5f, KuwaitPlateSpecs.SMALL.heightCm, 0f)
        assertEquals(1f, KuwaitPlateSpecs.MOTORCYCLE.aspect, 0f)
    }

    @Test
    fun `every documented category is present exactly once`() {
        val expected = setOf(
            PlateCategoryType.PRIVATE, PlateCategoryType.PUBLIC, PlateCategoryType.POLICE, PlateCategoryType.GOVERNMENT,
            PlateCategoryType.ARMY, PlateCategoryType.DIPLOMATIC, PlateCategoryType.COMMERCIAL,
            PlateCategoryType.TEMPORARY_CUSTOMS, PlateCategoryType.CONSTRUCTION, PlateCategoryType.NATIONAL_GUARD,
            PlateCategoryType.EMIRI_BUREAU, PlateCategoryType.EXPORT, PlateCategoryType.EMIRI_GUARD,
            PlateCategoryType.FIRE_SERVICE, PlateCategoryType.MOTORCYCLE, PlateCategoryType.POLICE_MOTORCYCLE,
            PlateCategoryType.PUBLIC_TRANSPORT, PlateCategoryType.PUBLIC_BUS, PlateCategoryType.TAXI,
            PlateCategoryType.PUBLIC_GOODS_EXPORT
        )
        val categories = KuwaitPlateSpecs.all.map { it.category }
        assertEquals(expected, categories.toSet())
        assertEquals(categories.size, categories.toSet().size)
        assertEquals(categories.size, KuwaitPlateSpecs.all.map { it.id }.toSet().size)
    }

    @Test
    fun `documented colors`() {
        fun spec(c: PlateCategoryType) = KuwaitPlateSpecs.all.first { it.category == c }
        val table = mapOf(
            PlateCategoryType.PRIVATE to (PlateColor.WHITE to PlateColor.BLACK),
            PlateCategoryType.PUBLIC to (PlateColor.YELLOW to PlateColor.BLACK),
            PlateCategoryType.POLICE to (PlateColor.BLACK to PlateColor.WHITE),
            PlateCategoryType.GOVERNMENT to (PlateColor.BLUE to PlateColor.BLACK),
            PlateCategoryType.ARMY to (PlateColor.BEIGE to PlateColor.BLACK),
            PlateCategoryType.DIPLOMATIC to (PlateColor.WHITE to PlateColor.BLUE),
            PlateCategoryType.COMMERCIAL to (PlateColor.PINK to PlateColor.BLACK),
            PlateCategoryType.TEMPORARY_CUSTOMS to (PlateColor.PURPLE to PlateColor.BLACK),
            PlateCategoryType.CONSTRUCTION to (PlateColor.ORANGE to PlateColor.BLACK),
            PlateCategoryType.NATIONAL_GUARD to (PlateColor.GREEN to PlateColor.YELLOW),
            PlateCategoryType.EMIRI_BUREAU to (PlateColor.BLUE to PlateColor.WHITE),
            PlateCategoryType.EXPORT to (PlateColor.GREEN to PlateColor.BLACK),
            PlateCategoryType.EMIRI_GUARD to (PlateColor.BLUE to PlateColor.WHITE),
            PlateCategoryType.FIRE_SERVICE to (PlateColor.RED to PlateColor.BLACK)
        )
        for ((category, colors) in table) {
            assertEquals(category.name, colors, spec(category).background to spec(category).textColor)
        }
        assertTrue(spec(PlateCategoryType.DIPLOMATIC).redBottomBand)
    }

    @Test
    fun `documented codes, and nothing invented`() {
        fun spec(c: PlateCategoryType) = KuwaitPlateSpecs.all.first { it.category == c }
        assertEquals(1..89, spec(PlateCategoryType.PRIVATE).codes)
        assertEquals(1..10, spec(PlateCategoryType.MOTORCYCLE).codes)
        assertEquals(90..99, spec(PlateCategoryType.PUBLIC).codes)
        assertEquals(93..93, spec(PlateCategoryType.TAXI).codes)
        // The page documents no code for these: they stay Unverified (null).
        listOf(
            PlateCategoryType.POLICE, PlateCategoryType.ARMY, PlateCategoryType.COMMERCIAL, PlateCategoryType.EXPORT,
            PlateCategoryType.CONSTRUCTION, PlateCategoryType.NATIONAL_GUARD, PlateCategoryType.FIRE_SERVICE
        ).forEach { assertNull(it.name, spec(it).codes) }
    }

    @Test
    fun `identifying text`() {
        fun spec(c: PlateCategoryType) = KuwaitPlateSpecs.all.first { it.category == c }
        assertTrue("شرطة" in spec(PlateCategoryType.POLICE).arabicText)
        assertTrue("POLICE" in spec(PlateCategoryType.POLICE).englishText)
        assertTrue("دراجة" in spec(PlateCategoryType.MOTORCYCLE).arabicText)
        assertTrue("CD" in spec(PlateCategoryType.DIPLOMATIC).englishText)
        assertTrue(spec(PlateCategoryType.COMMERCIAL).englishText.isEmpty())
    }

    @Test
    fun `shape lookup by dimensions`() {
        assertEquals(PlateType.LONG, KuwaitPlateSpecs.shapeOf(KuwaitPlateSpecs.LONG))
        assertEquals(PlateType.MOTORCYCLE, KuwaitPlateSpecs.shapeOf(KuwaitPlateSpecs.MOTORCYCLE))
        assertNull(KuwaitPlateSpecs.shapeOf(PlateDimensionsCm(1f, 2f)))
    }
}
