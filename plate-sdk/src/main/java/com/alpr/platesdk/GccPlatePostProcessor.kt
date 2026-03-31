package com.alpr.platesdk

class GccPlatePostProcessor : PlatePostProcessor {

    private val countryPatterns: Map<GccCountry, Regex> = mapOf(
        GccCountry.KUWAIT to Regex("^(?:[A-Z]{1,3}\\d{1,6}|\\d{1,6}[A-Z]{1,3})$"),
        GccCountry.SAUDI_ARABIA to Regex("^(?:[A-Z]{3}\\d{1,4}|\\d{1,4}[A-Z]{3})$"),
        GccCountry.UAE to Regex("^(?:[A-Z]{1,3}\\d{1,6}|\\d{1,6}[A-Z]{1,2})$"),
        GccCountry.QATAR to Regex("^(?:\\d{1,6}|[A-Z]{1,3}\\d{1,6})$"),
        GccCountry.BAHRAIN to Regex("^(?:\\d{1,6}|[A-Z]{1,2}\\d{1,6})$"),
        GccCountry.OMAN to Regex("^(?:[A-Z]{1,2}\\d{1,5}|\\d{1,5}[A-Z]{1,2})$")
    )

    override fun process(
        rawText: String?,
        rawConfidence: Float,
        supportedCountries: Set<GccCountry>
    ): NormalizedPlate {
        val normalized = normalize(rawText)
        val sanitized = normalized.canonical
        if (sanitized.isBlank()) {
            return NormalizedPlate(
                plateNumber = null,
                country = null,
                confidence = 0f,
                sanitizedText = null,
                variants = emptyList(),
                characterTokens = normalized.tokens
            )
        }

        val countries = if (supportedCountries.isEmpty()) countryPatterns.keys else supportedCountries
        val matchingVariant = normalized.variants.firstOrNull { variant ->
            countries.any { country -> countryPatterns[country]?.matches(variant) == true }
        } ?: sanitized

        val lengthLooksValid = matchingVariant.length in 4..10
        val countryMatch = matchCountry(matchingVariant, supportedCountries)
        val formatLooksValid = countryMatch != null
        val lengthMultiplier = if (lengthLooksValid) 1f else 0.55f
        val formatMultiplier = if (formatLooksValid) 1f else 0.75f

        val confidence = rawConfidence
            .coerceIn(0f, 1f)
            .times(lengthMultiplier)
            .times(formatMultiplier)
            .coerceIn(0f, 1f)

        val plateNumber = if (lengthLooksValid) matchingVariant else null

        return NormalizedPlate(
            plateNumber = plateNumber,
            country = countryMatch,
            confidence = confidence,
            sanitizedText = matchingVariant,
            variants = normalized.variants,
            characterTokens = normalized.tokens
        )
    }

    private fun matchCountry(text: String, supportedCountries: Set<GccCountry>): GccCountry? {
        val countries = if (supportedCountries.isEmpty()) {
            countryPatterns.keys
        } else {
            supportedCountries
        }

        return countries.firstOrNull { country ->
            countryPatterns[country]?.matches(text) == true
        }
    }

