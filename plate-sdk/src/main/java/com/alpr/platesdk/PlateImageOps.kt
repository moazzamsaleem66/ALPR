package com.alpr.platesdk

import kotlin.math.max
import kotlin.math.min

/** Preprocessing for small digit regions. Pure pixel code; ML Kit gets the results as bitmaps. */
internal object PlateImageOps {
    private const val TARGET_HEIGHT = 160
    private const val PAD_X = 0.5f
    private const val PAD_Y = 0.4f
    private const val THRESHOLD_C = 0.12f

    /** (variant name, image) pairs for the OCR passes: original, contrast-stretched, adaptive-threshold, thickened strokes. */
    fun digitVariants(region: PixelImage): List<Pair<String, PixelImage>> {
        val padded = pad(resizeToHeight(region, TARGET_HEIGHT), PAD_X, PAD_Y)
        val gray = gray(padded)
        val stretched = stretch(gray)
        val binary = adaptiveThreshold(stretched, padded.width, padded.height)
        return listOf(
            "original" to padded,
            "contrast" to toImage(stretched, padded.width, padded.height),
            "binary" to toImage(binary, padded.width, padded.height),
            "binary-thick" to toImage(thicken(binary, padded.width, padded.height), padded.width, padded.height)
        )
    }

    /** Bilinear resize to [height] keeping the aspect ratio. */
    fun resizeToHeight(src: PixelImage, height: Int): PixelImage {
        val width = max(1, Math.round(src.width.toFloat() * height / src.height))
        if (width == src.width && height == src.height) return src
        val quad = PlateQuad(
            PlatePoint(0f, 0f), PlatePoint(src.width - 1f, 0f),
            PlatePoint(src.width - 1f, src.height - 1f), PlatePoint(0f, src.height - 1f)
        )
        return PerspectiveRectifier.rectify(src, quad, width, height) ?: src
    }

    /** Adds a margin of the region's edge color: recognizers read isolated glyphs far better with background around them. */
    fun pad(src: PixelImage, fractionX: Float, fractionY: Float): PixelImage {
        val px = (src.height * fractionX).toInt()
        val py = (src.height * fractionY).toInt()
        var r = 0L; var g = 0L; var b = 0L; var n = 0
        fun add(c: Int) { r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF; n++ }
        for (x in 0 until src.width) { add(src.argb[x]); add(src.argb[(src.height - 1) * src.width + x]) }
        for (y in 0 until src.height) { add(src.argb[y * src.width]); add(src.argb[y * src.width + src.width - 1]) }
        val fill = (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
        val w = src.width + 2 * px
        val h = src.height + 2 * py
        val out = IntArray(w * h) { fill }
        for (y in 0 until src.height) System.arraycopy(src.argb, y * src.width, out, (y + py) * w + px, src.width)
        return PixelImage(w, h, out)
    }

    fun gray(src: PixelImage) = FloatArray(src.argb.size) { Hsv.luma(src.argb[it]) }

    /** Maps the 2nd..98th brightness percentile to 0..255. */
    fun stretch(gray: FloatArray): FloatArray {
        val sorted = gray.copyOf().also { it.sort() }
        val lo = sorted[(sorted.size * 0.02f).toInt()]
        val hi = sorted[min(sorted.size - 1, (sorted.size * 0.98f).toInt())]
        if (hi - lo < 8f) return gray.copyOf()
        return FloatArray(gray.size) { ((gray[it] - lo) / (hi - lo) * 255f).coerceIn(0f, 255f) }
    }

    /** Local-mean threshold (window about half the image height) giving dark glyphs on white, whatever the polarity of the plate. */
    fun adaptiveThreshold(gray: FloatArray, w: Int, h: Int): FloatArray {
        val sorted = gray.copyOf().also { it.sort() }
        val median = sorted[sorted.size / 2]
        val lightInk = (sorted[min(sorted.size - 1, (sorted.size * 0.98f).toInt())] - median) >
            (median - sorted[(sorted.size * 0.02f).toInt()])
        val integral = LongArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0L
            for (x in 0 until w) {
                row += gray[y * w + x].toLong()
                integral[(y + 1) * (w + 1) + x + 1] = integral[y * (w + 1) + x + 1] + row
            }
        }
        val radius = max(2, h / 4)
        return FloatArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val x0 = max(0, x - radius); val x1 = min(w, x + radius + 1)
            val y0 = max(0, y - radius); val y1 = min(h, y + radius + 1)
            val sum = integral[y1 * (w + 1) + x1] - integral[y0 * (w + 1) + x1] - integral[y1 * (w + 1) + x0] + integral[y0 * (w + 1) + x0]
            val mean = sum.toFloat() / ((x1 - x0) * (y1 - y0))
            val isInk = if (lightInk) gray[i] > mean * (1f + THRESHOLD_C) else gray[i] < mean * (1f - THRESHOLD_C)
            if (isInk) 0f else 255f
        }
    }

    /** Dilates the dark glyphs by one pixel so thin or broken strokes of stylized digits join up. */
    fun thicken(binary: FloatArray, w: Int, h: Int): FloatArray = FloatArray(w * h) { i ->
        val x = i % w
        val y = i / w
        var dark = false
        for (dy in -1..1) for (dx in -1..1) {
            val nx = x + dx
            val ny = y + dy
            if (nx in 0 until w && ny in 0 until h && binary[ny * w + nx] == 0f) dark = true
        }
        if (dark) 0f else 255f
    }

    fun toImage(gray: FloatArray, w: Int, h: Int) = PixelImage(w, h, IntArray(w * h) {
        val v = gray[it].toInt().coerceIn(0, 255)
        (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    })
}
