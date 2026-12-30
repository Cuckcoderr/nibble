package dev.readonmob.reader.notes

import dev.readonmob.reader.data.BookCategories
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.NoteEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class JournalNoteColorJvmTest {
    private val ideas = BookCategory("ideas", "Ideas", HighlightMarker.HONEY)
    private val usual = BookCategories(emptyMap(), listOf(ideas))

    private fun note(id: String, bookId: String = "a", categoryId: String? = null, paperTone: String? = null) =
        NoteEntity(id, bookId, 10, 14, "passage", "body", 1L, 1L, categoryId = categoryId, paperTone = paperTone)

    private fun mark(
        id: String,
        bookId: String = "a",
        word: Int = 10,
        markerId: String = HighlightMarker.SKY.id,
        noteId: String? = null,
        original: String = id,
        categoryId: String? = null,
    ) = HighlightEntity(id, original, bookId, word, word + 4, 0, 0, 0, 0, 0, 9, markerId, noteId, 1L, 1L, categoryId)

    @Test
    fun aNoteInIdeasWithoutAHighlightTakesIdeasColorInJournalPicker() {
        val colors = noteMarkerColors(listOf(note("n1", categoryId = ideas.id)), emptyList(), usual)
        assertEquals(HighlightMarker.HONEY, colors["n1"])
    }

    @Test
    fun aNoteWithoutACategoryStaysSkyInJournalPicker() {
        val colors = noteMarkerColors(
            listOf(note("plain"), note("mint", paperTone = "mint")),
            emptyList(),
            usual,
        )
        assertEquals(HighlightMarker.SKY, colors["plain"])
        assertEquals(HighlightMarker.SKY, colors["mint"])
    }

    @Test
    fun aNoteWithoutACategoryHasTheSameColorOnAJournalPageAsInNotes() {
        val notes = listOf(note("plain"), note("mint", paperTone = "mint"))
        val books = listOf(BookEntity("a", "Book a", null, wordCount = 100, importedAtMillis = 1L))
        val inNotes = NotesListModel.build(books, notes, emptyList(), usual).books.single().slips.associate { it.note!!.id to it.color }
        assertEquals(inNotes, noteMarkerColors(notes, emptyList(), usual) { NotesListModel.paperColor(it.paperTone) })
        assertEquals(HighlightMarker.HONEY, inNotes["plain"])
    }

    @Test
    fun aNoteWithAHighlightUsesTheNotesColorRuleInJournalPicker() {
        val notes = listOf(
            note("categorized", categoryId = ideas.id),
            note("teal"),
            note("unknown"),
            note("split"),
        )
        val marks = listOf(
            mark("h1", markerId = HighlightMarker.SKY.id, noteId = "categorized"),
            mark("h2", markerId = HighlightMarker.TEAL.id, noteId = "teal"),
            mark("h3", markerId = "neon", noteId = "unknown"),
            mark("s1", word = 20, markerId = HighlightMarker.ROSE.id, original = "split"),
            mark("s2", word = 30, markerId = HighlightMarker.SAGE.id, noteId = "split", original = "split"),
        )
        val colors = noteMarkerColors(notes, marks, usual)
        assertEquals(HighlightMarker.HONEY, colors["categorized"])
        assertEquals(HighlightMarker.TEAL, colors["teal"])
        assertEquals(HighlightMarker.STONE, colors["unknown"])
        assertEquals(HighlightMarker.ROSE, colors["split"])
    }

    @Test
    fun notesInTwoBooksWithTheSameCategoryIdTakeTheirOwnBookColorInJournalPicker() {
        val categories = BookCategories(
            own = mapOf(
                "a" to listOf(BookCategory("shared", "Ideas", HighlightMarker.HONEY)),
                "b" to listOf(BookCategory("shared", "Style", HighlightMarker.ROSE)),
            ),
            usual = emptyList(),
        )
        val colors = noteMarkerColors(
            listOf(note("n1", bookId = "a", categoryId = "shared"), note("n2", bookId = "b", categoryId = "shared")),
            emptyList(),
            categories,
        )
        assertEquals(HighlightMarker.HONEY, colors["n1"])
        assertEquals(HighlightMarker.ROSE, colors["n2"])
    }
}
