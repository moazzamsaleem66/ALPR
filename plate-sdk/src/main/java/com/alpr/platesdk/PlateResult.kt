package com.alpr.platesdk

import android.graphics.Bitmap
import android.graphics.Rect

data class PlateResult(
    val plateNumber: String?,
    val confidence: Float,
    val boundingBox: Rect?,
    val croppedPlate: Bitmap?,
    val rawText: String?,
    val country: GccCountry?,
    val plateColor: PlateColor? = null,
    val categoryType: PlateCategoryType? = null,
    val normalizedVariants: List<String> = emptyList(),
    val characterTokens: List<PlateCharacterToken> = emptyList(),
    val readable: Boolean,
    val isSuccess: Boolean,
    val errorMessage: String? = null
)

enum class GccCountry {
    KUWAIT,
    SAUDI_ARABIA,
    UAE,
    QATAR,
    BAHRAIN,
    OMAN,
    UNKNOWN
}

enum class PlateColor {
    WHITE,
    YELLOW,
    RED,
    BLUE,
    GREEN,
    BLACK,
    UNKNOWN
}

enum class PlateCategoryType {
    PRIVATE,
    COMMERCIAL,
    TAXI,
    GOVERNMENT,
    DIPLOMATIC,
    UNKNOWN
}

enum class PlateCharacterScript {
    LATIN,
    ARABIC_LETTER,
    ASCII_DIGIT,
    ARABIC_DIGIT,
    SEPARATOR,
    OTHER
}

data class PlateCharacterToken(
    val original: String,
    val normalized: String,
    val script: PlateCharacterScript
)
