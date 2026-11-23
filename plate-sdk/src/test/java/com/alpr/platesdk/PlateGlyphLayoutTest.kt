package com.alpr.platesdk

import com.alpr.platesdk.SyntheticScenes.BLACK
import com.alpr.platesdk.SyntheticScenes.POLICE_BLACK
import com.alpr.platesdk.SyntheticScenes.POLICE_WHITE
import com.alpr.platesdk.SyntheticScenes.Style
import com.alpr.platesdk.SyntheticScenes.WHITE
import com.alpr.platesdk.SyntheticScenes.YELLOW
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlateGlyphLayoutTest {
    private fun find(style: Style) = PlateGlyphLayout.find(SyntheticScenes.plateImage(style))

    @Test
    fun `white plate - two prefix glyphs and five registration glyphs, prefix box left of the number`() {
        val r = find(Style(WHITE, BLACK))!!
        assertEquals(2, r.prefixGlyphs)
        assertEquals(5, r.registrationGlyphs)
        assertFalse(r.twoRows)
        assertTrue(r.prefix!!.right <= r.registration.left + 5)
    }

    @Test
    fun `yellow plate gives the same structure`() {
        val r = find(Style(YELLOW, BLACK))!!
        assertEquals(2, r.prefixGlyphs)
        assertEquals(5, r.registrationGlyphs)
    }

    @Test
    fun `light characters on a dark plate`() {
        val r = find(Style(POLICE_BLACK, POLICE_WHITE))!!
        assertEquals(2, r.prefixGlyphs)
    }

    @Test
    fun `single digit prefix`() {
        val r = find(Style(WHITE, BLACK, prefixCount = 1))!!
        assertEquals(1, r.prefixGlyphs)
        assertEquals(5, r.registrationGlyphs)
    }

    @Test
    fun `compact layout with the prefix above the number`() {
        val two = find(Style(WHITE, BLACK, twoRow = true))!!
        assertTrue(two.twoRows)
        assertEquals(2, two.prefixGlyphs)
        assertEquals(5, two.registrationGlyphs)
        assertTrue(two.prefix!!.bottom <= two.registration.top + 8)
        assertEquals(1, find(Style(YELLOW, BLACK, prefixCount = 1, twoRow = true))!!.prefixGlyphs)
    }

    @Test
    fun `a three glyph group is not treated as a prefix`() {
        val r = find(Style(WHITE, BLACK, prefixCount = 3))!!
        assertNull(r.prefix)
        assertEquals(8, r.registrationGlyphs)
    }

    @Test
    fun `no characters means no layout`() {
        assertNull(find(Style(WHITE, BLACK, characters = false)))
    }

    @Test
    fun `regions survive a rectified perspective view`() {
        val style = Style(YELLOW, BLACK)
        val quad = PlateQuad(PlatePoint(150f, 160f), PlatePoint(500f, 190f), PlatePoint(500f, 280f), PlatePoint(150f, 300f))
        val found = ClassicalPlateLocalizer().locate(SyntheticScenes.scene(style, quad))
        assertNotNull(found)
        val r = PlateGlyphLayout.find(found!!.rectified)!!
        assertEquals(2, r.prefixGlyphs)
        assertEquals(5, r.registrationGlyphs)
    }
}
