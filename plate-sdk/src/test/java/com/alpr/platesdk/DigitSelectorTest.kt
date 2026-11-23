package com.alpr.platesdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DigitSelectorTest {
    private fun c(variant: String, raw: String?, confidence: Float? = null) = DigitCandidate(variant, raw, confidence)
    private fun prefix(vararg cs: DigitCandidate, expected: Int? = 2) = DigitSelector.select(cs.toList(), 1, 2, expected)

    @Test
    fun `passes that agree verify the prefix`() {
        val s = prefix(c("original", "90"), c("binary", "90"), c("contrast", "9"))
        assertEquals("90", s.value)
        assertEquals(PrefixStatus.VERIFIED, s.status)
        assertEquals(2, s.votes)
    }

    @Test
    fun `a prefix read as 9 while two glyphs are there is never completed to 90`() {
        val s = prefix(c("original", "9"), c("binary", "9"), c("contrast", "9"), expected = 2)
        assertEquals("9", s.value)
        assertEquals(PrefixStatus.UNVERIFIED, s.status)
    }

    @Test
    fun `a single pass is not enough`() {
        val s = prefix(c("binary", "90"))
        assertEquals("90", s.value)
        assertEquals(PrefixStatus.UNVERIFIED, s.status)
    }

    @Test
    fun `glyph count favors the complete reading when passes disagree`() {
        val s = prefix(c("original", "9"), c("contrast", "9"), c("binary", "90"), c("binary-thick", "90"))
        assertEquals("90", s.value)
        assertEquals(PrefixStatus.VERIFIED, s.status)
    }

    @Test
    fun `a longer reading that contains the winner marks it unverified when the glyph count is unknown`() {
        val s = prefix(c("a", "9"), c("b", "9"), c("c", "90"), expected = null)
        assertEquals("9", s.value)
        assertEquals(PrefixStatus.UNVERIFIED, s.status)
    }

    @Test
    fun `leading zeros are preserved`() {
        val s = prefix(c("a", "05"), c("b", "05"), expected = 2)
        assertEquals("05", s.value)
        assertEquals(PrefixStatus.VERIFIED, s.status)
        assertEquals("0", prefix(c("a", "0"), c("b", "0"), expected = 1).value)
    }

    @Test
    fun `letters are rejected with a reason, not corrected`() {
        val s = prefix(c("a", "9O"), c("b", "90"), c("c", "90"))
        assertEquals("90", s.value)
        assertTrue(s.rejected.any { "9O" in it && "not digits only" in it })
    }

    @Test
    fun `Arabic-Indic digits and spaces are accepted`() {
        val s = prefix(c("a", "٩٠"), c("b", "9 0"))
        assertEquals("90", s.value)
        assertEquals(PrefixStatus.VERIFIED, s.status)
    }

    @Test
    fun `too long or empty candidates are rejected`() {
        val s = prefix(c("a", "123"), c("b", null), c("c", "  "))
        assertNull(s.value)
        assertEquals(PrefixStatus.NONE, s.status)
        assertEquals(3, s.rejected.size)
    }

    @Test
    fun `registration range is separate from prefix range`() {
        val s = DigitSelector.select(listOf(c("a", "23456"), c("b", "23456"), c("c", "90")), 3, 6, 5)
        assertEquals("23456", s.value)
        assertEquals(PrefixStatus.VERIFIED, s.status)
    }

    @Test
    fun `a tie is unverified`() {
        val s = prefix(c("a", "90"), c("b", "10"), expected = null)
        assertEquals(PrefixStatus.UNVERIFIED, s.status)
    }
}
