package dev.readonmob.reader.profile

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.library.BookMark
import dev.readonmob.reader.notes.NoteSlip
import dev.readonmob.reader.readerColorScheme
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class KeptScreensTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val today = LocalDate.of(2026, 12, 22).toEpochDay()
    private val done = mutableListOf<String>()

    private fun book(id: Int) = FinishedBook("b$id", "Book $id", "Author $id", 90_000, if (id == 0) 2 else 1, 1_000L - id)

    private fun showKept(page: KeptPage) = composeRule.setContent {
        MaterialTheme(readerColorScheme(dark = false)) {
            val books = KeptBookActions({ File("/nonexistent") }, { done += "open $it" }, { done += "about $it" })
            KeptTab(
                page, SavedWords(), ProfileUiState(progress = Progress(today, ZoneOffset.UTC, emptyList(), emptyList(), emptyList(), emptyList(), today * 86_400_000L + 1)), rememberLazyListState(),
                KeptActions(books, { emptyMap() }, { id, word -> done += "passage $id $word" }, { done += "word $it" }, { done += it }),
            )
        }
    }

    private fun scrollTo(text: String) = composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))

    private val words = WordCounts.entries(listOf(VocabularyEntity("w", "sanguine", "en", null, "adjective \u00b7 Cheerful and hopeful", "b0", 5, 1)))

    @Test
    fun anEmptyKeptSaysWhatWillBeHereAndKeepsItsRows() {
        showKept(KeptPage(null, emptyList(), emptyMap(), emptyMap()))
        composeRule.onNodeWithText("What you mark, finish and save will be here.").assertIsDisplayed()
        composeRule.onNodeWithText("Goals").assertIsDisplayed()
        composeRule.onNodeWithText("Books you finished").assertDoesNotExist()
    }

    private fun finished(marks: List<FinishedMark>, saved: List<SavedWord>, again: Boolean) =
        FinishedPage(book(0), LastReading(today - 40, today - 2, 13 * 3_600_000L, 2), null, emptyList(), marks, saved, emptyList(), again)

    private fun showFinished(page: FinishedPage) = composeRule.setContent {
        MaterialTheme(readerColorScheme(dark = false)) {
            val use = FinishedActions(
                { File("/nonexistent") }, { null }, { "women feel just as men feel" }, { id, word -> done += "passage $id $word" }, { done += "word $it" }, { done += "again $it" }, { done += "keep $it" },
            )
            FinishedBookPage(page, today, PaddingValues(), {}, use)
        }
    }

    @Test
    fun aFinishedBookOpensItsMarksAndWordsAndStartsAgain() {
        val mark = HighlightEntity("m", "m", "b0", 70, 75, 0, 0, 0, 0, 0, 9, "honey", null, 1, 1)
        showFinished(finished(listOf(FinishedMark(BookMark("m", 70, mark, null), HighlightMarker.HONEY, "Freedom")), words, again = false))
        composeRule.onNodeWithText("13 h of reading", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("women feel just as men feel", substring = true).performClick()
        scrollTo("Cheerful and hopeful")
        composeRule.onNodeWithText("sanguine", substring = true).performClick()
        composeRule.onNodeWithText("Journal entries").assertDoesNotExist()
        scrollTo("Read it again")
        composeRule.onNodeWithText("Read it again").performClick()
        composeRule.runOnIdle { assertEquals(listOf("passage b0 70", "word sanguine", "again b0"), done) }
    }

    @Test
    fun aFinishedBookOpensAFullJournalEntryWithoutLeavingThePage() {
        val entry = JournalEntryEntity(
            "entry", "journal", bookId = "b0", startWord = 7, excerpt = "A gull answered.",
            reflection = "I waited for the sea.", position = 0, createdAtMillis = today * 86_400_000L,
            updatedAtMillis = today * 86_400_000L,
        )
        showFinished(finished(emptyList(), emptyList(), again = false).copy(journal = listOf(entry)))
        scrollTo(entry.reflection)
        composeRule.onNodeWithText(entry.reflection).performClick()
        composeRule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Journal entry")).assertIsDisplayed()
        composeRule.onNodeWithText("22 December").assertIsDisplayed()
        composeRule.onNodeWithText("A gull answered.").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(emptyList<String>(), done) }
    }

    @Test
    fun aBookThatIsBeingReadAgainKeepsItsPlace() {
        showFinished(finished(emptyList(), emptyList(), again = true))
        composeRule.onNodeWithText("Notes and highlights").assertDoesNotExist()
        composeRule.onNodeWithText("Resume").performClick()
        composeRule.runOnIdle { assertEquals(listOf("keep b0"), done) }
    }

    /**
     * The five slips of the approved picture on the phone it is compared with, 390 dp wide with 443 dots to the inch. Another
     * density rounds the letters to other widths, and then a line can break elsewhere.
     */
    @Test
    fun theSlipsHaveTheDrawnLinesAndHeights() {
        val drawn = listOf(
            listOf("There was no possibility of taking", "a walk that day."), listOf("women feel just as men feel"), listOf("I am no bird; and no net", "ensnares me"),
            listOf("I would always rather be happy", "than dignified"), listOf("Reader, I married him."),
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(443f / 160)) {
                MaterialTheme(readerColorScheme(dark = false)) {
                    Column(Modifier.requiredWidth(334.dp)) {
                        drawn.forEachIndexed { i, it -> NoteSlip(HighlightMarker.SKY, it.joinToString(" "), null, "Mood", {}, Modifier.testTag("slip-$i"), large = true) }
                    }
                }
            }
        }
        val found = drawn.map { lines ->
            val results = mutableListOf<TextLayoutResult>()
            composeRule.onNodeWithText(lines.joinToString(" "), useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
            val layout = results.single()
            (0 until layout.lineCount).map { layout.layoutInput.text.substring(layout.getLineStart(it), layout.getLineEnd(it, true)).trim() }
        }
        assertEquals(drawn, found)
        val heights = drawn.indices.map { composeRule.onNodeWithTag("slip-$it").fetchSemanticsNode().size.height * 160f / 443 }
        drawn.forEachIndexed { i, lines -> assertEquals(27f * lines.size + 50, heights[i], 1f) }
        assertEquals("All five, measured in the picture", 465.3f, heights.sum(), 1.2f)
    }

    @Test
    fun keptOpensThePassageABookAndTheRestOfTheBooks() {
        val marked = LocalDate.of(2025, 6, 2).toEpochDay()
        showKept(KeptPage(KeptPassage("b1", 40, "I am no bird", marked, HighlightMarker.HONEY, "Jane Eyre"), List(9, ::book), emptyMap(), emptyMap()))
        composeRule.onNodeWithText("2025", substring = true).assertIsDisplayed().performClick()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasContentDescription("Book 0, Author 0, Finished 2 times"))
        composeRule.onNodeWithContentDescription("Book 0, Author 0, Finished 2 times").performClick()
        composeRule.onNodeWithContentDescription("Book 1, Author 1").performTouchInput { longClick() }
        composeRule.onNodeWithContentDescription("Book 7, Author 7").assertDoesNotExist()
        scrollTo("All 9 books")
        composeRule.onNodeWithText("All 9 books").performClick()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasContentDescription("Book 8, Author 8"))
        scrollTo("Goals")
        composeRule.onNodeWithText("Goals").performClick()
        composeRule.runOnIdle { assertEquals(listOf("passage b1 40", "open b0", "about b1", ProfilePages.GOALS), done) }
    }
}
