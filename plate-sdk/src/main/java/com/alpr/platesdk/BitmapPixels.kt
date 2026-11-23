package com.alpr.platesdk

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min

/** Copies the bitmap into a [PixelImage], shrunk so the longest side is at most [maxDim]. The bitmap is not modified. */
internal fun Bitmap.toPixelImage(maxDim: Int = 1280): PixelImage {
    val factor = min(1f, maxDim.toFloat() / max(width, height))
    val source = if (factor < 1f) {
        Bitmap.createScaledBitmap(this, max(1, (width * factor).toInt()), max(1, (height * factor).toInt()), true)
    } else this
    val pixels = IntArray(source.width * source.height)
    source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
    val image = PixelImage(source.width, source.height, pixels)
    if (source !== this) source.recycle()
    return image
}

internal fun PixelImage.toBitmap(): Bitmap = Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)
