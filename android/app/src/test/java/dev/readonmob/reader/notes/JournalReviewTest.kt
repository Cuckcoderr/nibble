package dev.readonmob.reader.notes

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.ReaderTheme
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.swipeToBin
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/** What the review of the Journal found. Each test failed before its fix. Invented data only. */
@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class JournalReviewTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<ReaderApplication>()
    private var state by mutableStateOf(JournalUiState())
    private var focus by mutableStateOf<String?>(null)
    private var shown by mutableStateOf(true)

    @After
    fun forgetThePlace() = JournalViewModel(app).navigate(JournalLocation())

    private fun group(name: String, count: Int, words: Int): JournalSectionGroup {
        val section = JournalSectionEntity(UUID.randomUUID().toString(), name, 0, 1L)
        return JournalSectionGroup(section, List(count) { i ->
            JournalEntryItem(
                JournalEntryEntity(
                    UUID.randomUUID().toString(), section.id, reflection = "$name ${i + 1}\n" + "some words here ".repeat(words),
                    position = i, createdAtMillis = 1_760_000_000_000, updatedAtMillis = 1,
                ),
                null, false,
            )
        })
    }

    private fun show(content: @Composable () -> Unit) = rule.setContent { ReaderTheme(readerColorScheme(dark = false), content) }

    private fun showJournal(model: JournalViewModel) {
        show {
            if (shown) {
                JournalScreen(
                    state, PaddingValues(), model,
                    onDeleteEntry = { id -> state = JournalUiState(state.sections.map { g -> g.copy(entries = g.entries.filter { it.entry.id != id }) }) },
                    onOpenSource = { _, _ -> }, focusedEntryId = focus, focusToken = 1,
                )
            }
        }
        rule.waitUntil(10_000) { model.coverLoaded }
        rule.waitForIdle()
    }

    private fun back() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    @Test
    fun backFromAnEntryFindsTheListWhereItWasInEachBook() {
        val days = group("Days", 200, 5)
        val trips = group("Trips", 200, 5)
        state = JournalUiState(listOf(days, trips))
        val model = JournalViewModel(app)
        model.navigate(JournalLocation(days.section.id, null, open = true))
        showJournal(model)
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Days 150"))
        rule.onNodeWithText("Days 150").performClick()
        rule.waitForIdle()
        assertEquals(days.entries[149].entry.id, model.location.entry)
        back()
        assertNull(model.location.entry)
        rule.onNodeWithText("Days 150").assertIsDisplayed()

        rule.runOnIdle { model.navigate(JournalLocation(trips.section.id, null, open = true)) }
        rule.waitForIdle()
        rule.onNodeWithText("Trips 1").assertIsDisplayed()
        rule.runOnIdle { model.navigate(JournalLocation(days.section.id, null, open = true)) }
        rule.waitForIdle()
        rule.onNodeWithText("Days 150").assertIsDisplayed()
    }

    @Test
    fun aHugeNumberOfNotesIsNotBuiltAtOnce() {
        val notes = pickNotes(mapOf("b" to "An invented book"), List(3_000) { pickNote("n$it", "b", "A passage of some length, number $it", "body", made = 3_000L - it) })
        var picked: SlipItem? = null
        show { WritePage(notes = notes, onAttach = { picked = it }) }
        rule.onNodeWithText("Add from Notes").performClick()
        rule.waitForIdle()
        val built = rule.onAllNodesWithText("A passage of some length", substring = true).fetchSemanticsNodes().size
        assertTrue("$built notes built", built in 1..60)
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("number 2999", substring = true))
        rule.onNodeWithText("number 2999", substring = true).performClick()
        rule.waitForIdle()
        assertEquals("n2999", picked?.note?.id)
    }

    /** The list runs over all books by time. The filter puts the books in its place, and one book then shows only its own notes. */
    @Test
    fun addFromNotesHasEveryNoteNewestFirstAndCanShowOneBook() {
        val notes = pickNotes(
            mapOf("a" to "The first book", "b" to "The second book"),
            listOf(
                pickNote("1", "a", "Oldest passage", "one", made = 1), pickNote("2", "b", "Second passage", "two", made = 2),
                pickNote("3", "a", "Third passage", "three", made = 3), pickNote("4", "b", "Newest passage", "four", made = 4),
            ),
        )
        var picked: SlipItem? = null
        show { WritePage(notes = notes, onAttach = { picked = it }) }
        fun places(vararg words: String) = words.map { rule.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        rule.onNodeWithText("Add from Notes").performClick()
        rule.waitForIdle()
        val all = places("Newest passage", "Third passage", "Second passage", "Oldest passage")
        assertEquals("Newest first, over both books", all.sorted(), all)

        rule.onNodeWithContentDescription("Filter notes").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Newest passage").assertDoesNotExist()
        rule.onNodeWithContentDescription("The first book", substring = true).performClick()
        rule.waitForIdle()
        val own = places("Third passage", "Oldest passage")
        assertEquals("Newest first in one book", own.sorted(), own)
        rule.onNodeWithText("Newest passage").assertDoesNotExist()
        rule.onNodeWithText("Oldest passage").performClick()
        rule.waitForIdle()
        assertEquals("1", picked?.note?.id)
    }

    @Test
    fun deletingAnEntryOpenedFromSearchOpensTheNextOne() {
        val group = group("Entry", 3, 5)
        state = JournalUiState(listOf(group))
        focus = group.entries[1].entry.id
        val model = JournalViewModel(app)
        showJournal(model)
        rule.waitUntil(5_000) { model.location.entry == focus }
        rule.onNodeWithContentDescription("Delete entry").performClick()
        rule.waitForIdle()
        assertEquals(group.entries[2].entry.id, model.location.entry)
        assertEquals(0, rule.onAllNodesWithText("Dismiss").fetchSemanticsNodes().size)
    }

    @Test
    fun theDateAndTheSavedWordAreWholeWithLargeText() {
        show {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Box(Modifier.requiredSize(360.dp, 700.dp)) { WritePage() }
            }
        }
        for (words in listOf("Draft saved", "2026")) {
            val node = rule.onNodeWithText(words, substring = true)
            node.assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            checkNotNull(node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action)(layouts)
            val layout = layouts.single()
            val lines = 0 until layout.lineCount
            assertTrue("$words is cut", !layout.didOverflowHeight && lines.none { layout.isLineEllipsized(it) || layout.getLineRight(it) > layout.size.width + 1 })
        }
    }

    @Test
    fun theNotesPanelKeepsItsWordsWhileItCloses() {
        show {
            CompositionLocalProvider(LocalReaderMotionScale provides 1f) {
                var passage by androidx.compose.runtime.remember { mutableStateOf<JournalAttachedPassage?>(null) }
                WritePage(
                    notes = pickNotes(mapOf("b" to "An invented book"), listOf(pickNote("n", "b", "The only passage", "body", made = 1))), passage = passage,
                    onAttach = { passage = JournalAttachedPassage(bookTitle = "An invented book", excerpt = "The chosen passage") },
                )
            }
        }
        rule.onNodeWithText("Add from Notes").performClick()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("The only passage").performClick()
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        assertEquals("The panel still closes", 1, rule.onAllNodesWithText("The only passage").fetchSemanticsNodes().size)
        for (wrong in listOf("Another book", "Remove passage")) assertEquals(wrong, 0, rule.onAllNodesWithText(wrong).fetchSemanticsNodes().size)
    }

    @Composable
    private fun WritePage(
        notes: JournalNotes = pickNotes(),
        passage: JournalAttachedPassage? = null,
        onAttach: (SlipItem) -> Unit = {},
    ) = JournalWriteScreen(
        TextFieldState("Words"), "Days", true, listOf(JournalBookCard("b", "Another book")), 1_798_000_000_000, passage, { notes }, WritingStatus.SAVED,
        false, true, true, JournalWriteActions({}, {}, {}, {}, {}, {}, onAttach, {}, {}, {}), autoFocus = false, nowYear = 2020,
    )

    /** Back once put the shelf there at once, without the movement of the cover. */
    @Test
    fun backShutsAnOpenJournalWithItsCover() {
        val days = group("Days", 3, 5)
        state = JournalUiState(listOf(days))
        val model = JournalViewModel(app)
        model.navigate(JournalLocation(days.section.id, null, open = true))
        showJournal(model)
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.mainClock.advanceTimeBy(160)
        assertEquals("The cover still turns over the book", true, model.location.open)
        assertEquals(days.section.id, model.location.section)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertNull(model.location.section)
    }

    private fun scrolled() = rule.onNode(hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    @Test
    fun everyEntryStartsAtItsTopAndKeepsItsPlaceWhenTheReaderComesBack() {
        val group = group("Entry", 3, 900)
        state = JournalUiState(listOf(group))
        val model = JournalViewModel(app)
        model.navigate(JournalLocation(group.section.id, group.entries[0].entry.id, open = true))
        showJournal(model)
        rule.onNode(hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).performTouchInput { swipeUp() }
        rule.waitForIdle()
        val place = scrolled()
        assertTrue(place > 500f)

        // Open in the book leaves the Journal, and Back builds it again.
        shown = false
        rule.waitForIdle()
        shown = true
        rule.waitForIdle()
        assertEquals("After the source", place, scrolled(), 2f)
        assertEquals("After a restart", place, JournalViewModel(app).location.scroll.toFloat(), 2f)

        rule.onNodeWithContentDescription("Next entry").performClick()
        rule.waitForIdle()
        assertEquals(group.entries[1].entry.id, model.location.entry)
        assertEquals("The next entry", 0f, scrolled(), 1f)
        assertEquals(0, model.location.scroll)
    }

    @Test
    fun anEntryFromSearchThatTheListDeletesIsNotCalledMissing() {
        val group = group("Entry", 3, 5)
        state = JournalUiState(listOf(group))
        focus = group.entries[1].entry.id
        val model = JournalViewModel(app)
        showJournal(model)
        rule.waitUntil(5_000) { model.location.entry == focus }
        rule.runOnIdle { model.navigate(JournalLocation(group.section.id, null, open = true)) }
        rule.waitForIdle()
        rule.onNodeWithText("Entry 2").swipeToBin()
        rule.onNodeWithContentDescription("Delete entry").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Entry 3").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("Dismiss").fetchSemanticsNodes().size)
    }

    /** The cover once faded over the page when less than most of its place was in view. */
    @Test
    fun aJournalThatStoodHalfOutsideGoesBackToAWholePlace() {
        state = JournalUiState(List(9) { group("Journal $it", 3, 400) })
        val model = JournalViewModel(app)
        showJournal(model)
        fun place(name: String) = rule.onNode(hasContentDescription(name)).fetchSemanticsNode()
        val page = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val cut = state.sections.map { it.section.title }.first { place(it).run { positionInRoot.y < page.bottom - 24 && positionInRoot.y + size.height > page.bottom + 24 } }
        val from = place(cut).positionInRoot
        rule.onRoot().performTouchInput { click(Offset(from.x + 40, from.y + 10)) }
        rule.waitForIdle()
        assertNotNull("The journal is open", model.location.section)
        back()
        assertNull(model.location.section)
        val now = place(cut)
        assertTrue("$cut is whole: ${now.positionInRoot} of ${now.size} in $page", now.positionInRoot.y >= 0f && now.positionInRoot.y + now.size.height <= page.bottom)
    }
}
