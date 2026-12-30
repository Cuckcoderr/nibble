package dev.readonmob.reader

import android.os.Build
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.backup.RestoreConflictChoice
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Run with -e roadmapLibraryReview true on a disposable emulator with an empty app. */
@RunWith(AndroidJUnit4::class)
class RoadmapLibraryFlowTest {
    @get:Rule
    val ui = createEmptyComposeRule()

    @Test
    fun previewSurvivesLayoutChangesAndClosesWhenOpeningBookDetails() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("roadmapLibraryReview") == "true")
        check(Build.HARDWARE in setOf("ranchu", "goldfish"))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as ReaderApplication
        val dao = app.database.readerDao()
        val staging = File(app.cacheDir, "review-${System.nanoTime()}")
        val fixture = runBlocking {
            check(dao.bookIds().isEmpty() && dao.allNotes().isEmpty() && dao.allJournalEntries().isEmpty())
            RoadmapBaselineFixtures.seedRoadmapBaselineLibrary(dao, app.epubImporter, staging)
        }
        val book = fixture.repeatedPhraseBook
        val checkReader = InstrumentationRegistry.getArguments().getString("roadmapReaderReview") == "true"
        val output = File(checkNotNull(app.getExternalFilesDir(null)), "roadmap-library")
        val evidence = RoadmapBaselineArtifacts(instrumentation, output)
        val title = RoadmapBaselineFixtures.REPEATED_BOOK_TITLE
        ActivityScenario.launch(MainActivity::class.java).use {
            ui.cover(title)
            evidence.capture("01-grid")
            ui.showBooksAsList()
            ui.onAllNodesWithContentDescription("Show saved place for $title").onFirst().performClick()
            visible("Your place · Chapter 1")
            evidence.capture("02-list-place")
            ui.onNodeWithText("Show covers").performClick()
            ui.cover(title)
            evidence.capture("03-covers")
            ui.cover(title).hold()
            visible("Resume")
            evidence.capture("04-details")
            ui.onNodeWithText("Resume").performClick()
            // The first tip covers the page, so TalkBack cannot reach the words behind it.
            visible("Reading controls")
            ui.onNodeWithText("Got it").performClick()
            visible(RoadmapBaselineFixtures.REPEATED_PARAGRAPH_TEXT)
            evidence.capture("05-reader")
            if (checkReader) {
                ui.onNodeWithText("Look up").performClick()
                ui.waitUntil(5_000) { ui.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
                ui.onNode(hasSetTextAction()).performTextReplacement("harbor")
                saveMeaning(evidence, "05e-reader-definition")
                // The close button must stay on screen above the keyboard.
                ui.onNodeWithContentDescription("Close").assertIsDisplayed()
                ui.waitUntil(5_000) {
                    runBlocking { dao.allVocabulary() }.any {
                        it.word.equals("harbor", ignoreCase = true) && it.bookId == book.id && it.startWord == 0
                    }
                }
                ui.onNodeWithContentDescription("Close").performClick()
                visible(RoadmapBaselineFixtures.REPEATED_PARAGRAPH_TEXT)
                ui.onNodeWithText("Reading controls").assertDoesNotExist()
            }
            val originalBookmarks = runBlocking { dao.allBookmarks() }
            val opening = originalBookmarks.single { it.label == "Opening bell buoy paragraph" }
            ui.onNodeWithText("Chapters").performClick()
            visible("Your place")
            evidence.capture("05a-chapters")
            ui.onNodeWithText("Bookmarks").performClick()
            val delete = hasContentDescription("Delete bookmark", substring = true)
            val open = hasClickAction() and hasCustomAction("Delete bookmark")
            ui.waitUntil(5_000) { ui.onAllNodes(open).fetchSemanticsNodes().isNotEmpty() }
            evidence.capture("05b-bookmarks")
            ui.onAllNodes(open)[originalBookmarks.filter { it.bookId == opening.bookId }.sortedBy { it.wordOffset }.indexOf(opening)].swipeToBin()
            ui.waitUntil(5_000) { ui.onAllNodes(delete).fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(delete).performClick()
            visible("Undo")
            ui.waitUntil(5_000) { runBlocking { dao.allBookmarks() } == originalBookmarks - opening }
            evidence.capture("05c-bookmark-undo")
            ui.onNodeWithText("Undo").performClick()
            ui.waitUntil(5_000) { runBlocking { dao.allBookmarks() } == originalBookmarks }
            ui.onNodeWithText("Bookmark removed").assertDoesNotExist()
            ui.onNodeWithContentDescription("Close").performClick()
            visible(RoadmapBaselineFixtures.REPEATED_PARAGRAPH_TEXT)
            ui.openReadingSettings()
            visible("Apply")
            evidence.capture("06-settings")
            ui.onNodeWithContentDescription("Close").performClick()
            visible("Notes")
            ui.onNodeWithText("Notes").performClick()
            visible("Note")
            ui.onNodeWithText("Note").performClick()
            visible("Save")
            evidence.capture("08-note")
            ui.onNodeWithContentDescription("Close").performClick()
            visible("Notes")
            ui.onRoot().performTouchInput { click(Offset(width * 0.85f, height * 0.72f)) }
            visible("Notes")
            visible(RoadmapBaselineFixtures.MARKED_PAGE_BREAK_LABEL)
            evidence.capture("09-next-passage")
            ui.onNodeWithContentDescription("Library").performClick()
            visible("Resume")
            ui.onNodeWithContentDescription("Back").performClick()
            ui.cover(title)
            ui.onNodeWithText("Resume").assertDoesNotExist()
            val archive = File(staging, "grid.zip")
            runBlocking { app.backupManager.exportBackupToFile(archive, includeEpubs = false) }
            ui.showBooksAsList()
            ui.onNodeWithText("Show covers").assertIsDisplayed()
            repeat(2) {
                runBlocking {
                    val backup = app.backupManager
                    backup.applyRestore(backup.previewBackupFromFile(archive), RestoreConflictChoice.KEEP_EXISTING)
                    check(dao.bookIds().size == 100)
                }
                ui.cover(title).assertIsDisplayed()
            }
            app.applyAppearance(app.appearance.value.copy(theme = AppTheme.DARK))
            ui.waitForIdle()
            evidence.capture("10-grid-dark")
            ui.onNodeWithText("Search").performClick()
            visible("Word or phrase")
            ui.onNodeWithText("Word or phrase").performTextReplacement(RoadmapBaselineFixtures.REPEATED_PHRASE)
            val found = hasContentDescription("Found in", substring = true)
            ui.waitUntil(10_000) { ui.onAllNodes(found).fetchSemanticsNodes().isNotEmpty() }
            evidence.capture("11-search-dark")
            if (checkReader) {
                val searchField = ui.onNode(hasSetTextAction())
                searchField.performTextReplacement("harbor")
                showDefine()
                ui.onNodeWithText("Define “harbor”").performClick()
                saveMeaning(evidence, "12-search-definition")
                ui.waitUntil(5_000) {
                    val entries = runBlocking { dao.allVocabulary() }.filter { it.word.equals("harbor", ignoreCase = true) }
                    entries.size == 2 && entries.single { it.bookId == null }.startWord == null
                }
                // Over Search the panel has no bar. Back, a tap above it and TalkBack's own dismiss close it.
                ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).performSemanticsAction(SemanticsActions.Dismiss)
                showDefine()
                ui.onNodeWithText("Books").performClick()
                ui.cover(title)
                val runId = runBlocking { dao.readingRuns(book.id).single().id }
                runBlocking { dao.addWordCredit(runId, 0, book.wordCount) }
                ui.cover(title).hold()
                visible("More")
                ui.onNodeWithText("More").performClick()
                visible("Mark as finished")
                ui.onNodeWithText("Mark as finished").performClick()
                visible("How you read it")
                evidence.capture("13-finish")
                ui.onNodeWithText("Put it on a shelf").performScrollTo().performClick()
                visible("Finished today")
                ui.onNodeWithContentDescription("End of Coastal Classics").performClick()
                visible("Done")
                evidence.capture("14-finish-shelves")
                ui.onNodeWithText("Done").performClick()
                val coastal = runBlocking { dao.shelves().single { it.name == "Coastal Classics" } }
                ui.waitUntil(5_000) { runBlocking { dao.shelfIdsForBook(book.id) }.contains(coastal.id) }
                check(runBlocking { dao.readingRuns(book.id).single().finishedAtMillis } != null)
            }
        }
    }

    private fun saveMeaning(evidence: RoadmapBaselineArtifacts, name: String) {
        val meanings = ui.onAllNodes(hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
        ui.waitUntil(15_000) { meanings.fetchSemanticsNodes().isNotEmpty() }
        meanings.onFirst().performScrollTo().performClick()
        evidence.capture(name)
        ui.onNodeWithText("Save").assertIsDisplayed().performClick()
        visible("See saved words")
        evidence.capture("$name-saved")
    }

    /** Without the keyboard, Define stands under the last result. */
    private fun showDefine() {
        val define = hasText("Define “harbor”")
        ui.waitUntil(20_000) {
            ui.onAllNodes(define).fetchSemanticsNodes().isNotEmpty() ||
                runCatching { ui.onNode(hasScrollToNodeAction()).performScrollToNode(define) }.isSuccess
        }
        ui.onNode(define).assertIsDisplayed()
    }

    private fun visible(text: String) {
        ui.waitUntil(10_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        ui.onAllNodesWithText(text).onFirst().assertIsDisplayed()
    }
}

private fun hasCustomAction(start: String) = SemanticsMatcher("has an action that starts with $start") { node ->
    node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label.startsWith(start) }
}
