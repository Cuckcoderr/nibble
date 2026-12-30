package dev.readonmob.reader.text

import org.junit.Assert.assertEquals
import org.junit.Test

class LookupPassageFadeJvmTest {
    @Test
    fun thePassageFadesOnlyAsFarAsWordsAreStillBelowTheEdge() {
        // The free space below the last line is not words.
        assertEquals(0f, passageFade(hidden = -72f, room = 72f), 0f)
        assertEquals(0f, passageFade(hidden = 0f, room = 72f), 0f)
        assertEquals(0.5f, passageFade(hidden = 36f, room = 72f), 0f)
        assertEquals(1f, passageFade(hidden = 72f, room = 72f), 0f)
        assertEquals(1f, passageFade(hidden = 900f, room = 72f), 0f)
    }

    @Test
    fun aPassageThatFitsTheWindowGetsNothingToScroll() {
        assertEquals(0, roomBelow(words = 190, window = 190, room = 72))
        assertEquals(72, roomBelow(words = 191, window = 190, room = 72))
        assertEquals(72, roomBelow(words = 900, window = 190, room = 72))
        // A window that has no height yet.
        assertEquals(0, roomBelow(words = 900, window = Int.MAX_VALUE, room = 72))
    }
}
