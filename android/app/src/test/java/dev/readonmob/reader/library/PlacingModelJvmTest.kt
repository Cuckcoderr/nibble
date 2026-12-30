package dev.readonmob.reader.library

import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.data.ShelfPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlacingModelJvmTest {
    private fun book(id: String) = LibraryBookItem(BookEntity(id, "Book $id", null, 80_000, 1L), finishedRunCount = 1, hasActiveRun = false, firstFinishedAtMillis = 1L)
    private fun library(vararg ids: String): LibraryUiState.Ready {
        val books = ids.map(::book)
        return LibraryUiState.Ready(books, emptyList(), listOf(NamedShelf(ShelfEntity("s", "Trains", 0, 1L), books)), emptyList())
    }

    @Test
    fun landsOnlyOnceTheLibraryShowsTheBookInItsNewPlace() {
        val placed = ShelfPlacement("s", "c", before = "b", wasAt = 2)
        assertNull("Still in its old place", library("a", "b", "c").landed(placed))
        assertNull("Not there yet", library("a", "b").landed(placed))
        assertNull(library("a", "c", "b").landed(null))
        val landed = library("a", "c", "b").landed(placed)
        assertEquals(1, landed?.at)
        assertEquals("a", landed?.previous?.book?.id)
        assertEquals(3, landed?.total)
        assertEquals(1, library("a", "c").landed(ShelfPlacement("s", "c", null, null))?.at)
    }

    @Test
    fun choosesTheNearestGap() {
        val gaps = listOf(GapSpot(50f, "a"), GapSpot(200f, "b"), GapSpot(320f, null))
        assertEquals("a", nearestGap(0f, gaps)?.before)
        assertEquals("b", nearestGap(180f, gaps)?.before)
        assertEquals(gaps[2], nearestGap(400f, gaps))
        assertNull(nearestGap(10f, emptyList()))
    }

    @Test
    fun aRowOpensWithThePlacedBookInSight() {
        val spans = listOf(100f, 100f, 100f, 100f)
        assertEquals(RowPlace(0, 0f), landedRow(spans, at = 0, gap = 10f, start = 8f, room = 300f, endRoom = 70f))
        // 8 + 400 + 30 + 70 is 508, so 208 is scrolled away: one book with its gap, then 98 of the second.
        assertEquals(RowPlace(1, 98f), landedRow(spans, at = 3, gap = 10f, start = 8f, room = 300f, endRoom = 70f))
    }

    @Test
    fun aListScrollsFasterNearerItsEdge() {
        assertEquals(0f, edgeSpeed(200f, 0f, 400f, 40f))
        assertEquals(-0.5f, edgeSpeed(20f, 0f, 400f, 40f))
        assertEquals(-1f, edgeSpeed(-30f, 0f, 400f, 40f))
        assertEquals(1f, edgeSpeed(400f, 0f, 400f, 40f))
    }
}
