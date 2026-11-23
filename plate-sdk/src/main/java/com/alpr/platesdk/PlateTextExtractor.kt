package com.alpr.platesdk

/** Splits OCR output into Arabic and English identifying text; digits and separators (the number itself) are left out. */
object PlateTextExtractor {
    data class Texts(val arabic: String?, val english: String?)

    private val arabicWord = Regex("[\\u0621-\\u064A]+")
    private val englishWord = Regex("[A-Z]{2,}")

    fun extract(rawText: String?): Texts {
        if (rawText.isNullOrBlank()) return Texts(null, null)
        val arabic = arabicWord.findAll(rawText).map { it.value }.toList()
        // "C.D" -> "CD" so dotted abbreviations survive.
        val english = englishWord.findAll(rawText.uppercase().replace(".", "")).map { it.value }.toList()
        return Texts(
            arabic = arabic.joinToString(" ").ifBlank { null },
            english = english.joinToString(" ").ifBlank { null }
        )
    }
}
