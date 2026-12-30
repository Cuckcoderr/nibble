package dev.readonmob.reader.notes

import dev.readonmob.reader.NotesFilterMode
import dev.readonmob.reader.NotesFilterState
import dev.readonmob.reader.data.BookCategories
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.WritingDraftKind
import dev.readonmob.reader.data.WritingDraftPayload
import dev.readonmob.reader.data.WritingDraftRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class NotesListModelJvmTest {
    private val ideas = BookCategory("ideas", "Ideas", HighlightMarker.HONEY)
    private val people = BookCategory("people", "People", HighlightMarker.SKY)
    private val sea = BookCategory("sea", "The sea", HighlightMarker.SKY)
    private val categories = BookCategories(mapOf("b" to listOf(ideas, sea)), usual = listOf(ideas, people))

    private fun book(id: String) = BookEntity(id, "Book $id", null, 1_000, 1)

    private fun note(
        id: String, made: Long, book: String = "a", category: String? = null, starred: Boolean = false, quote: Boolean = false,
        paper: String? = null, edited: Long = made, word: Int = 10,
    ) = NoteEntity(id, book, word, word + 4, "passage $id", "words $id", made, edited, category, starred, quote, paper)

    private fun mark(
        id: String, made: Long, color: String = "sky", book: String = "a", note: String? = null, whole: String = id, word: Int = 10,
        category: String? = null,
    ) = HighlightEntity(id, whole, book, word, word + 4, 0, 0, 0, 0, 0, 9, color, note, made, made, category)

    private fun list(notes: List<NoteEntity> = emptyList(), marks: List<HighlightEntity> = emptyList(), pages: Map<String, Int> = emptyMap()) =
        NotesListModel.build(listOf(book("a"), book("b"), book("c")), notes, marks, categories, pages)

    private fun NotesList.keys(filter: NotesFilterState = NotesFilterState()) =
        shown(filter).associate { group -> group.book.id to group.slips.map { it.key } }

    @Test
    fun booksAndSlipsRunFromNewestToOldestByTheDayTheyWereMade() {
        val list = list(
            notes = listOf(note("old", 1, edited = 99), note("new", 5), note("newest", 9, book = "b")),
            marks = listOf(mark("m", 3)),
        )
        assertEquals(mapOf("b" to listOf("note:newest"), "a" to listOf("note:new", "mark:m", "note:old")), list.keys())
        assertEquals("The order of the books", listOf("b", "a"), list.books.map { it.book.id })
    }

    @Test
    fun addFromNotesRunsOverAllBooksFromNewestToOldest() {
        val list = list(
            notes = listOf(note("old", 1, edited = 99), note("new", 5), note("newest", 9, book = "b"), note("first", 0, book = "b")),
            marks = listOf(mark("m", 3)),
        )
        assertEquals(listOf("note:newest", "note:new", "mark:m", "note:old", "note:first"), list.newestFirst().map { it.first.key })
        assertEquals(listOf("note:newest", "note:first"), list.newestFirst("b").map { it.first.key })
        assertEquals(emptyList<String>(), list.newestFirst("c").map { it.first.key })
    }

    @Test
    fun aNoteAndItsHighlightAreOneSlip() {
        val item = list(listOf(note("n", 5)), listOf(mark("m", 4, note = "n")), mapOf("n" to 2)).books.single().slips.single()
        assertEquals("note:n", item.key)
        assertEquals(listOf("m"), item.parts.map { it.id })
        assertEquals(people, item.category)
        assertEquals(2, item.journalPages)
    }

    @Test
    fun partsOfOneColorAreOneSlipAndAPartOfAnotherColorHasItsOwn() {
        val parts = listOf(mark("1", 1, whole = "m", word = 1), mark("2", 1, "honey", whole = "m", word = 5), mark("3", 1, whole = "m", word = 9))
        val slips = list(marks = parts).books.single().slips
        assertEquals(setOf(listOf("1", "3"), listOf("2")), slips.map { slip -> slip.parts.map { it.id } }.toSet())
        assertEquals(mapOf("mark:1" to HighlightMarker.SKY, "mark:2" to HighlightMarker.HONEY), slips.associate { it.key to it.color })

        val noted = list(listOf(note("n", 5)), parts.map { it.copy(noteId = "n") }).books.single().slips
        assertEquals("The note stands once, on the first part", listOf("note:n", "mark:2"), noted.map { it.key })
        val named = list(listOf(note("n", 5, category = "ideas")), parts.map { it.copy(noteId = "n") }).books.single().slips
        assertEquals("One category gives one slip", listOf(listOf("1", "2", "3")), named.map { slip -> slip.parts.map { it.id } })
    }

    @Test
    fun aNoteLinkedToOnePartCoversTheWholeHighlight() {
        val parts = listOf(mark("1", 1, whole = "m", word = 1, note = "n"), mark("2", 1, whole = "m", word = 5))
        val item = list(listOf(note("n", 5)), parts).books.single().slips.single()
        assertEquals("note:n" to listOf("1", "2"), item.key to item.parts.map { it.id })
    }

    @Test
    fun aSlipTakesItsColorAndNameByTheRulesOfTheSpec() {
        fun look(note: NoteEntity?, mark: HighlightEntity?) =
            list(listOfNotNull(note), listOfNotNull(mark)).books.single().slips.first().let { it.color to it.category?.name }
        assertEquals(HighlightMarker.HONEY to "Ideas", look(note("n", 1, category = "ideas", paper = "mint"), mark("m", 1, note = "n")))
        assertEquals(HighlightMarker.SKY to "People", look(note("n", 1), mark("m", 1, note = "n")))
        assertEquals(HighlightMarker.SKY to "The sea", look(null, mark("m", 1, book = "b")))
        assertEquals(HighlightMarker.HONEY to "Ideas", look(null, mark("m", 1, "honey", category = "ideas")))
        assertEquals("No category has this color", HighlightMarker.TEAL to null, look(null, mark("m", 1, "teal")))
        assertEquals("An unknown color is Stone", HighlightMarker.STONE to null, look(null, mark("m", 1, "neon")))
        val papers = mapOf(
            "butter" to HighlightMarker.HONEY, "mint" to HighlightMarker.SAGE, "powder" to HighlightMarker.SKY, "blush" to HighlightMarker.ROSE,
            "lavender" to HighlightMarker.LILAC, "plain" to HighlightMarker.STONE, null to HighlightMarker.HONEY, "category" to HighlightMarker.HONEY,
        )
        papers.forEach { (paper, color) -> assertEquals("$paper", color to null, look(note("n", 1, paper = paper), null)) }
    }

    @Test
    fun eachTabAndFilterShowsItsSlipsAndCountsThem() {
        val list = list(
            notes = listOf(note("star", 9, starred = true), note("quote", 8, quote = true, category = "ideas"), note("b", 7, book = "b", category = "sea")),
            marks = listOf(mark("alone", 6), mark("noted", 5, note = "b", book = "b")),
        )
        val all = NotesFilterState()
        assertEquals(4, list.count(all))
        assertEquals(mapOf("a" to listOf("note:star")), list.keys(all.copy(mode = NotesFilterMode.STARRED)))
        assertEquals("A note with words is no highlight", mapOf("a" to listOf("mark:alone")), list.keys(all.copy(mode = NotesFilterMode.HIGHLIGHTS)))
        assertEquals(mapOf("a" to listOf("note:quote")), list.keys(all.copy(quotesOnly = true)))
        assertEquals(1, list.count(all.copy(selectedBookId = "a", selectedCategoryId = "people")))
        assertEquals(0, list.count(all.copy(selectedBookId = "a", selectedCategoryId = "ideas", mode = NotesFilterMode.STARRED)))
        assertEquals("A note without a name is in no category", 3, list.count(all.copy(selectedBookId = "a")))
        assertSame("A book that shows everything is not copied", list.books.first(), list.shown(all).first())
    }

    @Test
    fun aNoteWithoutWordsIsAHighlightAndItsMarkStillFindsIt() {
        val starred = note("s", 5, starred = true).copy(body = " ")
        val list = list(listOf(starred), listOf(mark("m", 4, note = "s")))
        val item = list.books.single().slips.single()
        assertEquals(true, item.isHighlight)
        assertEquals(item, list.find("mark:m"))
        assertEquals(mapOf("a" to listOf("note:s")), list.keys(NotesFilterState(NotesFilterMode.HIGHLIGHTS)))
    }

    @Test
    fun aDraftStandsOnItsNoteOrItsHighlightOrAlone() {
        fun draft(id: String, target: String? = null, marks: List<String> = emptyList()) = WritingDraftRecord(
            id, WritingDraftKind.NOTE, target, 50, null, WritingDraftPayload.NoteDraft("a", 30, 34, "chosen words", "half a thought", "ideas", false, false, null, marks),
        )
        val drafts = listOf(draft("d1", target = "n"), draft("d2", marks = listOf("m")), draft("d3"), draft("d4", target = "gone"))
        val slips = NotesListModel.build(listOf(book("a")), listOf(note("n", 5)), listOf(mark("m", 4)), categories, drafts = drafts).books.single().slips
        assertEquals(mapOf("draft:d3" to "d3", "note:n" to "d1", "mark:m" to "d2"), slips.associate { it.key to it.draft?.id })
        val alone = slips.first { it.key == "draft:d3" }
        assertEquals(listOf(true, false, "half a thought", ideas), listOf(alone.isOnlyDraft, slips.first { it.key == "note:n" }.isOnlyDraft, alone.note?.body, alone.category))
    }

    @Test
    fun aDraftWhoseHighlightWasRemovedReopensByIdWithoutSavingTheDeadLink() {
        val payload = WritingDraftPayload.NoteDraft("a", 30, 34, "chosen words", "my thought", "ideas", false, false, null, listOf("gone"))
        val draft = WritingDraftRecord("d", WritingDraftKind.NOTE, null, 50, null, payload)
        val drafts = listOf(draft.copy(id = "other", payload = payload.copy(linkedHighlightIds = emptyList())), draft)
        val slips = NotesListModel.build(listOf(book("a")), emptyList(), emptyList(), categories, drafts = drafts).books.single().slips
        val request = slips.single { it.key == "draft:d" }.editRequest("chosen words")
        val restored = checkNotNull(ReaderNoteRequestCodec.decode(ReaderNoteRequestCodec.encode(request)))
        val recovered = findMatchingRecoverableNoteDraft(drafts, restored)
        val save = NoteEditorSessionState.fromNew(restored, recovered).applyRecoverableDraft().toNoteSaveRequest("new", 60)
        assertEquals("d", save.draftIdToClear)
        assertEquals("my thought", save.body)
        assertEquals(emptyList<String>(), save.linkedHighlightIds)
    }

    @Test
    fun rowsKnowWhereTheirBookStartsAndEnds() {
        val rows = list(listOf(note("1", 9), note("2", 8), note("3", 7, book = "b"))).shown(NotesFilterState()).rows()
        assertEquals(listOf(true to false, false to true, true to true), rows.map { it.first to it.last })
        assertEquals(listOf(0, 0, 1), rows.map { it.bookIndex })
    }

    @Test
    fun aHighlightWhoseNoteIsGoneStandsAlone() {
        val item = list(marks = listOf(mark("m", 1, note = "gone"))).books.single().slips.single()
        assertNull(item.note)
        assertEquals("mark:m", item.key)
    }
}
