package dev.readonmob.reader.data

import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.text.ExactTextSelection
import dev.readonmob.reader.text.SourceWordSpan
import dev.readonmob.reader.text.TextSourcePosition
import dev.readonmob.reader.text.TextSourceRange
import dev.readonmob.reader.text.WordRange
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BookCategoryStoreJvmTest {
    private lateinit var db: ReaderDatabase
    private lateinit var store: BookCategoryStore
    private lateinit var notes: AnnotationStore
    private lateinit var marks: HighlightMutationStore
    private val bookA = "a".repeat(64)
    private val bookB = "b".repeat(64)
    private var clock = 1_000L
    private var ids = 700
    private val source = ImmutableBookSource(
        5,
        listOf(
            ImmutableSourceBlock(
                0, 0, "alpha beta gamma delta epsilon",
                listOf(SourceWordSpan(0, 0, 5), SourceWordSpan(1, 6, 10), SourceWordSpan(2, 11, 16), SourceWordSpan(3, 17, 22), SourceWordSpan(4, 23, 30)),
            ),
        ),
    )
    private val whole = selection(0, 30, 0, 5)
    private val gamma = selection(11, 16, 2, 3)

    private fun selection(from: Int, to: Int, firstWord: Int, endWord: Int) = ExactTextSelection(
        "alpha beta gamma delta epsilon".substring(from, to),
        TextSourceRange(TextSourcePosition(0, 0, from), TextSourcePosition(0, 0, to), WordRange(firstWord, endWord)),
    )

    @Before
    fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), ReaderDatabase::class.java).allowMainThreadQueries().build()
        store = BookCategoryStore(db, now = { clock }, newId = { uuid(ids++) })
        notes = AnnotationStore(db)
        marks = HighlightMutationStore(db)
        for (id in listOf(bookA, bookB)) db.readerDao().addBook(BookEntity(id, "Book", null, 5, 1L))
    }

    @After
    fun tearDown() = db.close()

    private suspend fun rows(book: String) = db.bookCategoryDao().forBook(book)
    private suspend fun idOf(name: String, book: String = bookA) = store.forBook(book).single { it.name == name }.id
    private suspend fun plan(selection: ExactTextSelection, marker: String, categoryId: String? = null) =
        (marks.planHighlight(bookA, selection, marker, source, 500L, categoryId) as HighlightPlanResult.Ready).plan
    private fun request(number: Int, category: String? = null, book: String = bookA, body: String = "Note $number") =
        NoteSaveRequest(uuid(number), book, 0, 1, null, body, categoryId = category, nowMillis = number.toLong())
    private fun note(number: Int, category: String?, paper: String? = null, book: String = bookA) =
        NoteEntity(uuid(number), book, 0, 1, null, "Note $number", number.toLong(), number.toLong(), category, paperTone = paper)

    @Test
    fun anUnmarkedBookShowsTheUsualNamesAndStoresNothing() = runBlocking {
        val names = listOf("Ideas", "Habits", "People", "Style", "Funny")
        assertEquals(names, store.forBook(bookA).map { it.name })
        assertEquals(names, store.observe(bookA).first().map { it.name })
        assertNull(store.lastUsed(bookA))
        assertTrue(rows(bookA).isEmpty())
        assertTrue(CategoryChange.Done(store.forBook(bookA).first()) == store.renameUsual(CategoryRules.starting.first().id, "Ideas"))
        assertTrue(store.renameUsual(CategoryRules.starting.first().id, "Thoughts") is CategoryChange.Done)
        assertEquals("Thoughts", store.forBook(bookA).first().name)
        assertEquals("Thoughts", store.observeUsual().first().first().name)
        assertEquals(CategoryChange.Missing, store.renameUsual(uuid(1), "Other"))
        assertEquals(CategoryChange.NameTaken, store.renameUsual(CategoryRules.starting.first().id, "habits"))
    }

    @Test
    fun theFirstMarkOrNoteGivesTheBookItsOwnNamesAndLaterUsualNamesLeaveItAlone() = runBlocking {
        marks.commitHighlightPlan(plan(gamma, "honey"))
        notes.saveNote(request(10, book = bookB))
        store.renameUsual(CategoryRules.starting.first().id, "Thoughts")
        for (book in listOf(bookA, bookB)) {
            assertEquals(5, rows(book).size)
            assertEquals("Ideas", store.forBook(book).first().name)
        }
        assertEquals(setOf(bookA, bookB).map { "Ideas" }, listOf(bookA, bookB).map { store.observeAll().first().forBook(it).first().name })
        assertEquals("Ideas", store.lastUsed(bookA)?.name)
        assertNull(store.lastUsed(bookB))
    }

    @Test
    fun recoloringAndRemovingAMarkKeepTheirRules() = runBlocking {
        val habits = idOf("Habits")
        val old = highlight(1, bookA, "honey")
        db.highlightDao().upsert(old)
        val changed = marks.recolorHighlight(old.id, "sage", 900L, habits) as HighlightCommitResult.Applied
        assertEquals(habits, db.highlightDao().byId(old.id)?.categoryId)
        assertEquals(5, rows(bookA).size)
        assertEquals(changed.highlights.single(), db.highlightDao().byId(old.id))
        assertEquals(HighlightUndoResult.Restored, marks.undoHighlightMutation(changed.undoToken))
        assertEquals(old, db.highlightDao().byId(old.id))
        // A category and a color must agree. A plain color forgets the category of another color.
        assertTrue(marks.recolorHighlight(old.id, "honey", 900L, habits) is HighlightCommitResult.Invalid)
        assertTrue(marks.planHighlight(bookA, gamma, "honey", source, 1L, habits) is HighlightPlanResult.Invalid)
        assertTrue(marks.planHighlight(bookA, gamma, "honey", source, 1L, uuid(99)) is HighlightPlanResult.Invalid)
        marks.recolorHighlight(old.id, "sage", 900L, habits)
        marks.recolorHighlight(old.id, "sky", 901L)
        assertNull(db.highlightDao().byId(old.id)?.categoryId)
    }

    @Test
    fun twoCategoriesOfOneColorStayApartWhenAMarkIsSplit() = runBlocking {
        val ideas = idOf("Ideas")
        db.bookCategoryDao().insertIgnore(CategoryRules.rowsFor(bookA, listOf(NoteCategoryEntity(uuid(1), "Quotes", 0xFFC28E2C, 1)), CategoryRules.starting))
        db.bookCategoryDao().insertIgnore(listOf(BookCategoryEntity(bookA, ideas, "Ideas", "honey", 9, 1, 1)))
        marks.commitHighlightPlan(plan(whole, "honey", uuid(1)))
        val overlap = plan(gamma, "honey", ideas)
        assertTrue(overlap.requiresConfirmation)
        marks.commitHighlightPlan(overlap, confirmedOverlapReplacement = true)
        assertEquals(listOf(uuid(1), ideas, uuid(1)), db.highlightDao().forBook(bookA).map { it.categoryId })
        // The same words in the same color but another category is a change, not a repeat.
        assertTrue(marks.planHighlight(bookA, gamma, "honey", source, 1L, uuid(1)) is HighlightPlanResult.Ready)
        assertTrue(marks.planHighlight(bookA, gamma, "honey", source, 1L, ideas) is HighlightPlanResult.NoChange)
        assertTrue(marks.planHighlight(bookA, gamma, "honey", source, 1L) is HighlightPlanResult.NoChange)
    }

    @Test
    fun addingFollowsTheColorOrderAndNamesAreChecked() = runBlocking {
        assertEquals(CategoryChange.NameEmpty, store.add(bookA, "  "))
        assertEquals(CategoryChange.NameTooLong, store.add(bookA, "a".repeat(25)))
        assertEquals(CategoryChange.NameTaken, store.add(bookA, " ideas "))
        assertEquals(CategoryChange.Missing, store.add("f".repeat(64), "Nowhere"))
        assertTrue(rows(bookA).isEmpty())
        val added = listOf("Six", "Seven", "a".repeat(24)).map { (store.add(bookA, " $it ") as CategoryChange.Done).category }
        assertEquals(listOf(HighlightMarker.TEAL, HighlightMarker.PEACH, HighlightMarker.STONE), added.map { it.color })
        assertEquals("Six", added.first().name)
        assertEquals(added, store.forBook(bookA).takeLast(3))
        assertEquals(CategoryChange.NoColorLeft, store.add(bookA, "Nine"))
        store.delete(bookA, idOf("People"), null)
        assertEquals(HighlightMarker.SKY, (store.add(bookA, "New people") as CategoryChange.Done).category.color)
        assertEquals("New people", store.forBook(bookA).last().name)
    }

    @Test
    fun renamingInOneBookLeavesTheSameCategoryInAnotherBookAlone() = runBlocking {
        val shared = NoteCategoryEntity(uuid(1), "A long old name that passes the limit", 0xFFC28E2C, 1)
        for (book in listOf(bookA, bookB)) db.bookCategoryDao().insertIgnore(CategoryRules.rowsFor(book, listOf(shared), CategoryRules.starting))
        assertEquals("Quotes", (store.rename(bookA, shared.id, "Quotes") as CategoryChange.Done).category.name)
        assertEquals(shared.name, store.forBook(bookB).first { it.id == shared.id }.name)
        assertEquals(1_000L, rows(bookA).first { it.id == shared.id }.updatedAtMillis)
        // Leaving a long old name as it is changes nothing.
        assertTrue(store.rename(bookB, shared.id, shared.name) is CategoryChange.Done)
        assertEquals(1L, rows(bookB).first { it.id == shared.id }.updatedAtMillis)
        assertTrue(store.rename(bookA, shared.id, "quotes") is CategoryChange.Done)
        assertEquals(CategoryChange.NameTaken, store.rename(bookA, shared.id, "Habits"))
        assertEquals(CategoryChange.Missing, store.rename(bookA, uuid(9), "Gone"))
    }

    @Test
    fun deletingMovesEveryMarkAndUndoReturnsEveryField() = runBlocking {
        val ideas = idOf("Ideas"); val people = idOf("People")
        notes.saveNote(request(5, people)) // Gives the book its own names.
        val byId = note(10, ideas, "blush"); val byColor = note(11, null, "mint"); val other = note(12, people, "powder"); val paperOnly = note(13, null, "butter")
        for (n in listOf(byId, byColor, other, paperOnly)) db.readerDao().addNote(n)
        db.highlightDao().upsertAll(
            listOf(
                highlight(20, bookA, "rose", byId.id, 0), highlight(21, bookA, "honey", byColor.id, 1), highlight(22, bookA, "honey", null, 2),
                highlight(23, bookA, "honey", other.id, 3), highlight(24, bookA, "neon", null, 4),
            ),
        )
        val tables = listOf("notes", "highlights", "book_categories")
        val before = tables.map(db::rows)
        assertNull(store.delete(bookA, ideas, null))
        assertNull(store.delete(bookA, ideas, ideas))
        assertNull(store.delete(bookA, ideas, uuid(99)))
        assertEquals(before, tables.map(db::rows))

        val deleted = requireNotNull(store.delete(bookA, ideas, people))
        assertFalse(store.forBook(bookA).any { it.id == ideas })
        for (n in listOf(byId, byColor)) {
            val moved = requireNotNull(db.readerDao().note(n.id))
            assertEquals(n.copy(categoryId = people, paperTone = "category", updatedAtMillis = 1_000L), moved)
        }
        for (h in listOf(20, 21, 22)) {
            val moved = requireNotNull(db.highlightDao().byId(uuid(h)))
            assertEquals(Triple(people, "sky", 1_000L), Triple(moved.categoryId, moved.markerId, moved.updatedAtMillis))
        }
        assertEquals(other, db.readerDao().note(other.id))
        assertEquals(paperOnly, db.readerDao().note(paperOnly.id))
        assertTrue(store.undoDelete(deleted))
        assertEquals(before, tables.map(db::rows))
        assertFalse(store.undoDelete(deleted))

        // An edit after the delete is never overwritten by Undo.
        val again = requireNotNull(store.delete(bookA, ideas, people))
        db.readerDao().toggleNoteStar(byId.id, 2_000L)
        val edited = tables.map(db::rows)
        assertFalse(store.undoDelete(again))
        assertEquals(edited, tables.map(db::rows))
    }

    @Test
    fun undoIsRefusedWhenTheNameColorOrPlaceWasTakenSince() = runBlocking {
        val habits = idOf("Habits")
        var deleted = requireNotNull(store.delete(bookA, idOf("Ideas"), null))
        val themes = (store.add(bookA, "Themes") as CategoryChange.Done).category // Takes the free color.
        assertFalse(store.undoDelete(deleted))
        assertEquals(5, rows(bookA).size)

        deleted = requireNotNull(store.delete(bookA, themes.id, null))
        store.rename(bookA, habits, "themes")
        assertFalse(store.undoDelete(deleted))
        assertEquals(4, rows(bookA).size)

        for (name in listOf("Five", "Six", "Seven", "Eight")) store.add(bookA, name)
        deleted = requireNotNull(store.delete(bookA, habits, null))
        store.add(bookA, "Nine")
        assertFalse(store.undoDelete(deleted))
        assertEquals(8, rows(bookA).size)
    }

    @Test
    fun undoStillWorksWhenAnOlderBookSharedTheColorBefore() = runBlocking {
        val ideas = idOf("Ideas")
        db.bookCategoryDao().insertIgnore(CategoryRules.rowsFor(bookA, listOf(NoteCategoryEntity(uuid(1), "Quotes", 0xFFC28E2C, 1)), CategoryRules.starting))
        db.bookCategoryDao().insertIgnore(listOf(BookCategoryEntity(bookA, ideas, "Ideas", "honey", 9, 1, 1)))
        val before = rows(bookA)
        assertTrue(store.undoDelete(requireNotNull(store.delete(bookA, ideas, null))))
        assertEquals(before, rows(bookA))
    }

    @Test
    fun theLastCategoryStays() = runBlocking {
        val all = store.forBook(bookA)
        for (category in all.dropLast(1)) assertNotNull(store.delete(bookA, category.id, null))
        assertNull(store.delete(bookA, all.last().id, null))
        assertEquals(listOf(all.last()), store.forBook(bookA))
    }

    @Test
    fun movingANoteAndItsMarksChangesThemTogetherAndUndoes() = runBlocking {
        val habits = idOf("Habits")
        val n = note(10, null, "blush")
        db.readerDao().addNote(n)
        db.readerDao().addNote(note(11, null, null, bookB))
        db.highlightDao().upsert(highlight(20, bookA, "rose", n.id))
        val before = listOf("notes", "highlights").map(db::rows)
        val moved = requireNotNull(store.move(bookA, n.id, listOf(uuid(20)), habits))
        assertEquals(Triple(habits, "category", 1_000L), db.readerDao().note(n.id)?.let { Triple(it.categoryId, it.paperTone, it.updatedAtMillis) })
        assertEquals(habits to "sage", db.highlightDao().byId(uuid(20))?.let { it.categoryId to it.markerId })
        assertEquals(habits, store.lastUsed(bookA)?.id)
        assertTrue(store.undoMove(moved))
        assertEquals(before, listOf("notes", "highlights").map(db::rows))
        assertNull(store.move(bookA, uuid(11), emptyList(), habits)) // A note in another book.
        assertNull(store.move(bookA, uuid(77), listOf(uuid(78)), habits))
        assertNull(store.move(bookA, n.id, emptyList(), uuid(99)))
        assertEquals(before, listOf("notes", "highlights").map(db::rows))
    }

    /** A wider mark takes the note of the mark below it. The note must follow the new mark's category, and come back with Undo. */
    @Test
    fun aWiderMarkTakesItsNoteToItsOwnCategoryAndUndoBringsBothBack() = runBlocking {
        val (habits, people) = idOf("Habits") to idOf("People")
        notes.saveNoteWithMark(request(10, habits), plan(gamma, "sage", habits))
        val before = listOf("notes", "highlights").map(db::rows)

        val wider = marks.commitHighlightPlan(plan(whole, "sky", people), confirmedOverlapReplacement = true) as HighlightCommitResult.Applied
        val mark = db.highlightDao().forBook(bookA).single()
        assertEquals(uuid(10) to people, mark.noteId to mark.categoryId)
        assertEquals(people, db.readerDao().note(uuid(10))?.categoryId)
        assertEquals(HighlightUndoResult.Restored, marks.undoHighlightMutation(wider.undoToken))
        assertEquals(before, listOf("notes", "highlights").map(db::rows))

        // Undo never writes over a note that the reader changed after the mark.
        val again = marks.commitHighlightPlan(plan(whole, "sky", people), confirmedOverlapReplacement = true) as HighlightCommitResult.Applied
        db.readerDao().toggleNoteStar(uuid(10), 9_000L)
        val changed = listOf("notes", "highlights").map(db::rows)
        assertEquals(HighlightUndoResult.StaleUndo, marks.undoHighlightMutation(again.undoToken))
        assertEquals(changed, listOf("notes", "highlights").map(db::rows))
    }

    /** A second note with a wider mark of its own takes the words. The first note keeps its category. */
    @Test
    fun aNoteThatLosesItsMarkToAnotherNoteKeepsItsCategory() = runBlocking {
        val (habits, people) = idOf("Habits") to idOf("People")
        notes.saveNoteWithMark(request(10, habits), plan(gamma, "sage", habits))
        notes.saveNoteWithMark(request(11, people), plan(whole, "sky", people), confirmedOverlapReplacement = true)
        assertEquals(uuid(11), db.highlightDao().forBook(bookA).single().noteId)
        assertEquals(habits, db.readerDao().note(uuid(10))?.categoryId)
    }

    @Test
    fun aCategoryFromTodaysDialogJoinsTheBookWhenANoteUsesIt() = runBlocking {
        val made = db.readerDao().createNoteCategory("Harbors", 0xFFB85D3B, 5L)
        assertTrue(notes.saveNote(request(10, made.id)) is NoteSaveResult.Saved)
        val row = rows(bookA).single { it.id == made.id }
        assertEquals(Triple("Harbors", "peach", 5), Triple(row.name, row.colorId, row.position))
        store.rename(bookA, made.id, "Ports")
        notes.saveNote(request(11, made.id))
        assertEquals("Ports", store.forBook(bookA).single { it.id == made.id }.name)
        assertEquals(6, rows(bookA).size)
        assertTrue(notes.saveNote(request(12, uuid(99))) is NoteSaveResult.Saved)
        assertEquals(6, rows(bookA).size)
    }

    @Test
    fun aNoteAndItsMarkAreStoredTogetherOrNotAtAll() = runBlocking {
        val habits = idOf("Habits")
        val tables = listOf("notes", "highlights", "book_categories")
        val empty = tables.map(db::rows)
        val fresh = plan(gamma, "sage", habits)

        // The note is refused: no words, a different category, or a book that the plan does not name.
        assertTrue(notes.saveNoteWithMark(request(10, habits, body = " "), fresh) is NoteWithMarkResult.NoteRefused)
        assertTrue(notes.saveNoteWithMark(request(10, null), fresh) is NoteWithMarkResult.NoteRefused)
        assertTrue(notes.saveNoteWithMark(request(10, habits, bookB), fresh) is NoteWithMarkResult.NoteRefused)
        assertTrue(notes.saveNoteWithMark(request(10, habits).copy(expectedBaseRevisionMillis = 4L), fresh) is NoteWithMarkResult.NoteRefused)
        assertEquals(empty, tables.map(db::rows))

        val saved = notes.saveNoteWithMark(request(10, habits), fresh) as NoteWithMarkResult.Saved
        val mark = db.highlightDao().forBook(bookA).single()
        assertEquals(saved.note, db.readerDao().note(uuid(10)))
        assertEquals(listOf(mark), saved.mark.highlights)
        assertEquals(Triple(uuid(10), habits, "sage"), Triple(mark.noteId, mark.categoryId, mark.markerId))
        val one = tables.map(db::rows)

        // The mark is refused: the same plan twice, and words that another mark covers.
        assertEquals(NoteWithMarkResult.MarkRefused(HighlightCommitResult.StalePlan), notes.saveNoteWithMark(request(11, habits), fresh))
        val overlap = plan(whole, "sage", habits)
        val asked = notes.saveNoteWithMark(request(11, habits), overlap) as NoteWithMarkResult.MarkRefused
        assertTrue(asked.reason is HighlightCommitResult.ConfirmationRequired)
        assertEquals(one, tables.map(db::rows))
        assertTrue(notes.saveNoteWithMark(request(11, habits, body = ""), overlap, true) is NoteWithMarkResult.NoteRefused)
        assertEquals(one, tables.map(db::rows))

        // Undo takes the mark back first, then the note.
        val replaced = notes.saveNoteWithMark(request(11, habits), overlap, confirmedOverlapReplacement = true) as NoteWithMarkResult.Saved
        assertEquals(uuid(11), db.highlightDao().forBook(bookA).single().noteId)
        assertEquals(HighlightUndoResult.Restored, marks.undoHighlightMutation(replaced.mark.undoToken))
        assertNotNull(notes.deleteNoteWithUndo(uuid(11)))
        assertEquals(one, tables.map(db::rows))
    }
}
