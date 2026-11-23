package com.alpr.platesdk

import org.junit.Assert.assertEquals
import org.junit.Test

class PlateTypeClassifierTest {

    @Test
    fun `documented aspect ratios`() {
        assertEquals(PlateType.LONG, PlateTypeClassifier.fromAspect(52f / 11f))
        assertEquals(PlateType.STANDARD, PlateTypeClassifier.fromAspect(33.5f / 15.5f))
        assertEquals(PlateType.SMALL, PlateTypeClassifier.fromAspect(33.5f / 8.5f))
        assertEquals(PlateType.MOTORCYCLE, PlateTypeClassifier.fromAspect(1f))
    }

    @Test
    fun `ratios far from any documented shape are unknown`() {
        assertEquals(PlateType.UNKNOWN, PlateTypeClassifier.fromAspect(0.3f))
        assertEquals(PlateType.UNKNOWN, PlateTypeClassifier.fromAspect(9f))
        assertEquals(PlateType.UNKNOWN, PlateTypeClassifier.fromAspect(0f))
    }

    private fun measure(aspect: Float, skew: Float = 0f, coverage: Float = 0.9f) = PlateGeometryMeasure(aspect, skew, coverage)

    @Test
    fun `geometry with low skew uses the measured aspect`() {
        assertEquals(PlateType.LONG, PlateTypeClassifier.fromGeometry(measure(52f / 11f)))
    }

    @Test
    fun `strong perspective skew is not trusted`() {
        assertEquals(PlateType.UNKNOWN, PlateTypeClassifier.fromGeometry(measure(52f / 11f, skew = 0.4f)))
    }

    @Test
    fun `a mask that barely covers the crop is not trusted`() {
        assertEquals(PlateType.UNKNOWN, PlateTypeClassifier.fromGeometry(measure(52f / 11f, coverage = 0.1f)))
    }

    @Test
    fun `no geometry is unknown`() {
        assertEquals(PlateType.UNKNOWN, PlateTypeClassifier.fromGeometry(null))
    }

    @Test
    fun `a ratio two documented formats could both explain is unknown`() {
        // 4.31 is within 10% of both Long (4.73) and Small (3.94).
        assertEquals(PlateType.UNKNOWN, PlateTypeClassifier.fromAspect(4.31f))
    }
}
