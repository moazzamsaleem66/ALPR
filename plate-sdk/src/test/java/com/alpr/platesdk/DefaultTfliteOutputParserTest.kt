package com.alpr.platesdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class DefaultTfliteOutputParserTest {

    @Test
    fun `returns highest confidence detection above threshold`() {
        val parser = DefaultTfliteOutputParser(coordinatesAreNormalized = true)
        val rawOutput = floatArrayOf(
            0.10f, 0.20f, 0.50f, 0.40f, 0.55f, 0f,
            0.20f, 0.25f, 0.70f, 0.60f, 0.90f, 0f
        )

        val result = parser.parse(
            rawOutput = rawOutput,
            outputTensorShape = intArrayOf(1, 2, 6),
            imageWidth = 1000,
            imageHeight = 500,
            scoreThreshold = 0.5f
        )

        assertNotNull(result)
        assertEquals(200, result?.boundingBox?.left)
        assertEquals(125, result?.boundingBox?.top)
        assertEquals(700, result?.boundingBox?.right)
        assertEquals(300, result?.boundingBox?.bottom)
        assertEquals(0.90f, result?.confidence)
    }
}
