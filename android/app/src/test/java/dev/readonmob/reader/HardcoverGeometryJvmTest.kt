package dev.readonmob.reader

import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.LibraryBookItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HardcoverGeometryJvmTest {
    private val lengths = listOf(0, 1, 27_000, 350_000, 2_000_000)

    @Test
    fun thicknessGrowsWithWordsAndStopsAtSixHundredThousand() {
        val expected = listOf(3.2f, 3.2f, 4.118f, 15.1f, 23.6f)
        lengths.zip(expected).forEach { (words, thickness) ->
            assertEquals("$words", thickness, Hardcover.thickness(words), 0.01f)
        }
        assertEquals(Hardcover.thickness(600_000), Hardcover.thickness(2_000_000), 0f)
    }

    @Test
    fun relativeSizeFollowsTheApprovedRule() {
        val expected = listOf(78f, 78f, 81.6f, 122f, 122f)
        lengths.zip(expected).forEach { (words, size) -> assertEquals("$words", size, Hardcover.relativeSize(words), 0.01f) }
    }

    @Test
    fun everyBookKeepsItsProportionAndStaysInsideItsSpace() {
        for (words in lengths) {
            for (ratio in listOf(0.4f, 1f, 1.4f, 1.5f, 1.8f, 3f)) {
                val book = Hardcover.fit(300f, 420f, words, ratio)
                assertEquals("Not cropped or stretched", ratio, book.height / book.width, 0.001f)
                assertTrue("$words $ratio $book", book.span <= 300.01f && book.height <= 420.01f)
                assertTrue(book.width > 0f)
            }
        }
    }

    @Test
    fun ordinaryBooksShareOneCoverSizeAndASquareCoverKeepsTheSameArea() {
        val thin = Hardcover.fit(300f, 420f, 27_000, 1.5f)
        val thick = Hardcover.fit(300f, 420f, 350_000, 1.5f)
        assertEquals(thin.width, thick.width, 0.01f)
        assertTrue(thick.span > thin.span)

        // Enough room, so only the area rule applies.
        val normal = Hardcover.fit(300f, 900f, 0, 1.5f)
        val tall = Hardcover.fit(300f, 900f, 0, 1.8f)
        assertEquals(normal.width * normal.height, tall.width * tall.height, 1f)
        val square = Hardcover.fit(300f, 420f, 80_000, 1f)
        assertTrue("A square book does not tower over the others", square.height < thin.height)
    }

    @Test
    fun coloredAreaEqualsTheSavedPlace() {
        for (place in listOf(0.01f, 0.05f, 0.5f, 0.99f)) {
            val edge = Hardcover.pageEdge(200f, place)
            // Straight part, plus two thirds of the bulge, measured by slicing the curve.
            val slices = 2000
            val area = (0 until slices).sumOf { i ->
                val t = (i + 0.5) / slices
                // y moves evenly with t because the control point is halfway down.
                (edge.x + 2 * t * (1 - t) * 2 * edge.bulge)
            } / slices / 200.0
            assertEquals("$place", place.toDouble(), area, 0.005)
            assertTrue(edge.x >= -0.01f && edge.x + edge.bulge <= 200.01f)
        }
    }

    @Test
    fun placeIsRoundedToHalfAPercentButNeverLooksUnstartedOrFinishedByMistake() {
        assertEquals(0, CoverLook(1000, 0f).placeStep)
        assertEquals(1, CoverLook(1_000_000, 0.0001f).placeStep)
        assertEquals(100, CoverLook(1000, 0.501f).placeStep)
        assertEquals(199, CoverLook(1_000_000, 0.9999f).placeStep)
        assertEquals(200, CoverLook(1000, 1f).placeStep)
    }

    @Test
    fun placeComesFromTheSavedWordNeverFromReadingCredit() {
        fun item(resume: Int?, finished: Int, active: Boolean, words: Int = 1000) = LibraryBookItem(
            BookEntity("id", "Title", null, words, 0),
            finishedRunCount = finished, hasActiveRun = active, firstFinishedAtMillis = null, activeResumeWord = resume,
        ).coverLook().place
        assertEquals("Never opened", 0f, item(null, 0, false), 0f)
        assertEquals("At word zero", 0f, item(0, 0, true), 0f)
        assertEquals(0.25f, item(250, 0, true), 0f)
        assertEquals("Finished", 1f, item(null, 1, false), 0f)
        assertEquals("Being read again", 0.1f, item(100, 1, true), 0f)
        assertEquals("At the last word but not finished", 199, CoverLook(1000, item(1000, 0, true)).placeStep)
        assertEquals("No words", 0f, item(5, 0, true, words = 0), 0f)
    }

    @Test
    fun aBookIsRedrawnOnlyWhenSomethingVisibleChanges() {
        fun key(
            words: Int = 80_000, place: Float = 0.5f, dark: Boolean = false, width: Int = 300, version: Long = 1,
        ) = BookCoverCacheKey("a", CoverRevision(version, 10), width, 420, CoverLook(words, place).drawn, dark, "One")
        assertEquals("Under half a percent", key(), key(place = 0.501f))
        assertNotEquals(key(), key(place = 0.51f))
        assertNotEquals(key(), key(words = 90_000))
        assertNotEquals(key(), key(dark = true))
        assertNotEquals(key(), key(width = 200))
        assertNotEquals(key(), key(version = 2))
    }
}
