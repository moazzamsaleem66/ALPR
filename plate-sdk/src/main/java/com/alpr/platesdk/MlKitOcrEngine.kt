package com.alpr.platesdk

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await

class MlKitOcrEngine(
    private val recognizer: TextRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
) : OcrEngine, AutoCloseable {

    override suspend fun recognize(plateBitmap: Bitmap): OcrResult = recognize(plateBitmap, joinDigitLines = false)

    override suspend fun recognizePlateCrop(plateBitmap: Bitmap): OcrResult = recognize(plateBitmap, joinDigitLines = true)

    override suspend fun recognizeDigits(region: Bitmap, debug: ((String, Bitmap) -> Unit)?): List<DigitOcrVariant> {
        val results = ArrayList<DigitOcrVariant>()
        for ((name, image) in PlateImageOps.digitVariants(region.toPixelImage(DIGIT_REGION_MAX_DIM))) {
            val bitmap = image.toBitmap()
            try {
                debug?.invoke(name, bitmap)
                val read = recognizer.process(InputImage.fromBitmap(bitmap, 0)).await()
                val confidence = read.textBlocks.flatMap { it.lines }.mapNotNull { it.confidence }.minOrNull()
                AlprLog.d(TAG, "digit region variant=$name ${bitmap.width}x${bitmap.height} raw='${read.text.replace('\n', '|')}' conf=$confidence")
                results += DigitOcrVariant(name, read.text, confidence)
            } finally {
                bitmap.recycle()
            }
        }
        return results
    }

    private suspend fun recognize(plateBitmap: Bitmap, joinDigitLines: Boolean): OcrResult {
        val scaled = upscaleForOcr(plateBitmap)
        val enhanced = enhanceContrast(scaled)
        val recognized = try {
            listOf(scaled, enhanced)
                .map { bitmap ->
                    val result = recognizer.process(InputImage.fromBitmap(bitmap, 0)).await()
                    RecognitionPass(result.text.orEmpty().trim(), result.textBlocks.flatMap { it.lines }, bitmap.width, bitmap.height)
                }
        } finally {
            enhanced.recycle()
            if (scaled !== plateBitmap) scaled.recycle()
        }

        val bestLine = recognized
            .flatMap { pass ->
                val single = pass.lines.mapNotNull { line ->
                    line.boundingBox?.let { box ->
                        OcrCandidate(line.text.trim(), box, pass.width, pass.height, line.confidence)
                    }
                }
                // Kuwait plates print "10  23456" with a gap, which ML Kit often returns as two lines.
                single + listOfNotNull(if (joinDigitLines) joinDigitLines(single) else null)
            }
            .filter { it.text.isNotBlank() }
            .maxByOrNull { scoreOcrCandidate(it.text) }

        recognized.forEachIndexed { index, pass ->
            AlprLog.d(
                TAG,
                "raw pass#$index ${pass.width}x${pass.height} text='${pass.fullText.replace('\n', '|')}' lines=" +
                    pass.lines.joinToString(" ; ") { "'${it.text}'@${it.boundingBox} conf=${it.confidence}" }
            )
        }
        // Lines of the pass that read the most digits, scaled to the crop, so the layout is read from one consistent pass.
        val layoutLines = recognized.maxByOrNull { pass -> pass.lines.sumOf { l -> l.text.count { it.isDigit() } } }
            ?.let { pass ->
                pass.lines.mapNotNull { line ->
                    line.boundingBox?.let { box ->
                        OcrLine(
                            line.text.trim(),
                            box.scaleTo(pass.width, pass.height, plateBitmap.width, plateBitmap.height),
                            line.confidence
                        )
                    }
                }
            }.orEmpty()
        val allText = recognized.map { it.fullText }.filter { it.isNotBlank() }.distinct().joinToString("\n").ifBlank { null }
        if (bestLine != null && scoreOcrCandidate(bestLine.text) >= PLATE_LINE_MIN_SCORE) {
            return OcrResult(
                text = bestLine.text,
                confidence = estimateConfidence(bestLine.text),
                engineConfidence = bestLine.confidence,
                fullText = allText,
                lines = layoutLines,
                boundingBox = bestLine.box.scaleTo(
                    fromWidth = bestLine.imageWidth,
                    fromHeight = bestLine.imageHeight,
                    toWidth = plateBitmap.width,
                    toHeight = plateBitmap.height
                )
            )
        }

        val fullTexts = recognized.map { it.fullText }.filter { it.isNotBlank() }.distinct()
        if (fullTexts.isEmpty()) {
            return OcrResult(text = null, confidence = 0f)
        }

        return OcrResult(
            text = fullTexts.joinToString("\n"),
            confidence = fullTexts.maxOf(::estimateConfidence),
            fullText = allText,
            lines = layoutLines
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

    private fun upscaleForOcr(bitmap: Bitmap): Bitmap {
        val scale = maxOf(
            1f,
            MIN_OCR_WIDTH.toFloat() / bitmap.width.coerceAtLeast(1),
            MIN_OCR_HEIGHT.toFloat() / bitmap.height.coerceAtLeast(1)
        ).coerceAtMost(MAX_SCALE)
        if (scale == 1f) return bitmap
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt(),
            (bitmap.height * scale).toInt(),
            true
        )
    }

    private fun enhanceContrast(bitmap: Bitmap): Bitmap {
        val output = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val contrast = 1.65f
        val translate = 128f * (1f - contrast)
        val matrix = ColorMatrix().apply {
            setSaturation(0f)
            postConcat(
                ColorMatrix(
                    floatArrayOf(
                        contrast, 0f, 0f, 0f, translate,
                        0f, contrast, 0f, 0f, translate,
                        0f, 0f, contrast, 0f, translate,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
        Canvas(output).drawBitmap(
            bitmap,
            0f,
            0f,
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(matrix)
            }
        )
        return output
    }

    private companion object {
        private const val TAG = "AlprOcr"
        private const val DIGIT_REGION_MAX_DIM = 2000
        private const val MIN_OCR_WIDTH = 900
        private const val MIN_OCR_HEIGHT = 240
        private const val MAX_SCALE = 4f
        private const val PLATE_LINE_MIN_SCORE = 80
    }

}

internal fun scoreOcrCandidate(text: String): Int {
    val compact = text.filter { it.isLetterOrDigit() }
    val digits = compact.count { it.isDigit() }
    val letters = compact.count { it.isLetter() }
    return when {
        digits in 5..8 && letters <= 3 -> 120 + digits
        digits == 4 && letters <= 3 -> 105
        digits >= 3 && compact.length in 4..10 -> 80 + digits
        else -> digits * 8 + letters.coerceAtMost(3)
    }
}

/** Digit-bearing lines in reading order (rows top to bottom, left to right) as one candidate; null if fewer than two. */
private fun joinDigitLines(candidates: List<OcrCandidate>): OcrCandidate? {
    val digitLines = candidates.filter { c -> c.text.any { it.isDigit() } }.sortedBy { it.box.top }
    if (digitLines.size < 2) return null

    val rows = mutableListOf<MutableList<OcrCandidate>>()
    for (line in digitLines) {
        val row = rows.lastOrNull()
        if (row != null && kotlin.math.abs(line.box.centerY() - row[0].box.centerY()) <= row[0].box.height() / 2) {
            row += line
        } else {
            rows += mutableListOf(line)
        }
    }
    val ordered = rows.flatMap { row -> row.sortedBy { it.box.left } }
    val union = Rect(ordered[0].box).also { box -> ordered.forEach { box.union(it.box) } }
    return OcrCandidate(
        text = ordered.joinToString(" ") { it.text },
        box = union,
        imageWidth = ordered[0].imageWidth,
        imageHeight = ordered[0].imageHeight,
        confidence = ordered.mapNotNull { it.confidence }.minOrNull()
    )
}

private data class RecognitionPass(
    val fullText: String,
    val lines: List<com.google.mlkit.vision.text.Text.Line>,
    val width: Int,
    val height: Int
)

private data class OcrCandidate(
    val text: String,
    val box: Rect,
    val imageWidth: Int,
    val imageHeight: Int,
    /** ML Kit line confidence; null if unavailable. */
    val confidence: Float? = null
)

private fun Rect.scaleTo(
    fromWidth: Int,
    fromHeight: Int,
    toWidth: Int,
    toHeight: Int
): PlateBox {
    val scaleX = toWidth.toFloat() / fromWidth.coerceAtLeast(1)
    val scaleY = toHeight.toFloat() / fromHeight.coerceAtLeast(1)
    return PlateBox(
        left = (left * scaleX).toInt().coerceIn(0, toWidth),
        top = (top * scaleY).toInt().coerceIn(0, toHeight),
        right = (right * scaleX).toInt().coerceIn(0, toWidth),
        bottom = (bottom * scaleY).toInt().coerceIn(0, toHeight)
    )
}
