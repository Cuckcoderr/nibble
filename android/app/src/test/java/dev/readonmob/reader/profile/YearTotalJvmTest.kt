package dev.readonmob.reader.profile

import org.junit.Assert.assertEquals
import org.junit.Test

class YearTotalJvmTest {
    @Test
    fun theSwitchStaysInTheFirstLineWhileTheTotalReadsWell() {
        assertEquals(YearTotalPlace.ROW, yearTotalPlace(304, 133, total = 171, longestWord = 90) { false })
        assertEquals(YearTotalPlace.WRAPPED, yearTotalPlace(304, 133, total = 266, longestWord = 125) { true })
        assertEquals("A word would break", YearTotalPlace.UNDER, yearTotalPlace(304, 133, total = 266, longestWord = 172) { true })
        assertEquals("Three lines", YearTotalPlace.UNDER, yearTotalPlace(304, 133, total = 399, longestWord = 125) { false })
    }
}
