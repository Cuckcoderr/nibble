package dev.readonmob.reader.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BookMovingJvmTest {
    private val ids = listOf("a", "b", "c", "d")
    private val seen = listOf(BookSpan("a", 58f, 100f), BookSpan("b", 174f, 60f), BookSpan("c", 250f, 80f))

    private fun at(left: Float, all: List<String> = ids, carried: String = "x") = gapAt(left, seen, all, carried, 16f)

    /** The fingertip once chose the gap, so a book held at its right side opened a gap one or two places away from itself. */
    @Test
    fun theGapIsWhereTheHeldBookWouldMoveTheLeast() {
        assertEquals("a", at(-30f))
        assertEquals("a", at(115f))
        assertEquals("b", at(117f))
        assertEquals("b", at(174f))
        assertEquals("c", at(250f))
    }

    @Test
    fun pastTheLastBookInSightComesTheNextOneOrTheEnd() {
        assertEquals("d", at(330f))
        assertNull(at(330f, ids.dropLast(1)))
        assertNull("The carried book is the only one after it", at(330f, carried = "d"))
        assertNull("An empty shelf", gapAt(100f, emptyList(), emptyList(), "x", 16f))
    }

    /** The others have closed up already, so the book after it stands where the taken book stood. */
    @Test
    fun aBookThatWasOnlyLiftedHasItsGapUnderItself() {
        val closed = listOf(BookSpan("a", 58f, 100f), BookSpan("c", 174f, 80f), BookSpan("d", 270f, 90f))
        assertEquals("c", gapAt(174f, closed, ids, "b", 16f))
        assertEquals("b", gapAt(174f, listOf(seen[0], seen[1]), listOf("a", "b"), "x", 16f))
    }

    @Test
    fun theCarriedBookIsNeverAPlace() {
        assertEquals("c", at(200f, carried = "b"))
    }
}
