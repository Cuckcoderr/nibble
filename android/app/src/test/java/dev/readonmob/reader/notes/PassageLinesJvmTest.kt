package dev.readonmob.reader.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Every letter and space is one wide here. */
class PassageLinesJvmTest {
    private fun lines(text: String, width: Int, lines: Int): List<String>? {
        val words = Regex("\\S+").findAll(text).toList()
        val breaks = PassageLines.breaks(FloatArray(words.size) { words[it].range.first.toFloat() }, FloatArray(words.size) { words[it].range.last + 1f }, width.toFloat(), lines) ?: return null
        val starts = listOf(0) + breaks + words.size
        return starts.zipWithNext { a, b -> words.subList(a, b).joinToString(" ") { it.value } }
    }

    @Test
    fun aSingleShortWordTakesTheWordBeforeIt() {
        assertEquals(listOf("which he had", "looked forward"), lines("which he had looked forward", 24, 2))
        assertEquals(listOf("Call me Ishmael. Some", "years ago"), lines("Call me Ishmael. Some years ago", 28, 2))
    }

    @Test
    fun theLinesAboveShareTheFreeSpace() {
        assertEquals(
            listOf("three-and-twenty years", "had been insufficient to", "make his wife understand", "his character"),
            lines("three-and-twenty years had been insufficient to make his wife understand his character", 28, 4),
        )
    }

    @Test
    fun wordsThatCannotMoveStayWhereTheyAre() {
        assertNull(lines("unbreakable a", 13, 2))
        assertNull(lines("one line", 20, 1))
        assertNull("Two long words and a short one cannot share", lines("extraordinary extraordinary a", 13, 3))
    }
}
