package dev.readonmob.reader.text

import org.junit.Assert.assertEquals
import org.junit.Test

class SentenceBoundaryJvmTest {
    @Test
    fun filtersNonSentencePeriodsWhilePreservingRealSentenceEnds() {
        val text = "1. Arrival by Mr. Bennet and J. K. Rowling in Ch. 1. Next sentence ends here."
        val allDotEnds = text.mapIndexedNotNull { index, c -> if (c == '.') index + 1 else null }
        val kept = keepSentenceEnds(text, allDotEnds)
        // Only the period at the end of "Ch. 1."? No — "Ch. 1." is a section marker number!
        // Only the terminal period at text.length should remain.
        assertEquals(listOf(text.length), kept)
    }

    @Test
    fun preservesRealSentenceBoundaryAfterYearAndFiltersDotLeadersAndAbbreviations() {
        val text = "Chapter 1 ..... 12 covers e.g. boats, i.e. ferries, vs. trains in 1918. Peace followed."
        val allDotEnds = text.mapIndexedNotNull { index, c -> if (c == '.') index + 1 else null }
        val kept = keepSentenceEnds(text, allDotEnds)
        val expectedBreak = text.indexOf("1918.") + "1918.".length
        assertEquals(listOf(expectedBreak, text.length), kept)
    }

    @Test
    fun filtersRomanNumeralHeadings() {
        val text = "I. Prologue opens quietly. Dawn breaks."
        val allDotEnds = text.mapIndexedNotNull { index, c -> if (c == '.') index + 1 else null }
        val kept = keepSentenceEnds(text, allDotEnds)
        val expectedBreak = text.indexOf("quietly.") + "quietly.".length
        assertEquals(listOf(expectedBreak, text.length), kept)
    }
}
