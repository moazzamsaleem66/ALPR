package com.alpr.platesdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KuwaitPlateLayoutTest {

    private fun line(text: String, left: Int, top: Int, right: Int, bottom: Int) = OcrLine(text, PlateBox(left, top, right, bottom))

    /** Sample A/B geometry: header strip on top, then "NN" and "NNNNN" on one row of tall characters. */
    private fun sameRow(prefix: String, number: String) = listOf(
        line("KUWAIT", 200, 10, 320, 30),
        line(prefix, 60, 40, 150, 96),
        line(number, 190, 40, 470, 96)
    )

    @Test
    fun `sample A white plate - prefix and registration are separate groups`() {
        val r = KuwaitPlateLayout.read(sameRow("10", "23456"))!!
        assertEquals("10", r.prefix)
        assertEquals("23456", r.registration)
        assertEquals("10-23456", r.display)
        assertEquals("1023456", r.normalized)
        assertFalse(r.prefixOnSeparateRow)
        assertTrue(r.countryHeaderSeen)
    }

    @Test
    fun `sample B yellow plate - prefix 90 is not lost`() {
        val r = KuwaitPlateLayout.read(sameRow("90", "23456"))!!
        assertEquals("90", r.prefix)
        assertEquals("23456", r.registration)
        assertEquals("90-23456", r.display)
    }

    @Test
    fun `lines arriving in any order give the same reading`() {
        val shuffled = sameRow("90", "23456").reversed()
        assertEquals("90-23456", KuwaitPlateLayout.read(shuffled)!!.display)
    }

    @Test
    fun `prefix above the number on a second row`() {
        val r = KuwaitPlateLayout.read(
            listOf(line("90", 60, 10, 150, 60), line("23456", 60, 70, 400, 130))
        )!!
        assertEquals("90", r.prefix)
        assertTrue(r.prefixOnSeparateRow)
    }

    @Test
    fun `both groups in one OCR line`() {
        val r = KuwaitPlateLayout.read(listOf(line("90 23456", 60, 40, 470, 96)))!!
        assertEquals("90", r.prefix)
        assertEquals("23456", r.registration)
    }

    @Test
    fun `Arabic-Indic digits are read`() {
        val r = KuwaitPlateLayout.read(sameRow("٩٠", "٢٣٤٥٦"))!!
        assertEquals("90-23456", r.display)
    }

    @Test
    fun `number alone has no prefix and nothing is invented`() {
        val r = KuwaitPlateLayout.read(listOf(line("23456", 190, 40, 470, 96)))!!
        assertNull(r.prefix)
        assertEquals("23456", r.display)
    }

    @Test
    fun `digits glued by the OCR engine are not split here`() {
        assertNull(KuwaitPlateLayout.read(listOf(line("9023456", 60, 40, 470, 96))))
    }

    @Test
    fun `small printed digits such as a sticker are not the prefix`() {
        val r = KuwaitPlateLayout.read(sameRow("90", "23456") + line("12", 10, 90, 30, 100))!!
        assertEquals("90", r.prefix)
    }

    @Test
    fun `country text and category words are not digits`() {
        val r = KuwaitPlateLayout.read(sameRow("10", "23456") + line("دولة الكويت", 100, 10, 190, 30) + line("POLICE", 330, 10, 420, 30))!!
        assertEquals("1023456", r.normalized)
    }

    @Test
    fun `no digits and no lines give nothing`() {
        assertNull(KuwaitPlateLayout.read(emptyList()))
        assertNull(KuwaitPlateLayout.read(listOf(line("KUWAIT", 0, 0, 50, 10))))
    }
}
