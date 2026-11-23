package com.alpr.platesdk

import android.graphics.Bitmap
import android.graphics.Rect

data class PlateBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    fun toRect(): Rect = Rect(left, top, right, bottom)
}

data class PlateDetection(
    val boundingBox: PlateBox,
    val confidence: Float,
    /** Plate format when the model itself distinguishes it (class id mapped by the detector); null otherwise. */
    val plateType: PlateType? = null
)

/** Raw result of one preprocessing variant of a digit-region OCR pass. */
class DigitOcrVariant(val variant: String, val raw: String?, val confidence: Float?)

/** One recognized text line with its box in the coordinates of the crop given to the OCR engine. */
data class OcrLine(val text: String, val box: PlateBox, val confidence: Float? = null)

data class OcrResult(
    val text: String?,
    val confidence: Float,
    val boundingBox: PlateBox? = null,
    /** Engine-reported confidence; null when the engine gives none (then [confidence] is a heuristic). */
    val engineConfidence: Float? = null,
    /** Everything the engine read in the crop (category/country words included); [text] is only the chosen number line. */
    val fullText: String? = null,
    /** Every line with its position, for layout analysis (prefix vs registration number); empty if the engine gives none. */
    val lines: List<OcrLine> = emptyList()
)

data class NormalizedPlate(
    val plateNumber: String?,
    val country: GccCountry?,
    val confidence: Float,
    val sanitizedText: String?,
    val variants: List<String> = emptyList(),
    val characterTokens: List<PlateCharacterToken> = emptyList()
)

interface PlateDetector {
    suspend fun detect(bitmap: Bitmap): PlateDetection?
}

interface OcrEngine {
    suspend fun recognize(plateBitmap: Bitmap): OcrResult

    /** Same as [recognize] but the bitmap is known to be a tight plate crop, so split digit groups may be rejoined. */
    suspend fun recognizePlateCrop(plateBitmap: Bitmap): OcrResult = recognize(plateBitmap)

    /**
     * Reads a small region that holds only digits (the prefix or the registration number) with several preprocessing
     * variants, returning the raw text of each pass before any filtering. [debug] receives the exact bitmaps used.
     * Engines that cannot do this return an empty list.
     */
    suspend fun recognizeDigits(region: Bitmap, debug: ((String, Bitmap) -> Unit)? = null): List<DigitOcrVariant> = emptyList()
}

interface PlatePostProcessor {
    fun process(
        rawText: String?,
        rawConfidence: Float,
        supportedCountries: Set<GccCountry>
    ): NormalizedPlate
}

interface ImageDecoder {
    fun decode(imageBytes: ByteArray): Bitmap?
}

data class PlateVisualAttributes(
    val plateColor: PlateColor?,
    val categoryType: PlateCategoryType?,
    val textColor: PlateColor? = null,
    val redBottomBand: Boolean = false,
    val geometry: PlateGeometryMeasure? = null
)

interface PlateVisualAnalyzer {
    fun analyze(
        plateBitmap: Bitmap?,
        rawText: String?,
        country: GccCountry?
    ): PlateVisualAttributes
}
