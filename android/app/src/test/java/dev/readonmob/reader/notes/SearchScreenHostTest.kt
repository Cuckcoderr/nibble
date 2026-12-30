package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.ListScrollAnchor
import dev.readonmob.reader.text.FoundPassage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class SearchScreenHostTest : SearchScreenFixture() {
    @Test
    fun saysWhatTheSearchIsDoing() {
        show(missing = "The note you opened was removed.")
        compose.onNodeWithText("Searching…").assertIsDisplayed()
        compose.onNodeWithText("The note you opened was removed.").assertIsDisplayed()
        // The plain bar of Notes, with a cross.
        compose.onNodeWithContentDescription("Dismiss").performClick()

        compose.runOnIdle { state = state.copy(stage = SearchStage.FAILED) }
        compose.onNodeWithText("Couldn’t finish searching right now.").assertIsDisplayed()
        compose.onNodeWithText("Try again").performClick()

        compose.runOnIdle { state = SearchState("lantern", unreadable = listOf("Lost Folio"), stage = SearchStage.DONE) }
        compose.onNodeWithText("Nothing found for “lantern”.").assertIsDisplayed()
        compose.onNodeWithText("Could not search the text of Lost Folio.").assertIsDisplayed()
        compose.onNodeWithText("Define “lantern”").performClick()
        assertEquals(listOf("dismiss", "retry", "define lantern"), did)
    }

    /** A section of the Journal is not a book. */
    @Test
    fun theCountForTalkBackKeepsBooksAndTheJournalApart() {
        state = everything
        show()
        scrollTo("Lost Folio")
        compose.onNodeWithContentDescription("Found in 2 books and the Journal").assertExists()
        compose.runOnIdle { state = everything.copy(books = everything.books.take(1), journal = emptyList()) }
        compose.onNodeWithContentDescription("Found in 1 book").assertExists()
        compose.runOnIdle { state = everything.copy(books = emptyList()) }
        compose.onNodeWithContentDescription("Found in the Journal").assertExists()
    }

    @Test
    fun everyResultOpensItsPlace() {
        state = everything
        show()
        compose.onNodeWithContentDescription("The sea wall, Ada Moss").assertExists()
        compose.onNodeWithText("a lantern glowed over the harbour").performClick()
        compose.onNodeWithText("The lantern is hope.").performClick()
        compose.onNodeWithText("The lantern is hope.").performTouchInput { longClick() }
        scrollTo("More in this book")
        compose.onNodeWithText("More in this book").performClick()
        scrollTo("Free words")
        compose.onNodeWithContentDescription("Journal, Days").assertExists()
        assertTrue(compose.onAllNodesWithTextCount(JournalDates.entryListDate(linked.createdAtMillis)) > 0)
        compose.onNodeWithText("A lantern for the road.").performClick()
        compose.onNodeWithText("A lantern for the road.").performTouchInput { longClick() }
        compose.onNodeWithText("Free words about a lantern.").performClick()
        assertEquals(
            listOf("book:5ea:0:12:0", "hold note:n1", "note:n1", "all 411", "journal:j1", "hold journal:j1", "journal:j2"), did,
        )
        assertEquals("The passage of the note stays off the slip", 0, compose.onAllNodesWithTextCount("A lantern by the pier"))
    }

    @Test
    fun aBookWithOneShortResultKeepsItsRoom() {
        val short = BookResults(sea, listOf(FoundPassage(0, 1, "one lantern")), emptyList())
        state = SearchState("lantern", listOf(short, short.copy(book = hill)), stage = SearchStage.DONE)
        show()
        val first = compose.onNodeWithContentDescription("The sea wall, Ada Moss").getUnclippedBoundsInRoot()
        val second = compose.onNodeWithContentDescription("The hill road").getUnclippedBoundsInRoot()
        assertEquals(105f, first.height.value, 0.5f)
        assertEquals("The gap after a book", 26f, (second.top - first.bottom).value, 0.5f)
    }

    @Test
    fun theListReturnsToItsPlaceWhenTheResultsArriveLater() {
        val many = List(30) { n -> BookResults(sea.copy(id = "b$n"), listOf(FoundPassage(0, 1, "lantern of book $n")), emptyList()) }
        show(anchor = ListScrollAnchor(index = 20))
        compose.runOnIdle { state = state.copy(books = many.take(5)) }
        compose.onNodeWithText("lantern of book 0").assertIsDisplayed()
        compose.runOnIdle { state = state.copy(books = many, stage = SearchStage.DONE) }
        compose.onNodeWithText("lantern of book 20").assertIsDisplayed()
        compose.onNodeWithText("lantern of book 0").assertDoesNotExist()
    }

    /** "Searching…" stands first until there are results, and the list once kept it in place above them. */
    @Test
    fun theFirstResultStandsAtTheTopAlsoAfterAnEmptyList() {
        show()
        compose.onNodeWithText("Searching…").assertIsDisplayed()
        compose.runOnIdle { state = state.copy(books = everything.books.take(1)) }
        compose.runOnIdle { state = state.copy(books = everything.books) }
        val top = compose.onNodeWithContentDescription("The sea wall, Ada Moss").getUnclippedBoundsInRoot().top
        assertEquals(58f, top.value, 1f)
    }

    @Test
    fun theLeftHandHasTheCrossOnTheLeft() {
        state = everything
        show(leftHanded = true)
        val cross = compose.onNodeWithContentDescription("Clear")
        val width = compose.onRoot().getUnclippedBoundsInRoot().right
        assertTrue(cross.getUnclippedBoundsInRoot().toString(), cross.getUnclippedBoundsInRoot().right < width / 2)
        cross.performClick()
        cross.assertDoesNotExist()
    }

    @Test
    fun largeTextPutsTheBookAboveItsResults() {
        state = everything
        show(textSize = 2f)
        val book = compose.onNodeWithContentDescription("The sea wall, Ada Moss").getUnclippedBoundsInRoot()
        val passage = compose.onNodeWithText("a lantern glowed over the harbour").getUnclippedBoundsInRoot()
        assertTrue("$book $passage", passage.top >= book.bottom && passage.left <= 30.dp)
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String) =
        onAllNodes(hasText(text)).fetchSemanticsNodes().size

    /** In the picture this passage takes four lines. A passage as wide as a slip needs only three. */
    @Test
    fun aPassageBreaksWhereTheApprovedPictureBreaksIt() {
        val words = "three-and-twenty years had been insufficient to make his wife understand his character"
        state = SearchState("years", listOf(BookResults(sea, listOf(FoundPassage(0, 1, words)), emptyList())), stage = SearchStage.DONE)
        show(query = "years", modifier = Modifier.requiredWidth(390.dp))
        assertEquals("Four lines of 26", 104f, compose.onNodeWithText(words).getUnclippedBoundsInRoot().height.value, 2f)
    }

    private fun scrollTo(text: String) = compose.onNode(hasScrollAction() and !hasText("lantern")).performScrollToNode(hasText(text, substring = true))
}
