package com.alpr.platesdk

import android.graphics.Bitmap
import android.util.Log
import kotlin.math.max
import kotlin.math.min

/** Receives the exact bitmaps the OCR stage sees (debug builds only). */
fun interface PlateDebugSink {
    fun onCrop(name: String, bitmap: Bitmap)
}

internal class PlateRegionRead(
    val regions: PlateTextRegions,
    val prefix: DigitSelection?,
    val registration: DigitSelection
)

/**
 * Prefix and registration number are cropped separately from the rectified plate, upscaled, preprocessed and read
 * by several OCR passes; the passes (plus the whole-plate OCR) vote. Everything that happens is logged under the
 * tag "AlprPrefix": crop size, ROI boxes, raw text of every pass before any filtering, rejected candidates and why.
 */
internal class PlateRegionReader(
    private val ocr: OcrEngine,
    private val sink: PlateDebugSink?,
    private val scanId: Long
) {
    suspend fun read(plateCrop: Bitmap, plateOcrPrefix: String?, plateOcrRegistration: String?): PlateRegionRead? {
        val image = plateCrop.toPixelImage(MAX_DIM)
        val factor = plateCrop.width.toFloat() / image.width
        sink?.onCrop("${scanId}_plate", plateCrop)
        val regions = PlateGlyphLayout.find(image)
        if (regions == null) {
            AlprLog.d(TAG, "scan=$scanId plate crop ${plateCrop.width}x${plateCrop.height}: no prefix/registration glyph layout found")
            return null
        }
        AlprLog.d(
            TAG,
            "scan=$scanId plate crop ${plateCrop.width}x${plateCrop.height} twoRows=${regions.twoRows} " +
                "prefixROI=${regions.prefix?.let(::fmt)} (${regions.prefixGlyphs} glyphs) " +
                "registrationROI=${fmt(regions.registration)} (${regions.registrationGlyphs} glyphs) scale=$factor"
        )
        val prefix = regions.prefix?.let {
            select("prefix", plateCrop, scaled(it, factor, plateCrop), plateOcrPrefix, 1, MAX_PREFIX_DIGITS, regions.prefixGlyphs)
        }
        val registration = select(
            "registration", plateCrop, scaled(regions.registration, factor, plateCrop),
            plateOcrRegistration, MIN_REGISTRATION_DIGITS, MAX_REGISTRATION_DIGITS, regions.registrationGlyphs
        )
        return PlateRegionRead(regions, prefix, registration)
    }

    private suspend fun select(
        label: String, plateCrop: Bitmap, roi: PlateBox, plateOcrValue: String?, minLen: Int, maxLen: Int, expectedGlyphs: Int
    ): DigitSelection {
        val region = Bitmap.createBitmap(plateCrop, roi.left, roi.top, roi.right - roi.left, roi.bottom - roi.top)
        sink?.onCrop("${scanId}_${label}_roi", region)
        val variants = try {
            ocr.recognizeDigits(region) { name, bitmap -> sink?.onCrop("${scanId}_${label}_$name", bitmap) }
        } finally {
            region.recycle()
        }
        val candidates = variants.map { DigitCandidate(it.variant, it.raw, it.confidence) } +
            listOfNotNull(plateOcrValue?.let { DigitCandidate("plate-ocr", it, null) })
        val selection = DigitSelector.select(candidates, minLen, maxLen, expectedGlyphs)
        AlprLog.d(
            TAG,
            "scan=$scanId $label: raw=[" + variants.joinToString(" ; ") { "${it.variant}='${it.raw?.replace('\n', '|')}'" } +
                "] plate-ocr='$plateOcrValue' expectedGlyphs=$expectedGlyphs -> selected='${selection.value}' " +
                "${selection.status} votes=${selection.votes} rejected=${selection.rejected}"
        )
        return selection
    }

    private fun scaled(box: PlateBox, factor: Float, bitmap: Bitmap): PlateBox {
        val l = (box.left * factor).toInt().coerceIn(0, bitmap.width - 1)
        val t = (box.top * factor).toInt().coerceIn(0, bitmap.height - 1)
        return PlateBox(l, t, max(l + 1, min(bitmap.width, (box.right * factor).toInt())), max(t + 1, min(bitmap.height, (box.bottom * factor).toInt())))
    }

    private fun fmt(b: PlateBox) = "${b.left},${b.top},${b.right},${b.bottom}"

    private companion object {
        const val TAG = "AlprPrefix"
        const val MAX_DIM = 1280
        const val MAX_PREFIX_DIGITS = 2
        const val MIN_REGISTRATION_DIGITS = 3
        const val MAX_REGISTRATION_DIGITS = 6
    }
}
