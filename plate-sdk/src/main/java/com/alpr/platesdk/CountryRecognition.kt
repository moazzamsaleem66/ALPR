package com.alpr.platesdk

import android.graphics.Bitmap
import kotlin.math.abs

enum class CountryEvidenceSource(val identifiesCountry: Boolean) {
    /** A country name read from the plate in Latin script (e.g. "KUWAIT"). */
    ENGLISH_TEXT(true),

    /** A country name read from the plate in Arabic script (e.g. "دولة الكويت"). */
    ARABIC_TEXT(true),

    /** A trained visual classifier's prediction on the plate image. */
    VISUAL_MODEL(true),

    /** The number matched a country's format. Listed for transparency; it never identifies a country on its own. */
    FORMAT_PATTERN(false)
}

class CountryEvidence(
    val source: CountryEvidenceSource,
    val country: GccCountry,
    /** What exactly was seen, e.g. `'KUWAIT' (upright)`. */
    val detail: String,
    /** 0..1 heuristic weight of this single observation; not a calibrated probability. */
    val weight: Float
) {
    override fun toString() = "${source.name}:${country.name} $detail (${"%.2f".format(weight)})"
}

class CountryDecision(
    val country: GccCountry,
    /** Combined weight of the identifying evidence for [country]; null when Unknown. */
    val confidence: Float?,
    val evidence: List<CountryEvidence>
)

/**
 * Offline Arabic OCR plug-in. ML Kit's Latin recognizer cannot read Arabic script and ML Kit has no Arabic model,
 * so an implementation must bring its own offline engine or a trained model. Returns the Arabic text it actually read,
 * or null when it read none. The SDK ships no implementation: without one, Arabic text is simply not recognized.
 */
interface ArabicTextRecognizer {
    suspend fun recognize(plateBitmap: Bitmap): String?
}

/** Trained visual country classifier plug-in (Model C, country head). Null when it has no confident prediction. */
interface CountryClassifier {
    suspend fun classify(plateBitmap: Bitmap): ModelCountryPrediction?
}

/** Country-model output (Model C), already mapped to a country. */
class ModelCountryPrediction(val country: GccCountry, val confidence: Float)

/**
 * Names printed on plates, per country. This is a lexicon to match against what OCR actually read; it is never a
 * recognition result by itself. Adding a country means adding a row here (and, later, its plate layout spec).
 */
class CountrySpec(val country: GccCountry, val englishNames: List<String>, val arabicNames: List<String>)

object CountrySpecs {
    val all: List<CountrySpec> = listOf(
        CountrySpec(GccCountry.KUWAIT, listOf("KUWAIT"), listOf("الكويت")),
        CountrySpec(GccCountry.SAUDI_ARABIA, listOf("SAUDI ARABIA", "KSA"), listOf("المملكة العربية السعودية", "السعودية")),
        CountrySpec(GccCountry.UAE, listOf("UNITED ARAB EMIRATES", "UAE"), listOf("الامارات العربية المتحدة", "الامارات")),
        CountrySpec(GccCountry.QATAR, listOf("QATAR"), listOf("قطر")),
        CountrySpec(GccCountry.BAHRAIN, listOf("BAHRAIN"), listOf("البحرين")),
        CountrySpec(GccCountry.OMAN, listOf("SULTANATE OF OMAN", "OMAN"), listOf("سلطنة عمان", "عمان"))
    )
}

/**
 * Country from what is actually on the plate. Configuration only restricts which countries are searched; it is
 * never evidence. Plate color and numeric prefix are not inputs at all.
 */
object CountryRecognizer {
    private const val EXACT = 0.85f
    private const val FUZZY = 0.60f
    private const val MODEL_SCALE = 0.90f
    private const val MODEL_MIN = 0.50f
    private const val MIN_CONFIDENCE = 0.50f
    private const val MIN_MARGIN = 0.25f

    // Words OCR may glue in front of an Arabic country name ("State of", "Kingdom of", "Sultanate of").
    private val arabicHonorifics = listOf("دوله", "مملكه", "سلطنه")

