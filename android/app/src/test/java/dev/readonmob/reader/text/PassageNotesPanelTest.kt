package dev.readonmob.reader.text

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.R
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.readerColorScheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/** Passage notes over the open page, with the real database: one slip for each thing, and the panel of a slip. */
@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
internal class PassageNotesPanelTest : PassageNotesFixture() {
    private fun tap(text: String) {
        waitFor(text)
        compose.onNodeWithText(text).performScrollTo().performClick()
        compose.waitForIdle()
    }

    /** The round button and Undo stand still, so there is nothing to scroll first. */
    private fun tapCorner(text: String) {
        waitFor(text)
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    /** The names of the categories arrive a moment after the panel and move its buttons. A tap before that lands beside them. */
    private fun openSlip(text: String) {
        tap(text)
        waitFor("People")
    }

    private fun openList(words: String = "Wet evening.") {
        // On the slide Notes opens the wheel. From the page beside it, it leads to the notes of the slide.
        compose.onNodeWithText("Chapters").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Notes").performClick()
        waitFor(words)
    }

    private fun pressBack() {
        compose.runOnUiThread { checkNotNull(back).onBackPressed() }
        compose.waitForIdle()
    }

    private fun top(text: String) = compose.onNodeWithText(text).getUnclippedBoundsInRoot().top

    private fun stored(id: String) = runBlocking { dao.note(uuid(id)) }

    @Test
    fun eachMarkAndNoteIsOneSlipInReadingOrder() {
        show()
        openList()

        for (text in listOf("Rain tapped", "Wet evening.", "glass", "lamp stayed", "Warm light.")) {
            compose.onAllNodesWithText(text).assertCountEquals(1)
        }
        assertTrue(top("Rain tapped") < top("glass"))
        assertTrue(top("glass") < top("lamp stayed"))
    }

    @Test
    fun aSlipOpensItsPanelAndBackLeadsToTheListAndThenToThePage() {
        show()
        openList()

        openSlip("Wet evening.")
        compose.onNodeWithText("Edit note").assertIsDisplayed()
        compose.onNodeWithText("People").assertIsSelected()
        waitFor("3 on this slide", shown = false)

        pressBack()
        compose.onNodeWithText("3 on this slide").assertIsDisplayed()
        waitFor("Edit note", shown = false)

        pressBack()
        waitFor("3 on this slide", shown = false)
        waitFor(words)
    }

    @Test
    fun aSlipStarsSendsToTheJournalAndMakesAPicture() {
        show()
        openList()
        openSlip("Wet evening.")
        compose.onNodeWithContentDescription(app.getString(R.string.notes_star)).assertIsDisplayed().performClick()
        compose.waitUntil(8_000) { stored("linked")?.starred == true }

        tap("Send to journal")
        assertEquals(uuid("linked"), journal)

        // The star now stands at the end of the note's own words.
        openList("Rain tapped")
        tap("Rain tapped")
        tap("Quote picture")
        assertEquals("Rain tapped", quoted)
    }

    @Test
    fun aSlipOpensItsNoteAndShowsItsHighlightOnThePage() {
        show()
        openList()
        openSlip("Wet evening.")
        tapCorner("Edit note")
        compose.waitUntil(8_000) { asked != null }
        assertEquals(uuid("linked"), asked?.noteId)
    }

    @Test
    fun inspectHighlightOpensTheMarkOnThePage() {
        show()
        openList()
        openSlip("Wet evening.")
        tap("Change highlight")

        compose.waitUntil(8_000) { controller.state.value.chosenMarkId == uuid("noted") }
        waitFor("3 on this slide", shown = false)
    }

    @Test
    fun aDeletedNoteCanBeTakenBack() {
        show()
        openList()
        openSlip("Wet evening.")
        tap("Delete note")
        tap("Delete note")

        waitFor("Note removed.")
        assertNull(stored("linked"))
        tapCorner("Undo")
        waitFor("Wet evening.")
        assertNotNull(stored("linked"))
    }

    @Test
    fun aPassageWithoutAnythingSaysSo() {
        runBlocking {
            app.database.openHelper.writableDatabase.execSQL("DELETE FROM notes WHERE bookId = '${book.id}'")
            app.database.openHelper.writableDatabase.execSQL("DELETE FROM highlights WHERE bookId = '${book.id}'")
        }
        showBare()
        compose.onNodeWithText("Chapters").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Notes").performClick()

        compose.onNodeWithText("No notes on this passage yet.").assertIsDisplayed()
    }

    private fun showBare() {
        compose.setContent {
            MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                TextReaderScreen(
                    state = TextReaderState.Ready(
                        bookId = book.id, bookTitle = book.title, chapters = listOf(TextChapter(0, "One", 0, 8, "section-0.json")), chapterIndex = 0,
                        previous = null, current = slide, next = null, canGoBack = false, canGoForward = false, settings = ReaderSettings(), isPreview = false,
                    ),
                    onClose = {}, onPrevious = {}, onNext = {}, onChapter = {}, onSettings = {}, onResumeHere = {}, onReturnToPlace = {},
                )
            }
        }
    }
}
