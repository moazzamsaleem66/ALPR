package com.alpr.platesdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlateGeometryTest {

    private fun mask(w: Int, h: Int, inside: (Int, Int) -> Boolean) =
        BooleanArray(w * h) { inside(it % w, it / w) }

    @Test
    fun `axis aligned rectangle keeps its aspect and has no skew`() {
        val w = 200
        val h = 80
        val (quad, coverage) = PlateGeometry.findQuad(mask(w, h) { _, _ -> true }, w, h)!!
        val m = PlateGeometry.measure(quad, coverage)!!
        assertEquals(w.toFloat() / h, m.aspect, 0.15f)
        assertEquals(0f, m.perspectiveSkew, 0.05f)
        assertTrue(m.coverage > 0.9f)
    }

    @Test
    fun `plate inside a larger crop is measured, not the crop`() {
        val w = 300
        val h = 200
        // 52:11 plate (about 260x55) centered in a 300x200 crop.
        val (quad, coverage) = PlateGeometry.findQuad(mask(w, h) { x, y -> x in 20..279 && y in 70..124 }, w, h)!!
        val m = PlateGeometry.measure(quad, coverage)!!
        assertEquals(52f / 11f, m.aspect, 0.5f)
        assertEquals(PlateType.LONG, PlateTypeClassifier.fromAspect(m.aspect))
    }

    @Test
    fun `perspective trapezoid is flagged as skewed`() {
        val w = 300
        val h = 100
        // Left edge 100 high, right edge 50 high: strong perspective.
        val m = mask(w, h) { x, y ->
            val half = 50f - 25f * x / w
            y >= 50 - half && y <= 50 + half
        }
        val (quad, coverage) = PlateGeometry.findQuad(m, w, h)!!
        val measured = PlateGeometry.measure(quad, coverage)!!
        assertTrue("skew ${measured.perspectiveSkew}", measured.perspectiveSkew > PlateGeometry.MAX_RELIABLE_SKEW)
        assertEquals(PlateType.UNKNOWN, PlateTypeClassifier.fromGeometry(measured))
    }

    @Test
    fun `empty mask has no quad`() {
        assertNull(PlateGeometry.findQuad(BooleanArray(100), 10, 10))
    }

    @Test
    fun `quad exists for a rotated rectangle`() {
        val w = 200
        val h = 200
        val m = mask(w, h) { x, y ->
            val u = (x - 100) * 0.9397f + (y - 100) * 0.3420f // 20 degrees
            val v = -(x - 100) * 0.3420f + (y - 100) * 0.9397f
            u in -80f..80f && v in -20f..20f
        }
        assertNotNull(PlateGeometry.findQuad(m, w, h))
    }
}
