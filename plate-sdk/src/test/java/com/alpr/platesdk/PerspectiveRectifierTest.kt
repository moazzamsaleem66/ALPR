package com.alpr.platesdk

import com.alpr.platesdk.SyntheticScenes.BLACK
import com.alpr.platesdk.SyntheticScenes.Style
import com.alpr.platesdk.SyntheticScenes.WHITE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerspectiveRectifierTest {

    @Test
    fun `solve maps the four corners exactly`() {
        val from = listOf(PlatePoint(0f, 0f), PlatePoint(100f, 0f), PlatePoint(100f, 50f), PlatePoint(0f, 50f))
        val to = listOf(PlatePoint(10f, 20f), PlatePoint(210f, 40f), PlatePoint(200f, 160f), PlatePoint(15f, 120f))
        val h = PerspectiveRectifier.solve(from, to)!!
        for (i in 0 until 4) {
            val p = PerspectiveRectifier.apply(h, from[i].x.toDouble(), from[i].y.toDouble())
            assertEquals(to[i].x, p.x, 0.01f)
            assertEquals(to[i].y, p.y, 0.01f)
        }
    }

    @Test
    fun `degenerate quad has no solution`() {
        val p = PlatePoint(5f, 5f)
        assertNull(PerspectiveRectifier.solve(listOf(p, p, p, p), listOf(p, p, p, p)))
    }

    @Test
    fun `rectifying a perspective view recovers the flat plate`() {
        val style = Style(WHITE, BLACK)
        val quad = PlateQuad(PlatePoint(150f, 160f), PlatePoint(500f, 190f), PlatePoint(500f, 280f), PlatePoint(150f, 300f))
        val scene = SyntheticScenes.scene(style, quad)
        val flat = PerspectiveRectifier.rectify(scene, quad, SyntheticScenes.TEX_W, SyntheticScenes.TEX_H)
        assertNotNull(flat)
        var same = 0
        for (v in 0 until SyntheticScenes.TEX_H) for (u in 0 until SyntheticScenes.TEX_W) {
            val expected = Hsv.luma(SyntheticScenes.texel(style, u, v)) > 128f
            val actual = Hsv.luma(flat!!.argb[v * SyntheticScenes.TEX_W + u]) > 128f
            if (expected == actual) same++
        }
        val share = same.toFloat() / (SyntheticScenes.TEX_W * SyntheticScenes.TEX_H)
        assertTrue("agreement $share", share >= 0.90f)
    }
}
