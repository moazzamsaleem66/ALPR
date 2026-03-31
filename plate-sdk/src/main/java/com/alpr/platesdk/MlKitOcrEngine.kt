package com.alpr.platesdk

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await

class MlKitOcrEngine(
    private val recognizer: TextRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
) : OcrEngine, AutoCloseable {

    override suspend fun recognize(plateBitmap: Bitmap): OcrResult {
        val image = InputImage.fromBitmap(plateBitmap, 0)
        val recognizedText = recognizer.process(image).await().text.orEmpty().trim()
        if (recognizedText.isBlank()) {
            return OcrResult(text = null, confidence = 0f)
        }

        return OcrResult(
            text = recognizedText,
            confidence = estimateConfidence(recognizedText)
        )
    }

    override fun close() {
        recognizer.close()
    }

    private fun estimateConfidence(text: String): Float {
        val clean = text.replace("\\s+".toRegex(), "")
        if (clean.isBlank()) return 0f

        val alphaNumericCount = clean.count { it.isLetterOrDigit() }
        val alphaNumericScore = alphaNumericCount.toFloat() / clean.length.toFloat()
        val lengthScore = when (clean.length) {
            in 4..10 -> 1f
            3, 11 -> 0.85f
            else -> 0.65f
        }

        return (alphaNumericScore * lengthScore).coerceIn(0f, 1f)
    }
}
