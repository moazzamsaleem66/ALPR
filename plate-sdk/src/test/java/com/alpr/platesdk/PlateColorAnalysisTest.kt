package com.alpr.platesdk

import com.alpr.platesdk.SyntheticScenes.BLACK
import com.alpr.platesdk.SyntheticScenes.BLUE
import com.alpr.platesdk.SyntheticScenes.GREEN
import com.alpr.platesdk.SyntheticScenes.NAVY_TEXT
import com.alpr.platesdk.SyntheticScenes.POLICE_BLACK
import com.alpr.platesdk.SyntheticScenes.POLICE_WHITE
import com.alpr.platesdk.SyntheticScenes.Style
import com.alpr.platesdk.SyntheticScenes.WHITE
import com.alpr.platesdk.SyntheticScenes.YELLOW
import com.alpr.platesdk.SyntheticScenes.rgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlateColorAnalysisTest {

    private fun analyze(image: PixelImage) = PlateColorAnalysis.analyze(image)
    private fun plate(background: Int, ink: Int) = SyntheticScenes.plateImage(Style(background, ink))

    private fun check(background: Int, ink: Int, expectedBackground: PlateColor, expectedText: PlateColor) {
        val r = analyze(plate(background, ink))
        assertEquals("background", expectedBackground, r.background)
        assertEquals("character color", expectedText, r.textColor)
    }

    @Test fun `white plate black characters`() = check(WHITE, BLACK, PlateColor.WHITE, PlateColor.BLACK)
    @Test fun `yellow plate black characters`() = check(YELLOW, BLACK, PlateColor.YELLOW, PlateColor.BLACK)
    @Test fun `black plate white characters`() = check(POLICE_BLACK, POLICE_WHITE, PlateColor.BLACK, PlateColor.WHITE)
    @Test fun `blue plate white characters`() = check(BLUE, rgb(245, 245, 245), PlateColor.BLUE, PlateColor.WHITE)
    @Test fun `green plate black characters`() = check(GREEN, BLACK, PlateColor.GREEN, PlateColor.BLACK)
    @Test fun `green plate yellow characters`() = check(GREEN, YELLOW, PlateColor.GREEN, PlateColor.YELLOW)
    @Test fun `pink plate`() = check(rgb(240, 160, 190), BLACK, PlateColor.PINK, PlateColor.BLACK)
    @Test fun `orange plate`() = check(rgb(250, 130, 20), BLACK, PlateColor.ORANGE, PlateColor.BLACK)
    @Test fun `purple plate`() = check(rgb(130, 60, 160), BLACK, PlateColor.PURPLE, PlateColor.BLACK)
    @Test fun `red plate`() = check(rgb(210, 30, 30), BLACK, PlateColor.RED, PlateColor.BLACK)
    @Test fun `beige plate`() = check(rgb(225, 200, 160), BLACK, PlateColor.BEIGE, PlateColor.BLACK)

    @Test
    fun `white plate in shadow, dim light and warm light is still white with black characters`() {
        val white = plate(WHITE, BLACK)
        val shaded = PixelImage(white.width, white.height, IntArray(white.argb.size) {
            SyntheticScenes.scale(white.argb[it], 0.5f + 0.5f * (it % white.width) / white.width)
        })
        val dim = SyntheticScenes.map(white) { SyntheticScenes.scale(it, 0.45f) }
        val warm = SyntheticScenes.map(white) { rgb((it shr 16) and 0xFF, (it shr 8) and 0xFF, (((it and 0xFF) * 0.78f)).toInt()) }
        for ((name, image) in listOf("shaded" to shaded, "dim" to dim, "warm" to warm)) {
            val r = analyze(image)
            assertEquals(name, PlateColor.WHITE, r.background)
            assertEquals(name, PlateColor.BLACK, r.textColor)
        }
    }

    @Test
    fun `dim yellow plate is still yellow`() {
        val dim = SyntheticScenes.map(plate(YELLOW, BLACK)) { SyntheticScenes.scale(it, 0.5f) }
        assertEquals(PlateColor.YELLOW, analyze(dim).background)
    }

    @Test
    fun `diplomatic plate has blue characters and a red band`() {
        val r = analyze(SyntheticScenes.plateImage(Style(WHITE, NAVY_TEXT, redBand = true)))
        assertEquals(PlateColor.WHITE, r.background)
        assertEquals(PlateColor.BLUE, r.textColor)
        assertTrue(r.redBottomBand)
    }

    @Test
    fun `plain plates have no red band`() {
        assertFalse(analyze(plate(WHITE, BLACK)).redBottomBand)
    }

    @Test
    fun `a blank surface without characters is unknown, not white`() {
        val blank = SyntheticScenes.plateImage(Style(WHITE, BLACK, border = false, characters = false))
        val r = analyze(blank)
        assertEquals(PlateColor.UNKNOWN, r.background)
        assertNull(r.textColor)
    }

    @Test
    fun `uniform gray is unknown`() {
        val gray = PixelImage(520, 110, IntArray(520 * 110) { rgb(128, 128, 128) })
        assertEquals(PlateColor.UNKNOWN, analyze(gray).background)
    }

    @Test
    fun `border and surroundings do not decide the background`() {
        // Black border and a dark frame around a white plate: still white.
        val white = SyntheticScenes.plateImage(Style(WHITE, BLACK, border = true))
        assertEquals(PlateColor.WHITE, analyze(white).background)
    }
}
