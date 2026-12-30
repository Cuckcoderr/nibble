package dev.readonmob.reader.text

import org.junit.Assert.assertEquals
import org.junit.Test

/** The lower edge of the passage over a note. A low window must not show the thin tops of a line. */
class NotePassageEndJvmTest {
    /** Rows of 40 that begin at [tops], each with its middle. */
    private fun rows(vararg tops: Float) = tops.asSequence().map { LineSpan(it, it + 20f) }

    @Test
    fun aSliverOfALineIsNotDrawn() = assertEquals(80f, notePassageEnd(rows(0f, 40f, 80f), 85f))

    @Test
    fun aLineThatShowsHalfOrMoreStays() {
        assertEquals(105f, notePassageEnd(rows(0f, 40f, 80f), 105f))
        assertEquals(100f, notePassageEnd(rows(0f, 40f, 80f), 100f))
    }

    @Test
    fun theOnlyLineInViewStays() = assertEquals(5f, notePassageEnd(rows(-40f, 0f), 5f))

    @Test
    fun aLineWithoutItsTopIsNotDrawn() = assertEquals(20f, notePassageTop(rows(-60f, -20f, 20f), 100f))

    @Test
    fun aLineThatLostOnlyTheRoomAboveItsLettersStays() = assertEquals(0f, notePassageTop(rows(-50f, -10f, 30f), 100f))

    @Test
    fun theOnlyLineInViewKeepsItsPlaceAtTheTop() = assertEquals(0f, notePassageTop(rows(-20f, 20f), 38f))

    @Test
    fun nothingIsCutWhenAllFits() = assertEquals(200f, notePassageEnd(rows(0f, 40f, 80f), 200f))
}
