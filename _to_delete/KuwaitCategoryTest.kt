package com.alpr.platesdk

import org.junit.Assert.assertEquals
import org.junit.Test

class KuwaitCategoryTest {

    private fun category(color: PlateColor?, redBand: Boolean = false, text: String? = null, country: GccCountry? = GccCountry.KUWAIT) =
        kuwaitCategory(color, redBand, text, country)

    @Test
    fun `colors map to Kuwait MOI categories`() {
        assertEquals(PlateCategoryType.PRIVATE, category(PlateColor.WHITE))
        assertEquals(PlateCategoryType.PUBLIC, category(PlateColor.YELLOW))
        assertEquals(PlateCategoryType.COMMERCIAL, category(PlateColor.PINK))
        assertEquals(PlateCategoryType.GOVERNMENT, category(PlateColor.BLUE))
        assertEquals(PlateCategoryType.POLICE, category(PlateColor.BLACK))
        assertEquals(PlateCategoryType.OTHER, category(PlateColor.RED))
    }

    @Test
    fun `white plate with red bottom band is diplomatic, not private`() {
        assertEquals(PlateCategoryType.DIPLOMATIC, category(PlateColor.WHITE, redBand = true))
    }

    @Test
    fun `unknown color, missing color and non-Kuwait stay unknown`() {
        assertEquals(PlateCategoryType.UNKNOWN, category(PlateColor.UNKNOWN))
        assertEquals(PlateCategoryType.UNKNOWN, category(null))
        assertEquals(PlateCategoryType.UNKNOWN, category(PlateColor.WHITE, country = GccCountry.UAE))
        assertEquals(PlateCategoryType.UNKNOWN, category(PlateColor.WHITE, country = null))
    }

    @Test
    fun `category never depends on the digits`() {
        assertEquals(PlateCategoryType.PRIVATE, category(PlateColor.WHITE, text = "93-12345"))
        assertEquals(PlateCategoryType.UNKNOWN, category(PlateColor.UNKNOWN, text = "10-23456"))
    }
}
