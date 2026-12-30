package dev.readonmob.reader.library

import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.notes.passageOf
import dev.readonmob.reader.text.TextChapter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BookPageModelJvmTest {
    private fun note(id: String, word: Int) = NoteEntity(id, "b", word, word + 3, "words", "thought", 1L, 1L)

    private fun mark(id: String, word: Int, noteId: String? = null, original: String = id) =
        HighlightEntity(id, original, "b", word, word + 3, 0, 0, 0, 0, 0, 9, "honey", noteId, 1L, 1L)

    private fun chapter(index: Int, title: String?, start: Int, count: Int) = TextChapter(index, title, start, count, "section-$index.json")

    @Test
    fun aMarkAndItsNoteCountOnceInReadingOrder() {
        val marks = BookPageModel.marks(listOf(note("n1", 50), note("n2", 5)), listOf(mark("h1", 50, "n1"), mark("h2", 20)))
        assertEquals(listOf("n2", "h2", "h1"), marks.map { it.id })
        assertEquals("n1", marks.last().note?.id)
    }

    @Test
    fun aSplitMarkCountsOnceAndASharedNoteStandsWithTheFirstMark() {
        val split = BookPageModel.marks(emptyList(), listOf(mark("h2", 30, original = "o"), mark("h1", 10, original = "o")))
        assertEquals(listOf("h1"), split.map { it.id })
        val shared = BookPageModel.marks(listOf(note("n", 10)), listOf(mark("h2", 40, "n"), mark("h1", 10, "n")))
        assertEquals(listOf("h1" to "n", "h2" to null), shared.map { it.id to it.note?.id })
    }

    @Test
    fun aSplitMarkKeepsAllItsParts() {
        val highlights = listOf(mark("p3", 50, original = "o"), mark("other", 20), mark("p1", 10, original = "o"), mark("p2", 30, original = "o"))
        val marks = BookPageModel.marks(emptyList(), highlights)
        assertEquals(listOf("p1", "other"), marks.map { it.id })
        assertEquals(listOf("p1", "p2", "p3"), marks.first().parts.map { it.id })
    }

    @Test
    fun thePartsOfASplitMarkAreReadTogether() = runBlocking {
        val parts = listOf(mark("p1", 10, original = "o"), mark("p2", 30, original = "o"))
        val book = mapOf("p1" to "first ", "p2" to "second")
        assertEquals("first … second", passageOf(parts) { book[it.id] })
        assertEquals("", passageOf(parts) { book[it.id].takeIf { words -> words == "first " } })
    }

    @Test
    fun aMarkWhoseNoteWasDeletedStays() {
        assertEquals(listOf("h1"), BookPageModel.marks(emptyList(), listOf(mark("h1", 10, "gone"))).map { it.id })
    }

    @Test
    fun tabsStandWhereTheWordsAre() {
        assertEquals(listOf(0f, 0.5f, 1f), BookPageModel.tabs(listOf(mark("c", 400), mark("b", 100), mark("a", 0)), 200).map { it.place })
        assertEquals(emptyList<PaperTab>(), BookPageModel.tabs(listOf(mark("a", 0)), 0))
    }

    @Test
    fun placeSkipsPagesWithoutTheBooksOwnText() {
        val chapters = listOf(
            chapter(0, "Contents", 0, 100), chapter(1, "I", 100, 1_000), chapter(2, "II", 1_100, 1_000), chapter(3, "Index", 2_100, 5_000),
        )
        assertEquals(BookPlace(2, 2, 5), BookPageModel.place(chapters, 1_100, 200.0))
        assertEquals(BookPlace(1, 2, 10), BookPageModel.place(chapters, 0, 200.0))
        assertEquals(BookPlace(2, 2, 1), BookPageModel.place(chapters, 6_000, 200.0))
    }

    @Test
    fun placeIsMissingWithoutTextAndKeepsABookOfOnlySuchPages() {
        assertNull(BookPageModel.place(emptyList(), 0, 200.0))
        assertEquals(BookPlace(1, 1, 1), BookPageModel.place(listOf(chapter(0, "Contents", 0, 100)), 0, 200.0))
    }

    @Test
    fun aNoteInIdeasWithoutAHighlightTakesIdeasColor() {
        val ideas = BookCategory("ideas", "Ideas", HighlightMarker.HONEY)
        val slip = BookMark("n1", 10, null, note("n1", 10).copy(categoryId = ideas.id))
        assertEquals(HighlightMarker.HONEY, BookPageModel.markColor(slip, listOf(ideas)))
    }

    @Test
    fun aNoteWithoutACategoryHasNoColorOnTheBookPage() {
        val ideas = BookCategory("ideas", "Ideas", HighlightMarker.HONEY)
        val slip = BookMark("n1", 10, null, note("n1", 10))
        assertNull(BookPageModel.markColor(slip, listOf(ideas)))
    }

    @Test
    fun aNoteWithAHighlightKeepsTheHighlightsColorOnTheBookPage() {
        val ideas = BookCategory("ideas", "Ideas", HighlightMarker.HONEY)
        val highlight = mark("h1", 10, "n1").copy(markerId = HighlightMarker.SKY.id)
        val slip = BookMark("h1", 10, highlight, note("n1", 10).copy(categoryId = ideas.id))
        assertEquals(HighlightMarker.SKY, BookPageModel.markColor(slip, listOf(ideas)))

        val unknown = highlight.copy(markerId = "neon")
        assertNull(BookPageModel.markColor(slip.copy(highlight = unknown), listOf(ideas)))
    }

    @Test
    fun notesInTwoBooksWithTheSameCategoryIdTakeTheirOwnBookColor() {
        val firstBook = listOf(BookCategory("shared", "Ideas", HighlightMarker.HONEY))
        val secondBook = listOf(BookCategory("shared", "Style", HighlightMarker.ROSE))
        val firstSlip = BookMark("n1", 10, null, note("n1", 10).copy(bookId = "a", categoryId = "shared"))
        val secondSlip = BookMark("n2", 10, null, note("n2", 10).copy(bookId = "b", categoryId = "shared"))
        assertEquals(HighlightMarker.HONEY, BookPageModel.markColor(firstSlip, firstBook))
        assertEquals(HighlightMarker.ROSE, BookPageModel.markColor(secondSlip, secondBook))
    }
}
