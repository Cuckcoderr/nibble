package dev.readonmob.reader

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardEdgeJvmTest {
    private val room = Rect(200f, 0f, 500f, 450f)
    private fun edge(degrees: Float, atLeft: Boolean = true) = BoardEdge.of(room, degrees, atLeft, 7.3f, 10f)
    private fun width(degrees: Float) = checkNotNull(edge(degrees)).let { it.back.first.x - it.face.first.x }

    @Test
    fun aStandingCoverShowsItsWholeEdgeAndAFlatOneNone() {
        val standing = checkNotNull(edge(-90f))
        assertEquals("The front is a line at the hinge", 200f, standing.face.first.x, 0.01f)
        assertEquals("The edge is as thick as the board, seen a little closer", 10f * 7.3f / 6.3f, width(-90f), 0.01f)
        assertNull(edge(0f))
        assertNull("The front hides the edge of a cover that is nearly flat", edge(-5f))
        val widths = listOf(-90f, -60f, -30f, -12f).map(::width)
        assertEquals("It gets narrower as the cover lies down", widths.sortedDescending(), widths)
        assertTrue(widths.last() > 0f)
    }

    @Test
    fun theOtherHalfIsTheMirrorImage() {
        val right = checkNotNull(edge(-40f))
        val left = checkNotNull(edge(40f, atLeft = false))
        assertEquals(right.face.first.x - room.left, room.right - left.face.first.x, 0.01f)
        assertEquals(right.back.second.x - room.left, room.right - left.back.second.x, 0.01f)
        assertEquals(right.back.second.y, left.back.second.y, 0.01f)
    }
}
