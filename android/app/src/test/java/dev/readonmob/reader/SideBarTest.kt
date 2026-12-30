package dev.readonmob.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookmarkEntity
import dev.readonmob.reader.data.CategoryChange
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.MovedMarks
import dev.readonmob.reader.lookup.DictionaryLookupOutcome
import dev.readonmob.reader.lookup.LookupScreen
import dev.readonmob.reader.notes.NoteEditorSessionState
import dev.readonmob.reader.notes.NoteEditorSnapshot
import dev.readonmob.reader.notes.NotePanel
import dev.readonmob.reader.notes.NotePanelActions
import dev.readonmob.reader.notes.ReaderNoteRequest
import dev.readonmob.reader.text.ChaptersScreen
import dev.readonmob.reader.text.HighlightUndo
import dev.readonmob.reader.text.HighlightUndoBanner
import dev.readonmob.reader.text.MarkUndoBar
import dev.readonmob.reader.text.NotePassage
import dev.readonmob.reader.text.ReaderSettings
import dev.readonmob.reader.text.TextChapter
import dev.readonmob.reader.text.TextParagraph
import dev.readonmob.reader.text.TextReaderState
import dev.readonmob.reader.text.TextSlide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

private const val WIDTH = 832f

/** A phone on its side with three buttons has their bar at one edge. Nothing to read or touch stands under it. */
@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class SideBarTest {
    @get:Rule
    val ui = createComposeRule()

    private var bar by mutableStateOf(Bar.NONE)
    private var density = 1f

    @Test
    fun theBinOfABookmarkStandsBesideTheBarAndDeletes() {
        var deleted = 0
        val chapters = List(12) { TextChapter(it, "Watch ${it + 1}", it * 10, 10, "section-$it.json") }
        val state = TextReaderState.Ready(
            bookId = "a".repeat(64), bookTitle = "Harbor Notes", chapters = chapters, chapterIndex = 0, previous = null,
            current = TextSlide(listOf(TextParagraph("Opening passage.")), 0, 2), next = null, canGoBack = false, canGoForward = true,
            settings = ReaderSettings(), isPreview = false,
        )
        val bookmark = BookmarkEntity("11111111-1111-1111-1111-111111111111", state.bookId, 5, "First spot", 1L)
        show { ChaptersScreen(state, listOf(bookmark), { null }, {}, {}, {}, { deleted++ }, {}, {}, {}) }

        bar = Bar.RIGHT
        val row = right(ui.onNodeWithText("Watch 2", useUnmergedTree = true))
        assertTrue("A chapter's row ends at $row", row <= WIDTH - 47.5f)
        ui.onNodeWithText("Bookmarks").performClick()
        ui.onNodeWithText("First spot").swipeToBin()
        bar = Bar.NONE
        assertEquals("The bin without a bar", WIDTH - 15f, right(bin()), 1f)
        bar = Bar.LEFT
        assertEquals("The bin with the bar on the other side", WIDTH - 15f, right(bin()), 1f)
        for (words in listOf("Chapters", "First spot", "Back to your place")) {
            // The open row stands 56 beside its place.
            val start = left(ui.onNodeWithText(words)) + if (words == "First spot") 56f else 0f
            assertTrue("$words starts at $start", start >= 47.5f)
        }
        bar = Bar.RIGHT
        val end = right(bin())
        assertTrue("The bin ends at $end", end <= WIDTH - 47.5f)
        bin().performClick()
        assertEquals(1, deleted)
    }

    @Test
    fun undoAfterAHighlightStandsBesideTheBar() {
        val banner = HighlightUndoBanner(BookCategory("a", "Ideas", HighlightMarker.HONEY), HighlightUndo.Move(MovedMarks()))
        show { MarkUndoBar(banner, leftHanded = false, thumbLabelEdge = 80.dp, previewHeight = null, onUndo = {}, onGone = {}) }

        val edge = right(ui.onNodeWithText("Undo"))
        assertTrue("Undo leaves room for the thumb-side tab", edge <= WIDTH - 96f)
        bar = Bar.RIGHT
        assertEquals(edge - 48f, right(ui.onNodeWithText("Undo")), 1f)
        bar = Bar.LEFT
        assertEquals(edge, right(ui.onNodeWithText("Undo")), 1f)
        assertTrue(left(ui.onNodeWithText("Marked as Ideas.")) >= 47.5f)
    }

    @Test
    fun thePassageOverANewNoteStandsBesideTheBar() {
        val words = "The silver lantern lit the dark harbor quay. ".repeat(20).trim()
        val slide = TextSlide(listOf(TextParagraph(words)), 0, words.split(' ').size)
        val session = NoteEditorSessionState(
            bookId = "a".repeat(64), startWord = 0, endWordExclusive = 0, noteId = null, baseRevisionMillis = null,
            linkedHighlightIds = emptyList(), draftId = null, draftUpdatedAtMillis = null, includeSelection = false, excerpt = "",
            starred = false, isQuote = false, paperTone = null, baseline = NoteEditorSnapshot(false, "", "", null, false, false, null),
            body = "", categoryId = null, textsLoaded = 0,
        )
        val actions = NotePanelActions({}, {}, {}, {}, {}, { CategoryChange.Missing }, {}, {})
        show {
            NotePanel(session, emptyList(), "Harbor", dark = false, leftHanded = false, asksOverlap = false, actions = actions) { color, modifier ->
                NotePassage(slide, ReaderNoteRequest(session.bookId, 0, 0, ""), color, emptyList(), ReaderSettings(), modifier)
            }
        }

        val passage = { ui.onNodeWithText(words, useUnmergedTree = true) }
        val start = left(passage())
        val end = right(passage())
        bar = Bar.RIGHT
        assertEquals("The lines end before the bar", end - 48f, right(passage()), 1f)
        assertTrue(right(passage()) <= WIDTH - 47.5f)
        bar = Bar.LEFT
        assertEquals("The lines start after the bar", start + 48f, left(passage()), 1f)
    }

    @Test
    fun lookUpKeepsItsWordsBesideTheBarForBothHands() {
        val words = "lamp course tomorrow evening lighthouse window garden morning weather table fisherman promise".split(" ")
        var leftHanded by mutableStateOf(false)
        show {
            LookupScreen(
                initialQuery = "",
                onLookupDetailed = { query, _ -> DictionaryLookupOutcome(query, query, emptyList(), phraseWordSuggestions = words) },
                onSaveVocabulary = { _, _, _, _ -> },
                onAskAi = {},
                onDismiss = {},
                title = "Harbor",
                passage = { _, modifier -> Box(modifier.testTag("passage")) },
                leftHanded = leftHanded,
            )
        }
        ui.onNode(hasSetTextAction()).performTextInput("lamp course")
        ui.waitUntil(5_000) { ui.onAllNodesWithText("promise").fetchSemanticsNodes().isNotEmpty() }
        val field = { ui.onNode(hasSetTextAction()) }
        val passage = { ui.onNodeWithTag("passage") }

        for (hand in listOf(false, true)) {
            leftHanded = hand
            bar = Bar.NONE
            val fieldStart = left(field())
            val fieldEnd = right(field())
            val passageStart = left(passage())
            val passageEnd = right(passage())

            // The bar on the side of the panel.
            bar = if (hand) Bar.LEFT else Bar.RIGHT
            assertEquals("Field start, left hand $hand", fieldStart + if (hand) 48f else 0f, left(field()), 1f)
            assertEquals("Field end, left hand $hand", fieldEnd - if (hand) 0f else 48f, right(field()), 1f)
            assertEquals(passageStart, left(passage()), 1f)
            assertEquals(passageEnd, right(passage()), 1f)
            words.forEach {
                val word = ui.onNodeWithText(it)
                assertTrue("$it stands under the bar", if (hand) left(word) >= 47.5f else right(word) <= WIDTH - 47.5f)
            }

            // The bar on the side of the passage.
            bar = if (hand) Bar.RIGHT else Bar.LEFT
            assertEquals("The panel does not move", fieldStart, left(field()), 1f)
            assertEquals("The panel does not move", fieldEnd, right(field()), 1f)
            assertEquals("Passage start, left hand $hand", passageStart + if (hand) 0f else 48f, left(passage()), 1f)
            assertEquals("Passage end, left hand $hand", passageEnd - if (hand) 48f else 0f, right(passage()), 1f)
        }
    }

    private fun bin() = ui.onNodeWithContentDescription("Remove bookmark", substring = true)

    private fun left(node: SemanticsNodeInteraction): Float {
        ui.waitForIdle()
        val window = ui.onNodeWithTag("window").fetchSemanticsNode().positionInRoot.x
        return (node.fetchSemanticsNode().positionInRoot.x - window) / density
    }

    private fun right(node: SemanticsNodeInteraction): Float = left(node) + node.fetchSemanticsNode().size.width / density

    private fun show(content: @Composable () -> Unit) = ui.setContent { SideBarWindow(bar, onDensity = { density = it }, content = content) }
}
