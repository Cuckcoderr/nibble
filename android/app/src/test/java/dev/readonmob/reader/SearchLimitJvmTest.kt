package dev.readonmob.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchLimitJvmTest {
    @Test
    fun aSearchLooksForTheFirst200Letters() {
        for (letters in listOf(199, 200, 201, 70_000)) {
            val expected = minOf(letters, 200)
            assertEquals("$letters", "a".repeat(expected), searchedPart("a".repeat(letters)))
            assertEquals("$letters", expected, keptInSearchField("a".repeat(letters)))
        }
    }

    @Test
    fun leadingSpacesDoNotCount() {
        assertEquals("a".repeat(200), searchedPart("   " + "a".repeat(201)))
        assertEquals(203, keptInSearchField("   " + "a".repeat(201)))
        assertEquals(300, " ".repeat(300).let(::keptInSearchField))
    }

    @Test
    fun aLetterPairAtPlace200IsNotCutInHalf() {
        val words = "a".repeat(199) + "\uD83D\uDE00" + "b"
        assertEquals("a".repeat(199), searchedPart(words))
        assertEquals(199, keptInSearchField(words))
    }

    @Test
    fun aPasteIntoTheMiddleIsCutShort() {
        val pasted = "a".repeat(100) + "b".repeat(20) + "a".repeat(90)
        assertEquals(200, keptInSearchField(pasted))
    }
}
