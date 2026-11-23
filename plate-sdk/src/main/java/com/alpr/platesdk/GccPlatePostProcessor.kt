package com.alpr.platesdk

class GccPlatePostProcessor : PlatePostProcessor {
    private val countryPatterns: Map<GccCountry, Regex> = mapOf(
        GccCountry.KUWAIT to Regex("^(?:\\d{5,8}|[A-Z]{2,3}\\d{3,6}|\\d{3,6}[A-Z]{2,3})$"),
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
        val originalDigits = rawText.orEmpty().map { toAsciiDigit(it) }.joinToString("").count { it in '0'..'9' }
        val originalLetters = rawText.orEmpty().count { it in 'A'..'Z' || it in 'a'..'z' || arabicLetterToLatin.containsKey(it) }
        val familySignal = hasKuwaitFamilySignal(rawText)
        val ktSignal = hasKuwaitKtSignal(rawText)
        val digitsCount = normalized.canonical.count { it in '0'..'9' }
        val lettersCount = normalized.canonical.count { it in 'A'..'Z' }
        if (lettersCount >= 3 && digitsCount < 5 && !familySignal && !ktSignal) {
            return NormalizedPlate(
                plateNumber = null,
                country = null,
                confidence = 0f,
                sanitizedText = null,
                variants = emptyList(),
                characterTokens = normalized.tokens
            )
        }
        val bestCandidate = selectBestCandidate(
            rawText = rawText,
            normalization = normalized,
            supportedCountries = supportedCountries
        )
        val sanitized = bestCandidate.value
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
        val candidateVariants = buildVariants(sanitized)
        val matchingVariant = candidateVariants
            .filter { variant ->
                countries.any { country -> countryPatterns[country]?.matches(variant) == true } ||
                    matchCountry(variant, rawText, supportedCountries) != null
            }
            .maxByOrNull { variant -> scoreCandidate(variant, rawText, supportedCountries) }
            ?: sanitized
        val mergedVariants = (candidateVariants + normalized.variants).distinct()

        val kuwaitKtShortCandidate = isKuwaitKtShortCandidate(matchingVariant, rawText)
        val lengthLooksValid = matchingVariant.length in 5..8 || kuwaitKtShortCandidate
        val countryMatch = matchCountry(matchingVariant, rawText, supportedCountries)
        val formatLooksValid = countryMatch != null
        val matchingScore = scoreCandidate(matchingVariant, rawText, supportedCountries)
        val candidateLooksGood = if (kuwaitKtShortCandidate) {
            matchingScore >= 0.54f
        } else if (hasKuwaitFamilySignal(rawText) && matchingVariant.all { it.isDigit() } && matchingVariant.length in 5..8) {
            matchingScore >= 0.52f
        } else {
            matchingScore >= 0.62f
        }
        val lengthMultiplier = if (lengthLooksValid) 1f else 0.35f
        val formatMultiplier = if (formatLooksValid) 1f else 0.75f
        val candidateMultiplier = if (candidateLooksGood) 1f else 0.5f

        val confidence = rawConfidence
            .coerceIn(0f, 1f)
            .times(lengthMultiplier)
            .times(formatMultiplier)
            .times(candidateMultiplier)
            .coerceIn(0f, 1f)

        val plateNumber = if (lengthLooksValid && formatLooksValid && candidateLooksGood) {
            if (kuwaitKtShortCandidate && matchingVariant.startsWith("KT")) {
                matchingVariant.removePrefix("KT")
            } else {
                matchingVariant
            }
        } else {
            null
        }

        return NormalizedPlate(
            plateNumber = plateNumber,
            country = countryMatch,
            confidence = confidence,
            sanitizedText = matchingVariant,
            variants = mergedVariants,
            characterTokens = normalized.tokens
        )
    }

    private fun matchCountry(
        text: String,
        rawText: String?,
        supportedCountries: Set<GccCountry>
    ): GccCountry? {
        val countries = if (supportedCountries.isEmpty()) {
            countryPatterns.keys
        } else {
            supportedCountries
        }

        return countries.firstOrNull { country ->
            val strictMatch = countryPatterns[country]?.matches(text) == true
            strictMatch || (country == GccCountry.KUWAIT && matchesKuwaitLoose(text, rawText))
        }
    }

