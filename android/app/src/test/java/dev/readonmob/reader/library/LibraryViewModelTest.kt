package dev.readonmob.reader.library

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.data.ShelfPlacement
import dev.readonmob.reader.data.ShelfPlacementDao
import dev.readonmob.reader.text.CompletionFeedback
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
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

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class LibraryViewModelTest {
    private val databaseName = "library-vm-${UUID.randomUUID()}.db"
    private lateinit var application: Application
    private lateinit var database: ReaderDatabase
    private lateinit var dao: ReaderDao
    private lateinit var placements: ShelfPlacementDao

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        application = context.applicationContext as Application
        database = ReaderDatabase.open(context, databaseName)
        dao = database.readerDao()
        placements = database.shelfPlacementDao()
    }

    @After
    fun tearDown() {
        database.close()
        application.deleteDatabase(databaseName)
    }

    /** The main thread, as for a real tap. From another thread it can fall between two lines that no tap can separate. */
    private suspend fun tap(action: () -> Unit) = withContext(Dispatchers.Main) { action() }

    @Test
    fun aBookWithoutItsFileDoesNotLoadForEver() = runBlocking {
        val book = BookEntity("f".repeat(64), "Book F", null, wordCount = 100, importedAtMillis = 1L)
        dao.addBook(book)
        dao.addRun(ReadingRunEntity(UUID.randomUUID().toString(), book.id, resumeWord = 5, startedAtMillis = 1L))
        val vm = LibraryViewModel.createForTest(application = application, dao = dao, placements = placements)

        tap { vm.toggleExpandedBook(book.id) }

        val place = withTimeout(5_000) { vm.expandedSnippet.filterNotNull().first() }
        assertEquals(book.id, place.bookId)
        assertNull("Read, but nothing found", place.snippet)
    }

    @Test
    fun placesAFinishedBookOnceThenUndoesIt() = runBlocking {
        val books = "abc".map { BookEntity(it.toString().repeat(64), "Book $it", null, wordCount = 100, importedAtMillis = 1L) }
        val runs = books.map { book -> dao.addBook(book); UUID.randomUUID().toString().also { dao.addRun(ReadingRunEntity(it, book.id, startedAtMillis = 1L, finishedAtMillis = 2L)) } }
        assertEquals(3, runs.size)
        val trains = dao.createShelf("Trains").id
        val rain = dao.createShelf("Rain").id
        dao.setBookShelves(books[0].id, setOf(trains))
        dao.setBookShelves(books[1].id, setOf(rain))
        val vm = LibraryViewModel.createForTest(application = application, dao = dao, placements = placements)

        // Two quick taps on different gaps: only the first counts.
        tap { vm.placeBook(books[2].id, PlaceTarget(trains, books[0].id)) }
        tap { vm.placeBook(books[2].id, PlaceTarget(rain, null)) }
        val placed = withTimeout(5_000) { vm.placing.first { it.placed != null } }
        assertEquals(trains, placed.placed?.shelfId)
        assertEquals(setOf(trains), dao.shelfIdsForBook(books[2].id).toSet())
        val landed = vm.awaitReady { it.landed(placed.placed) != null }.landed(placed.placed)
        assertEquals(0, landed?.at)

        tap { vm.undoPlacing() }
        withTimeout(5_000) { vm.placing.first { it.placed == null } }
        assertEquals(emptyList<String>(), dao.shelfIdsForBook(books[2].id))

        // A gap that is gone writes nothing and says so.
        tap { vm.placeBook(books[2].id, PlaceTarget("gone", null)) }
        assertTrue(withTimeout(5_000) { vm.placing.first { it.missed } }.placed == null)
        assertEquals(emptyList<String>(), dao.shelfIdsForBook(books[2].id))
    }

    /** The page to move a book comes back after Android ended the app, and once it asked for a place again. */
    @Test
    fun aMovedBookStaysMovedAfterAndroidEndsTheAppAndUndoStillWorks() = runBlocking {
        val books = "ab".map { BookEntity(it.toString().repeat(64), "Book $it", null, wordCount = 100, importedAtMillis = 1L) }
        books.forEach { dao.addBook(it); dao.addRun(ReadingRunEntity(UUID.randomUUID().toString(), it.id, startedAtMillis = 1L, finishedAtMillis = 2L)) }
        val trains = dao.createShelf("Trains").id
        placements.place(trains, books[0].id, null)
        placements.place(trains, books[1].id, null)
        val saved = SavedStateHandle()
        fun start() = LibraryViewModel.createForTest(application = application, savedState = saved, dao = dao, placements = placements)
        val first = start()
        tap { first.placeBook(books[1].id, PlaceTarget(trains, books[0].id), moving = true) }
        val placed = withTimeout(5_000) { first.placing.first { it.placed != null } }

        val again = start()
        assertEquals(placed, again.placing.value)
        tap { again.undoPlacing() }
        withTimeout(5_000) { again.placing.first { it.placed == null } }
        assertEquals(listOf(books[0].id, books[1].id), dao.shelfBooks(trains).map { it.bookId })
        assertEquals("Nothing is left for the next visit", Placing(), start().placing.value)

        // The page of a finished book does not come back, so it must leave nothing behind.
        tap { again.placeBook(books[1].id, PlaceTarget(trains, books[0].id)) }
        withTimeout(5_000) { again.placing.first { it.placed != null } }
        assertEquals(Placing(), start().placing.value)
    }

    @Test
    fun aBookPlacedJustBeforeBackDoesNotShowPlacedTheNextTime() = runBlocking {
        val book = BookEntity("d".repeat(64), "Book D", null, wordCount = 100, importedAtMillis = 1L)
        dao.addBook(book)
        dao.addRun(ReadingRunEntity(UUID.randomUUID().toString(), book.id, startedAtMillis = 1L, finishedAtMillis = 2L))
        val trains = dao.createShelf("Trains").id
        val vm = LibraryViewModel.createForTest(application = application, dao = dao, placements = placements)

        tap {
            vm.placeBook(book.id, PlaceTarget(trains, null))
            vm.endPlacing()
        }
        assertTrue(withTimeoutOrNull(2_000) { vm.placing.first { it.placed != null || it.missed } } == null)
        assertEquals("The book still stands on the shelf", listOf(trains), dao.shelfIdsForBook(book.id))
    }

    @Test
    fun undoPlacingIgnoresSecondTapAndConcurrentPlaceWhileInFlight() = runBlocking {
        val book = BookEntity("e".repeat(64), "Book E", null, wordCount = 100, importedAtMillis = 1L)
        dao.addBook(book)
        dao.addRun(ReadingRunEntity(UUID.randomUUID().toString(), book.id, startedAtMillis = 1L, finishedAtMillis = 2L))
        val trains = dao.createShelf("Trains").id
        val rain = dao.createShelf("Rain").id
        val undoEntered = CompletableDeferred<Unit>()
        val undoRelease = CompletableDeferred<Unit>()
        val undoCalls = AtomicInteger(0)
        val placeCalls = AtomicInteger(0)
        val slowPlacements = object : ShelfPlacementDao() {
            override suspend fun place(shelfId: String, bookId: String, beforeBookId: String?): ShelfPlacement? {
                placeCalls.incrementAndGet()
                return placements.place(shelfId, bookId, beforeBookId)
            }

            override suspend fun undo(placement: ShelfPlacement) {
                undoCalls.incrementAndGet()
                undoEntered.complete(Unit)
                undoRelease.await()
                placements.undo(placement)
            }

            override suspend fun moveShelf(shelfId: String, beforeShelfId: String?): Boolean =
                placements.moveShelf(shelfId, beforeShelfId)

            override suspend fun countShelf(shelfId: String): Int = 0
            override suspend fun countFinishes(bookId: String): Int = 0
            override suspend fun shelfIds(): List<String> = emptyList()
            override suspend fun bookIds(shelfId: String): List<String> = emptyList()
            override suspend fun setPosition(shelfId: String, bookId: String, position: Int): Int = 0
            override suspend fun setShelfPosition(shelfId: String, position: Int) = Unit
            override suspend fun insert(shelfId: String, bookId: String, position: Int) = Unit
            override suspend fun remove(shelfId: String, bookId: String) = Unit
            override suspend fun finishedPlace(bookId: String): Int? = null
            override suspend fun setFinishedPlace(bookId: String, place: Int?) = Unit
        }
        val vm = LibraryViewModel.createForTest(application = application, dao = dao, placements = slowPlacements)

        tap { vm.placeBook(book.id, PlaceTarget(trains, null)) }
        withTimeout(5_000) { vm.placing.first { it.placed != null } }

        tap { vm.undoPlacing() }
        withTimeout(5_000) { undoEntered.await() }
        tap { vm.undoPlacing() }
        tap { vm.placeBook(book.id, PlaceTarget(rain, null)) }
        undoRelease.complete(Unit)

        withTimeout(5_000) { vm.placing.first { it.placed == null } }
        assertEquals("Only one undo should run while in flight", 1, undoCalls.get())
        assertEquals("No new placement should start while undo is in flight", 1, placeCalls.get())
        assertEquals(emptyList<String>(), dao.shelfIdsForBook(book.id))
    }

    @Test
    fun groupsCurrentlyReadingNamedShelvesAndPreservesShelfPlaceDuringReread() = runBlocking {
        val activeBook = BookEntity("a".repeat(64), "Active Novel", "Author A", wordCount = 100, importedAtMillis = 10)
        val finishedOne = BookEntity("b".repeat(64), "Finished One", "Author B", wordCount = 100, importedAtMillis = 20)
        val finishedTwo = BookEntity("c".repeat(64), "Finished Two", null, wordCount = 100, importedAtMillis = 30)
        dao.addBook(activeBook)
        dao.addBook(finishedOne)
        dao.addBook(finishedTwo)

        val run1 = UUID.randomUUID().toString()
        val run2 = UUID.randomUUID().toString()
        dao.addRun(ReadingRunEntity(run1, finishedOne.id, startedAtMillis = 100, finishedAtMillis = 500))
        dao.addRun(ReadingRunEntity(run2, finishedTwo.id, startedAtMillis = 200, finishedAtMillis = 600))

        val vm = LibraryViewModel.createForTest(application = application, dao = dao, placements = placements, clock = { 1_000L })

        val initial = vm.awaitReady { it.allBooks.size == 3 }
        assertEquals(listOf(activeBook.id), initial.currentlyReading.map { it.book.id })
        assertEquals(listOf(finishedTwo.id, finishedOne.id), initial.unshelvedFinished.map { it.book.id })

        vm.createShelf("Favorites")
        val withShelf = vm.awaitReady { it.shelves.size == 1 }
        val favoritesId = withShelf.shelves.single().shelf.id

        vm.setBookShelves(finishedOne.id, setOf(favoritesId))
        vm.setBookShelves(finishedTwo.id, setOf(favoritesId))
        val shelved = vm.awaitReady { it.shelves.single().books.size == 2 }
        assertEquals(listOf(finishedOne.id, finishedTwo.id), shelved.shelves.single().books.map { it.book.id })
        assertTrue(shelved.unshelvedFinished.isEmpty())

        // Manual reorder inside Favorites moves Finished Two ahead of Finished One.
        vm.moveBookOnShelf(favoritesId, finishedTwo.id, direction = -1)
        val reordered = vm.awaitReady { it.shelves.single().books.first().book.id == finishedTwo.id }
        assertEquals(listOf(finishedTwo.id, finishedOne.id), reordered.shelves.single().books.map { it.book.id })

        // Starting a reread shows Finished One under Currently Reading AND preserves its place on Favorites.
        dao.addRun(ReadingRunEntity(UUID.randomUUID().toString(), finishedOne.id, startedAtMillis = 900))
        val rereading = vm.awaitReady { it.currentlyReading.size == 2 }
        assertEquals(setOf(activeBook.id, finishedOne.id), rereading.currentlyReading.map { it.book.id }.toSet())
        assertEquals(listOf(finishedTwo.id, finishedOne.id), rereading.shelves.single().books.map { it.book.id })
    }

    @Test
    fun bookDetailsRequestsCompletionShowsSavedNotesAndRestoresSelection() = runBlocking {
        val book = BookEntity("d".repeat(64), "Details Book", "Writer", wordCount = 100, importedAtMillis = 10)
        dao.addBook(book)
        val runId = UUID.randomUUID().toString()
        dao.addRun(ReadingRunEntity(runId, book.id, startedAtMillis = 100))
        dao.addWordCredit(runId, startWord = 0, endWordExclusive = 79)
        val note = NoteEntity(
            id = UUID.randomUUID().toString(),
            bookId = book.id,
            startWord = 2,
            endWordExclusive = 6,
            excerpt = "River bends",
            body = "Important foreshadowing",
            createdAtMillis = 200,
            updatedAtMillis = 200,
        )
        dao.addNote(note)

        var now = 5_000L
        val savedState = SavedStateHandle()
        val vm = LibraryViewModel.createForTest(application, savedState, dao, placements, clock = { now })

        vm.openDetails(book.id)
        val details = vm.awaitDetails { it.item.book.id == book.id }
        assertEquals(listOf(note), details.records.notes)
        assertFalse(details.item.isFinished)

        // Below 80% -> playful feedback, remains Reading.
        vm.requestCompletion(book.id)
        val notYet = vm.awaitDetails { it.completionFeedback == CompletionFeedback.NotYet }
        assertFalse(notYet.item.isFinished)
        vm.dismissCompletionFeedback()
        vm.awaitDetails { it.completionFeedback == null }

        // At 80% -> marks run finished and celebrates.
        dao.addWordCredit(runId, startWord = 79, endWordExclusive = 80)
        vm.requestCompletion(book.id)
        val finished = vm.awaitDetails {
            it.item.isFinished && it.completionFeedback == CompletionFeedback.Celebrated(1)
        }
        assertTrue(finished.item.isFinished)
        assertEquals(5_000L, finished.item.firstFinishedAtMillis)

        // Recreating with the same SavedStateHandle restores the open Book Details screen.
        val restored = LibraryViewModel.createForTest(application, savedState, dao, placements, clock = { now })
        val restoredDetails = restored.awaitDetails { it.item.book.id == book.id }
        assertNotNull(restoredDetails)
        assertTrue(restoredDetails.item.isFinished)

        restored.closeDetails()
        assertNull(withTimeout(5_000) { restored.bookDetails.first { it == null } })
    }

    @Test
    fun expandedSavedPlaceStartsCollapsedRejectsUnreadAndCollapsesOnOpenDetails() = runBlocking {
        val unread = BookEntity("1".repeat(64), "Unread Book", "Author", wordCount = 100, importedAtMillis = 10)
        val firstActive = BookEntity("2".repeat(64), "First Active", "Author", wordCount = 100, importedAtMillis = 20)
        val secondActive = BookEntity("3".repeat(64), "Second Active", "Author", wordCount = 100, importedAtMillis = 30)
        dao.addBook(unread)
        dao.addBook(firstActive)
        dao.addBook(secondActive)
        dao.addRun(ReadingRunEntity(UUID.randomUUID().toString(), firstActive.id, startedAtMillis = 100, resumeWord = 14))
        dao.addRun(ReadingRunEntity(UUID.randomUUID().toString(), secondActive.id, startedAtMillis = 200, resumeWord = 42))

        val vm = LibraryViewModel.createForTest(application = application, dao = dao, placements = placements, clock = { 1_000L })
        vm.awaitReady { it.allBooks.size == 3 }

        // Cold start starts collapsed.
        assertNull(vm.expandedBookId.value)

        // Book without a saved position cannot expand an empty preview.
        vm.toggleExpandedBook(unread.id)
        assertNull(vm.expandedBookId.value)

        // Expanding one active book then another keeps at most one expanded.
        vm.toggleExpandedBook(firstActive.id)
        assertEquals(firstActive.id, vm.expandedBookId.value)
        vm.toggleExpandedBook(secondActive.id)
        assertEquals(secondActive.id, vm.expandedBookId.value)

        // Opening details collapses the active preview.
        vm.openDetails(secondActive.id)
        assertNull(vm.expandedBookId.value)
    }

    private suspend fun LibraryViewModel.awaitReady(
        predicate: (LibraryUiState.Ready) -> Boolean = { true },
    ): LibraryUiState.Ready = withTimeout(5_000) {
        libraryState.first { it is LibraryUiState.Ready && predicate(it) } as LibraryUiState.Ready
    }

    private suspend fun LibraryViewModel.awaitDetails(
        predicate: (BookDetailsState) -> Boolean = { true },
    ): BookDetailsState = withTimeout(5_000) {
        bookDetails.first { it != null && predicate(it) }!!
    }
}
