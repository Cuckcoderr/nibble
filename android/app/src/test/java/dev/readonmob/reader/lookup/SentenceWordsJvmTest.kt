package dev.readonmob.reader.lookup

import org.junit.Assert.assertEquals
import org.junit.Test

class SentenceWordsJvmTest {
    @Test
    fun aWordOrAShortPhraseStaysAsItIsWithoutItsEndingMark() {
        assertEquals("lantern", sentenceWords("lantern"))
        assertEquals("lantern", sentenceWords(" lantern. "))
        assertEquals("by and large", sentenceWords("by and large,"))
        assertEquals("Who goes there", sentenceWords("Who goes there?"))
        assertEquals("Mr", sentenceWords("Mr."))
        assertEquals("...", sentenceWords("..."))
    }

    @Test
    fun aDottedAbbreviationKeepsItsStop() {
        assertEquals("e.g.", sentenceWords("e.g."))
        assertEquals("the U.S.", sentenceWords("the U.S.,"))
    }

    @Test
    fun aPassageStandsOnOneLineAndIsCutAtAWord() {
        assertEquals("The lamp burned. Nobody", sentenceWords("The lamp\nburned.\r\n\n Nobody."))
        assertEquals(
            "The lamp burned low while the rain kept…",
            sentenceWords("The lamp burned low while the rain kept on falling over the quiet town."),
        )
    }

    @Test
    fun aPassageWithoutSpacesIsCutBetweenWholeLetters() {
        assertEquals("字".repeat(40) + "…", sentenceWords("字".repeat(60) + "。"))
        // The 40th place falls inside a letter made of two halves.
        assertEquals("a" + "𠀋".repeat(19) + "…", sentenceWords("a" + "𠀋".repeat(30)))
    }
}
