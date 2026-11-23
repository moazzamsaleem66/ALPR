package com.alpr.platesdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
            outputTensorShape = intArrayOf(2, 6),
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

    @Test
    fun `ssd parser returns highest scoring plate class`() {
        val result = SsdTfliteOutputParser(targetClassIndex = 1).parse(
            boxes = arrayOf(
                floatArrayOf(0.10f, 0.20f, 0.80f, 0.90f),
                floatArrayOf(0.25f, 0.30f, 0.60f, 0.70f),
                floatArrayOf(0.20f, 0.15f, 0.55f, 0.75f)
            ),
            classes = floatArrayOf(0f, 1f, 1f),
            scores = floatArrayOf(0.99f, 0.70f, 0.92f),
            detectionCount = 3,
            imageWidth = 1000,
            imageHeight = 500,
            scoreThreshold = 0.5f
        )

        assertEquals(150, result?.boundingBox?.left)
        assertEquals(100, result?.boundingBox?.top)
        assertEquals(750, result?.boundingBox?.right)
        assertEquals(275, result?.boundingBox?.bottom)
        assertEquals(0.92f, result?.confidence)
    }

    @Test
    fun `ssd parser rejects vehicle detections`() {
        val result = SsdTfliteOutputParser(targetClassIndex = 1).parse(
            boxes = arrayOf(floatArrayOf(0.1f, 0.1f, 0.9f, 0.9f)),
            classes = floatArrayOf(0f),
            scores = floatArrayOf(0.99f),
            detectionCount = 1,
            imageWidth = 1000,
            imageHeight = 500,
            scoreThreshold = 0.5f
        )

        assertNull(result)
    }
}
