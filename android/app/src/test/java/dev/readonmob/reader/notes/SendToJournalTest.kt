package dev.readonmob.reader.notes

import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.FreshApplicationRule
import org.junit.experimental.categories.Category
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.MainActivity
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.createJournalBook
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class SendToJournalTest {
    // Wrap the Compose rule so the factory is reset before MainActivity starts.
    @get:Rule(order = -2) val freshApplication: org.junit.rules.TestRule = FreshApplicationRule()
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val app get() = rule.activity.application as ReaderApplication
    private val book = BookEntity("5e4d".padEnd(64, '0'), "The sea wall", "Ada Moss", 90_000, 1)
    private val names = listOf("Winter walks", "Letters")
    private val made = mutableListOf<String>()

    @Before
    fun seed() = runBlocking {
        val dao = app.database.readerDao()
        dao.insertBookIgnore(book)
        val now = System.currentTimeMillis()
        dao.addNote(NoteEntity(UUID.randomUUID().toString(), book.id, 10, 15, "the passage", "The wall is wet.", now, now, null, false, false))
        names.forEach { made += app.database.createJournalBook(it).id }
    }

    @After
    fun cleanUp() = runBlocking {
        made.forEach { app.database.readerDao().deleteJournalSection(it) }
        app.database.openHelper.writableDatabase.execSQL("DELETE FROM books WHERE id = '${book.id}'")
    }

    private fun waitFor(text: String) = rule.waitUntil(text, 10_000) { rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    /** The question once lay under the page, so the reader saw nothing at all. A real touch must reach it. */
    @Test
    fun aNoteAsksWhichJournalAndGoesToTheChosenOne() {
        rule.onNodeWithText("Notes").performClick()
        waitFor("The wall is wet.")
        rule.onNodeWithText("The wall is wet.", substring = true).performClick()
        waitFor("Send to journal")
        rule.onNodeWithText("Send to journal").performScrollTo().performClick()
        val letters = hasContentDescription("Letters")
        rule.waitUntil("the journals", 10_000) { rule.onAllNodes(letters).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        rule.onNode(letters).performClick()
        waitFor("Add from Notes")
        rule.onNodeWithText("Letters", substring = true).assertExists()
    }
}
