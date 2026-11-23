package com.alpr.platesdk

data class AlprSdkConfig(
    /** Countries the SDK may report. Restricts the search only; it is never evidence that a plate belongs to one of them. */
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
    val imageDecoder: ImageDecoder = ByteArrayBitmapDecoder(),
    /**
     * Treat the leading digits of a Kuwait number as the vehicle-type code (private 1-89, public 90-99).
     * Off by default: the reference page does not explain what the digit groups mean, so this is unverified.
     */
    val treatPrefixAsVehicleCode: Boolean = false,
    /** Debug builds: receives the plate crop, prefix/registration regions and every preprocessed bitmap the OCR reads. */
    val debugSink: PlateDebugSink? = null,
    /** Offline Arabic OCR. Null = Arabic text is not read (no engine ships with the SDK). */
    val arabicRecognizer: ArabicTextRecognizer? = null,
    /** Trained country classifier used as extra country evidence. Null = text evidence only. */
    val countryClassifier: CountryClassifier? = null,
    /** Enables the detailed per-pass logs (raw OCR, region reads, detector scores). Off by default; one summary line per scan is always logged. */
    val verboseLogging: Boolean = false
)
