package com.alpr.platesdk

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min

class AlprSdk private constructor(
    private val config: AlprSdkConfig
) : PlateRecognitionSdk {

    private val usesFallbackDetector = config.detector == null
    private val detector: PlateDetector = config.detector ?: FullImagePlateDetector()
    private val ocrEngine: OcrEngine = config.ocrEngine ?: MlKitOcrEngine()
    private val postProcessor: PlatePostProcessor = config.postProcessor
    private val visualAnalyzer: PlateVisualAnalyzer = config.visualAnalyzer
    private val imageDecoder: ImageDecoder = config.imageDecoder
    private val classicalLocalizer = ClassicalPlateLocalizer()

    init {
        AlprLog.verbose = config.verboseLogging
    }

    override suspend fun recognize(bitmap: Bitmap): PlateResult {
        val startedAt = System.currentTimeMillis()
        val rawDetection = detector.detect(bitmap)
        // FullImagePlateDetector is a placeholder box, not a detection.
        val detection = rawDetection.takeUnless { usesFallbackDetector }
        // No model box: look for the plate with classical image processing before giving up on plate attributes.
        val located = if (detection == null) locateByImageProcessing(bitmap) else null
        val source = when {
            detection != null -> LocalizationSource.MODEL
            located != null -> LocalizationSource.IMAGE_PROCESSING
            else -> LocalizationSource.NONE
        }
        val detectorRect = rawDetection?.boundingBox?.toRect() ?: Rect(0, 0, bitmap.width, bitmap.height)
        // The OCR input is the perspective-corrected plate when image processing found it, else the padded detector crop.
        val detectorCrop = located?.localization?.rectified?.toBitmap()
            ?: crop(bitmap, paddedCropRect(bitmap, detectorRect, 0.04f, 0.10f))
        // Located plate crops get plate-specific OCR handling; the guessed full-frame region keeps the generic path.
        val ocr = if (source != LocalizationSource.NONE) {
            ocrEngine.recognizePlateCrop(detectorCrop)
        } else {
            ocrEngine.recognize(detectorCrop)
        }
        AlprLog.d(
            TAG,
            "pipeline source=$source detection=${detection?.boundingBox} detConf=${detection?.confidence} " +
                "locQuality=${located?.localization?.quality} " +
                "crop=${detectorCrop.width}x${detectorCrop.height} ocrText='${ocr.text?.replace('\n', '|')}' ocrConf=${ocr.confidence}"
        )

        val croppedPlate = detectorCrop

        val normalized = postProcessor.process(
            rawText = ocr.text,
            rawConfidence = ocr.confidence,
            supportedCountries = config.supportedCountries
        )
        // Prefix and registration number are read as separate groups: from the whole-plate OCR lines and, on a located
        // plate, from their own crops (several preprocessing passes that vote). Nothing is merged unless verified.
        val layoutReading = KuwaitPlateLayout.read(ocr.lines)
        val regionRead = if (source != LocalizationSource.NONE) {
            runCatching {
                PlateRegionReader(ocrEngine, config.debugSink, System.currentTimeMillis())
                    .read(detectorCrop, layoutReading?.prefix, layoutReading?.registration)
            }.onFailure { Log.w(TAG, "Region OCR failed", it) }.getOrNull()
        } else null
        val registration = regionRead?.registration?.takeIf { it.status == PrefixStatus.VERIFIED }?.value
            ?: layoutReading?.registration
        val prefixSelection = regionRead?.prefix
        val prefixValue = prefixSelection?.value ?: layoutReading?.prefix?.takeIf { prefixSelection == null }
        val registrationConsistent = registration != null && normalized.plateNumber.let { number ->
            !number.isNullOrBlank() && (number == registration || (prefixValue != null && number == prefixValue + registration))
        }
        val prefixStatus = when {
            prefixValue == null -> PrefixStatus.NONE
            prefixSelection?.status == PrefixStatus.VERIFIED && registrationConsistent -> PrefixStatus.VERIFIED
            else -> PrefixStatus.UNVERIFIED
        }
        // Country comes only from the plate: printed names (English/Arabic, any orientation) and a trained classifier.
        // Config restricts the search; number format is listed as evidence but never identifies a country.
        val countryRead = readCountry(detectorCrop, ocr.fullText ?: ocr.text, normalized.country)
        val resolvedCountry = countryRead.decision.country.takeIf { it != GccCountry.UNKNOWN }
        val plateNumber = if (prefixStatus == PrefixStatus.VERIFIED) prefixValue + registration else normalized.plateNumber
        AlprLog.d(
            TAG,
            "prefix='$prefixValue' status=$prefixStatus registration='$registration' consistent=$registrationConsistent " +
                "legacyNumber='${normalized.plateNumber}' final='$plateNumber'"
        )
        val ocrFallback = source == LocalizationSource.NONE
        // Plate attributes are measured on the exact plate pixels: the detector box, or the rectified quad.
        val visual = when {
            source == LocalizationSource.NONE -> PlateVisualAttributes(PlateColor.UNKNOWN, null)
            located != null -> visualAnalyzer.analyze(
                plateBitmap = detectorCrop,
                rawText = normalized.sanitizedText ?: ocr.text,
                country = resolvedCountry
            ).let { it.copy(geometry = located.localization.geometry) } // corner geometry of the real quad
            else -> {
                val exactCrop = crop(bitmap, detection!!.boundingBox.toRect())
                try {
                    visualAnalyzer.analyze(
                        plateBitmap = exactCrop,
                        rawText = normalized.sanitizedText ?: ocr.text,
                        country = resolvedCountry
                    )
                } finally {
                    if (exactCrop !== bitmap) exactCrop.recycle()
                }
            }
        }
        val plateType = when {
            ocrFallback -> PlateType.UNKNOWN
            // The model's shape class wins; otherwise the measured plate quad (perspective-aware), never the raw box ratio.
            else -> detection?.plateType ?: PlateTypeClassifier.fromGeometry(visual.geometry)
        }
        val displayText = if (prefixStatus == PrefixStatus.VERIFIED) "$prefixValue-$registration" else PlateFormatter.format(plateNumber, ocr.text, resolvedCountry)
        val texts = PlateTextExtractor.extract(ocr.fullText ?: ocr.text)
        val arabicWords = countryRead.arabicTexts.flatMap { it.split(' ') }.filter { it.isNotBlank() }.distinct()
        // Kuwait rules only; a custom analyzer that already names a category wins.
        val kuwait = if (!ocrFallback && resolvedCountry == GccCountry.KUWAIT && visual.categoryType == null) {
            KuwaitPlateClassifier.classify(
                KuwaitPlateEvidence(
                    background = visual.plateColor,
                    textColor = visual.textColor,
                    redBottomBand = visual.redBottomBand,
                    shape = plateType,
                    code = if (config.treatPrefixAsVehicleCode && prefixStatus == PrefixStatus.VERIFIED) prefixValue?.toIntOrNull() else null,
                    arabicText = texts.arabic,
                    englishText = texts.english
                )
            )
        } else null
        val category = visual.categoryType ?: kuwait?.category ?: PlateCategoryType.UNKNOWN
        val pipelineConfidence = if (detection == null) {
            normalized.confidence
        } else {
            min(detection.confidence, normalized.confidence)
        }
        val hasPlate = !normalized.plateNumber.isNullOrBlank()
        val isReadable = hasPlate && pipelineConfidence >= config.minConfidence
        val blockedUnreadable = config.rejectUnreadable && !isReadable

        Log.i(
            TAG,
            "recognized in ${System.currentTimeMillis() - startedAt}ms: source=$source detector=${detection?.confidence} " +
                "ocr='${ocr.text?.replace('\n', '|')}' country=${countryRead.decision.country} conf=${countryRead.decision.confidence} " +
                "evidence=${countryRead.decision.evidence.map { it.toString() }} prefix=$prefixValue($prefixStatus) registration=$registration " +
                "type=$plateType category=$category bg=${visual.plateColor} text=${visual.textColor} readable=$isReadable"
        )
        return PlateResult(
            plateNumber = if (isReadable) plateNumber else null,
            confidence = pipelineConfidence,
            // Only a real detector box is returned; OCR text boxes are not plate boxes.
            boundingBox = when (source) {
                LocalizationSource.MODEL -> detection?.boundingBox
                LocalizationSource.IMAGE_PROCESSING -> located?.boxIn(bitmap)
                LocalizationSource.NONE -> null
            },
            croppedPlate = croppedPlate,
            rawText = normalized.sanitizedText ?: ocr.text,
            country = resolvedCountry,
            plateColor = visual.plateColor,
            categoryType = category,
            normalizedVariants = normalized.variants,
            characterTokens = normalized.characterTokens,
            readable = isReadable,
            isSuccess = !blockedUnreadable,
            errorMessage = when {
                isReadable -> null
                !hasPlate -> "OCR returned no valid text."
                blockedUnreadable -> "Plate confidence below threshold (${config.minConfidence})."
                else -> null
            },
            ocrFallback = ocrFallback,
            plateType = plateType,
            detectionConfidence = detection?.confidence,
            displayText = if (isReadable) displayText else null,
            normalizedPlateNumber = if (isReadable) plateNumber else null,
            platePrefix = if (isReadable) prefixValue else null,
            platePrefixStatus = if (isReadable) prefixStatus else PrefixStatus.NONE,
            registrationNumber = if (isReadable && registrationConsistent) registration else null,
            fullPlateNumber = if (isReadable) displayText else null,
            plateTextColor = visual.textColor,
            detectedArabicText = arabicWords,
            detectedEnglishText = texts.english?.split(' ').orEmpty(),
            recognitionConfidence = ocr.engineConfidence,
            classificationConfidence = kuwait?.confidence,
            localizationSource = source,
            localizationQuality = located?.localization?.quality,
            detectedCountry = countryRead.decision.country,
            countryConfidence = countryRead.decision.confidence,
            countryEvidence = countryRead.decision.evidence.map { it.toString() }
        )
    }

    private class CountryRead(val decision: CountryDecision, val arabicTexts: List<String>)

    /** Upright first; only when that is inconclusive, the plate is rotated ±90° to read vertical country text. */
    private suspend fun readCountry(plate: Bitmap, englishSource: String?, formatCountry: GccCountry?): CountryRead {
        val arabicTexts = ArrayList<String>()
        val model = config.countryClassifier?.let { runCatching { it.classify(plate) }.onFailure { e -> Log.w(TAG, "Country classifier failed", e) }.getOrNull() }
        val arabic = config.arabicRecognizer?.let { runCatching { it.recognize(plate) }.getOrNull() }
        arabic?.let { arabicTexts += it }
        val rawEnglish = arrayListOf("plate: '${englishSource?.replace('\n', '|')}'")
        val rawArabic = arrayListOf("plate: ${if (config.arabicRecognizer == null) "(no Arabic OCR engine)" else "'$arabic'"}")
        val evidence = CountryRecognizer.collect(englishSource, arabic, model, formatCountry).toMutableList()
        var decision = CountryRecognizer.decide(evidence, config.supportedCountries)
        // Small header text (KUWAIT / دولة الكويت) is often lost when the whole plate is read: read the header band,
        // then the whole plate and the side strips rotated, for vertical country text.
        for (view in countryViews(plate)) {
            if (decision.country != GccCountry.UNKNOWN) break
            try {
                val text = runCatching { ocrEngine.recognize(view.bitmap).let { it.fullText ?: it.text } }.getOrNull()
                val viewArabic = config.arabicRecognizer?.let { runCatching { it.recognize(view.bitmap) }.getOrNull() }
                viewArabic?.let { arabicTexts += it }
                rawEnglish += "${view.name}: '${text?.replace('\n', '|')}'"
                if (config.arabicRecognizer != null) rawArabic += "${view.name}: '$viewArabic'"
                evidence += CountryRecognizer.collect(text, viewArabic, orientation = view.name)
            } finally {
                view.bitmap.recycle()
            }
            decision = CountryRecognizer.decide(evidence, config.supportedCountries)
        }
        Log.i(TAG, "country OCR english=$rawEnglish arabic=$rawArabic evidence=${decision.evidence.map { it.toString() }} -> ${decision.country} conf=${decision.confidence}")
        return CountryRead(decision, arabicTexts)
    }

    private class CountryView(val name: String, val bitmap: Bitmap)

    /** Lazily produced views of the plate; the caller recycles each bitmap. */
    private fun countryViews(plate: Bitmap): Sequence<CountryView> = sequence {
        val w = plate.width
        val h = plate.height
        yield(CountryView("header band", Bitmap.createBitmap(plate, 0, 0, w, (h * 0.4f).toInt().coerceAtLeast(1))))
        for (degrees in intArrayOf(90, 270)) yield(CountryView("rotated $degrees", rotate(plate, degrees)))
        val strip = (w * 0.22f).toInt().coerceAtLeast(1)
        for (side in listOf("left" to 0, "right" to w - strip)) {
            for (degrees in intArrayOf(90, 270)) {
                val part = Bitmap.createBitmap(plate, side.second, 0, strip, h)
                val rotated = rotate(part, degrees)
                if (part !== plate) part.recycle()
                yield(CountryView("${side.first} strip rotated $degrees", rotated))
            }
        }
    }

    private fun rotate(bitmap: Bitmap, degrees: Int): Bitmap {
        val matrix = android.graphics.Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private class Located(val localization: PlateLocalization, val factor: Float) {
        /** Axis-aligned box of the plate quad in the coordinates of the original bitmap. */
        fun boxIn(bitmap: Bitmap): PlateBox {
            val b = localization.boundingBox
            return PlateBox(
                (b.left * factor).toInt().coerceIn(0, bitmap.width), (b.top * factor).toInt().coerceIn(0, bitmap.height),
                (b.right * factor).toInt().coerceIn(0, bitmap.width), (b.bottom * factor).toInt().coerceIn(0, bitmap.height)
            )
        }
    }

    private suspend fun locateByImageProcessing(bitmap: Bitmap): Located? = withContext(Dispatchers.Default) {
        runCatching {
            val image = bitmap.toPixelImage()
            classicalLocalizer.locate(image)?.let { Located(it, bitmap.width.toFloat() / image.width) }
        }.onFailure { Log.w(TAG, "Image-processing localization failed", it) }.getOrNull()
    }

    override suspend fun scanPlate(imageBytes: ByteArray): PlateResult {
        val bitmap = imageDecoder.decode(imageBytes)
            ?: run {
                return errorResult("Unable to decode image bytes.")
            }
        return recognize(bitmap)
    }

    private fun crop(bitmap: Bitmap, boundingBox: Rect): Bitmap {
        val safeRect = paddedCropRect(bitmap, boundingBox, 0f, 0f)
        if (safeRect.width() <= 0 || safeRect.height() <= 0) {
            return bitmap
        }
        return Bitmap.createBitmap(
            bitmap,
            safeRect.left,
            safeRect.top,
            safeRect.width(),
            safeRect.height()
        )
    }

    private fun paddedCropRect(
        bitmap: Bitmap,
        boundingBox: Rect,
        horizontalPadding: Float,
        verticalPadding: Float
    ): Rect {
        val paddingX = (boundingBox.width() * horizontalPadding).toInt()
        val paddingY = (boundingBox.height() * verticalPadding).toInt()
        return Rect(
            max(0, boundingBox.left - paddingX),
            max(0, boundingBox.top - paddingY),
            min(bitmap.width, boundingBox.right + paddingX),
            min(bitmap.height, boundingBox.bottom + paddingY)
        )
    }

    private fun errorResult(message: String): PlateResult {
        return PlateResult(
            plateNumber = null,
            confidence = 0f,
            boundingBox = null,
            croppedPlate = null,
            rawText = null,
            country = null,
            readable = false,
            isSuccess = false,
            errorMessage = message
        )
    }

    companion object {
        private const val TAG = "AlprSdk"

        fun create(config: AlprSdkConfig = AlprSdkConfig()): PlateRecognitionSdk {
            return AlprSdk(config)
        }
    }
}
