package dev.readonmob.reader.data

import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class ShelfPlacementDaoJvmTest {
    private lateinit var db: ReaderDatabase
    private lateinit var trains: String
    private lateinit var rain: String
    private val dao get() = db.readerDao()
    private val placing get() = db.shelfPlacementDao()

    private fun id(letter: Char) = letter.toString().repeat(64)
    private suspend fun shelf(id: String) = dao.shelfBooks(id).also { rows -> assertEquals(rows.indices.toList(), rows.map { it.position }) }
        .joinToString("") { it.bookId.take(1) }

    @Before
    fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), ReaderDatabase::class.java).allowMainThreadQueries().build()
        for (letter in 'a'..'e') {
            dao.addBook(BookEntity(id(letter), "Book $letter", null, 100, 1L))
            dao.addRun(ReadingRunEntity(UUID.randomUUID().toString(), id(letter), startedAtMillis = 1L))
            if (letter != 'e') dao.markRunFinished(dao.readingRuns(id(letter)).single().id, 2L)
        }
        trains = dao.createShelf("Trains").id
        rain = dao.createShelf("Rain").id
        for (letter in "abc") dao.setBookShelves(id(letter), setOf(trains))
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun placesAtTheFirstGapAMiddleGapAndTheEnd() = runBlocking {
        assertNull(placing.place(trains, id('d'), id('a'))?.wasAt)
        assertEquals("dabc", shelf(trains))
        assertEquals(0, placing.place(trains, id('d'), id('c'))?.wasAt)
        assertEquals("abdc", shelf(trains))
        assertEquals(2, placing.place(trains, id('d'), null)?.wasAt)
        assertEquals("abcd", shelf(trains))
        assertNull(placing.place(rain, id('d'), null)?.wasAt)
        assertEquals("d", shelf(rain))
    }

    @Test
    fun keepsTheBooksOtherShelvesAndTheirOrder() = runBlocking {
        placing.place(rain, id('b'), null)
        assertEquals("abc" to "b", shelf(trains) to shelf(rain))
        placing.place(trains, id('b'), null)
        assertEquals("acb" to "b", shelf(trains) to shelf(rain))
    }

    @Test
    fun undoReversesOnlyThatPlacement() = runBlocking {
        val added = requireNotNull(placing.place(rain, id('b'), null))
        placing.undo(added)
        assertEquals("abc" to "", shelf(trains) to shelf(rain))
        val moved = requireNotNull(placing.place(trains, id('a'), null))
        assertEquals("bca", shelf(trains))
        placing.undo(moved)
        placing.undo(moved)
        assertEquals("abc", shelf(trains))
    }

    @Test
    fun aMissingShelfGapOrFinishWritesNothing() = runBlocking {
        assertNull(placing.place("gone", id('d'), null))
        assertNull(placing.place(trains, id('d'), id('e')))
        assertNull(placing.place(trains, id('d'), id('d')))
        assertNull("Never finished", placing.place(trains, id('e'), null))
        assertEquals("abc", shelf(trains))
        val placed = requireNotNull(placing.place(rain, id('d'), null))
        dao.deleteShelf(rain)
        placing.undo(placed)
        assertEquals(emptyList<String>(), dao.shelfIdsForBook(id('d')))
    }

    @Test
    fun repeatingAPlacementChangesNothing() = runBlocking {
        repeat(3) { placing.place(trains, id('d'), id('b')) }
        assertEquals("adbc", shelf(trains))
    }

    @Test
    fun movesAShelfInFrontOfAnotherOrToTheEnd() = runBlocking {
        val third = dao.createShelf("Third").id
        assertTrue(placing.moveShelf(third, trains))
        assertEquals(listOf(third, trains, rain), dao.shelves().map { it.id })
        assertTrue(placing.moveShelf(third, null))
        assertEquals(listOf(trains, rain, third), dao.shelves().map { it.id })
        assertFalse(placing.moveShelf(third, "gone"))
        assertFalse(placing.moveShelf("gone", null))
        assertEquals(listOf(0, 1, 2), dao.shelves().map { it.position })
    }
}
