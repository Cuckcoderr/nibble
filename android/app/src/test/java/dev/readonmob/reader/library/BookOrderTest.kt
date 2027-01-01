package dev.readonmob.reader.library

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.FreshApplicationRule
import dev.readonmob.reader.data.BookMove
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class BookOrderTest : BooksByHandFixture() {
    // Wrap the Compose rule so the factory is reset before MainActivity starts.
    @get:Rule(order = -2) val freshApplication: org.junit.rules.TestRule = FreshApplicationRule()
    private fun finished() = runBlocking { app.database.readerDao().allBooks().filter { it.id in books && it.finishedPlace != null }.sortedBy { it.finishedPlace }.map { books.indexOf(it.id) } }

    /** The gap once followed the fingertip and opened one or two books away from the book in the hand. */
    @Test
    fun aLiftedBookLeavesItsOwnRoomOpenAndTheOthersWhereTheyWere() {
        for (grip in listOf(0.1f, 0.9f)) {
            val first = place(0)
            val third = place(2)
            carry(1, 0f, -24f, grip) {
                assertEquals("Held at $grip", first.left, place(0).left, 2f)
                assertEquals("Held at $grip", third.left, place(2).left, 2f)
            }
            assertEquals(listOf(0, 1, 2, 3, 4, 5), order())
            assertEquals(third.left, place(2).left, 2f)
        }
    }

    /** A shelf that did not fill the page once took its books for further right, so a hold missed the book or took another. */
    @Test
    fun onAShortShelfAHoldTakesTheBookUnderTheFinger() {
        runBlocking {
            app.database.shelfPlacementDao().move(books.drop(2).map { BookMove(it, shelf) }, null, null)
            app.database.invalidationTracker.refreshAsync()
        }
        rule.waitUntil("two books", 5_000) { order() == listOf(0, 1) && standsBefore(0, 1) }
        rule.waitForIdle()
        val step = (place(1).left - place(0).left) / rule.density.density
        carry(0, step, -24f, grip = 0.1f)
        rule.waitUntil("the first book went to the end", 5_000) { order() == listOf(1, 0) && standsBefore(1, 0) }
        rule.waitForIdle()
        carry(0, -step, -24f)
        rule.waitUntil("and back", 5_000) { order() == listOf(0, 1) }
    }

    /** The finished books on no shelf once always went back to their old place. */
    @Test
    fun theBooksOnNoShelfChangePlacesToo() {
        runBlocking { app.database.readerDao().deleteShelf(shelf) }
        rule.waitUntil("the row Finished", 5_000) { rule.onAllNodes(hasText("Finished")).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        val here = books.indices.filter { rule.onAllNodes(hasContentDescription(titles[it], substring = true)).fetchSemanticsNodes().isNotEmpty() }.sortedBy { place(it).left }
        val (one, two) = here
        val first = place(one)
        carry(two, -(place(two).left - first.left) / rule.density.density, -24f) {
            assertTrue("The first book moves aside: ${place(one)}", place(one).left > first.left + 40f)
        }
        rule.waitUntil("the new order", 5_000) { finished().take(2) == listOf(two, one) && standsBefore(two, one) }
        rule.waitForIdle()
        assertEquals("In first place", first.left, place(two).left, 2f)
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil("the old order", 5_000) { finished().isEmpty() }
    }
}