    fun collect(
        englishText: String?,
        arabicText: String?,
        model: ModelCountryPrediction? = null,
        formatCountry: GccCountry? = null,
        orientation: String = "upright"
    ): List<CountryEvidence> {
        val out = ArrayList<CountryEvidence>()
        val english = englishTokens(englishText)
        val arabic = arabicTokens(arabicText)
        for (spec in CountrySpecs.all) {
            for (name in spec.englishNames) matchEnglish(english, name)?.let { (exact, found) ->
                out += CountryEvidence(CountryEvidenceSource.ENGLISH_TEXT, spec.country, "'$found' ~ '$name' ($orientation)", if (exact) EXACT else FUZZY)
            }
            for (name in spec.arabicNames) matchArabic(arabic, normalizeArabic(name))?.let { (exact, found) ->
                out += CountryEvidence(CountryEvidenceSource.ARABIC_TEXT, spec.country, "'$found' ~ '$name' ($orientation)", if (exact) EXACT else FUZZY)
            }
        }
        if (model != null && model.country != GccCountry.UNKNOWN && model.confidence >= MODEL_MIN) {
            out += CountryEvidence(CountryEvidenceSource.VISUAL_MODEL, model.country, "classifier ${"%.2f".format(model.confidence)}", model.confidence * MODEL_SCALE)
        }
        if (formatCountry != null && formatCountry != GccCountry.UNKNOWN) {
            out += CountryEvidence(CountryEvidenceSource.FORMAT_PATTERN, formatCountry, "number format only", 0f)
        }
        return out
    }

    /** [allowed] restricts the search (empty = every known country). Unknown unless identifying evidence is strong and unambiguous. */
    fun decide(evidence: List<CountryEvidence>, allowed: Set<GccCountry>): CountryDecision {
        val candidates = (if (allowed.isEmpty()) CountrySpecs.all.map { it.country }.toSet() else allowed) - GccCountry.UNKNOWN
        // Same kind of evidence seen twice (two orientations, two passes) counts once: the strongest observation.
        val scores = candidates.associateWith { country ->
            evidence.filter { it.country == country && it.source.identifiesCountry }
                .groupBy { it.source }
                .values
                .map { group -> group.maxOf { it.weight } }
                .fold(1f) { rest, w -> rest * (1f - w) }
                .let { 1f - it }
        }
        val ranked = scores.entries.sortedByDescending { it.value }
        val top = ranked.firstOrNull()
        val second = ranked.getOrNull(1)
        val unambiguous = top != null && top.value >= MIN_CONFIDENCE && (second == null || top.value - second.value >= MIN_MARGIN)
        return if (unambiguous) CountryDecision(top!!.key, top.value, evidence)
        else CountryDecision(GccCountry.UNKNOWN, null, evidence)
    }

    // --- matching -----------------------------------------------------------------------------------------------

    private fun englishTokens(text: String?): List<String> =
        Regex("[A-Z0-9]+").findAll(text.orEmpty().uppercase().replace('1', 'I').replace('0', 'O')).map { it.value }.toList()

    /** (exact?, text found) or null. Multi-word names must appear as consecutive whole words; fuzzy (1 edit) only for single words of 5+ letters. */
    private fun matchEnglish(tokens: List<String>, name: String): Pair<Boolean, String>? {
        val words = name.split(' ')
        if (words.size > 1) {
            for (i in 0..tokens.size - words.size) {
                if (tokens.subList(i, i + words.size) == words) return true to name
            }
            return null
        }
        tokens.firstOrNull { it == name }?.let { return true to it }
        if (name.length >= 5) tokens.firstOrNull { editDistance(it, name) == 1 }?.let { return false to it }
        return null
    }

    private fun arabicTokens(text: String?): List<String> =
        Regex("[\\u0621-\\u064A]+").findAll(normalizeArabic(text.orEmpty())).map { it.value }.toList()

    private fun matchArabic(tokens: List<String>, name: String): Pair<Boolean, String>? {
        val words = name.split(' ')
        if (words.size > 1) {
            for (i in 0..tokens.size - words.size) if (tokens.subList(i, i + words.size) == words) return true to name
            return null
        }
        tokens.firstOrNull { it == name || arabicHonorifics.any { h -> it == h + name } }?.let { return true to it }
        if (name.length >= 5) tokens.firstOrNull { editDistance(it, name) == 1 }?.let { return false to it }
        return null
    }

    /** Strips diacritics and tatweel, folds alef/yaa/taa-marbuta/Persian letter variants that OCR confuses. */
    internal fun normalizeArabic(text: String): String = buildString {
        for (c in text) when {
            c in 'ً'..'ٟ' || c == 'ٰ' || c == 'ـ' -> Unit
            c == 'أ' || c == 'إ' || c == 'آ' || c == 'ٱ' -> append('ا')
            c == 'ى' || c == 'ی' -> append('ي')
            c == 'ة' -> append('ه')
            c == 'ک' -> append('ك')
            else -> append(c)
        }
    }

    internal fun editDistance(a: String, b: String): Int {
        if (abs(a.length - b.length) > 1) return 2
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        }
        return d[a.length][b.length]
    }
}
