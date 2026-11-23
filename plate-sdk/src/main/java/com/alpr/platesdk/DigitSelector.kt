package com.alpr.platesdk

/** How far a digit group (the prefix) can be trusted. */
enum class PrefixStatus {
    /** No separate prefix group was seen on the plate. */
    NONE,

    /** At least two independent OCR passes agree and the count matches the segmented glyphs. */
    VERIFIED,

    /** Read, but passes disagree, only one pass saw it, or its length does not match the glyphs: shown, never merged into the plate number. */
    UNVERIFIED
}

class DigitCandidate(val variant: String, val raw: String?, val confidence: Float?)

class DigitSelection(
    /** Digits exactly as recognized (leading zeros kept); null when no valid candidate exists. */
    val value: String?,
    val status: PrefixStatus,
    /** One line per rejected candidate: "variant 'raw': reason". */
    val rejected: List<String>,
    val votes: Int
)

/**
 * Picks the digit string for a small region (prefix or registration number) from several OCR passes.
 * Candidates must be digits only (Arabic-Indic digits are converted; letters such as "O" are rejected, not
 * "corrected"), of the allowed length. Digits are never added: a prefix read as "9" stays "9" and is marked
 * unverified when the glyphs suggest more characters.
 */
object DigitSelector {

    fun select(candidates: List<DigitCandidate>, minLength: Int, maxLength: Int, expectedGlyphs: Int?): DigitSelection {
        val rejected = ArrayList<String>()
        val valid = ArrayList<Pair<DigitCandidate, String>>()
        for (c in candidates) {
            val label = "${c.variant} '${c.raw?.replace('\n', '|')}'"
            val compact = c.raw.orEmpty().filter { !it.isWhitespace() }.map(::asciiDigit).joinToString("")
            when {
                c.raw.isNullOrBlank() -> rejected += "$label: no text"
                !compact.all { it in '0'..'9' } -> rejected += "$label: not digits only"
                compact.length < minLength || compact.length > maxLength ->
                    rejected += "$label: length ${compact.length} outside $minLength..$maxLength"
                else -> valid += c to compact
            }
        }
        if (valid.isEmpty()) return DigitSelection(null, PrefixStatus.NONE, rejected, 0)

        val groups = valid.groupBy({ it.second }, { it.first })
        fun score(value: String): Float {
            val list = groups.getValue(value)
            val confidence = list.mapNotNull { it.confidence }.average().takeIf { !it.isNaN() }?.toFloat() ?: 0f
            return list.size + (if (expectedGlyphs != null && value.length == expectedGlyphs) 1.5f else 0f) + 0.1f * confidence
        }
        val ranked = groups.keys.sortedByDescending { score(it) }
        val top = ranked.first()
        val votes = groups.getValue(top).size
        val tie = ranked.size > 1 && score(ranked[1]) == score(top)
        // A longer string that contains the winner means the winner may have lost a character ("9" vs "90").
        val longerSeen = ranked.any { it != top && it.length > top.length && it.contains(top) }
        val lengthOk = expectedGlyphs == null || top.length == expectedGlyphs
        for (other in ranked.drop(1)) rejected += "'$other' lost to '$top' (${groups.getValue(other).size} vote(s) vs $votes)"
        val verified = votes >= 2 && lengthOk && !tie && !longerSeen
        return DigitSelection(top, if (verified) PrefixStatus.VERIFIED else PrefixStatus.UNVERIFIED, rejected, votes)
    }

    private fun asciiDigit(c: Char): Char = when (c) {
        in '٠'..'٩' -> '0' + (c - '٠')
        in '۰'..'۹' -> '0' + (c - '۰')
        else -> c
    }
}
