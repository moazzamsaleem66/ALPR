package com.alpr.platesdk

import kotlin.math.abs
import kotlin.math.max

/** Digit groups of a Kuwait plate read as separate regions, plus whether the country header was seen. */
data class KuwaitLayoutReading(
    /** Leading 1-2 digit group printed before the registration number; null when none was seen as its own group. */
    val prefix: String?,
    /** The main digit group (3-6 digits). */
    val registration: String,
    /** True when [prefix] and [registration] were on different text rows (two-row layout). */
    val prefixOnSeparateRow: Boolean,
    /** "KUWAIT" or "الكويت" was read on the plate. */
    val countryHeaderSeen: Boolean
) {
    /** `90-23456` when a prefix group exists, else just the registration number. */
    val display: String get() = if (prefix != null) "$prefix-$registration" else registration
    val normalized: String get() = (prefix ?: "") + registration
}

/**
 * Reads the prefix and the registration number from OCR lines as independent groups, instead of treating the whole
 * plate as one string. Works on any layout where the groups come out as separate lines or separate words:
 * `90 | 23456` on one row, prefix above the number, or one line `90 23456`.
 *
 * It does not say what the prefix means. Whether it is a vehicle-type code is decided elsewhere (and is opt-in).
 *
 * shortcut: only the group structure is used; a prefix glued to the number by the OCR engine ("9023456") is not
 * split here (PlateFormatter's 7-digit inference still formats it). Real Kuwait layouts need confirming on photos.
 */
object KuwaitPlateLayout {
    private const val MAX_PREFIX_DIGITS = 2
    private const val MIN_REGISTRATION_DIGITS = 3
    private const val MAX_REGISTRATION_DIGITS = 6
    /** Digit groups much smaller than the biggest one are stickers or dates, not plate characters. */
    private const val MIN_RELATIVE_HEIGHT = 0.5f

    private class Token(val digits: String, val row: Int, val order: Int, val height: Int)

    fun read(lines: List<OcrLine>): KuwaitLayoutReading? {
        if (lines.isEmpty()) return null
        val rows = groupIntoRows(lines)
        val tokens = ArrayList<Token>()
        var order = 0
        rows.forEachIndexed { rowIndex, row ->
            for (line in row) {
                val height = max(1, line.box.bottom - line.box.top)
                Regex("[0-9]+").findAll(asciiDigits(line.text)).forEach {
                    tokens += Token(it.value, rowIndex, order++, height)
                }
            }
        }
        val tallest = tokens.maxOfOrNull { it.height } ?: return null
        val plateTokens = tokens.filter { it.height >= tallest * MIN_RELATIVE_HEIGHT }

        val registration = plateTokens
            .filter { it.digits.length in MIN_REGISTRATION_DIGITS..MAX_REGISTRATION_DIGITS }
            .maxWithOrNull(compareBy<Token> { it.digits.length }.thenBy { -it.order }) ?: return null
        val prefix = plateTokens
            .filter { it.order < registration.order && it.digits.length <= MAX_PREFIX_DIGITS }
            .maxByOrNull { it.order }

        val header = lines.joinToString(" ") { it.text }.let(PlateTextExtractor::extract)
        val seen = header.english.orEmpty().split(' ').any { it == "KUWAIT" } || header.arabic.orEmpty().contains("الكويت")
        return KuwaitLayoutReading(
            prefix = prefix?.digits,
            registration = registration.digits,
            prefixOnSeparateRow = prefix != null && prefix.row != registration.row,
            countryHeaderSeen = seen
        )
    }

    /** Text rows top to bottom, each left to right. Lines whose vertical centers are within half a line height share a row. */
    private fun groupIntoRows(lines: List<OcrLine>): List<List<OcrLine>> {
        val rows = ArrayList<MutableList<OcrLine>>()
        for (line in lines.sortedBy { (it.box.top + it.box.bottom) / 2 }) {
            val row = rows.lastOrNull()
            val reference = row?.first()
            if (row != null && reference != null &&
                abs(centerY(line) - centerY(reference)) <= max(1, reference.box.bottom - reference.box.top) / 2
            ) row += line else rows += mutableListOf(line)
        }
        return rows.map { row -> row.sortedBy { it.box.left } }
    }

    private fun centerY(line: OcrLine) = (line.box.top + line.box.bottom) / 2

    /** Arabic-Indic and Persian digits to ASCII; everything else unchanged. */
    private fun asciiDigits(text: String): String = text.map {
        when (it) {
            in '٠'..'٩' -> '0' + (it - '٠')
            in '۰'..'۹' -> '0' + (it - '۰')
            else -> it
        }
    }.joinToString("")
}
