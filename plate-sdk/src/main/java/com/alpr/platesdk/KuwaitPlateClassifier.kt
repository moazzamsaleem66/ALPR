package com.alpr.platesdk

/** Everything observed about a detected plate. Unknown values are null/UNKNOWN and simply give no evidence. */
data class KuwaitPlateEvidence(
    val background: PlateColor?,
    val textColor: PlateColor?,
    val redBottomBand: Boolean,
    val shape: PlateType,
    /** Vehicle-type code read from the number; only supply it once the prefix-is-code assumption is verified. */
    val code: Int? = null,
    val arabicText: String? = null,
    val englishText: String? = null
)

data class KuwaitClassification(
    val category: PlateCategoryType,
    /** Matched cues / cues that could apply to the chosen variant. A heuristic score, not a probability; null when Unknown. */
    val confidence: Float?,
    val spec: KuwaitPlateSpec?
)

/**
 * Category from several independent cues (background, text color, red band, shape, code, printed text).
 * A variant is only accepted when its background matches, nothing contradicts it, at least two cues agree and it
 * is the single best candidate. Color alone never decides unless another cue agrees, and ties give Unknown.
 */
object KuwaitPlateClassifier {

    private val darkInk = setOf(PlateColor.BLACK, PlateColor.BLUE) // navy text is indistinguishable from black in most images

    fun classify(evidence: KuwaitPlateEvidence, specs: List<KuwaitPlateSpec> = KuwaitPlateSpecs.all): KuwaitClassification {
        if (evidence.background == null || evidence.background == PlateColor.UNKNOWN) return unknown()

        val detectedIds = identifiedCategories(evidence, specs)
        val scored = specs.mapNotNull { spec -> score(spec, evidence, detectedIds) }
            .filter { it.backgroundMatched && it.mismatched == 0 && it.matched >= 2 }
        if (scored.isEmpty()) return unknown()

        val bestMatched = scored.maxOf { it.matched }
        var top = scored.filter { it.matched == bestMatched }
        if (top.size > 1) top = resolveRefinements(top, evidence)
        if (top.size != 1) return unknown()

        val chosen = top.single()
        return KuwaitClassification(chosen.spec.category, chosen.matched.toFloat() / chosen.possible, chosen.spec)
    }

    private class Score(val spec: KuwaitPlateSpec, val backgroundMatched: Boolean, val matched: Int, val mismatched: Int, val possible: Int, val codeMatched: Boolean)

    private fun score(spec: KuwaitPlateSpec, e: KuwaitPlateEvidence, detectedIds: Set<PlateCategoryType>): Score {
        var matched = 0
        var mismatched = 0
        var possible = 1 // background

        val backgroundMatched = spec.background == e.background &&
            (e.background != PlateColor.WHITE || spec.redBottomBand == e.redBottomBand)
        if (backgroundMatched) matched++ else mismatched++

        possible++
        e.textColor?.takeIf { it != PlateColor.UNKNOWN }?.let {
            if (sameInk(spec.textColor, it)) matched++ else mismatched++
        }

        possible++
        if (e.shape != PlateType.UNKNOWN) {
            if (e.shape in spec.shapes) matched++ else mismatched++
        }

        var codeMatched = false
        if (spec.codes != null) {
            possible++
            e.code?.let {
                if (it in spec.codes) {
                    matched++
                    codeMatched = true
                } else mismatched++
            }
        }

        if (spec.arabicText.isNotEmpty() || spec.englishText.isNotEmpty()) possible++
        // Printed text that names another variant contradicts this one, even if this one has no identifying text.
        if (detectedIds.isNotEmpty()) {
            if (spec.category in detectedIds) matched++ else mismatched++
        }
        return Score(spec, backgroundMatched, matched, mismatched, possible, codeMatched)
    }

    /** Specs whose identifying text appears in what was read from the plate. */
    private fun identifiedCategories(e: KuwaitPlateEvidence, specs: List<KuwaitPlateSpec>): Set<PlateCategoryType> {
        val arabic = e.arabicText.orEmpty().replace(Regex("\\s+"), " ")
        val english = e.englishText.orEmpty().uppercase().replace(".", "").split(Regex("[^A-Z]+")).filter { it.isNotEmpty() }.toSet()
        return specs.filter { spec ->
            spec.arabicText.any { it in arabic } || spec.englishText.any { it.replace(".", "") in english }
        }.map { it.category }.toSet()
    }

    /** A refinement (taxi) beats its parent (public) only when its own code matched; otherwise the parent wins. */
    private fun resolveRefinements(top: List<Score>, e: KuwaitPlateEvidence): List<Score> {
        val parent = top.firstOrNull { p -> top.all { it === p || it.spec.refines == p.spec.category } } ?: return top
        val children = top.filter { it !== parent }
        val confirmed = children.filter { it.codeMatched }
        return if (e.code != null && confirmed.size == 1) confirmed else listOf(parent)
    }

    private fun sameInk(expected: PlateColor, observed: PlateColor) =
        expected == observed || (expected in darkInk && observed in darkInk)

    private fun unknown() = KuwaitClassification(PlateCategoryType.UNKNOWN, null, null)
}
