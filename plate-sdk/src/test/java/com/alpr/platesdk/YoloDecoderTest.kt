package com.alpr.platesdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YoloDecoderTest {

    private val identity = Letterbox(scale = 1f, padX = 0f, padY = 0f)

    private fun decode(
        output: FloatArray,
        shape: IntArray,
        config: YoloOutputConfig = YoloOutputConfig(),
        letterbox: Letterbox = identity,
        input: Int = 100,
        source: Pair<Int, Int> = 100 to 100,
        threshold: Float = 0.5f
    ) = YoloDecoder.decode(output, shape, input, input, letterbox, source.first, source.second, config, threshold)

    @Test
    fun `letterbox fits wide frame with vertical padding and maps back`() {
        val box = Letterbox.fit(1280, 720, 640, 640)

        assertEquals(0.5f, box.scale, 0f)
        assertEquals(0f, box.padX, 0f)
        assertEquals(140f, box.padY, 0f)
        assertEquals(0f, box.toSourceY(140f), 0f)
        assertEquals(720f, box.toSourceY(500f), 0f)
    }

    @Test
    fun `channels-first normalized output is mapped through letterbox and deduplicated by NMS`() {
        // [1, 5, 3]: rows are cx, cy, w, h, score; three candidates.
        val output = floatArrayOf(
            0.5f, 0.51f, 0.9f,
            0.5f, 0.5f, 0.9f,
            0.25f, 0.25f, 0.1f,
            0.125f, 0.125f, 0.1f,
            0.9f, 0.6f, 0.1f
        )

        val result = decode(
            output = output,
            shape = intArrayOf(1, 5, 3),
            letterbox = Letterbox.fit(1280, 720, 640, 640),
            input = 640,
            source = 1280 to 720
        )

        assertEquals(1, result.size)
        assertEquals(PlateBox(480, 280, 800, 440), result[0].boundingBox)
        assertEquals(0.9f, result[0].confidence, 0f)
    }

    @Test
    fun `candidates-first pixel output is detected without unit config`() {
        // [1, 8, 5]: eight candidates, one real; coordinates in model-input pixels.
        val output = FloatArray(8 * 5)
        floatArrayOf(50f, 50f, 20f, 10f, 0.8f).copyInto(output)

        val result = decode(output, intArrayOf(1, 8, 5))

        assertEquals(listOf(PlateBox(40, 45, 60, 55)), result.map { it.boundingBox })
    }

    @Test
    fun `end-to-end output keeps only the target class`() {
        val output = FloatArray(8 * 6)
        floatArrayOf(0.125f, 0.25f, 0.5f, 0.75f, 0.95f, 0f).copyInto(output, 0)
        floatArrayOf(0.25f, 0.25f, 0.75f, 0.5f, 0.7f, 1f).copyInto(output, 6)

        val result = decode(
            output,
            intArrayOf(1, 8, 6),
            YoloOutputConfig(format = YoloOutputFormat.END_TO_END, targetClassIndex = 1)
        )

        assertEquals(listOf(PlateBox(25, 25, 75, 50)), result.map { it.boundingBox })
    }

    @Test
    fun `objectness is multiplied into the score`() {
        // [1, 6, 8] channels-first: cx, cy, w, h, objectness, class score.
        fun output(objectness: Float) = FloatArray(6 * 8).also {
            it[0] = 50f; it[8] = 50f; it[16] = 20f; it[24] = 10f; it[32] = objectness; it[40] = 0.9f
        }
        val config = YoloOutputConfig(format = YoloOutputFormat.OBJECTNESS_AND_CLASS_SCORES)

        assertTrue(decode(output(0.5f), intArrayOf(1, 6, 8), config).isEmpty()) // 0.45 < 0.5
        assertEquals(1, decode(output(0.9f), intArrayOf(1, 6, 8), config).size) // 0.81
    }

    @Test
    fun `winning class id becomes the plate type and the confidence is its score`() {
        // [1, 6, 8] channels-first (cx, cy, w, h, long score, small score): candidate 0 is small, candidate 1 is long.
        val output = FloatArray(6 * 8)
        listOf(
            floatArrayOf(25f, 25f, 20f, 20f, 0.1f, 0.8f),
            floatArrayOf(75f, 75f, 20f, 20f, 0.7f, 0.2f)
        ).forEachIndexed { row, values -> values.forEachIndexed { channel, v -> output[channel * 8 + row] = v } }
        val config = YoloOutputConfig(classPlateTypes = listOf(PlateType.LONG, PlateType.SMALL))

        val result = decode(output, intArrayOf(1, 6, 8), config)

        assertEquals(listOf(PlateType.SMALL, PlateType.LONG), result.map { it.plateType })
        assertEquals(0.8f, result[0].confidence, 0f)
    }

    @Test
    fun `no class mapping leaves plate type null for geometry to decide`() {
        val output = FloatArray(5 * 8)
        floatArrayOf(50f, 50f, 20f, 10f, 0.8f).forEachIndexed { channel, v -> output[channel * 8] = v }

        assertEquals(null, decode(output, intArrayOf(1, 5, 8)).single().plateType)
    }

    @Test
    fun `shape that does not fit the configured format yields nothing`() {
        assertTrue(decode(FloatArray(10), intArrayOf(1, 2, 5)).isEmpty())
        assertTrue(decode(FloatArray(12), intArrayOf(1, 4, 3)).isEmpty())
        assertTrue(decode(FloatArray(7), intArrayOf(1, 5, 3)).isEmpty())
    }
}
