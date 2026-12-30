package dev.readonmob.reader.notes

import dev.readonmob.reader.data.JournalPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalPlacesJvmTest {
    private val width = 390f
    private val books = List(4) { JournalBookCard("$it", "Book $it") }

    @Test
    fun journalsThatWereNeverMovedStandInTheUsualRows() {
        val places = JournalPlaces.of(books, width)
        var top = 0f
        for (row in JournalBookRows.layout(books, width)) {
            var left = JournalBookRows.EDGE
            row.indices.forEachIndexed { i, index ->
                val place = places.getValue("$index")
                assertEquals(left, place.x * width, .01f)
                assertEquals("Books of a row stand on one line", top + row.height, JournalPlaces.bottom(books[index], place, width), .1f)
                left += row.fits[i].span + JournalBookRows.GAP
            }
            top += row.height + JournalBookRows.ROW_GAP
        }
    }

    @Test
    fun aNewJournalStandsBelowTheOnesTheReaderPlaced() {
        val place = JournalPlace(.4f, 1.5f, .3f, 2)
        val moved = books.map { if (it.sectionId == "3") it else it.copy(place = place) }
        val places = JournalPlaces.of(moved, width)
        assertEquals(place, places["0"])
        assertTrue(places.getValue("3").y * width > JournalPlaces.bottom(moved[0], place, width))
    }

    @Test
    fun aJournalGrowsAroundItsMiddleAndStaysWholeOnTheShelf() {
        val book = books[0]
        val place = JournalPlace(.3f, 1f, .3f)
        fun middle(at: JournalPlace) = JournalPlaces.fit(book, at, width).let { at.x * width + it.span / 2 to at.y * width + it.height / 2 }
        val grown = JournalPlaces.changed(book, place, width, grown = 1.2f)
        assertEquals(.36f, grown.width, .001f)
        assertEquals(middle(place).first, middle(grown).first, .1f)
        assertEquals(middle(place).second, middle(grown).second, .1f)
        val far = JournalPlaces.changed(book, place, width, right = 900f, down = -900f, grown = 50f)
        assertEquals(JournalPlace.MOST, far.width, 0f)
        assertEquals(0f, far.y, 0f)
        assertTrue(far.isValid && far.x * width + JournalPlaces.fit(book, far, width).span <= width + .1f || far.x == 0f)
        assertEquals(JournalPlace.LEAST, JournalPlaces.changed(book, place, width, grown = .01f).width, 0f)
    }
}
