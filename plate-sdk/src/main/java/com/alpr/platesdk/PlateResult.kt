package com.alpr.platesdk

import android.graphics.Bitmap

data class PlateResult(
    val plateNumber: String?,
    val confidence: Float,
    val boundingBox: PlateBox?,
    val croppedPlate: Bitmap?,
    val rawText: String?,
    val country: GccCountry?,
    val plateColor: PlateColor? = null,
    val categoryType: PlateCategoryType? = null,
    val normalizedVariants: List<String> = emptyList(),
    val characterTokens: List<PlateCharacterToken> = emptyList(),
    val readable: Boolean,
    val isSuccess: Boolean,
    val errorMessage: String? = null,
    /** True when no detector found a plate box; crop is the full frame and box/color/category are unreliable. */
    val ocrFallback: Boolean = false,
    /** Plate as printed (e.g. `10-23456`); [plateNumber] stays the canonical form used for matching. */
    val displayText: String? = null,
    /** Physical plate shape from the detector box; UNKNOWN in OCR fallback. */
    val plateType: PlateType = PlateType.UNKNOWN,
    /** Detector score (0..1, not a calibrated probability); null when no detector found the plate. */
    val detectionConfidence: Float? = null,
    /** Same as [plateNumber]; kept as its own field so consumers can rely on the canonical form explicitly. */
    val normalizedPlateNumber: String? = null,
    /** Color of the characters, measured on the plate crop; null when not measurable. */
    val plateTextColor: PlateColor? = null,
    /** Arabic words printed on the plate (category/country text), digits excluded. Empty if none were read. */
    val detectedArabicText: List<String> = emptyList(),
    /** English words printed on the plate (category/country text), digits excluded. */
    val detectedEnglishText: List<String> = emptyList(),
    /** OCR engine's own confidence (0..1); null when the engine does not report one. */
    val recognitionConfidence: Float? = null,
    /** Matched cues / possible cues for the chosen category (heuristic, not a probability); null when Unknown. */
    val classificationConfidence: Float? = null,
    /** Who found the plate boundary: a trained model, classical image processing, or nobody (OCR over a guessed region). */
    val localizationSource: LocalizationSource = LocalizationSource.NONE,
    /** Quality of an [LocalizationSource.IMAGE_PROCESSING] localization (0..1 heuristic); null for model or no localization. */
    val localizationQuality: Float? = null,
    /** Leading digit group read as its own group (e.g. `90`); null when none was seen. Its meaning is NOT assumed. */
    val platePrefix: String? = null,
    /** Main digit group (e.g. `23456`); null when the layout could not be read as separate groups. */
    val registrationNumber: String? = null,
    /** Plate as printed, `prefix-registration` when a prefix group exists (e.g. `90-23456`). */
    val fullPlateNumber: String? = null,
    /** NONE: no separate prefix group; VERIFIED: independent OCR passes agree; UNVERIFIED: read but not trusted (never merged into [plateNumber]). */
    val platePrefixStatus: PrefixStatus = PrefixStatus.NONE,
    /** Country identified from what is on the plate (printed name, visual model); UNKNOWN when evidence is insufficient. */
    val detectedCountry: GccCountry = GccCountry.UNKNOWN,
    /** Combined weight (0..1, heuristic) of the identifying evidence; null when [detectedCountry] is UNKNOWN. */
    val countryConfidence: Float? = null,
    /** Every observation considered, e.g. `ENGLISH_TEXT:KUWAIT 'KUWAIT' ~ 'KUWAIT' (upright) (0.85)`. */
    val countryEvidence: List<String> = emptyList()
) {
    /** Plate background color (alias of [plateColor]). */
    val plateBackgroundColor: PlateColor? get() = plateColor

    /** Plate category (alias of [categoryType]). */
    val plateCategory: PlateCategoryType? get() = categoryType
}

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
    UNKNOWN,
    PINK,
    BEIGE,
    PURPLE,
    ORANGE
}

enum class PlateCategoryType {
    PRIVATE,
    COMMERCIAL,
    TAXI,
    GOVERNMENT,
    DIPLOMATIC,
    UNKNOWN,
    PUBLIC,
    POLICE,
    OTHER,
    MOTORCYCLE,
    POLICE_MOTORCYCLE,
    PUBLIC_TRANSPORT,
    PUBLIC_BUS,
    PUBLIC_GOODS_EXPORT,
    ARMY,
    TEMPORARY_CUSTOMS,
    CONSTRUCTION,
    NATIONAL_GUARD,
    EMIRI_BUREAU,
    EXPORT,
    EMIRI_GUARD,
    FIRE_SERVICE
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
