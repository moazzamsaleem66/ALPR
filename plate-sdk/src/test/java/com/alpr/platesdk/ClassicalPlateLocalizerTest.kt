package com.alpr.platesdk

import com.alpr.platesdk.SyntheticScenes.BLACK
import com.alpr.platesdk.SyntheticScenes.POLICE_BLACK
import com.alpr.platesdk.SyntheticScenes.POLICE_WHITE
import com.alpr.platesdk.SyntheticScenes.Style
import com.alpr.platesdk.SyntheticScenes.WHITE
import com.alpr.platesdk.SyntheticScenes.YELLOW
import com.alpr.platesdk.SyntheticScenes.rgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicalPlateLocalizerTest {
    private val localizer = ClassicalPlateLocalizer()
    private val long = Style(WHITE, BLACK)
    private val frontal = SyntheticScenes.rotatedRect(320f, 240f, 400f, 84.6f, 0f) // 52:11

    private fun truthBox(q: PlateQuad) = PlateBox(
        listOf(q.topLeft.x, q.bottomLeft.x).lo().toInt(), listOf(q.topLeft.y, q.topRight.y).lo().toInt(),
        listOf(q.topRight.x, q.bottomRight.x).hi().toInt(), listOf(q.bottomLeft.y, q.bottomRight.y).hi().toInt()
    )

    private fun List<Float>.lo() = minOrNull()!!
    private fun List<Float>.hi() = maxOrNull()!!

    @Test
    fun `frontal long plate is localized with its full boundary and classified Long`() {
        val found = localizer.locate(SyntheticScenes.scene(long, frontal))
        assertNotNull(found)
        found!!
        assertTrue("quality ${found.quality}", found.quality >= 0.55f)
        assertTrue("iou", SyntheticScenes.iou(truthBox(frontal), found.boundingBox) >= 0.85f)
        assertEquals(PlateType.LONG, PlateTypeClassifier.fromGeometry(found.geometry))
        assertEquals(found.geometry.aspect, found.rectified.width.toFloat() / found.rectified.height, found.geometry.aspect * 0.08f)
    }

    @Test
    fun `rotated plate is localized and still Long`() {
        val found = localizer.locate(SyntheticScenes.scene(long, SyntheticScenes.rotatedRect(320f, 240f, 400f, 84.6f, 12f)))
        assertNotNull(found)
        assertEquals(PlateType.LONG, PlateTypeClassifier.fromGeometry(found!!.geometry))
    }

    @Test
    fun `plate seen at an angle is localized but its type stays Unknown`() {
        val quad = PlateQuad(PlatePoint(150f, 160f), PlatePoint(500f, 190f), PlatePoint(500f, 280f), PlatePoint(150f, 300f))
        val found = localizer.locate(SyntheticScenes.scene(long, quad))
        assertNotNull(found)
        assertTrue("skew ${found!!.geometry.perspectiveSkew}", found.geometry.perspectiveSkew > PlateGeometry.MAX_RELIABLE_SKEW)
        assertEquals(PlateType.UNKNOWN, PlateTypeClassifier.fromGeometry(found.geometry))
    }

    @Test
    fun `plate in shadow, small in the frame, yellow and black are all localized`() {
        val cases = mapOf(
            "shaded" to SyntheticScenes.scene(long, frontal, shade = 0.5f),
            "small in frame" to SyntheticScenes.scene(long, SyntheticScenes.rotatedRect(300f, 260f, 150f, 31.7f, 0f)),
            "yellow" to SyntheticScenes.scene(Style(YELLOW, BLACK), frontal),
            "black plate" to SyntheticScenes.scene(Style(POLICE_BLACK, POLICE_WHITE), frontal)
        )
        for ((name, image) in cases) assertNotNull(name, localizer.locate(image))
    }

    @Test
    fun `white rectangle without characters is not a plate`() {
        val blank = Style(WHITE, BLACK, border = true, characters = false)
        assertNull(localizer.locate(SyntheticScenes.scene(blank, frontal)))
    }

    @Test
    fun `white square with one large blob is not a plate`() {
        val image = SyntheticScenes.scene(null, null, background = rgb(70, 75, 80))
        val w = image.width
        val pixels = image.argb.copyOf()
        for (y in 140 until 340) for (x in 220 until 420) pixels[y * w + x] = WHITE
        for (y in 200 until 280) for (x in 280 until 360) pixels[y * w + x] = BLACK
        assertNull(localizer.locate(PixelImage(w, image.height, pixels)))
    }

    @Test
    fun `empty scene and plain light wall are not plates`() {
        assertNull(localizer.locate(SyntheticScenes.scene(null, null)))
        assertNull(localizer.locate(SyntheticScenes.scene(null, null, background = rgb(200, 200, 200))))
    }

    @Test
    fun `OCR-style text without a plate rectangle is not a plate`() {
        // Digit blocks floating on a dark wall: characters, but no plate-colored region around them.
        val image = SyntheticScenes.scene(Style(rgb(70, 75, 80), BLACK, border = false), frontal)
        assertNull(localizer.locate(image))
    }
}
