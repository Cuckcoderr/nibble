package dev.readonmob.reader

import android.os.Build
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.notes.NotePaperPalette
import dev.readonmob.reader.notes.QUOTE_EXCERPT_EDITOR_TAG
import dev.readonmob.reader.text.FanGeometry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val FAN = "category_fan"

/** Opt in with -e roadmapAnnotationReview true on a disposable, empty emulator. */
@RunWith(AndroidJUnit4::class)
class RoadmapAnnotationFlowTest {
    @get:Rule
    val ui = createEmptyComposeRule()

    private val paragraph = RoadmapBaselineFixtures.REPEATED_PARAGRAPH_TEXT
    private val excerpt = RoadmapBaselineFixtures.REPEATED_PHRASE
    private val second = paragraph.lastIndexOf(excerpt)
    private val privateWriting = "My private thought about Nora's route."

    @Test
    fun secondOccurrenceSurvivesDraftRecoveryAndQuoteEditing() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("roadmapAnnotationReview") == "true")
        check(Build.HARDWARE in setOf("ranchu", "goldfish"))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as ReaderApplication
        val db = app.database
        val dao = db.readerDao()
        val staging = File(app.cacheDir, "annotation-review-${System.nanoTime()}")
        val book = runBlocking {
            check(dao.bookIds().isEmpty() && dao.allNotes().isEmpty() && dao.allJournalEntries().isEmpty())
            RoadmapBaselineFixtures.seedRoadmapBaselineLibrary(dao, app.epubImporter, staging).repeatedPhraseBook
        }
        val expected = RoadmapBaselineFixtures.findPhraseOccurrencesInIndex(
            app.epubImporter.indexDirectory(book.id), excerpt,
        ).single { it.occurrenceNumber == 2 }
        val evidence = RoadmapBaselineArtifacts(
            instrumentation, File(checkNotNull(app.getExternalFilesDir(null)), "roadmap-annotations"),
        )
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                ui.cover(book.title).hold()
                tap("Resume")
                waitFor("Reading controls")
                ui.onNodeWithText("Got it").performClick()
                waitFor(paragraph)
                val initialLine = ui.onNodeWithText(paragraph).fetchSemanticsNode().boundsInRoot.top
                selectSecondOccurrence()
                ui.waitUntil(5_000) { ui.onAllNodesWithTag(FAN).fetchSemanticsNodes().isNotEmpty() }
                assertLinePosition(initialLine)
                evidence.capture("01-selection")
                tapHabits()
                val marks = db.highlightDao()
                ui.waitUntil(8_000) { runBlocking { marks.forBook(book.id) }.size == 1 }
                val mark = runBlocking { marks.forBook(book.id) }.single()
                check(mark.startChapterIndex == expected.chapterIndex && mark.markerId == "sage") { "$mark is not $expected" }
                check(mark.startCharOffset == expected.charStart && mark.endCharOffset == expected.charEndExclusive) { "$mark is not $expected" }
                check(mark.startWord == expected.startWord && mark.endWordExclusive == expected.endWordExclusive) { "$mark is not $expected" }
                ui.waitUntil(8_000) { ui.onAllNodesWithTag(FAN).fetchSemanticsNodes().isEmpty() }
                waitFor("Marked as Habits")
                assertLinePosition(initialLine)
                evidence.capture("02-highlight")
                inspectMark()
                evidence.capture("03-inspector")
                tap("Note")
                waitFor("Save")
                ui.onNodeWithContentDescription("Your note").performTextReplacement(privateWriting)
                ui.waitUntil(8_000) { runBlocking { db.writingDraftDao().all() }.any { privateWriting in it.payloadJson } }
                evidence.capture("04-draft")
                ui.onNodeWithContentDescription("Close").performClick()
                waitFor(paragraph)
                check(runBlocking { db.writingDraftDao().all() }.size == 1)
                scenario.recreate()
                waitFor(paragraph)
                inspectMark()
                tap("Note")
                evidence.capture("05-recover")
                waitFor(privateWriting)
                tap("Save")
                ui.waitUntil(8_000) { runBlocking { marks.byId(mark.id) }?.noteId != null }
                val noteId = runBlocking { marks.byId(mark.id) }?.noteId
                val note = runBlocking { dao.allNotes() }.single { it.id == noteId }
                check(note.startWord == mark.startWord && note.endWordExclusive == mark.endWordExclusive)
                check(note.paperTone == NotePaperPalette.USE_CATEGORY_COLOR && note.excerpt == excerpt && note.body == privateWriting)
                check(runBlocking { db.writingDraftDao().all() }.isEmpty())
                ui.waitUntil(8_000) { ui.onAllNodesWithText("Save").fetchSemanticsNodes().isEmpty() }
                waitFor("Notes")
                waitFor(paragraph)
                evidence.capture("05a-saved")
                inspectMark()
                tap("More")
                tap("Quote picture")
                waitFor("Quote picture")
                evidence.capture("06-quote")
                ui.onNodeWithText("Square").performScrollTo().performClick()
                ui.onNodeWithContentDescription("Next look: Beside the book").performClick()
                ui.onNodeWithText("Edit the words").performScrollTo().performClick()
                val field = ui.onNodeWithTag(QUOTE_EXCERPT_EDITOR_TAG)
                field.performScrollTo().assertIsDisplayed()
                check(ui.onAllNodesWithText(privateWriting, substring = true).fetchSemanticsNodes().isEmpty())
                waitFor(excerpt)
                field.performTextReplacement("glass compass")
                ui.onNodeWithText("Done").performClick()
                ui.onNodeWithText("Share").assertIsDisplayed()
                evidence.capture("07-quote-actions")
                ui.onNodeWithContentDescription("Close").performClick()
                waitFor(paragraph)
                check(runBlocking { dao.allNotes() }.single { it.id == noteId } == note)
                check(runBlocking { marks.forBook(book.id) }.single().id == mark.id)
                ui.onNodeWithContentDescription("Library").performClick()
                waitFor("Resume")
                ui.onNodeWithContentDescription("Back").performClick()
                ui.cover(book.title)
                tap("Notes")
                waitFor(privateWriting)
                evidence.capture("08-notes")
                tap("Highlights")
                waitFor(privateWriting)
                evidence.capture("09-highlights")
            } catch (error: Throwable) {
                evidence.capture("failure")
                throw error
            }
        }
    }

    private fun waitFor(label: String) {
        ui.waitUntil(10_000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(label: String) {
        waitFor(label)
        ui.onNodeWithText(label).assertIsDisplayed().performClick()
    }

    private fun tapHabits() = ui.onNodeWithTag(FAN).performTouchInput {
        val (x, y) = WheelGeometry.point(FanGeometry.WORD, FanGeometry.ring(6).middle(1), leftHanded = false)
        click(Offset(width + x * density, height - (FanGeometry.lift(0f) - y) * density))
    }

    private fun glyph(index: Int): Offset {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = ui.onNodeWithText(paragraph).fetchSemanticsNode()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single().getBoundingBox(index).center
    }

    private fun selectSecondOccurrence() {
        check(second > paragraph.indexOf(excerpt))
        val start = glyph(second + 2)
        val end = glyph(second + excerpt.length - 2)
        ui.onNodeWithText(paragraph).performTouchInput {
            down(start)
            moveTo(start, delayMillis = viewConfiguration.longPressTimeoutMillis + 100L)
            for (step in 1..8) moveTo(start + (end - start) * (step / 8f), delayMillis = 16L)
            up()
        }
    }

    private fun assertLinePosition(initialTop: Float) {
        val top = ui.onNodeWithText(paragraph).fetchSemanticsNode().boundsInRoot.top
        check(kotlin.math.abs(initialTop - top) < 1f) { "Text moved from $initialTop to $top px" }
    }

    private fun inspectMark() {
        val target = glyph(second + 2)
        ui.onNodeWithText(paragraph).performTouchInput {
            // Semantics actions in the editor do not advance the injected gesture clock.
            advanceEventTime(viewConfiguration.doubleTapTimeoutMillis + 100L)
            click(target)
        }
        waitFor("Remove")
    }
}
