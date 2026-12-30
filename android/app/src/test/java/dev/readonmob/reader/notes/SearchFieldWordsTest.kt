package dev.readonmob.reader.notes

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchFieldWordsTest {
    private val searched = mutableListOf<String>()
    private val words = SearchFieldWords("")

    @Test
    fun aLateQueryDoesNotUndoNewerLetters() {
        val typed = listOf("y", "ye", "y", "ye", "yea")
        typed.forEach(::type)
        listOf("y", "ye", "yea").forEach {
            words.hear(it)
            assertEquals("yea", words.field.text.toString())
        }
        assertEquals(typed, searched)
    }

    @Test
    fun aQueryFromElsewhereReplacesTheWordsAndIsNotSentBack() {
        type("years")
        words.hear("years")
        words.hear("lantern")
        words.send(words.field.text.toString()) { searched += it }
        assertEquals("lantern", words.field.text.toString())
        assertEquals(TextRange(7), words.field.selection)
        assertEquals(listOf("years"), searched)
    }

    private fun type(text: String) {
        words.field.setTextAndPlaceCursorAtEnd(text)
        words.send(text) { searched += it }
    }
}