    private fun matchesKuwaitLoose(text: String, rawText: String?): Boolean {
        if (isKuwaitKtShortCandidate(text, rawText)) return true
        if (text.length !in 5..8) return false
        val digits = text.count { it.isDigit() }
        val letters = text.count { it in 'A'..'Z' }
        if (digits < 5 || letters > 3) return false
        if (!isKuwaitCandidateShape(text)) return false

        val normalizedRaw = rawText.orEmpty().uppercase()
        if ("KUWAIT" in normalizedRaw || "الكويت" in rawText.orEmpty()) return true
        return false
    }

    private fun isKuwaitKtShortCandidate(text: String, rawText: String?): Boolean {
        if (!hasKuwaitKtSignal(rawText)) return false
        if (text.all { it.isDigit() } && text.length in 3..5) return true
        if (text.matches(Regex("^KT\\d{3,5}$"))) return true
        return false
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
            val hasDigits = canonical.any { it in '0'..'9' }
            val ktSignal = hasKuwaitKtSignal(rawText)
            val familySignal = hasKuwaitFamilySignal(rawText)
            if (hasDigits || familySignal || ktSignal) {
                variants += canonical.mapChars(lookAlikeToDigits)
            }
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

    private data class CandidateScore(
        val value: String,
        val score: Float
    )

    private fun selectBestCandidate(
        rawText: String?,
        normalization: PlateTextNormalization,
        supportedCountries: Set<GccCountry>
    ): CandidateScore {
        val pool = linkedSetOf<String>()
        if (normalization.canonical.isNotBlank()) pool += normalization.canonical
        pool += normalization.variants
        pool += normalization.variants.map { reorderMappedLetterDigits(it) }
        pool += extractTokenCandidates(rawText)

        val normalizedPool = linkedSetOf<String>()
        pool.forEach { candidate ->
            val canonical = normalize(candidate).canonical
            if (canonical.length in 4..12) {
                normalizedPool += canonical
            }
            val stripped = stripNoiseWords(canonical)
            if (stripped.length in 4..10) {
                normalizedPool += stripped
            }
        }

        var best = CandidateScore("", 0f)
        normalizedPool.forEach { candidate ->
            if (candidate.isBlank()) return@forEach
            val score = scoreCandidate(candidate, rawText, supportedCountries)
            if (score > best.score) {
                best = CandidateScore(candidate, score)
            }
        }
        return best
    }

    private fun scoreCandidate(
        candidate: String,
        rawText: String?,
        supportedCountries: Set<GccCountry>
    ): Float {
        if (candidate.any { it !in 'A'..'Z' && it !in '0'..'9' }) return 0f
        if (candidate.all { it in 'A'..'Z' } && !hasKuwaitFamilySignal(rawText) && !hasKuwaitKtSignal(rawText)) return 0f

        val kuwaitFamilySignal = hasKuwaitFamilySignal(rawText)
        val ktSignal = hasKuwaitKtSignal(rawText)
        val kuwaitKtShortCandidate = isKuwaitKtShortCandidate(candidate, rawText)
        val digits = candidate.count { it.isDigit() }
        if (digits < 3 && !kuwaitFamilySignal && !ktSignal && !kuwaitKtShortCandidate) {
            return 0f
        }

        if (candidate.startsWith("U") && candidate.drop(1).all { it.isDigit() } && !kuwaitFamilySignal) {
            return 0f
        }
        val originalText = rawText.orEmpty().uppercase()
        val originalLetters = originalText.count { it in 'A'..'Z' || it in arabicLetterToLatin.keys }
        val originalDigits = originalText.count { it in '0'..'9' || it in arabicDigits }
        if (originalLetters >= 3 && originalDigits == 0 && !kuwaitFamilySignal && !ktSignal) {
            return 0f
        }
        if (originalText.startsWith("U") && originalDigits >= 4 && !kuwaitFamilySignal && !ktSignal) {
            return 0f
        }
        if (originalDigits == 0 && candidate.all { it.isDigit() } && !kuwaitFamilySignal && !ktSignal) {
            return 0f
        }
        val length = candidate.length
        val letters = candidate.count { it in 'A'..'Z' }
        val lengthScore = when {
            kuwaitKtShortCandidate && length == 4 -> 1f
            kuwaitKtShortCandidate && length == 5 -> 0.88f
            length in 5..8 -> 1f
            length == 4 || length == 9 -> if (kuwaitKtShortCandidate) 0.95f else 0.6f
            else -> 0.2f
        }
        val digitScore = when {
            digits >= 5 -> 1f
            digits >= 4 -> if (kuwaitKtShortCandidate) 0.95f else 0.85f
            else -> 0.45f
        }
        val patternScore = when {
            kuwaitKtShortCandidate -> 1f
            isKuwaitCandidateShape(candidate) -> 1f
            letters <= 3 && digits >= 5 -> 0.75f
            else -> 0.35f
        }
        val balancePenalty = when {
            letters > 3 -> 0.35f
            letters == 1 && digits >= 5 -> 0.50f
            else -> 1f
        }
        val ktNoisePenalty = if (ktSignal && candidate.all { it.isDigit() } && candidate.length > 5) 0.42f else 1f
        val duplicatePenalty = if (isLikelyDuplicatedDigits(candidate)) 0.55f else 1f
        val ambiguousLetterDigitPenalty = if (
            kuwaitFamilySignal &&
            candidate.matches(Regex("^[A-Z]{1,2}\\d{3,6}$")) &&
            candidate.takeWhile { it.isLetter() }.all { it in alphaToDigitForReorder.keys }
        ) {
            0.45f
        } else {
            1f
        }
        val countryBonus = if (matchCountry(candidate, rawText, supportedCountries) != null) 1f else 0.45f
        return (0.30f * lengthScore + 0.30f * digitScore + 0.40f * patternScore) *
            balancePenalty *
            ktNoisePenalty *
            duplicatePenalty *
            ambiguousLetterDigitPenalty *
            countryBonus
    }

    private fun extractTokenCandidates(rawText: String?): List<String> {
        if (rawText.isNullOrBlank()) return emptyList()
        val normalizedRawDigits = rawText.orEmpty().map { toAsciiDigit(it) }.joinToString("")
        val originalDigits = normalizedRawDigits.count { it in '0'..'9' }
        val kuwaitFamilySignal = hasKuwaitFamilySignal(rawText)
        val ktSignal = hasKuwaitKtSignal(rawText)
        if (originalDigits == 0 && !kuwaitFamilySignal && !ktSignal) {
            return emptyList()
        }
        val canonicalRaw = normalize(rawText).canonical
        val normalizedRaw = rawText.uppercase()
            .replace("\n", " ")
            .replace(Regex("[^A-Z0-9٠-٩۰-۹أ-ي]+"), " ")

        val lineCandidates = mutableListOf<String>()
        rawText.lineSequence().forEach { line ->
            val normalizedLine = normalize(line).canonical
            if (normalizedLine.length in 4..12) {
                lineCandidates += normalizedLine
            }
            kuwaitSplitDigitsRegex.findAll(line.uppercase()).forEach { match ->
                val leftGroup = normalize(match.groupValues[1]).canonical
                val rightGroup = normalize(match.groupValues[2]).canonical
                val compact = (leftGroup + rightGroup).filter { it.isDigit() }
                if (compact.length in 6..8) {
                    lineCandidates += compact
                }
            }
            plateLikeRegex.findAll(line.uppercase()).forEach { match ->
                val candidate = normalize(match.value).canonical
                if (candidate.length in 4..10) {
                    lineCandidates += candidate
                }
            }
        }

        val tokens = normalizedRaw.split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .map { normalize(it).canonical }
            .filter { it.isNotBlank() }

        val candidates = linkedSetOf<String>()
        lineCandidates.forEach { candidate ->
            val stripped = stripNoiseWords(candidate)
            if (stripped.length in 4..10 && stripped !in noisyWords) {
                candidates += stripped
            }
        }
        tokens.forEach { token ->
            val stripped = stripNoiseWords(token)
            if (stripped.length in 4..10 && stripped !in noisyWords) {
                candidates += stripped
            }
        }
        for (i in 0 until tokens.size - 1) {
            val combined = tokens[i] + tokens[i + 1]
            val stripped = stripNoiseWords(combined)
            if (stripped.length in 5..10 && stripped !in noisyWords) {
                candidates += stripped
            }
        }
        if (kuwaitFamilySignal) {
            digitRunRegex.findAll(canonicalRaw).forEach { match ->
                val run = match.value
                if (run.length in 4..8) {
                    candidates += run
                }
            }
            rawText?.lineSequence()?.forEach { line ->
                val upper = line.uppercase()
                val match = Regex("^([A-Z]{1,2})(\\d{3,6})$").find(upper)
                if (match != null) {
                    val prefix = match.groupValues[1]
                    val digits = match.groupValues[2]
                    val mapped = prefix.map { alphaToDigitForReorder[it] ?: it }.joinToString("")
                    candidates += digits + mapped
                }
            }
        }
        if (ktSignal) {
            kuwaitKtLatinRegex.findAll(rawText.uppercase()).forEach { match ->
                val digits = normalize(match.groupValues[1]).canonical.filter { it.isDigit() }
                if (digits.length >= 4) {
                    candidates += digits.take(4)
                    candidates += digits
                } else if (digits.length in 1..3) {
                    candidates += digits
                }
            }
            kuwaitKtArabicRegex.findAll(rawText).forEach { match ->
                val digits = normalize(match.groupValues[1]).canonical.filter { it.isDigit() }
                if (digits.length in 3..5) {
                    candidates += digits
                }
            }
            digitRunRegex.findAll(canonicalRaw).forEach { match ->
                val run = match.value
                when {
                    run.length in 3..5 -> candidates += run
                    run.length > 5 -> {
                        candidates += run.take(4)
                        candidates += run.take(5)
                    }
                }
            }
        }
        return candidates.toList()
    }

    private fun buildVariants(candidate: String): List<String> {
        if (candidate.isBlank()) return emptyList()
        val canonical = normalize(candidate).canonical
        if (canonical.isBlank()) return emptyList()
        val hasDigits = canonical.any { it in '0'..'9' }
        val droppedLead = if (canonical.matches(Regex("^[A-Z]\\d{5,7}$")) && !canonical.startsWith("U")) {
            canonical.drop(1)
        } else {
            ""
        }
        val digitExpanded = if (canonical.matches(Regex("^[A-Z]\\d{5,7}$"))) {
            val mappedLead = singleLeadLetterToDigits[canonical.first()] ?: canonical.first().toString()
            mappedLead + canonical.drop(1)
        } else {
            canonical
        }
        val collapsedRepeat = collapseRepeatedDigitSequence(canonical)
        val reorderedMappedDigits = reorderMappedLetterDigits(canonical)
        val variants = linkedSetOf<String>()
        variants += canonical
        if (hasDigits) {
            variants += canonical.mapChars(lookAlikeToDigits)
        }
        variants += canonical.mapChars(lookAlikeToLetters)
        variants += reorderedMappedDigits
        variants += droppedLead
        variants += digitExpanded
        variants += collapsedRepeat
        return variants.filter { it.isNotBlank() }.toList()
    }

    private fun isKuwaitCandidateShape(candidate: String): Boolean {
        val digits = candidate.count { it.isDigit() }
        val letters = candidate.count { it in 'A'..'Z' }
        return when {
            candidate.all { it.isDigit() } -> candidate.length in 5..8
            letters in 2..3 && digits in 3..6 -> true
            else -> false
        }
    }

    private fun reorderMappedLetterDigits(candidate: String): String {
        val alphaPrefixPattern = Regex("^([A-Z]{1,2})(\\d{3,6})$")
        val alphaSuffixPattern = Regex("^(\\d{3,6})([A-Z]{1,2})$")

        alphaPrefixPattern.find(candidate)?.let { match ->
            val prefix = match.groupValues[1]
            val digits = match.groupValues[2]
            if (prefix.all { it in alphaToDigitForReorder.keys }) {
                val mappedPrefix = prefix.map { alphaToDigitForReorder[it] ?: it }.joinToString("")
                return digits + mappedPrefix
            }
        }

        alphaSuffixPattern.find(candidate)?.let { match ->
            val digits = match.groupValues[1]
            val suffix = match.groupValues[2]
            if (suffix.all { it in alphaToDigitForReorder.keys }) {
                val mappedSuffix = suffix.map { alphaToDigitForReorder[it] ?: it }.joinToString("")
                return mappedSuffix + digits
            }
        }

        return candidate
    }

    private fun collapseRepeatedDigitSequence(candidate: String): String {
        if (!candidate.all { it.isDigit() }) return candidate
        if (candidate.length !in 6..10) return candidate
        for (segmentLength in 3..5) {
            val doubledLength = segmentLength * 2
            if (candidate.length < doubledLength) continue
            val first = candidate.substring(0, segmentLength)
            val second = candidate.substring(segmentLength, doubledLength)
            if (first == second) {
                return first
            }
        }
        return candidate
    }

    private fun isLikelyDuplicatedDigits(candidate: String): Boolean {
        if (!candidate.all { it.isDigit() }) return false
        if (candidate.length < 7) return false
        val firstFour = candidate.take(4)
        val lastFour = candidate.takeLast(4)
        if (firstFour == lastFour) return true
        val firstThree = candidate.take(3)
        return candidate.drop(3).contains(firstThree)
    }

    private fun hasKuwaitKtSignal(rawText: String?): Boolean {
        if (rawText.isNullOrBlank()) return false
        val upper = rawText.uppercase()
        if (kuwaitKtLatinTokenRegex.containsMatchIn(upper)) return true
        return kuwaitKtArabicTokenRegex.containsMatchIn(rawText)
    }

    private fun hasKuwaitFamilySignal(rawText: String?): Boolean {
        if (rawText.isNullOrBlank()) return false
        val upper = rawText.uppercase()
        return "KUWAIT" in upper ||
            "KWT" in upper ||
            "KWTF" in upper ||
            "الكويت" in rawText ||
            "المرورية" in rawText
    }

    private fun stripNoiseWords(value: String): String {
        if (value.isBlank()) return value
        var output = value
        noisyWords.forEach { word ->
            if (word.length >= 3) {
                output = output.replace(word, "")
            }
        }
        return output.filter { it in 'A'..'Z' || it in '0'..'9' }
    }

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
            'G' to '6'
        )

