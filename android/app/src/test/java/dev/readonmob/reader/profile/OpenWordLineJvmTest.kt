package dev.readonmob.reader.profile

import dev.readonmob.reader.data.BookName
import dev.readonmob.reader.data.VocabularyEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenWordLineJvmTest {
    private val record = VocabularyEntity(
        id = "1", word = "lantern", language = "en", pronunciation = null, definition = "A light.",
        bookId = null, startWord = null, createdAtMillis = 1L,
    )
    private val word = SavedWord("lantern", "lantern", english = true, records = listOf(record))

    @Test
    fun aWordFromSearchThatWasMetInABookShowsTheTitleOfThatBook() {
        val book = BookName("book", "Invented", "Nobody", 5000)

        assertEquals("Invented", openWordLine(word, book, settled = true))
    }

    @Test
    fun aWordFromSearchSaysSoOnlyOnceNoBookCanTurnUp() {
        assertEquals("", openWordLine(word, null, settled = false))
        assertNull(openWordLine(word, null, settled = true))
    }
}
