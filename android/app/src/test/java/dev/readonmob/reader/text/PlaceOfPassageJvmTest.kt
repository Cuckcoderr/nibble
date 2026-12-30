package dev.readonmob.reader.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaceOfPassageJvmTest {
    private val divider = TextSlide(listOf(TextParagraph("* * *")), startWord = null, endWordExclusive = null)

    @Test
    fun aPassageWithWordsGivesItsOwnStart() {
        assertEquals(20, placeOf(listOf(words(0), words(20), words(40)), 1))
    }

    @Test
    fun aFirstPassageWithoutWordsGivesTheStartOfTheSecond() {
        assertEquals(0, placeOf(listOf(divider, words(0), words(20)), 0))
    }

    @Test
    fun aLastPassageWithoutWordsGivesTheStartOfTheOneBeforeIt() {
        assertEquals(20, placeOf(listOf(words(0), words(20), divider), 2))
    }

    @Test
    fun aMiddlePassageWithoutWordsGivesTheStartOfTheNext() {
        assertEquals(20, placeOf(listOf(words(0), divider, words(20)), 1))
    }

    @Test
    fun onlyPassagesWithoutWordsGiveNoPlace() {
        assertNull(placeOf(listOf(divider, divider), 0))
    }

    private fun words(start: Int) = TextSlide(listOf(TextParagraph("Passage words.")), start, start + 20)
}
