package dev.readonmob.reader.notes

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.ReaderTheme
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.swipeToBin
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/** Deleting in the Journal with a way back, and the order of the journal books. Invented data only. */
@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class JournalUndoAndOrderTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<ReaderApplication>()
    private val dao = app.database.readerDao()
    private var section = ""
    private val bookId = "e".repeat(64)

    @After
    fun clean() = runBlocking {
        if (section.isNotEmpty()) dao.deleteJournalSection(section)
        app.database.openHelper.writableDatabase.execSQL("DELETE FROM books WHERE id = '$bookId'")
        JournalViewModel(app).navigate(JournalLocation())
    }

    private fun soon(what: () -> Boolean) = rule.waitUntil(10_000) { rule.waitForIdle(); what() }

    private fun entries() = runBlocking { dao.journalEntries(section) }

    /** Two entries. The second one has a note about a passage. */
    private fun open(): JournalViewModel {
        runBlocking {
            dao.insertBookIgnore(BookEntity(bookId, "Harbor", "A. Writer", wordCount = 100, importedAtMillis = 1L))
            val note = NoteEntity(UUID.randomUUID().toString(), bookId, 10, 14, "the quiet quay", "Mind the tide", 1L, 1L)
            dao.addNote(note)
            section = dao.createJournalSection("Days").id
            dao.addJournalEntry(section, "Walked home")
            dao.addJournalEntry(section, "I waited here once", noteId = note.id, bookId = bookId, startWord = 10, excerpt = "the quiet quay")
        }
        val model = JournalViewModel(app)
        model.navigate(JournalLocation(section, open = true))
        val annotations = AnnotationsViewModel(app)
        rule.setContent {
            val state by annotations.journalState.collectAsState()
            ReaderTheme(readerColorScheme(dark = false)) { JournalScreen(state, PaddingValues(), model, onOpenSource = { _, _ -> }) }
        }
        soon { model.coverLoaded && rule.onAllNodesText("Walked home") == 1 }
        return model
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesText(words: String) = onAllNodes(hasText(words)).fetchSemanticsNodes().size

    @Test
    fun theEntryPageShowsTheNoteOnOneSlipAndItsBinHasUndo() {
        val model = open()
        rule.onNodeWithText("I waited here once").performClick()
        rule.waitForIdle()
        // The passage, the note and the book are one thing to tap.
        rule.onNode(hasText("the quiet quay") and hasText("Mind the tide") and hasText("Harbor") and hasClickAction()).assertIsDisplayed()
        for (gone in listOf("From your note", "Reflection", "Open in the book", "Delete")) assertEquals(gone, 0, rule.onAllNodesText(gone))
        val before = entries()
        rule.onNodeWithContentDescription("Delete entry").performClick()
        soon { entries().size == 1 }
        soon { model.location.entry == before[0].id }
        rule.onNodeWithText("Undo").performClick()
        soon { entries() == before }
    }

    @Test
    fun aLinkedNoteGivesTheSlipTheColorItHasInNotes() {
        val note = NoteEntity("n", "b", 1, 2, "x", "y", 1L, 1L, categoryId = "ideas")
        val honey = dev.readonmob.reader.data.BookCategory("ideas", "Ideas", HighlightMarker.HONEY)
        val colors = noteMarkerColors(listOf(note), emptyList(), dev.readonmob.reader.data.BookCategories(emptyMap(), listOf(honey)))
        assertEquals(HighlightMarker.HONEY, colors["n"])
        assertNotEquals(HighlightMarker.SKY, colors["n"])
    }

    @Test
    fun theBinInTheListDeletesAnEntryAndUndoBringsBackTheSameOne() {
        open()
        val before = entries()
        rule.onNodeWithText("I waited here once").swipeToBin()
        rule.waitForIdle()
        assertEquals("The swipe alone deletes nothing", before, entries())
        rule.onNodeWithContentDescription("Delete entry").performClick()
        soon { entries().size == 1 }
        rule.onNodeWithText("Entry deleted.").assertIsDisplayed()
        rule.onNodeWithText("Undo").performClick()
        soon { entries().size == 2 }
        assertEquals("With its note, book, place and dates", before, entries())
        soon { rule.onAllNodesText("I waited here once") == 1 }
        assertEquals(0, rule.onAllNodesText("Undo"))
    }

    /** There is no button for it. The words and the empty page under them open the entry for writing. */
    @Test
    fun aTapOnTheWordsOrOnTheEmptyPageUnderThemOpensTheEntryForWriting() {
        val model = open()
        rule.onNodeWithText("Walked home").performClick()
        soon { model.location.entry != null }
        assertEquals(0, rule.onAllNodesText("Edit"))
        rule.onNodeWithText("Walked home").performClick()
        soon { model.editor?.value?.text?.toString() == "Walked home" }
        rule.runOnIdle { model.flush(leave = true) }
        soon { model.editor == null }
        rule.onRoot().performTouchInput { click(Offset(centerX, height * 0.8f)) }
        soon { model.editor?.value?.text?.toString() == "Walked home" }
        rule.runOnIdle { model.discard() }
        soon { model.editor == null }
    }

    @Test
    fun aDraftGoesToTheBinAndComesBackWithItsWords() {
        val model = open()
        rule.runOnIdle {
            model.start(section)
            model.editor!!.value.edit { append("A thought to keep") }
            model.flush(leave = true)
        }
        fun drafts() = runBlocking { app.annotationStore.observeDrafts(dev.readonmob.reader.data.WritingDraftKind.JOURNAL_ENTRY).first() }
        soon { model.editor == null && rule.onAllNodesText("A thought to keep") == 1 }
        val before = drafts()
        rule.onNodeWithText("A thought to keep").swipeToBin()
        rule.onNodeWithContentDescription("Delete draft").performClick()
        soon { drafts().size == before.size - 1 }
        rule.onNodeWithText("Undo").performClick()
        soon { drafts().toSet() == before.toSet() }
        runBlocking { before.forEach { app.annotationStore.discardDraft(it.id) } }
    }

    @Test
    fun aSwipeDownOnAnEntryGoesToItsJournalAndTheNextOneShutsIt() {
        val model = open()
        rule.onNodeWithText("Walked home").performClick()
        soon { model.location.entry != null }
        val down = { rule.onRoot().performTouchInput { swipe(Offset(centerX, height * 0.35f), Offset(centerX, height * 0.85f), 250) } }
        down()
        soon { model.location == JournalLocation(section, open = true) }
        rule.onNodeWithText("I waited here once").assertIsDisplayed()
        down()
        soon { model.location.section == null }
        rule.onNodeWithContentDescription("Days").assertIsDisplayed()
        // It opens the same way, and a tap on the inside of the cover shuts it too.
        rule.onNodeWithContentDescription("Days").performClick()
        soon { model.location.section == section }
        rule.onNodeWithContentDescription("Close the journal").performClick()
        soon { model.location.section == null }
        rule.onNodeWithContentDescription("Days").assertIsDisplayed()
    }

    @Test
    fun aHeldJournalMovesWithTheFingerAndStaysThere() {
        val model = open()
        rule.runOnIdle { model.navigate(JournalLocation()) }
        val before = rule.onNodeWithContentDescription("Days").getUnclippedBoundsInRoot()
        rule.onNodeWithContentDescription("Days").performTouchInput {
            down(center)
            advanceEventTime(900)
            repeat(5) { moveBy(Offset(12.dp.toPx(), 16.dp.toPx())) }
        }
        rule.waitForIdle()
        // Only the drawn layer follows the finger. The shelf is built and stored once, at the end.
        assertEquals("Stored under the finger", null, model.bookLooks[section]?.place)
        rule.onNodeWithContentDescription("Days").performTouchInput { up() }
        soon { model.bookLooks[section]?.place != null }
        rule.waitForIdle()
        val after = rule.onNodeWithContentDescription("Days").getUnclippedBoundsInRoot()
        assertEquals("To the side", 60f, (after.left - before.left).value, 6f)
        assertEquals("Down", 80f, (after.top - before.top).value, 6f)
        assertEquals("It opens nothing", null, model.location.section)
    }
}
