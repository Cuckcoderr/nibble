package dev.readonmob.reader.notes

import org.junit.Assert.assertEquals
import org.junit.Test

class FoundWordsJvmTest {
    @Test
    fun theLineStopsAtLettersThatReachThroughIt() {
        val text = "been a sanguine, brilliant"
        assertEquals(listOf("san", "uine"), betweenTails(text, 7..14).map { text.substring(it) })
        assertEquals(listOf("vex"), betweenTails("vex", 0..2).map { "vex".substring(it) })
        assertEquals(emptyList<IntRange>(), betweenTails("gyp", 0..2))
    }
}
