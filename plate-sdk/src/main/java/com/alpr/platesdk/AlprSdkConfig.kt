package com.alpr.platesdk

data class AlprSdkConfig(
    val supportedCountries: Set<GccCountry> = setOf(
        GccCountry.KUWAIT,
        GccCountry.SAUDI_ARABIA,
        GccCountry.UAE
    ),
    val minConfidence: Float = 0.70f,
    val rejectUnreadable: Boolean = true,
    val detector: PlateDetector? = null,
    val ocrEngine: OcrEngine? = null,
    val postProcessor: PlatePostProcessor = GccPlatePostProcessor(),
    val visualAnalyzer: PlateVisualAnalyzer = KuwaitPlateVisualAnalyzer(),
    val imageDecoder: ImageDecoder = ByteArrayBitmapDecoder()
)