        val lookAlikeToLetters: Map<Char, Char> = mapOf(
            '0' to 'O',
            '1' to 'I',
            '2' to 'Z',
            '5' to 'S',
            '6' to 'G',
            '8' to 'B'
        )

        val alphaToDigitForReorder: Map<Char, Char> = mapOf(
            'O' to '0',
            'Q' to '0',
            'D' to '0',
            'I' to '1',
            'L' to '1',
            'Z' to '2',
            'S' to '5',
            'G' to '6',
            'B' to '8',
            'M' to '8'
        )

        val singleLeadLetterToDigits: Map<Char, String> = mapOf(
            'I' to "1",
            'L' to "1",
            'O' to "0",
            'Q' to "0",
            'D' to "0"
        )

        val noisyWords = setOf(
            "KUWAIT",
            "KUWAT",
            "KWAIT",
            "KUWA1T",
            "LICENSE",
            "LICENCE",
            "PLATE",
            "PRIVATE",
            "PRIVE",
            "COMMERCIAL",
            "GOV",
            "GOVERNMENT",
            "POLICE",
            "FIRE",
            "ARMY",
            "KUWAITI",
            "STATE",
            "MOTORCYCLE",
            "TAXI",
            "EXPORT",
            "CUSTOMS",
            "TEMPORARY",
            "CONSTRUCTION",
            "GUARD",
            "EMIRI",
            "BUREAU",
            "DIPLOMATIC",
            "KWT",
            "EU",
            "SIZE",
            "CM",
            "MM"
        )

        val kuwaitSplitDigitsRegex = Regex("(\\d{1,2})\\s*[-./]\\s*(\\d{4,6})")
        val plateLikeRegex = Regex("(?:[A-Z]{2,3}\\s*[-./]?\\s*\\d{3,6}|\\d{3,6}\\s*[-./]?\\s*[A-Z]{2,3}|\\d{6,8})")
        val kuwaitKtLatinTokenRegex = Regex("\\bK\\s*\\.?\\s*T\\.?\\b")
        val kuwaitKtArabicTokenRegex = Regex("ك\\s*\\.?\\s*ت")
        val kuwaitKtLatinRegex = Regex("K\\s*\\.?\\s*T\\.?\\s*(\\d{3,5})")
        val kuwaitKtArabicRegex = Regex("ك\\s*\\.?\\s*ت\\s*(\\d{3,5})")
        val digitRunRegex = Regex("\\d{3,10}")
    }
}
