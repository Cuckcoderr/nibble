package dev.readonmob.reader.library

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class BooksByHandTest : BooksByHandFixture() {
    /** The row once stayed at its old first book, so the new one stood outside the page. */
    @Test
    fun aBookDroppedInFirstPlaceStandsWholeOnThePageAndTheOthersMakeRoom() {
        val first = place(0)
        val second = place(1)
        carry(1, -(second.left - first.left) / rule.density.density, -24f) {
            assertTrue("The first book moves aside: ${place(0)}", place(0).left > first.left + 40f)
        }
        rule.waitUntil("the new order", 5_000) { order() == listOf(1, 0, 2, 3, 4, 5) }
        rule.waitForIdle()
        assertEquals("In first place", first.left, place(1).left, 2f)
        carry(1, 0f, -24f)
        assertEquals("Lifted and put back", first.left, place(1).left, 2f)
    }
}
