package dev.readonmob.reader.notes

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.FeltVibrations
import dev.readonmob.reader.NotesFilterMode
import dev.readonmob.reader.NotesFilterState
import dev.readonmob.reader.data.CategoryRules
import dev.readonmob.reader.data.HighlightEntity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class NotesFlowHostTest : NotesFlowFixture() {
    override val felt = FeltVibrations()

    @Test
    fun theTabsShowStarredNotesAndHighlights() {
        show()
        compose.onNodeWithText("Starred").performClick()
        waitFor("A line to keep.", there = false)
        compose.onNodeWithText("The wall is wet.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Highlights").performClick()
        // Every note here has words, so none is a highlight.
        waitFor("The road is steep.", there = false)
        waitFor("The wall is wet.", there = false)
    }

    @Test
    fun theFilterChoosesABookThenACategoryAndClearRemovesIt() {
        show()
        compose.onNodeWithContentDescription("Filter notes").performClick()
        waitFor("Choose a book")
        assertTrue("Categories wait for a book", compose.onAllNodesWithText("Quotes only").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithContentDescription("The sea wall, Ada Moss").performClick()
        compose.onNodeWithText("Show 2").assertIsDisplayed()
        compose.onNodeWithText("Ideas").performClick()
        compose.onNodeWithText("Ideas").assertIsSelected()
        compose.onNodeWithText("Show 1").assertIsDisplayed()
        compose.onNode(hasText("Habits") and hasClickAction()).performClick()
        compose.onNodeWithText("Show 0").assertIsNotEnabled()
        compose.onNodeWithText("Nothing here has that category.").assertIsDisplayed()
        assertEquals("Nothing changes before Show", NotesFilterState(), navigation.notesFilters)
        compose.onNodeWithText("Ideas").performClick()
        compose.onNodeWithText("Quotes only").performClick().assertIsOn()
        compose.onNodeWithText("Show 1").performClick()

        waitFor("The wall is wet.", there = false)
        assertEquals(NotesFilterState(NotesFilterMode.ALL, sea.id, ideas.id, quotesOnly = true), navigation.notesFilters)
        compose.onNodeWithText("Quotes in The sea wall").assertIsDisplayed()
        compose.onNodeWithContentDescription("Filter notes, on").assertExists()
        compose.onNodeWithText("Clear").performClick()
        waitFor("The wall is wet.")
        assertEquals(NotesFilterState(), navigation.notesFilters)
    }

    @Test
    fun clearTurnsTheFilterOffAtOnce() {
        show()
        compose.onNodeWithContentDescription("Filter notes").performClick()
        waitFor("Choose a book")
        compose.onNodeWithContentDescription("The sea wall, Ada Moss").performClick()
        compose.onNodeWithText("Show 2").performClick()
        waitFor("Choose a book", there = false)
        compose.onNodeWithContentDescription("Filter notes, on").performClick()
        waitFor("The sea wall")
        compose.onNodeWithText("Clear").performClick()
        waitFor("Choose a book")
        assertEquals(NotesFilterState(), navigation.notesFilters)

        pressBack()
        waitFor("Choose a book", there = false)
        compose.onNodeWithContentDescription("Filter notes").assertExists()
        compose.onNodeWithText("Clear").assertDoesNotExist()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("The road is steep.", substring = true))
        compose.onNodeWithText("The road is steep.", substring = true).assertIsDisplayed()
    }

    @Test
    fun backClosesThePanelFirstAndKeepsTheFilterAsItWas() {
        show()
        compose.onNodeWithContentDescription("Filter notes").performClick()
        compose.onNodeWithContentDescription("The hill road").performClick()
        pressBack()
        waitFor("Choose a book", there = false)
        waitFor("Show 1", there = false)
        assertEquals(NotesFilterState(), navigation.notesFilters)
    }

    @Test
    fun theSlipPanelMovesStarsAndQuotes() {
        show()
        openPanelOf("The wall is wet.")
        compose.onAllNodesWithContentDescription("Star", useUnmergedTree = true).onLast().assertIsOn().performClick()
        compose.waitUntil(8_000) { stored("n-new")?.starred == false }
        compose.onAllNodesWithContentDescription("Quote", useUnmergedTree = true).onLast().assertIsOff().performClick()
        compose.waitUntil(8_000) { stored("n-new")?.isQuote == true }
        compose.onAllNodesWithText("Style").onLast().performClick()
        val style = CategoryRules.starting[3]
        compose.waitUntil(8_000) { stored("n-new")?.categoryId == style.id }
        assertEquals("The mark in the book takes the same color", "rose", runBlocking { marks.byId(uuid("h-new")) }?.markerId)
        assertNotNull("The panel stays open", notes.panel)
    }

    @Test
    fun inNotesASlipHasNoInspectHighlight() {
        show()
        openPanelOf("The wall is wet.")
        compose.onNodeWithText("Delete note").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Inspect highlight").assertDoesNotExist()
    }

    /** Only the passage may go on a picture that the reader shares. */
    @Test
    fun aQuotePictureHasThePassageAndNeverTheReadersOwnWords() {
        show()
        openPanelOf("The wall is wet.")
        compose.onNodeWithText("Quote picture").performScrollTo().performClick()
        val inDialog = hasAnyAncestor(isDialog())
        compose.onNode(hasText("Edit the words") and inDialog).performScrollTo().performClick()
        compose.onAllNodes(hasText("passage of n-new", substring = true) and inDialog).onLast().assertIsDisplayed()
        compose.onAllNodes(hasText("The wall is wet.", substring = true) and inDialog).assertCountEquals(0)
    }

    @Test
    fun deletingALinkedNoteSaysWhatStaysAndUndoBringsAllBack() {
        show()
        val before = stored("n-new")
        openPanelOf("The wall is wet.")
        compose.onNodeWithText("Delete note").performScrollTo().performClick()
        compose.onNodeWithText("Your highlight stays marked in the book.").assertIsDisplayed()
        assertNotNull("Nothing is deleted before the answer", stored("n-new"))
        compose.onNodeWithText("Delete note").performClick()
        waitFor("Note removed.")
        assertNull(stored("n-new"))
        assertNull(runBlocking { marks.byId(uuid("h-new")) }?.noteId)
        compose.onNodeWithText("Undo").performClick()
        waitFor("The wall is wet.")
        assertEquals(before, stored("n-new"))
        assertEquals(uuid("n-new"), runBlocking { marks.byId(uuid("h-new")) }?.noteId)
    }

    /** At 2.0 the old card cut off Send to journal. */
    @Test
    fun editNoteOpensTheNotePanelOverTheListAndStoresTheChange() {
        show()
        openPanelOf("The wall is wet.")
        compose.onNodeWithText("Edit note").performClick()
        compose.waitUntil(8_000) { compose.onAllNodesWithContentDescription("Your note").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("A line to keep.", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Your note").performTextInput("Salt too. ")
        saveNote()
        waitFor("A line to keep.")
        assertTrue(checkNotNull(stored("n-new")).body.contains("Salt too."))
        assertEquals("The mark keeps its note", uuid("n-new"), runBlocking { marks.forBook(sea.id) }.single().noteId)
    }

    @Test
    fun aHighlightWithoutANoteGetsOneFromNotes(): Unit = runBlocking {
        marks.upsertAll(listOf(HighlightEntity(uuid("h-alone"), uuid("h-alone"), hill.id, 40, 44, 0, 0, 0, 0, 0, 9, "sky", null, now - 5, now - 5)))
        show()
        compose.runOnIdle { notes.openSlip(checkNotNull(notes.list.value?.find("mark:${uuid("h-alone")}")), hill) }
        compose.onNodeWithText("Add note").performClick()
        compose.waitUntil(8_000) { compose.onAllNodesWithContentDescription("Your note").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Your note").performTextInput("Steep here too.")
        saveNote()
        waitFor("Steep here too.")
        val written = dao.notes(hill.id).single { it.body == "Steep here too." }
        val mark = marks.byId(uuid("h-alone"))
        assertEquals(written.id to "sky", mark?.noteId to mark?.markerId)
    }

    @Test
    fun largeTextKeepsEveryActionWholeAndPutsTheBookAboveItsSlips() {
        show(textSize = 2f)
        val slip = compose.onNodeWithText("The wall is wet.", substring = true).getUnclippedBoundsInRoot()
        assertTrue("The slip uses the width of the screen", slip.left < 40.dp)
        openPanelOf("The wall is wet.")
        val action = compose.onNodeWithText("Send to journal").performScrollTo().assertIsDisplayed().getUnclippedBoundsInRoot()
        val screen = compose.onAllNodes(isRoot()).onFirst().getUnclippedBoundsInRoot()
        assertTrue("$action in $screen", action.left >= screen.left && action.right <= screen.right)
        val words = ArrayList<TextLayoutResult>()
        compose.onNodeWithText("Send to journal", useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(words) }
        assertTrue("Every letter shows", words.single().showsAll())
    }

    @Test
    fun theLeftHandHasTheFilterButtonAndTheGlassButtonOnTheLeft() {
        show(leftHanded = true)
        val button = compose.onNodeWithContentDescription("Filter notes").getUnclippedBoundsInRoot()
        assertTrue(button.left < compose.onNodeWithText("Starred").getUnclippedBoundsInRoot().left)
        compose.onNodeWithContentDescription("Filter notes").performClick()
        compose.onNodeWithContentDescription("The hill road").performClick()
        assertEquals(20f, compose.onNodeWithText("Show 1").getUnclippedBoundsInRoot().left.value, 1f)
    }

    @Test
    fun theBookStaysInViewWhileItsSlipsScrollAndTheNextOnePushesItAway() {
        runBlocking { repeat(12) { dao.addNote(note("n-many-$it", sea, 100L + it, "Number $it of many.", word = 600 + it)) } }
        show()
        val list = compose.onNode(hasScrollToNodeAction())
        list.performScrollToNode(hasText("Number 11 of many.", substring = true))
        compose.waitForIdle()
        assertTrue("The list reports the place it is at", navigation.notesAnchor.index > 0)
        list.performScrollToNode(hasText("The road is steep.", substring = true))
        compose.onNodeWithText("The road is steep.", substring = true).assertIsDisplayed()
    }

    @Test
    fun aNoteOpenedFromSearchIsShownAndAMissingOneIsExplained() {
        navigation = navigation.copy(focusedNoteId = uuid("n-old"), focusToken = 1)
        show(first = "The road is steep.")
        compose.onNodeWithText("The road is steep.", substring = true).assertIsDisplayed()
        compose.runOnIdle { navigation = navigation.copy(focusedNoteId = "gone", focusToken = 2) }
        waitFor("That note is no longer available.")
        compose.onNodeWithText("The wall is wet.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Dismiss").performClick()
        waitFor("That note is no longer available.", there = false)
        pressBack()
        compose.runOnIdle { assertTrue(returned) }
    }

    /** Search opened one note. Coming back from another passage keeps the place where the reader was. */
    @Test
    fun aNoteFromSearchIsLookedUpOnlyOnce() {
        runBlocking { repeat(12) { dao.addNote(note("n-many-$it", sea, 100L + it, "Number $it of many.", word = 600 + it)) } }
        navigation = navigation.copy(focusedNoteId = uuid("n-old"), focusToken = 1)
        show(first = "The road is steep.")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("The wall is wet.", substring = true))
        compose.waitForIdle()
        compose.runOnIdle { onScreen = false }
        compose.waitForIdle()
        compose.runOnIdle { onScreen = true }
        compose.waitForIdle()
        compose.onNodeWithText("The wall is wet.", substring = true).assertIsDisplayed()
        compose.runOnIdle { navigation = navigation.copy(focusToken = 2) }
        waitFor("The road is steep.")
        compose.onNodeWithText("The road is steep.", substring = true).assertIsDisplayed()
    }

    /** The name of the category must be the one of this book. The old list of all books has other names. */
    @Test
    fun editNoteShowsAndOffersTheCategoriesOfItsBook() {
        runBlocking { NotesViewModel(app).renameCategory(hill.id, CategoryRules.starting[1].id, "Tides") }
        show()
        openPanelOf("The road is steep.")
        compose.onNodeWithText("Edit note").performClick()
        compose.waitUntil(8_000) { compose.onAllNodesWithContentDescription("Category, Ideas").fetchSemanticsNodes().isNotEmpty() }
        compose.openNoteChoices()
        waitFor("Tides")
    }

    @Test
    fun deletingTheCategoryOfTheFilterShowsTheWholeBook() {
        show()
        navigation = navigation.updateNotesFilters(NotesFilterState(NotesFilterMode.ALL, sea.id, ideas.id))
        waitFor("The wall is wet.", there = false)
        compose.runOnIdle { notes.panel = NotesPanel.Categories(sea, navigation.notesFilters) }
        compose.onNodeWithContentDescription("Delete Ideas").performScrollTo().performClick()
        compose.onNode(hasText("Habits") and hasClickAction()).performClick()
        compose.waitUntil(8_000) { stored("n-quote")?.categoryId == CategoryRules.starting[1].id }
        pressBack()
        pressBack()
        waitFor("The wall is wet.")
        waitFor("A line to keep.")
        assertEquals(NotesFilterState(NotesFilterMode.ALL, sea.id), navigation.notesFilters)
    }

    /** The other work keeps the database busy, so the panel is gone before the name can be stored. */
    @Test
    fun aNameIsKeptWhenThePanelClosesRightAfterSave() {
        show()
        compose.runOnIdle { notes.panel = NotesPanel.Categories(sea, navigation.notesFilters) }
        compose.onNodeWithContentDescription("Rename Ideas").performClick()
        compose.onNodeWithContentDescription("Category name").performTextInput(" and tides")
        val save = compose.onNodeWithText("Save").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val other = thread { app.database.runInTransaction { started.countDown(); finish.await(10, TimeUnit.SECONDS) } }
        try {
            started.await(10, TimeUnit.SECONDS)
            compose.runOnUiThread { save(); notes.panel = null }
            compose.waitForIdle()
            compose.onNodeWithText("Save").assertDoesNotExist()
        } finally {
            finish.countDown()
            other.join()
        }
        compose.waitUntil(8_000) { runBlocking { notes.categories.forBook(sea.id) }.first().name == "Ideas and tides" }
    }

    @Test
    fun undoOverlaysTheListWithoutResizingIt() {
        runBlocking { repeat(12) { dao.addNote(note("n-many-$it", sea, 100L + it, "Number $it of many.", word = 600 + it)) } }
        show()
        val list = compose.onNode(hasScrollToNodeAction())
        val before = list.getUnclippedBoundsInRoot()
        compose.runOnIdle { notes.delete(checkNotNull(notes.list.value?.find("note:" + uuid("n-new")))) }
        waitFor("Note removed.")
        assertEquals(before, list.getUnclippedBoundsInRoot())
        val undo = compose.onNodeWithText("Note removed.").getUnclippedBoundsInRoot()
        assertTrue("Notice sits at $undo outside list $before", undo.top >= before.top && undo.bottom <= before.bottom)
        compose.runOnIdle { notes.dismissNotice() }
        waitFor("Note removed.", there = false)
        list.performScrollToNode(hasText("The road is steep.", substring = true))
        val last = compose.onNodeWithText("The road is steep.", substring = true).getUnclippedBoundsInRoot()
        assertTrue("Last slip ends at ${last.bottom}, below list bottom ${before.bottom}", last.bottom <= before.bottom)
    }

    /** Each action works without the panel, because TalkBack lists them on the slip itself. */
    @Test
    fun talkBackOffersEveryActionOfASlip() {
        show()
        assertEquals(listOf("Edit note", "Remove the star", "Quote picture", "Send to journal", "Delete note"), named("The wall is wet.").map { it.label })
        compose.runOnIdle { named("The wall is wet.").first { it.label == "Send to journal" }.action() }
        compose.waitUntil(8_000) { diary.editor != null }
        assertEquals(uuid("n-new"), diary.editor?.original?.noteId)
        assertNull("No panel stays open", notes.panel)
    }

    @Test
    fun twoTapsOpenThePassageAndABookNamesItsSlips() {
        show()
        compose.onNodeWithText("A line to keep.", substring = true).performTouchInput { doubleClick() }
        assertEquals(sea.id to 400, opened)
        compose.onNodeWithContentDescription("The sea wall, Ada Moss, 2 notes and highlights").assertExists()
        compose.onNodeWithContentDescription("The hill road, 1 note or highlight").assertExists()
        val said = compose.onNodeWithText("A line to keep.", substring = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertEquals("Quote", said)
    }

    /** A finger that taps twice must land on Cancel, whatever bar the phone has at the bottom. */
    private fun tapDeleteTwice(bar: Int) {
        bars = bar
        show()
        openPanelOf("The wall is wet.")
        val screen = compose.onAllNodes(isRoot()).onFirst()
        val spot = compose.onNodeWithText("Delete note").performScrollTo().fetchSemanticsNode().boundsInRoot.center
        screen.performTouchInput { click(spot) }
        compose.onNodeWithText("Your highlight stays marked in the book.").assertIsDisplayed()
        val red = compose.onNodeWithText("Delete note").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertFalse("Delete note is at $red, under the finger at $spot", red.contains(spot))
        assertTrue("Cancel is under the finger", compose.onNodeWithText("Cancel").fetchSemanticsNode().boundsInRoot.contains(spot))
        screen.performTouchInput { click(spot) }
        waitFor("Your highlight stays marked in the book.", there = false)
        assertNotNull(stored("n-new"))
    }

    @Test
    fun aSecondTapOnDeleteCancelsWithoutABar() = tapDeleteTwice(0)

    @Test
    fun aSecondTapOnDeleteCancelsAboveAGestureBar() = tapDeleteTwice(24)

    @Test
    fun aSecondTapOnDeleteCancelsAboveThreeButtons() = tapDeleteTwice(48)

    /** A hold and then a way over the page. [at] is asked half way. */
    private fun carry(text: String, x: Float, y: Float, hold: Boolean = true, at: () -> Unit = {}) {
        val slip = compose.onAllNodes(isRoot()).onFirst()
        val from = compose.onNodeWithText(text, substring = true).fetchSemanticsNode().boundsInRoot.center
        slip.performTouchInput {
            down(from)
            if (hold) advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(12) { moveBy(Offset(x.dp.toPx() / 12, y.dp.toPx() / 12), 16) }
        }
        compose.mainClock.advanceTimeBy(500)
        at()
        slip.performTouchInput { up() }
        compose.waitForIdle()
    }

    /** The bin under a slip once took the swipes up that should scroll the list. */
    @Test
    fun aHeldNoteIsDroppedIntoTheBinAndANoteLetGoElsewhereGoesBack() {
        show()
        fun place() = compose.onNodeWithText("The wall is wet.", substring = true).fetchSemanticsNode().boundsInRoot
        val home = place()
        carry("The wall is wet.", 0f, -200f, hold = false)
        carry("The wall is wet.", -60f, 0f)
        assertEquals("Let go beside the bin it goes back", home, place())
        assertNotNull(stored("n-new"))
        assertEquals("Every hold is felt", listOf(HapticFeedbackType.LongPress), felt.kinds)

        // The bin stands at the side of the page, a little below the finger.
        val dp = compose.density.density
        val side = (compose.onAllNodes(isRoot()).onFirst().fetchSemanticsNode().boundsInRoot.right - home.center.x) / dp - 40f
        carry("The wall is wet.", side, 128f) {
            assertTrue("The bin shakes under the note", HapticFeedbackType.SegmentFrequentTick in felt.kinds)
            assertTrue("The note is small in the hand", place().height < home.height)
        }
        assertEquals("Deleting is felt", HapticFeedbackType.Confirm, felt.kinds.last())
        waitFor("The wall is wet.", there = false)
        assertNull(stored("n-new"))
        assertNull("A hold opens no passage", opened)
        compose.onNodeWithText("Undo").performClick()
        waitFor("The wall is wet.")
    }

    /** Saves, and waits until the note panel has closed. */
    private fun saveNote() {
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil("The note panel closes", 8_000) { compose.onAllNodesWithContentDescription("Your note").fetchSemanticsNodes().isEmpty() }
    }

    private fun TextLayoutResult.showsAll() = getLineEnd(lineCount - 1, visibleEnd = true) == layoutInput.text.length
}
