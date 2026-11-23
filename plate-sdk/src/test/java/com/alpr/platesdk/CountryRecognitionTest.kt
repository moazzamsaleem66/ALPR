package com.alpr.platesdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CountryRecognitionTest {
    private val all = emptySet<GccCountry>()

    private fun decide(
        english: String? = null,
        arabic: String? = null,
        model: ModelCountryPrediction? = null,
        format: GccCountry? = null,
        allowed: Set<GccCountry> = all
    ) = CountryRecognizer.decide(CountryRecognizer.collect(english, arabic, model, format), allowed)

    @Test fun englishNameIsKuwaitEvidence() {
        val d = decide(english = "KUWAIT\n10 23456")
        assertEquals(GccCountry.KUWAIT, d.country)
        assertNotNull(d.confidence)
        assertTrue(d.evidence.any { it.source == CountryEvidenceSource.ENGLISH_TEXT })
    }

    @Test fun arabicNameIsKuwaitEvidence() {
        assertEquals(GccCountry.KUWAIT, decide(arabic = "دولة الكويت").country)
        assertEquals(GccCountry.KUWAIT, decide(arabic = "دولةالكويت").country) // words glued by OCR
    }

    @Test fun bothLanguagesRaiseConfidence() {
        val one = decide(english = "KUWAIT").confidence!!
        val both = decide(english = "KUWAIT", arabic = "دولة الكويت").confidence!!
        assertTrue(both > one)
    }

    @Test fun ocrNoiseStillMatchesButWeaker() {
        val exact = decide(english = "KUWAIT").confidence!!
        val noisy = decide(english = "KUWAlT") // lowercase L for I -> one edit
        assertEquals(GccCountry.KUWAIT, noisy.country)
        assertTrue(noisy.confidence!! < exact)
    }

    @Test fun noEvidenceIsUnknown() {
        val d = decide(english = "10 23456")
        assertEquals(GccCountry.UNKNOWN, d.country)
        assertNull(d.confidence)
    }

    @Test fun numberFormatAloneNeverIdentifiesACountry() {
        assertEquals(GccCountry.UNKNOWN, decide(english = "10 23456", format = GccCountry.KUWAIT).country)
    }

    @Test fun configuredCountryIsNotEvidence() {
        // Only Kuwait is searched, the plate says Saudi Arabia: not Kuwait, not assumed.
        val d = decide(english = "SAUDI ARABIA 1234 ABC", allowed = setOf(GccCountry.KUWAIT))
        assertEquals(GccCountry.UNKNOWN, d.country)
        // And with Kuwait as the only option but no text at all: still Unknown.
        assertEquals(GccCountry.UNKNOWN, decide(english = null, allowed = setOf(GccCountry.KUWAIT)).country)
    }

    @Test fun otherCountriesAreRecognizedFromTheirOwnText() {
        assertEquals(GccCountry.SAUDI_ARABIA, decide(english = "KSA 1234").country)
        assertEquals(GccCountry.SAUDI_ARABIA, decide(arabic = "المملكة العربية السعودية").country)
        assertEquals(GccCountry.UAE, decide(english = "UNITED ARAB EMIRATES").country)
        assertEquals(GccCountry.QATAR, decide(arabic = "قطر").country)
        assertEquals(GccCountry.OMAN, decide(english = "SULTANATE OF OMAN").country)
        assertEquals(GccCountry.BAHRAIN, decide(english = "BAHRAIN").country)
    }

    @Test fun contradictoryTextIsUnknownNotKuwait() {
        assertEquals(GccCountry.UNKNOWN, decide(english = "KUWAIT", arabic = "قطر").country)
    }

    @Test fun visualModelIsEvidenceWhenTextIsObscured() {
        val d = decide(model = ModelCountryPrediction(GccCountry.KUWAIT, 0.9f))
        assertEquals(GccCountry.KUWAIT, d.country)
        assertEquals(CountryEvidenceSource.VISUAL_MODEL, d.evidence.single().source)
        assertEquals(GccCountry.UNKNOWN, decide(model = ModelCountryPrediction(GccCountry.KUWAIT, 0.4f)).country)
    }

    @Test fun textAndModelAgreeingCombine() {
        val text = decide(english = "KUWAIT").confidence!!
        val both = decide(english = "KUWAIT", model = ModelCountryPrediction(GccCountry.KUWAIT, 0.8f)).confidence!!
        assertTrue(both > text)
    }

    @Test fun modelDisagreeingWithTextIsUnknown() {
        val d = decide(english = "KUWAIT", model = ModelCountryPrediction(GccCountry.UAE, 0.9f))
        assertEquals(GccCountry.UNKNOWN, d.country)
    }

    @Test fun repeatedObservationsOfOneSourceCountOnce() {
        val ev = CountryRecognizer.collect("KUWAIT", null) + CountryRecognizer.collect("KUWAIT", null, orientation = "rotated 90")
        val d = CountryRecognizer.decide(ev, all)
        assertEquals(decide(english = "KUWAIT").confidence!!.toDouble(), d.confidence!!.toDouble(), 1e-6)
    }

    @Test fun arabicNormalizationFoldsLetterVariants() {
        assertEquals("الكويت", CountryRecognizer.normalizeArabic("اَلْكُوَيْت"))
        assertEquals("دوله", CountryRecognizer.normalizeArabic("دولة"))
    }
}
