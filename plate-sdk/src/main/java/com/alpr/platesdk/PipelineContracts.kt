package com.alpr.platesdk

import android.graphics.Bitmap
import android.graphics.Rect

data class PlateDetection(
    val boundingBox: Rect,
    val confidence: Float
)

data class OcrResult(
    val text: String?,
    val confidence: Float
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
    val categoryType: PlateCategoryType?
)

interface PlateVisualAnalyzer {
    fun analyze(
        plateBitmap: Bitmap?,
        rawText: String?,
        country: GccCountry?
    ): PlateVisualAttributes
}
