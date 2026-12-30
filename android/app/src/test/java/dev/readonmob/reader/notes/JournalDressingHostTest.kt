package dev.readonmob.reader.notes

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.ReaderTheme
import dev.readonmob.reader.data.JournalLook
import dev.readonmob.reader.data.observeJournalBooks
import dev.readonmob.reader.readerColorScheme
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class JournalDressingHostTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val was = JournalLook("days", "navy")
    private var look by mutableStateOf(was)
    private var name by mutableStateOf("Days")
    private val stored = mutableListOf<String>()

    private fun book() = JournalBookCard("days", name, look.cloth)

    private fun showPage() = rule.setContent {
        ReaderTheme(readerColorScheme(dark = false)) {
            Box(Modifier.requiredSize(390.dp, 780.dp)) {
                JournalCoverScreen(book(), failed = false, { look = look.copy(cloth = it) }, { stored += look.cloth }, { name = it }, {})
            }
        }
    }

    @Test
    fun nameOpensTheFieldAndTheBookTakesTheNewName() {
        showPage()
        rule.onNodeWithText("Name").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("Long days")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        assertEquals("Long days", name)
    }

    /** The first journal: its cover, the first entry, and then the journal's own page. */
    @Test
    fun theFirstJournalIsDressedBeforeItsFirstEntryAndSaveShowsTheJournal() {
        val app = ApplicationProvider.getApplicationContext<ReaderApplication>()
        val dao = app.database.readerDao()
        val books = { runBlocking { app.database.observeJournalBooks().first() } }
        runBlocking { dao.journalSections().forEach { dao.deleteJournalSection(it.id) } }
        val model = JournalViewModel(app)
        model.navigate(JournalLocation())
        val annotations = AnnotationsViewModel(app)
        val slips = NotesViewModel(app)
        rule.setContent {
            val state by annotations.journalState.collectAsState()
            ReaderTheme(readerColorScheme(dark = false)) {
                JournalScreen(state, PaddingValues(), model, {}, { _, _ -> })
                JournalOverlays(model, state, NotesUiState(), slips, BookArt({ File("/nonexistent") }, emptyMap())) {}
            }
        }
        fun soon(what: () -> Boolean) = rule.waitUntil(10_000) { rule.waitForIdle(); what() }
        fun shows(words: String) = rule.onAllNodes(hasText(words)).fetchSemanticsNodes().isNotEmpty()
        try {
            soon { shows("Write your first entry") }
            rule.onNodeWithText("Write your first entry").performClick()
            soon { model.dressing != null }
            rule.waitForIdle()
            rule.onNodeWithTag("large_book").assertIsDisplayed()
            assertNull("The writing page does not come first", model.editor)
            rule.onNodeWithText("Done").performClick()
            soon { model.editor != null }
            rule.onNode(hasSetTextAction()).performTextInput("The first page")
            soon { model.editor?.canCommit == true }
            rule.onNodeWithText("Save").performClick()
            soon { model.editor == null && model.newEntry == null }
            rule.onNodeWithText("The first page").assertIsDisplayed()
            rule.onNodeWithText("Edit").assertDoesNotExist()

            // A long journal: the page moves to the entry that was just written.
            val id = books().single().section.id
            runBlocking { repeat(20) { dao.addJournalEntry(id, "Older page $it") } }
            rule.onNodeWithText("Write").performClick()
            soon { model.editor != null }
            rule.onNode(hasSetTextAction()).performTextInput("The newest page")
            soon { model.editor?.canCommit == true }
            rule.onNodeWithText("Save").performClick()
            soon { model.editor == null && model.newEntry == null }
            rule.onNodeWithText("The newest page").assertIsDisplayed()
        } finally {
            runBlocking { books().forEach { dao.deleteJournalSection(it.section.id) } }
        }
    }

    @Test
    fun aFingerOnTheWheelPicksAnyColorAndOnlyTheLastOneIsStored() {
        showPage()
        rule.onNodeWithText("Color").assertIsDisplayed()
        for (gone in listOf("Cloth", "Stamp", "Edge", "Stickers")) rule.onNodeWithText(gone).assertDoesNotExist()
        rule.onNodeWithTag("color_light").performTouchInput { click(Offset(width / 2f, 1f)) }
        rule.onNodeWithTag("color_wheel").performTouchInput {
            down(center)
            moveTo(Offset(width * 0.75f, height / 2f))
            moveTo(Offset(width - 1f, height / 2f))
        }
        rule.waitForIdle()
        assertEquals("The book follows the finger", "#FF0000", look.cloth.replace(Regex("#FF0[0-9A-F]0[0-9A-F]"), "#FF0000"))
        assertEquals("Nothing more is stored while the finger is down", 1, stored.size)
        rule.onNodeWithTag("color_wheel").performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(look.cloth, stored.last())
        assertEquals(2, stored.size)
        rule.onNodeWithContentDescription("Green").performClick()
        assertEquals("forest", look.cloth)
        assertEquals("forest", stored.last())
    }
}
