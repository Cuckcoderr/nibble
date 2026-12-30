package dev.readonmob.reader.notes

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.SavedStateHandle
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class SearchFlowHostTest : SearchFlowFixture() {
    @Test
    fun aChangedNoteChangesItsResultAndADeletedOneLeaves() {
        show()
        runBlocking { dao.updateNote(checkNotNull(dao.note(NOTE)).copy(body = "The $WORD is out.")) }
        waitFor("is out.")
        runBlocking { dao.deleteNote(NOTE) }
        waitFor("is out.", there = false)
        compose.onNode(hasText("My own $WORD.")).assertExists()
    }

    @Test
    fun aNoteDeletedInSearchCanBeTakenBack() {
        show()
        compose.onNodeWithText("The $WORD is hope.").performClick()
        waitFor("Delete note")
        compose.onNodeWithText("Delete note").performClick()
        waitFor("is hope.", there = false)
        waitFor("Note removed.")
        compose.onNodeWithText("Undo").performClick()
        waitFor("is hope.")
        waitFor("Note removed.", there = false)
    }

    @Test
    fun aChangedPageAndARemovedBookChangeTheirResults() {
        show()
        val sql = app.database.openHelper.writableDatabase
        runBlocking { app.database.withTransaction { sql.execSQL("UPDATE journal_entries SET reflection = 'My new $WORD.' WHERE id = 'zq-j1'") } }
        waitFor("My new")
        waitFor("My own", there = false)
        runBlocking { app.database.withTransaction { sql.execSQL("DELETE FROM books WHERE id = '${sea.id}'") } }
        waitFor("is hope.", there = false)
    }

    /** After Android closed the app, the words come back and the search runs without another letter. */
    @Test
    fun wordsFromBeforeAreSearchedAtOnce() {
        show(SavedStateHandle(mapOf("search_query" to WORD)), type = false)
        compose.onNode(hasText("My own $WORD.")).assertExists()
        runBlocking { dao.updateNote(checkNotNull(dao.note(NOTE)).copy(body = "The $WORD is out.")) }
        waitFor("is out.")
    }

    /** The same panel as in Notes, for the words that were typed. */
    @Test
    fun theResultsCanBeFilteredByABookLikeNotes() {
        runBlocking { dao.updateNote(checkNotNull(dao.note(NOTE)).copy(starred = true)) }
        show()
        waitFor("My own")
        compose.onNodeWithContentDescription("Filter results").performClick()
        waitFor("Choose a book")
        compose.onNodeWithContentDescription("The sea wall", substring = true).performClick()
        compose.onNodeWithText("Show results").performClick()
        compose.waitUntil("The filter holds", 8_000) { search.filter.value.selectedBookId == sea.id }
        waitFor("Show results", there = false)
        waitFor("is hope.")
        compose.onNodeWithContentDescription("Filter results", substring = true).performClick()
        compose.onNodeWithText("Starred").performClick()
        compose.onNodeWithText("Show results").performClick()
        compose.waitUntil("Only stars are left", 8_000) { search.filter.value.mode == dev.readonmob.reader.NotesFilterMode.STARRED }
        waitFor("Show results", there = false)
        waitFor("My own", there = false)
        waitFor("is hope.")
        compose.onNodeWithText("Clear").performClick()
        waitFor("My own")
        assertEquals(dev.readonmob.reader.NotesFilterState(), search.filter.value)
    }

    @Test
    fun aNoteAndAJournalPageOpenAndTheirPanelsHaveTheOtherWays() {
        show()
        compose.onNodeWithText("The $WORD is hope.").performTouchInput { longClick() }
        waitFor("My own")
        compose.onNodeWithText("My own $WORD.").performClick()
        compose.onNodeWithText("The $WORD is hope.").performClick()
        waitFor("Show in Notes")
        compose.onNodeWithText("Show in Notes").performClick()
        waitFor("My own")
        compose.onNodeWithText("My own $WORD.").performTouchInput { longClick() }
        waitFor("Open passage")
        compose.onNodeWithText("Open passage").performClick()
        assertEquals(listOf("note:$NOTE at 10", "journal:zq-j1", "notes $NOTE", "source journal:zq-j1"), did)
    }
}
