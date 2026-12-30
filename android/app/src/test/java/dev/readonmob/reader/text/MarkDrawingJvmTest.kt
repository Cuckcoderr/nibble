package dev.readonmob.reader.text

import dev.readonmob.reader.appearance.ReadingFont
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkDrawingJvmTest {
    @Test
    fun theFillIsAsTallAsTheLettersAndStandsInTheMiddleOfTheLine() {
        // Literata at 23 on 35: the letters take 34.16.
        val (top, bottom) = markRow(lineTop = 35f, lineBottom = 70f, fontSize = 23f)
        assertEquals(35.42f, top, 0.01f)
        assertEquals(69.58f, bottom, 0.01f)
    }

    @Test
    fun openLinesLeaveAGapAndCloseLinesNeverOverlap() {
        val open = markRow(0f, 40f, 23f)
        assertEquals(34.16f, open.second - open.first, 0.01f)
        assertEquals(0f to 31f, markRow(0f, 31f, 23f))
    }

    @Test
    fun aPassageOn23Takes35AndItsNeighbors16On24() {
        assertEquals(35, passageLine(23, 1.5f))
        assertEquals(30, passageLine(20, 1.5f))
        assertEquals(16, neighborSize(23))
        assertEquals(24, passageLine(neighborSize(23), 1.5f))
        assertEquals(25, neighborSize(36))
    }

    @Test
    fun atkinsonIsDrawnAt22AndAHalfOnTheLinesOf23() {
        val literata = pageLook(ReaderSettings(fontSize = 23, font = ReadingFont.LITERATA))
        val atkinson = pageLook(ReaderSettings(fontSize = 23, font = ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT))
        assertEquals(23f, literata.fontSize * literata.letterScale, 0f)
        assertEquals(22.5f, atkinson.fontSize * atkinson.letterScale, 0.001f)
        assertEquals(35, passageLine(atkinson.fontSize, atkinson.lineHeight))
        val neighbor = atkinson.neighbor(atkinson.ink)
        assertEquals(16f, neighbor.fontSize * neighbor.letterScale, 0f)
    }
}
