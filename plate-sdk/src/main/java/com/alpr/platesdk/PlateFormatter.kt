package com.alpr.platesdk

/** Turns a normalized plate number into the text printed on the plate, without inventing layout. */
object PlateFormatter {

    // Dash or same-line whitespace between two digit groups, e.g. "10-23456" or "10 23456".
    private val twoGroups = Regex("""(\d+)(?:[ \t]*[-–—][ \t]*|[ \t]+)(\d+)""")

    /**
     * 1. A separator seen in [rawOcrText] between two digit groups that make up [plateNumber] is kept.
     * 2. Otherwise only the one established Kuwait layout is inferred: 7 digits -> `NN-NNNNN`.
     * 3. Anything else (letters, other lengths, other countries) is returned unformatted.
     */
    fun format(plateNumber: String?, rawOcrText: String?, country: GccCountry?): String? {
        if (plateNumber.isNullOrBlank() || !plateNumber.all { it in '0'..'9' }) return plateNumber

        asciiDigits(rawOcrText).lineSequence()
            .flatMap { twoGroups.findAll(it) }
            .firstOrNull { it.groupValues[1] + it.groupValues[2] == plateNumber }
            ?.let { return "${it.groupValues[1]}-${it.groupValues[2]}" }

        // shortcut: only 7-digit Kuwait numbers are split; 6/8-digit prefixes are ambiguous, widen once real plates confirm them.
        return if (country == GccCountry.KUWAIT && plateNumber.length == 7) {
            "${plateNumber.take(2)}-${plateNumber.drop(2)}"
        } else {
            plateNumber
        }
    }

    /** Leading digit group of a display number such as `10-23456` -> 10; null when there is no separator. */
    fun prefixOf(display: String?): Int? =
        display?.substringBefore('-', "")?.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }?.toIntOrNull()

    private fun asciiDigits(text: String?): String = text.orEmpty().map {
        val digit = Character.digit(it, 10)
        if (digit >= 0) '0' + digit else it
    }.joinToString("")
}
