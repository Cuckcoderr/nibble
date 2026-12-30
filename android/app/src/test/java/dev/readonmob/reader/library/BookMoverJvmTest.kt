package dev.readonmob.reader.library

import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.BookMove
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.data.moved
import dev.readonmob.reader.data.undoneOrder
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class BookMoverJvmTest {
    private lateinit var db: ReaderDatabase
    private lateinit var trains: String
    private lateinit var rain: String
    private lateinit var mover: BookMover
    private val dao get() = db.readerDao()

    private fun id(letter: Char) = letter.toString().repeat(64)
    private fun from(shelf: String?, books: String) = books.map { BookMove(id(it), shelf) }
    private fun books(shelf: String) = runBlocking {
        val rows = dao.shelfBooks(shelf)
        assertEquals(rows.indices.toList(), rows.map { it.position })
        rows.joinToString("") { it.bookId.take(1) }
    }
    private fun names() = runBlocking { dao.shelves().map { it.name } }

    @Before
    fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), ReaderDatabase::class.java).allowMainThreadQueries().build()
        for (letter in 'a'..'e') {
            dao.addBook(BookEntity(id(letter), "Book $letter", null, 100, 1L))
            dao.addRun(ReadingRunEntity(UUID.randomUUID().toString(), id(letter), startedAtMillis = 1L))
            dao.markRunFinished(dao.readingRuns(id(letter)).single().id, 2L)
        }
        trains = dao.createShelf("Trains").id
        rain = dao.createShelf("Rain").id
        for (letter in "abc") dao.setBookShelves(id(letter), if (letter == 'c') setOf(trains, rain) else setOf(trains))
        dao.setBookShelves(id('d'), setOf(rain))
        mover = BookMover(dao, db.shelfPlacementDao(), { 5L }) { _, block -> runBlocking { block() } }
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun aBookLeavesOnlyTheShelfItCameFrom() {
        mover.move(from(trains, "b"), MoveTo.Shelf(rain, "Rain", before = id('d')))
        assertEquals("ac", books(trains))
        assertEquals("cbd", books(rain))
        assertEquals("Rain", mover.notice?.shelf)
        mover.undo()
        assertEquals("abc", books(trains))
        assertEquals("cd", books(rain))
        assertNull(mover.notice)
    }

    @Test
    fun aBookThatIsAlreadyThereStandsThereOnce() {
        mover.move(from(trains, "c"), MoveTo.Shelf(rain, "Rain"))
        assertEquals("ab", books(trains))
        assertEquals("dc", books(rain))
        mover.undo()
        assertEquals("abc", books(trains))
        assertEquals("cd", books(rain))
    }

    @Test
    fun picksFromSeveralShelvesAndFinishedGoTogether() {
        mover.move(from(trains, "ab") + from(null, "e"), MoveTo.Shelf(rain, "Rain"))
        assertEquals("c", books(trains))
        assertEquals("cdabe", books(rain))
        mover.undo()
        assertEquals("abc", books(trains))
        assertEquals("cd", books(rain))
    }

    @Test
    fun undoTakesTheNewShelfAwayAgainUnlessItIsInUse() {
        mover.move(from(trains, "a"), MoveTo.NewShelf("Sea"))
        assertEquals(listOf("Trains", "Rain", "Sea"), names())
        mover.undo()
        assertEquals(listOf("Trains", "Rain"), names())
        assertEquals("abc", books(trains))

        mover.move(from(trains, "a"), MoveTo.NewShelf("Sea"))
        val sea = runBlocking { dao.shelves().last().id }
        runBlocking { dao.setBookShelves(id('e'), setOf(sea)) }
        mover.undo()
        assertEquals("e", books(sea))
        assertEquals("abc", books(trains))
    }

    @Test
    fun takingOffKeepsTheBookAndNothingToDoSaysNothing() {
        mover.move(from(trains, "a"), MoveTo.OffShelf)
        assertEquals("bc", books(trains))
        assertNull(mover.notice?.shelf)
        assertEquals(5, runBlocking { dao.bookIds().size })
        mover.undo()
        assertEquals("abc", books(trains))
        mover.move(from(trains, "c"), MoveTo.Shelf(trains, "Trains"))
        assertNull("It already stands at the end", mover.notice)
        mover.move(from(trains, "a"), MoveTo.Shelf("gone", "Gone"))
        assertNull(mover.notice)
        assertEquals("abc", books(trains))
    }

    /** The row Finished once took no book back in another place. */
    @Test
    fun finishedBooksOnNoShelfKeepTheOrderOfTheReader() {
        fun finished() = runBlocking {
            val memberships = dao.observeShelfBooks().first()
            buildLibraryState(dao.observeLibraryBooks().first(), dao.shelves(), memberships).unshelvedFinished.joinToString("") { it.book.id.take(1) }
        }
        mover.move(from(trains, "ab"), MoveTo.OffShelf)
        assertEquals("abe", finished())
        mover.move(from(null, "e"), MoveTo.Finished("Finished", listOf(id('e'), id('a'), id('b'))))
        assertEquals("eab", finished())
        assertEquals("Finished", mover.notice?.shelf)
        // A book that comes later stands at the end.
        mover.undo()
        assertEquals("abe", finished())
        mover.move(from(null, "e"), MoveTo.Finished("Finished", listOf(id('e'), id('b'), id('a'))))
        mover.move(from(rain, "d"), MoveTo.OffShelf)
        assertEquals("ebad", finished())
    }

    @Test
    fun undoLeavesLaterChangesAlone() {
        mover.move(from(trains, "a"), MoveTo.Shelf(rain, "Rain"))
        runBlocking {
            dao.setBookShelves(id('e'), setOf(trains))
            dao.setBookShelves(id('d'), emptySet())
        }
        mover.undo()
        assertEquals("abce", books(trains))
        assertEquals("c", books(rain))
    }

    @Test
    fun ordersArePlain() {
        val shelves = mapOf("x" to listOf("1", "2", "3"), "y" to listOf("4"))
        assertEquals(mapOf("x" to listOf("3", "1", "2")), shelves.moved(listOf(BookMove("3", "x")), "x", "1"))
        assertEquals(emptyMap<String, List<String>>(), shelves.moved(listOf(BookMove("3", "x")), "x"))
        assertEquals(mapOf("x" to listOf("2", "3"), "y" to listOf("4", "1")), shelves.moved(listOf(BookMove("1", "x")), "y", "gone"))
        assertEquals(listOf("1", "2", "9"), undoneOrder(listOf("1", "2"), listOf("2"), listOf("2", "9")))
    }
}
