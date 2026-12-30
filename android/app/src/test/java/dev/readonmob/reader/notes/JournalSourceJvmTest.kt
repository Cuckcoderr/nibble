package dev.readonmob.reader.notes

import dev.readonmob.reader.data.BookCategories
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.NoteEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalSourceJvmTest {
    private val note = NoteEntity("n", "a", 40, 44, "the words of the note", "my words", 1, 1)
    private fun mark(category: String? = null) = HighlightEntity("m", "m", "a", 10, 14, 0, 0, 0, 0, 0, 9, "rose", null, 1, 1, category)
    private fun entry(noteId: String? = null, bookId: String? = "a", word: Int? = 10) =
        JournalEntryEntity("e", "s", noteId, bookId, word, bookId?.let { "a line" }, "", 0, 1, 1)

    private fun slip(note: NoteEntity?) = SlipItem("k", "a", note, listOf(mark()), HighlightMarker.ROSE, null)

    @Test
    fun aPickedHighlightBringsItsLineAndNoNote() {
        assertEquals(JournalSource(null, "a", 10, "the marked line"), slip(null).asSource("the marked line"))
        assertEquals(JournalSource("n", "a", 40, "the words of the note"), slip(note).asSource(""))
        assertNull("The words cannot be read", slip(null).asSource(" "))
    }

    @Test
    fun onlyAPassageThatIsNoLongerMarkedSaysItsNoteIsGone() {
        val marks = listOf(mark()).byStart()
        assertFalse(entry().lostItsNote(marks))
        assertTrue(entry().lostItsNote(emptyMap()))
        assertTrue("Another place in the book", entry(word = 11).lostItsNote(marks))
        assertFalse("It still has its note", entry(noteId = "n", word = 11).lostItsNote(marks))
        assertFalse("It was never about a book", entry(bookId = null, word = null).lostItsNote(marks))
    }

    @Test
    fun theLineHasTheColorItHasInNotes() {
        val categories = BookCategories(emptyMap(), listOf(BookCategory("ideas", "Ideas", HighlightMarker.HONEY)))
        assertEquals(HighlightMarker.ROSE, mark().colorInNotes(BookCategories(emptyMap(), emptyList())))
        assertEquals(HighlightMarker.HONEY, mark("ideas").colorInNotes(categories))
    }
}
