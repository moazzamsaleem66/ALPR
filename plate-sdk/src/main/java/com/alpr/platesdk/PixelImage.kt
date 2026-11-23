package com.alpr.platesdk

import kotlin.math.max
import kotlin.math.min

/** Plain ARGB pixel buffer, so the image-processing code runs (and is unit-tested) without android.graphics. */
class PixelImage(val width: Int, val height: Int, val argb: IntArray) {
    init {
        require(width > 0 && height > 0 && argb.size == width * height) { "pixel buffer does not match ${width}x$height" }
    }

    /**
     * Nearest-neighbour shrink so the longest side is at most [maxDim]; returns this unchanged when already small.
     * The second value is newWidth / width (the same factor is used for y).
     */
    fun shrunk(maxDim: Int): Pair<PixelImage, Float> {
        if (max(width, height) <= maxDim) return this to 1f
        val factor = maxDim.toFloat() / max(width, height)
        val w = max(1, (width * factor).toInt())
        val h = max(1, (height * factor).toInt())
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val sy = min(height - 1, ((y + 0.5f) / factor).toInt())
            for (x in 0 until w) out[y * w + x] = argb[sy * width + min(width - 1, ((x + 0.5f) / factor).toInt())]
        }
        return PixelImage(w, h, out) to w.toFloat() / width
    }
}

internal object Hsv {
    /** Writes [hue 0..360, saturation 0..1, value 0..1] of an ARGB pixel into [out]. */
    fun convert(argb: Int, out: FloatArray) {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val mx = max(r, max(g, b))
        val d = mx - min(r, min(g, b))
        out[0] = when {
            d <= 1e-6f -> 0f
            mx == r -> 60f * (((g - b) / d + 6f) % 6f)
            mx == g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        out[1] = if (mx > 0f) d / mx else 0f
        out[2] = mx
    }

    /** Perceptual brightness 0..255. */
    fun luma(argb: Int): Float =
        0.299f * ((argb shr 16) and 0xFF) + 0.587f * ((argb shr 8) and 0xFF) + 0.114f * (argb and 0xFF)
}
