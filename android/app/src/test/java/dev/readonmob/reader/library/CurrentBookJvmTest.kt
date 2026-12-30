package dev.readonmob.reader.library

import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.ShelfBookEntity
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.text.TextChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CurrentBookJvmTest {
    private fun item(id: String, started: Long? = null, resume: Int? = null, finished: Int = 0) = LibraryBookItem(
        book = BookEntity(id = id, title = id, author = null, wordCount = 1000, importedAtMillis = 0),
        finishedRunCount = finished,
        hasActiveRun = started != null,
        firstFinishedAtMillis = null,
        activeResumeWord = resume,
        activeStartedAtMillis = started,
    )

    private fun order(books: List<LibraryBookItem>, last: String?) = CurrentBook.first(books, last).map { it.book.id }

    @Test
    fun theLastOpenedUnfinishedBookLeadsAndTheOthersKeepTheirOrder() {
        val books = listOf(item("a"), item("b", started = 5, resume = 9), item("c"))
        assertEquals(listOf("c", "a", "b"), order(books, "c"))
    }

    @Test
    fun withoutALastBookTheNewestRunWithASavedPlaceLeads() {
        val books = listOf(item("a", started = 90), item("b", started = 5, resume = 9), item("c", started = 7, resume = 0))
        assertEquals(listOf("c", "a", "b"), order(books, null))
        assertEquals(listOf("c", "a", "b"), order(books, "gone"))
    }

    @Test
    fun withoutAnySavedPlaceTheLibraryOrderStays() {
        assertEquals(listOf("a", "b"), order(listOf(item("a"), item("b")), null))
        assertEquals(emptyList<String>(), order(emptyList(), "a"))
    }

    @Test
    fun rereadingKeepsTheBookOnItsShelfAndInTheCurrentList() {
        val reading = item("new")
        val reread = item("again", started = 5, finished = 1)
        val shelved = item("shelved", finished = 1)
        val loose = item("loose", finished = 1)
        val state = buildLibraryState(
            books = listOf(reading, reread, shelved, loose),
            shelves = listOf(ShelfEntity("s", "Shelf", 0, 0)),
            memberships = listOf(
                ShelfBookEntity("s", "again", 2),
                ShelfBookEntity("s", "shelved", 1),
                ShelfBookEntity("s", "new", 0),
            ),
            lastOpenedId = "again",
        )
        assertEquals(listOf(reread, reading), state.currentlyReading)
        assertEquals(listOf(shelved, reread), state.shelves.single().books)
        assertEquals(listOf(loose), state.unshelvedFinished)
    }

    @Test
    fun chapterTimeUsesThePlaceAndTheReadersOwnSpeed() {
        val chapters = listOf(
            TextChapter(0, "Start", 0, 1000, ""),
            TextChapter(1, " The Window ", 1000, 4000, ""),
            TextChapter(2, null, 5000, 100, ""),
        )
        val place = CurrentBook.chapterPlace(chapters, word = 2120, wordsPerMinute = 240.0)!!
        assertEquals("The Window", place.title)
        assertEquals(2, place.number)
        assertEquals(12, place.minutesLeft)
        assertEquals("Faster readers see less time", 6, CurrentBook.chapterPlace(chapters, 2120, 480.0)!!.minutesLeft)
        val last = CurrentBook.chapterPlace(chapters, word = 5099, wordsPerMinute = 240.0)!!
        assertNull(last.title)
        assertEquals("A started minute counts as one", 1, last.minutesLeft)
        assertNull(CurrentBook.chapterPlace(emptyList(), 0, 240.0))
    }
}
