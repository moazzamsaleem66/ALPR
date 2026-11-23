package com.alpr.platesdk

import com.alpr.platesdk.SyntheticScenes.BLACK
import com.alpr.platesdk.SyntheticScenes.POLICE_BLACK
import com.alpr.platesdk.SyntheticScenes.POLICE_WHITE
import com.alpr.platesdk.SyntheticScenes.Style
import com.alpr.platesdk.SyntheticScenes.WHITE
import com.alpr.platesdk.SyntheticScenes.YELLOW
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlateImageOpsTest {

    private fun prefixRegion(style: Style): PixelImage {
        val image = SyntheticScenes.plateImage(style)
        val r = PlateGlyphLayout.find(image)!!.prefix!!
        return PixelImage(r.right - r.left, r.bottom - r.top, IntArray((r.right - r.left) * (r.bottom - r.top)) {
            image.argb[(r.top + it / (r.right - r.left)) * image.width + r.left + it % (r.right - r.left)]
        })
    }

    @Test
    fun `resize keeps the aspect ratio`() {
        val src = PixelImage(90, 60, IntArray(90 * 60) { SyntheticScenes.WHITE })
        val out = PlateImageOps.resizeToHeight(src, 180)
        assertEquals(180, out.height)
        assertEquals(270, out.width)
    }

    @Test
    fun `variants are upscaled, padded and named`() {
        val variants = PlateImageOps.digitVariants(prefixRegion(Style(YELLOW, BLACK)))
        assertEquals(listOf("original", "contrast", "binary", "binary-thick"), variants.map { it.first })
        val (_, original) = variants.first()
        assertTrue("height ${original.height}", original.height >= 160)
    }

    private fun darkShare(image: PixelImage) = image.argb.count { Hsv.luma(it) < 128f }.toFloat() / image.argb.size

    @Test
    fun `binary output is dark glyphs on white for dark and for light ink`() {
        for (style in listOf(Style(WHITE, BLACK), Style(YELLOW, BLACK), Style(POLICE_BLACK, POLICE_WHITE))) {
            val binary = PlateImageOps.digitVariants(prefixRegion(style)).first { it.first == "binary" }.second
            val share = darkShare(binary)
            assertTrue("dark share $share", share in 0.05f..0.45f)
            // The padded border is background, so it must come out white.
            assertTrue(Hsv.luma(binary.argb[0]) > 200f)
        }
    }

    @Test
    fun `thickening only adds dark pixels`() {
        val variants = PlateImageOps.digitVariants(prefixRegion(Style(WHITE, BLACK))).toMap()
        assertTrue(darkShare(variants.getValue("binary-thick")) > darkShare(variants.getValue("binary")))
    }

    @Test
    fun `contrast stretch lifts a dim crop`() {
        val dim = PixelImage(40, 40, IntArray(1600) { if (it % 7 == 0) SyntheticScenes.rgb(20, 20, 20) else SyntheticScenes.rgb(90, 90, 90) })
        val stretched = PlateImageOps.stretch(PlateImageOps.gray(dim))
        assertTrue(stretched.maxOrNull()!! >= 250f)
        assertTrue(stretched.minOrNull()!! <= 5f)
    }
}
