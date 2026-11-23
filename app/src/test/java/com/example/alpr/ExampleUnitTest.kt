package com.example.alpr

import org.junit.Test

import org.junit.Assert.*

/**
 * Example local unit test, which will execute on the development machine (host).
 *
 * See [testing documentation](http://d.android.com/tools/testing).
 */
class ExampleUnitTest {
    @Test
    fun addition_isCorrect() {
        assertEquals(4, 2 + 2)
    }

    @Test
    fun shorterOcrPrefixDoesNotReplaceConfirmedPlate() {
        assertEquals("1023456", preferCompletePlateCandidate("1023456", "102345"))
        assertEquals("998877", preferCompletePlateCandidate("1023456", "998877"))
    }
}
