package dev.readonmob.reader.library

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.MainActivity
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.hold
import java.util.UUID
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/** Verifies BookDetailsDestination keeps its open list across Reader open/return and resets when closed. */
@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class BookDetailsReturnTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val room get() = (rule.activity.application as ReaderApplication).database
    private val db: SupportSQLiteDatabase get() = room.openHelper.writableDatabase
    private val bookId = MINE.padEnd(64, 'a')

    @Before
    fun seedBookWithNote() {
        val now = System.currentTimeMillis()
        db.execSQL("INSERT OR REPLACE INTO books(id,title,author,wordCount,importedAtMillis) VALUES('$bookId','$TITLE','A. Writer',50000,$now)")
        db.execSQL("INSERT INTO reading_runs(id,bookId,startedAtMillis,finishedAtMillis,resumeWord,activeMillis) VALUES('${UUID.randomUUID()}','$bookId',$now,NULL,10,0)")
        val noteId = UUID.randomUUID().toString()
        db.execSQL("INSERT INTO notes(id,bookId,startWord,endWordExclusive,excerpt,body,categoryId,starred,isQuote,paperTone,createdAtMillis,updatedAtMillis) VALUES('$noteId','$bookId',10,15,'Opening line','$NOTE_BODY',NULL,0,0,'plain',$now,$now)")
        room.invalidationTracker.refreshAsync()
    }

    @After
    fun cleanUp() {
        db.execSQL("DELETE FROM notes WHERE bookId = '$bookId'")
        db.execSQL("DELETE FROM reading_runs WHERE bookId = '$bookId'")
        db.execSQL("DELETE FROM books WHERE id = '$bookId'")
        room.invalidationTracker.refreshAsync()
    }

    @Test
    fun bookPageKeepsExpandedMarksAfterReturningFromReaderAndResetsWhenClosed() {
        val cover = hasContentDescription("$TITLE, A. Writer")
        rule.waitUntil("seeded book", 15_000) { rule.onAllNodes(cover).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(cover).hold()
        rule.waitUntil("book page", 10_000) { rule.onAllNodes(hasText("Notes and highlights")).fetchSemanticsNodes().isNotEmpty() }

        rule.onNodeWithText("Notes and highlights").performClick()
        rule.onNodeWithText(NOTE_BODY).assertIsDisplayed().performClick()

        // Book has no EPUB on disk, so BookOpenTransitionHost leaves closedContent to Unavailable, then Back returns.
        rule.waitUntil("reader recovery", 10_000) { rule.onAllNodes(hasText("Choose a file")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Choose a file").assertIsDisplayed()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }

        rule.waitUntil("back on book page", 10_000) { rule.onAllNodes(hasText("Notes and highlights")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(NOTE_BODY).assertIsDisplayed()

        // Closing the book page forgets the expanded list, so reopening starts closed.
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitUntil("back on books", 10_000) { rule.onAllNodes(cover).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(cover).hold()
        rule.waitUntil("reopened book page", 10_000) { rule.onAllNodes(hasText("Notes and highlights")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(NOTE_BODY).assertDoesNotExist()
    }

    private companion object {
        const val MINE = "cafe0042"
        const val TITLE = "Harbor Return Book"
        const val NOTE_BODY = "Saved harbor reflection"
    }
}
