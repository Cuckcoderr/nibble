package dev.readonmob.reader.notes

import dev.readonmob.reader.AndroidHostTest
import org.junit.experimental.categories.Category
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertTextContains
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.data.WritingDraftKind
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.text.ReaderSettings
import dev.readonmob.reader.text.TextChapter
import dev.readonmob.reader.text.TextParagraph
import dev.readonmob.reader.text.TextReaderScreen
import dev.readonmob.reader.text.TextReaderState
import dev.readonmob.reader.text.TextSlide
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class NotesAndJournalScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun recoversIdleDraftAndDoubleSaveCommitsItOnce() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<ReaderApplication>()
        val dao = app.database.readerDao()
        val section = runBlocking { dao.createJournalSection("Draft exercise") }
        val state = JournalUiState(listOf(JournalSectionGroup(section, emptyList())))
        val model = JournalViewModel(app)
        val restored = JournalViewModel(app)
        val slips = NotesViewModel(app)
        var current by androidx.compose.runtime.mutableStateOf(model)
        try {
            composeRule.setContent {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    JournalOverlays(current, state, NotesUiState(), slips, BookArt({ File("/nonexistent") }, emptyMap())) {}
                }
            }
            composeRule.runOnIdle { model.start(section.id) }
            composeRule.onNode(hasSetTextAction()).performTextInput("The last line of the chapter")
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodes(hasText("Draft saved.")).fetchSemanticsNodes().isNotEmpty()
            }
            val draft = runBlocking {
                app.annotationStore.observeDrafts(WritingDraftKind.JOURNAL_ENTRY).first()
                    .single { (it.payload as dev.readonmob.reader.data.WritingDraftPayload.JournalDraft).sectionId == section.id }
            }
            composeRule.runOnIdle { current = restored; restored.resume(draft, state.sections) }
            composeRule.onNode(hasSetTextAction()).assertTextContains("The last line of the chapter")
            composeRule.runOnIdle { restored.commit(); restored.commit() }
            composeRule.waitUntil(10_000) { restored.editor == null }
            runBlocking {
                assertEquals("The last line of the chapter", dao.journalEntries(section.id).single().reflection)
                assertEquals(null, app.annotationStore.getDraft(draft.id))
            }
        } finally {
            runBlocking { dao.deleteJournalSection(section.id) }
        }
    }

    @Test
    fun journalScreenDisplaysOrphanedLink() {
        val diary = JournalViewModel(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        diary.navigate(JournalLocation())
        var openedSource: Pair<String, Int>? = null
        val first = JournalSectionEntity(UUID.randomUUID().toString(), "Ideas", position = 0, createdAtMillis = 10)
        val second = JournalSectionEntity(UUID.randomUUID().toString(), "Quotes", position = 1, createdAtMillis = 20)
        val entry = JournalEntryEntity(
            id = UUID.randomUUID().toString(),
            sectionId = first.id,
            noteId = null,
            bookId = "b".repeat(64),
            startWord = 24,
            excerpt = "Quiet hills at dusk.",
            reflection = "Kept even after note deletion",
            position = 0,
            createdAtMillis = 30,
            updatedAtMillis = 30,
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                JournalScreen(
                    state = JournalUiState(
                        sections = listOf(
                            JournalSectionGroup(first, listOf(JournalEntryItem(entry, "Hill Novel", isOrphanedLink = true))),
                            JournalSectionGroup(second, emptyList()),
                        ),
                    ),
                    contentPadding = PaddingValues(),
                    diary = diary,
                    onDeleteEntry = {},
                    onOpenSource = { bookId, word -> openedSource = bookId to word },
                )
            }
        }

        composeRule.waitUntil(5_000) { diary.coverLoaded }
        composeRule.onNodeWithContentDescription("Ideas").performClick()
        composeRule.onNodeWithText("Kept even after note deletion").performClick()
        composeRule.onNodeWithText("Original note removed").assertIsDisplayed()
        composeRule.onNode(hasClickLabel("Open in the book")).performClick()
        assertEquals("b".repeat(64) to 24, openedSource)

        composeRule.onNodeWithText("Ideas").performClick()
    }

    @Test
    fun readerCreatesNoteWithDistinctExcerptAndTogglesBookmark() {
        var bookmarked = false
        var asked: ReaderNoteRequest? = null

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                TextReaderScreen(
                    state = TextReaderState.Ready(
                        bookId = "d".repeat(64),
                        bookTitle = "River Notes",
                        chapters = listOf(TextChapter(0, "One", 0, 10, "section-0.json")),
                        chapterIndex = 0,
                        previous = null,
                        current = TextSlide(listOf(TextParagraph("Rain tapped the glass.")), 0, 4),
                        next = null,
                        canGoBack = false,
                        canGoForward = false,
                        settings = ReaderSettings(),
                        isPreview = false,
                    ),
                    onClose = {},
                    onPrevious = {},
                    onNext = {},
                    onChapter = {},
                    onSettings = {},
                    onResumeHere = {},
                    onReturnToPlace = {},
                    onToggleBookmark = { bookmarked = true },
                    readerNoteEditor = { request, _ -> asked = request },
                )
            }
        }

        composeRule.onNodeWithContentDescription("Bookmark").performClick()
        assertTrue(bookmarked)

        // Notes opens the wheel for the whole slide, and Note stands in its middle.
        composeRule.onNodeWithText("Notes").performClick()
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Note").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Note").performClick()
        composeRule.waitForIdle()
        assertEquals("d".repeat(64) to 0, asked?.bookId to asked?.startWord)
    }
}
