package dev.readonmob.reader.library

import dev.readonmob.reader.Hardcover
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The expected numbers come from docs/design/identity/boards/round-14-build.py and round-16-build.py at 390 wide. */
class BookRowsJvmTest {
    private val ordinary = 1.5f

    private fun book(thousands: Int, ratio: Float = ordinary) = BookShape(thousands * 1000, ratio)

    // To the Lighthouse, Emma, The Secret Garden, Moby Dick, Frankenstein, Ulysses, Crime and Punishment.
    private val approved = listOf(70, 160, 80, 209, 75, 265, 206).map { book(it) }

    @Test
    fun approvedReadingRowsFillTheWidthWithSixteenBetweenBooks() {
        val rows = BookRows.reading(approved, screenWidth = 390f)
        assertEquals(listOf(2, 3, 2), rows.map { it.books.size })
        rows.forEach { row ->
            val spans = row.books.sumOf { it.span.toDouble() }.toFloat()
            assertEquals(330f, spans + BookRows.GAP * (row.books.size - 1), 0.05f)
        }
    }

    @Test
    fun theFirstRowKeepsItsApprovedSizes() {
        val rows = BookRows.reading(approved, screenWidth = 390f)
        assertEquals(0.5f, rows[0].books[1].height / rows[0].books[0].height, 0.001f)
        // The current book in the approved picture is 285 high.
        assertEquals(285f, rows[0].height, 2f)
        rows.forEach { row -> assertEquals(row.books.maxOf { it.height }, row.height, 0f) }
    }

    @Test
    fun theRowsUnderTheFirstLookUnplanned() {
        val rows = BookRows.MIXED
        assertEquals("No row comes twice", rows.size, rows.toSet().size)
        assertEquals(59, BookRows.REPEATS_AFTER)
        rows.forEach { row ->
            assertTrue("$row", row.size in 2..3 && row.max() == 1f && row.min() >= 0.5f && row.count { it == 1f } == 1)
        }
        fun edge(row: List<Float>) = when (row.indexOf(1f)) { 0 -> "left"; row.lastIndex -> "right"; else -> "middle" }
        rows.indices.forEach { i ->
            assertTrue("Rows $i and ${i + 1}", edge(rows[i]) != edge(rows[(i + 1) % rows.size]))
        }
        assertTrue("The first row has its largest book on the left", edge(rows[0]) != "left")
        // The old page took turns between three and two books, and the reader saw it at once.
        val sizes = rows.map { it.size }
        assertTrue((0..sizes.size - 6).none { from -> (from until from + 5).all { sizes[it] != sizes[it + 1] } })
    }

    @Test
    fun everyNumberOfBooksStandsInItsOrderAndNoneIsLost() {
        for (count in listOf(1, 2, 3, 5, 200)) {
            val rows = BookRows.reading(List(count) { book(80) }, screenWidth = 390f)
            assertEquals((0 until count).toList(), rows.flatMap { it.indices.toList() })
            assertEquals(count, rows.sumOf { it.books.size })
            assertTrue("$count", rows.drop(1).all { it.height < rows[0].height + 0.1f })
        }
    }

    @Test
    fun aBookFinishedOrOpenedMovesOnlyTheBooksWhosePlaceChanges() {
        val books = List(20) { book(40 + 7 * it) }
        val before = BookRows.reading(books, 390f)
        assertEquals("The same on every visit", before, BookRows.reading(books, 390f))
        // The sixth book is opened, so it goes to the front and only the five before it move by one place.
        val after = BookRows.reading(listOf(books[5]) + books.take(5) + books.drop(6), 390f)
        val untouched = before.indexOfFirst { it.indices.first > 5 }
        assertEquals(before.drop(untouched), after.drop(untouched))
    }

    @Test
    fun coversOfEveryShapeKeepTheirProportions() {
        val ratios = listOf(1.5f, 1.38f, 1f, 1.72f, 0.6f, 2.4f, 1.6f)
        for (width in listOf(320f, 390f, 844f)) {
            val rows = BookRows.reading(List(70) { book(80, ratios[it % ratios.size]) }, width)
            rows.forEach { row ->
                row.indices.forEachIndexed { i, index ->
                    assertEquals("$width $index", ratios[index % ratios.size], row.books[i].height / row.books[i].width, 0.001f)
                }
            }
        }
    }

    @Test
    fun anUnfilledRowKeepsTheSizeItWouldHaveWhenFull() {
        val alone = BookRows.reading(listOf(book(70)), screenWidth = 390f).single()
        val pair = BookRows.reading(listOf(book(70), book(80)), screenWidth = 390f).single()
        assertEquals(pair.books[0].height, alone.height, 2f)
        val lastOfThree = BookRows.reading(List(3) { book(80) }, screenWidth = 390f).last()
        assertTrue("One book must not fill the screen: $lastOfThree", lastOfThree.height < 200f)
    }

    @Test
    fun libraryUsesTheApprovedRelativeSizeAndOneHeightForOddCovers() {
        val row = BookRows.shelf(listOf(book(350), book(48), book(101)))
        assertEquals(listOf(122f, 84.4f, 91.47f), row.books.map { it.height / 1.5f }.map { Math.round(it * 100) / 100f })
        assertEquals(183f, row.height, 0.01f)

        val alice = Hardcover.standing(coverWidth = 80f, words = 27_000, ratio = 1.38f)
        assertEquals("A wider cover keeps the height and its own proportion", 120f, alice.height, 0.01f)
        assertEquals(1.38f, alice.height / alice.width, 0.001f)
    }

    @Test
    fun aVeryWideCoverIsShrunkAndNeverCroppedOrStretched() {
        for (ratio in listOf(0.2f, 0.5f, 1f, 2.4f, 4f)) {
            val fit = Hardcover.standing(coverWidth = 100f, words = 80_000, ratio = ratio)
            assertEquals(ratio, fit.height / fit.width, 0.001f)
            assertTrue("$ratio $fit", fit.width <= 150.01f && fit.height <= 150.01f && fit.width > 0f)
        }
    }

    @Test
    fun rowsFitNarrowAndWidePhones() {
        // 844 is a phone on its side.
        for (width in listOf(320f, 360f, 411f, 600f, 844f, 1280f)) {
            BookRows.reading(List(200) { book(30 + it) }, screenWidth = width).forEach { row ->
                val span = row.books.sumOf { it.span.toDouble() } + BookRows.GAP * (row.books.size - 1)
                assertTrue("$width $span", span <= width - 2 * BookRows.EDGE + 0.1)
                assertTrue("$width ${row.height}", row.height <= BookRows.TALLEST + 0.1f)
                assertTrue("A book on a phone of $width can be touched", row.books.all { it.span >= 48f })
            }
        }
    }

    @Test
    fun noBooksMakesNoRows() {
        assertTrue(BookRows.reading(emptyList(), 390f).isEmpty())
        assertEquals(0f, BookRows.shelf(emptyList()).height, 0f)
    }
}