    private fun normalize(rawText: String?): PlateTextNormalization {
        if (rawText.isNullOrBlank()) {
            return PlateTextNormalization(
                canonical = "",
                variants = emptyList(),
                tokens = emptyList()
            )
        }

        val tokens = mutableListOf<PlateCharacterToken>()
        val canonicalBuilder = StringBuilder()

        rawText.forEach { ch ->
            val mappedDigit = toAsciiDigit(ch)
            val mappedText = when {
                mappedDigit in '0'..'9' -> mappedDigit.toString()
                mappedDigit in 'A'..'Z' -> mappedDigit.toString()
                mappedDigit in 'a'..'z' -> mappedDigit.uppercase()
                arabicLetterToLatin.containsKey(mappedDigit) -> arabicLetterToLatin.getValue(mappedDigit)
                mappedDigit == ' ' || mappedDigit == '-' || mappedDigit == '_' -> ""
                else -> ""
            }

            val script = when {
                ch in '0'..'9' -> PlateCharacterScript.ASCII_DIGIT
                ch in arabicDigits -> PlateCharacterScript.ARABIC_DIGIT
                ch in 'A'..'Z' || ch in 'a'..'z' -> PlateCharacterScript.LATIN
                ch in arabicLetterToLatin.keys -> PlateCharacterScript.ARABIC_LETTER
                ch == ' ' || ch == '-' || ch == '_' -> PlateCharacterScript.SEPARATOR
                else -> PlateCharacterScript.OTHER
            }

            if (mappedText.isNotEmpty()) canonicalBuilder.append(mappedText)
            tokens += PlateCharacterToken(
                original = ch.toString(),
                normalized = mappedText,
                script = script
            )
        }

        val canonical = canonicalBuilder.toString().uppercase()
            .filter { it in 'A'..'Z' || it in '0'..'9' }

        val variants = linkedSetOf<String>()
        if (canonical.isNotBlank()) {
            variants += canonical
            variants += canonical.mapChars(lookAlikeToDigits)
            variants += canonical.mapChars(lookAlikeToLetters)
        }

        return PlateTextNormalization(
            canonical = canonical,
            variants = variants.filter { it.isNotBlank() },
            tokens = tokens
        )
    }

    private fun toAsciiDigit(c: Char): Char {
        return when (c) {
            '٠' -> '0'
            '١' -> '1'
            '٢' -> '2'
            '٣' -> '3'
            '٤' -> '4'
            '٥' -> '5'
            '٦' -> '6'
            '٧' -> '7'
            '٨' -> '8'
            '٩' -> '9'
            '۰' -> '0'
            '۱' -> '1'
            '۲' -> '2'
            '۳' -> '3'
            '۴' -> '4'
            '۵' -> '5'
            '۶' -> '6'
            '۷' -> '7'
            '۸' -> '8'
            '۹' -> '9'
            else -> c
        }
    }

    private data class PlateTextNormalization(
        val canonical: String,
        val variants: List<String>,
        val tokens: List<PlateCharacterToken>
    )

    private fun String.mapChars(map: Map<Char, Char>): String {
        return buildString(length) {
            this@mapChars.forEach { c -> append(map[c] ?: c) }
        }
    }

    private companion object {
        val arabicDigits = setOf(
            '٠', '١', '٢', '٣', '٤', '٥', '٦', '٧', '٨', '٩',
            '۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹'
        )

        val arabicLetterToLatin: Map<Char, String> = mapOf(
            'ا' to "A",
            'أ' to "A",
            'إ' to "A",
            'آ' to "A",
            'ب' to "B",
            'ت' to "T",
            'ث' to "TH",
            'ج' to "J",
            'ح' to "H",
            'خ' to "KH",
            'د' to "D",
            'ذ' to "TH",
            'ر' to "R",
            'ز' to "Z",
            'س' to "S",
            'ش' to "SH",
            'ص' to "S",
            'ض' to "D",
            'ط' to "T",
            'ظ' to "Z",
            'ع' to "A",
            'غ' to "G",
            'ف' to "F",
            'ق' to "Q",
            'ك' to "K",
            'ل' to "L",
            'م' to "M",
            'ن' to "N",
            'ه' to "H",
            'و' to "W",
            'ي' to "Y",
            'ى' to "Y",
            'ة' to "H"
        )

        val lookAlikeToDigits: Map<Char, Char> = mapOf(
            'O' to '0',
            'Q' to '0',
            'D' to '0',
            'I' to '1',
            'L' to '1',
            'Z' to '2',
            'S' to '5',
            'G' to '6',
            'B' to '8'
        )

        val lookAlikeToLetters: Map<Char, Char> = mapOf(
            '0' to 'O',
            '1' to 'I',
            '2' to 'Z',
            '5' to 'S',
            '6' to 'G',
            '8' to 'B'
        )
    }
}
