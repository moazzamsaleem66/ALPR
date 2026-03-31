package com.alpr.platesdk

import android.graphics.Bitmap
import android.graphics.Rect
import kotlin.math.max
import kotlin.math.min

class AlprSdk private constructor(
    private val config: AlprSdkConfig
) : PlateRecognitionSdk {

    private val detector: PlateDetector = config.detector ?: FullImagePlateDetector()
    private val ocrEngine: OcrEngine = config.ocrEngine ?: MlKitOcrEngine()
    private val postProcessor: PlatePostProcessor = config.postProcessor
    private val visualAnalyzer: PlateVisualAnalyzer = config.visualAnalyzer
    private val imageDecoder: ImageDecoder = config.imageDecoder

    override suspend fun recognize(bitmap: Bitmap): PlateResult {
        val detection = detector.detect(bitmap)
            ?: return errorResult("No plate region detected.")

        val croppedPlate = crop(bitmap, detection.boundingBox)
        val ocr = ocrEngine.recognize(croppedPlate)
        val normalized = postProcessor.process(
            rawText = ocr.text,
            rawConfidence = ocr.confidence,
            supportedCountries = config.supportedCountries
        )
        val visual = visualAnalyzer.analyze(
            plateBitmap = croppedPlate,
            rawText = normalized.sanitizedText ?: ocr.text,
            country = normalized.country
        )

        val pipelineConfidence = min(detection.confidence, normalized.confidence)
        val hasPlate = !normalized.plateNumber.isNullOrBlank()
        val isReadable = hasPlate && pipelineConfidence >= config.minConfidence
        val blockedUnreadable = config.rejectUnreadable && !isReadable

        return PlateResult(
            plateNumber = if (isReadable) normalized.plateNumber else null,
            confidence = pipelineConfidence,
            boundingBox = detection.boundingBox,
            croppedPlate = croppedPlate,
            rawText = normalized.sanitizedText ?: ocr.text,
            country = normalized.country,
            plateColor = visual.plateColor,
            categoryType = visual.categoryType,
            normalizedVariants = normalized.variants,
            characterTokens = normalized.characterTokens,
            readable = isReadable,
            isSuccess = !blockedUnreadable,
            errorMessage = when {
                isReadable -> null
                !hasPlate -> "OCR returned no valid text."
                blockedUnreadable -> "Plate confidence below threshold (${config.minConfidence})."
                else -> null
            }
        )
    }

    override suspend fun scanPlate(imageBytes: ByteArray): PlateResult {
        val bitmap = imageDecoder.decode(imageBytes)
            ?: return errorResult("Unable to decode image bytes.")
        return recognize(bitmap)
    }

    private fun crop(bitmap: Bitmap, boundingBox: Rect): Bitmap {
        val safeRect = Rect(
            max(0, boundingBox.left),
            max(0, boundingBox.top),
            min(bitmap.width, boundingBox.right),
            min(bitmap.height, boundingBox.bottom)
        )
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
        fun create(config: AlprSdkConfig = AlprSdkConfig()): PlateRecognitionSdk {
            return AlprSdk(config)
        }
    }
}
