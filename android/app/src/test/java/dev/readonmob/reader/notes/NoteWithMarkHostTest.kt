package dev.readonmob.reader.notes

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.HighlightMutationStore
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.WritingDraftKind
import dev.readonmob.reader.data.WritingDraftPayload
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.text.ReaderHighlightController
import dev.readonmob.reader.text.TextBookIndex
import dev.readonmob.reader.textEpub
import java.io.File
import java.util.UUID
import kotlin.math.hypot
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class NoteWithMarkHostTest : NoteWithMarkFixture() {
    private fun checkForLateSave(check: () -> Unit) {
        // Room writes happen in real time even when the Compose clock is stopped.
        runBlocking {
            withTimeoutOrNull(500) {
                while (true) {
                    check()
                    delay(20)
                }
            }
        }
        check()
    }

    /** After a slow frame, Android can deliver two taps before the panel shows that it is saving. No mark stands in the way of a plain note. */
    @Test
    fun twoQuickTapsOnSaveStoreOneNote() {
        open(marksWords = false)
        ui.onNodeWithContentDescription("Your note").performTextInput("Once")
        val save = requireNotNull(ui.onNodeWithText("Save").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        ui.runOnUiThread { save(); save() }
        ui.waitUntil(5_000) { request == null }
        // A second save would still be on its way to the store when the panel closes.
        checkForLateSave { assertEquals(listOf("Once"), notes().map { it.body }) }
    }

    /** Android closed the app during a preview. The book opens at its saved place, and the note comes back from another chapter. */
    @Test
    fun aNoteOnWordsInAnotherChapterThanThePageIsSaved() = runBlocking {
        val importer = EpubImporter(context, database.readerDao(), File(directory, "two"))
        importer.importBook(Uri.fromFile(textEpub(directory, "b.epub", "Two", listOf("One" to "<p>The first chapter has some words.</p>", "Two" to "<p>The second chapter has other words.</p>")))) {}
        val book = database.readerDao().observeBooks().first().single { it.title == "Two" }
        val index = TextBookIndex(importer.indexDirectory(book.id))
        val all = index.chapters()
        val controller = ReaderHighlightController(
            book.id, scope, AnnotationStore(database), HighlightMutationStore(database), categories,
            loadChapterSource = { at -> index.immutableChapterSource(all[at], book.wordCount) },
        )
        val start = all[1].wordStart
        val wanted = ReaderNoteRequest(book.id, start + 1, start + 3, "second chapter", marksWords = true)
        val store = NoteStore(annotations, categories, controller, all)
        assertEquals(NoteSaving.Saved, store.save(wanted, store.load(wanted, UUID.randomUUID().toString()).withBody("A thought"), confirmed = false))
        assertEquals(1, database.highlightDao().forBook(book.id).single().startChapterIndex)
    }

    @Test
    fun theQuestionAboutAnotherMarkStaysWhenThePhoneTurns() {
        write("First thought") { press("Habits") }
        val list = runBlocking { categories.forBook(bookId) }
        val wanted = ReaderNoteRequest(bookId, 1, 3, "silver lantern", marksWords = true)
        val store = NoteStore(annotations, categories, marks, chapters)
        var shown by mutableStateOf(true)
        ui.runOnIdle {
            direct = {
                val saved = rememberSaveableStateHolder()
                if (shown) saved.SaveableStateProvider("note") {
                    ReaderNoteEditor(wanted, annotations, store, list, "One", dark = false, leftHanded = false, onDismiss = {}) { _, modifier -> Box(modifier) }
                }
            }
        }
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Save").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("Your note").performTextInput("Other color")
        ui.openNoteChoices()
        press("People")
        openPage("Done")
        ui.onNodeWithText("Save").performClick()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Change").fetchSemanticsNodes().isNotEmpty() }

        ui.runOnIdle { shown = false }
        ui.waitForIdle()
        ui.runOnIdle { shown = true }

        ui.waitUntil(5_000) { ui.onAllNodesWithText("Save").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Change").assertIsDisplayed()
    }

    @Test
    fun aCategoryThatIsChosenBackReachesTheDraft() {
        fun draftCategory() = runBlocking {
            (AnnotationStore(database).observeDrafts(WritingDraftKind.NOTE).first().singleOrNull()?.payload as? WritingDraftPayload.NoteDraft)?.categoryId
        }
        val list = runBlocking { categories.forBook(bookId) }
        open()
        ui.openNoteChoices()
        press("Habits")
        ui.waitUntil(5_000) { draftCategory() == list.single { it.name == "Habits" }.id }
        press("Ideas")
        ui.waitUntil(5_000) { draftCategory() == list.single { it.name == "Ideas" }.id }
    }

    @Test
    fun anotherMarkIsReplacedOnlyAfterTheReaderAgrees() {
        write("First thought") { press("Habits") }
        val before = stored()
        open()
        ui.onNodeWithContentDescription("Your note").performTextInput("Other color")
        ui.openNoteChoices()
        press("People")
        openPage("Done")
        ui.onNodeWithText("Save").performClick()
        ui.waitUntil(5_000) { ui.onAllNodes(SemanticsMatcher("asks") { node -> node.config.toString().contains("already marked") }).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("Nothing may change before the answer", before to 1, stored() to notes().size)
        ui.onNodeWithText("Change").performClick()
        ui.waitUntil(5_000) { request == null }
        assertEquals(listOf(HighlightMarker.SKY.id), stored().map { it.markerId })
        assertEquals(2, notes().size)
    }

    /** Android can close the screen and its model right after it stops. */
    @Test
    fun theLastWordsAreStoredWhenAndroidClosesTheScreen() {
        val models = ViewModelStore()
        val state = NoteEditorSessionState.fromNew(ReaderNoteRequest(bookId, 1, 3, "silver lantern")).withBody("Last words")
        ui.runOnUiThread {
            ViewModelProvider.create(models, viewModelFactory { initializer { annotations } })[AnnotationsViewModel::class]
            annotations.flushNoteDraftInBackground(state)
            models.clear()
        }
        val drafts = AnnotationStore(database).observeDrafts(WritingDraftKind.NOTE)
        runBlocking { withTimeout(5_000) { drafts.first { it.isNotEmpty() } } }
    }

    /** The panel must not miss letters that came in the same moment as Back or Save. */
    @Test
    fun backAndSaveTakeTheLettersTypedJustBeforeThem() {
        open()
        ui.runOnUiThread { insert("Half"); requireNotNull(pressed).onBackPressed() }
        ui.waitUntil(5_000) { request == null }
        open()
        ui.onNodeWithText("Half", substring = true).assertExists()
        val save = requireNotNull(ui.onNodeWithText("Save").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        ui.runOnUiThread { insert(" a thought"); save() }
        ui.waitUntil(5_000) { request == null }
        assertEquals("Half a thought", notes().single().body)
    }

    /** Close and Back keep the words as a draft without a question, and the same note goes on with them. */
    @Test
    fun closeAndBackKeepTheWordsAsADraftThatGoesOnByItself() {
        var words = ""
        for ((name, press) in listOf<Pair<String, () -> Unit>>("Close" to { ui.onNodeWithContentDescription("Close").performClick() }, "Back" to { back() })) {
            open()
            if (words.isNotEmpty()) ui.onNodeWithText(words, substring = true).assertExists()
            ui.onNodeWithContentDescription("Your note").performTextInput("$name. ")
            words += "$name. "
            press()
            ui.waitUntil(5_000) { request == null }
            assertEquals("No note is saved", 0, notes().size)
        }
        open()
        ui.onNodeWithText(words, substring = true).assertExists()
    }

    @Test
    fun theCrossOnTheCategoryPageKeepsTheDraft() {
        open()
        ui.onNodeWithContentDescription("Your note").performTextInput("Half a thought")
        ui.openNoteChoices()
        ui.onNodeWithContentDescription("Close").performClick()
        ui.waitUntil(5_000) { request == null }
        open()
        ui.onNodeWithText("Half a thought", substring = true).assertIsDisplayed()
    }

    @Test
    fun theCrossOnTheCategoryPageClosesAnUnchangedNote() {
        open()
        ui.noteColor().performClick()
        ui.onNodeWithContentDescription("Close").performClick()
        ui.waitUntil(5_000) { request == null }
    }

    @Test
    fun twoQuickTouchesOnCategoryStayOnItsPage() {
        open()
        ui.noteColor().performClick()
        ui.mainClock.advanceTimeBy(100)
        ui.onNodeWithText("More").performClick()
        ui.onNodeWithText("+ New").assertDoesNotExist()
        waitOutADoubleTap()
        ui.onNodeWithText("More").performClick()
        ui.onNodeWithText("+ New").assertExists()
    }

    @Test
    fun aDoubleTouchOnDoneDoesNotSaveTheNote() {
        open()
        ui.onNodeWithContentDescription("Your note").performTextInput("Not yet")
        ui.openNoteChoices()
        ui.onNodeWithText("Done").performClick()
        ui.mainClock.advanceTimeBy(100)
        // Save stands in the corner where Done was.
        ui.onNodeWithText("Save").performClick()
        // A save would still be on its way to the store.
        checkForLateSave {
            assertTrue("The note closed", request != null)
            assertEquals(emptyList<NoteEntity>(), notes())
        }
        waitOutADoubleTap()
        ui.onNodeWithText("Save").performClick()
        ui.waitUntil(5_000) { request == null }
    }

    @Test
    fun everyChoiceOfAQuestionIsLargeEnoughToTouch() {
        listOf(false, true).forEach { leftHanded ->
            showQuestion(width = 360.dp, height = 340.dp, textScale = 2f, leftHanded = leftHanded)
            val corner = ui.onNodeWithText("Save").getBoundsInRoot()
            val middle = if (leftHanded) corner.left else corner.right
            (choices).forEach { label ->
                // Fails when nothing scrolls. The bounds below then say what is cut.
                runCatching { ui.onNodeWithText(label).performScrollTo() }
                val seen = ui.onNodeWithText(label).getBoundsInRoot()
                assertTrue("$label shows ${seen.width} by ${seen.height}", seen.width >= 48.dp && seen.height >= 47.5.dp)
                val across = middle - middle.coerceIn(seen.left, seen.right)
                val up = corner.bottom - seen.bottom
                assertTrue("$label lies under the corner", hypot(across.value, up.value) >= corner.width.value - 1f)
            }
        }
    }

    /** A small phone with its keyboard open leaves little height. The reason must not be squeezed away. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun anEmptyCategoryNameSaysWhyNothingHappens() {
        val session = NoteEditorSessionState.fromNew(ReaderNoteRequest(bookId, 1, 3, "silver lantern")).withBody("Words")
        val actions = quiet { }.copy(onAddCategory = { categories.add(bookId, it) })
        listOf(false, true).forEach { leftHanded ->
            ui.runOnIdle {
                direct = {
                    key(leftHanded) {
                        NoBars {
                            Box(Modifier.width(360.dp).height(300.dp)) {
                                InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) {
                                    NotePanel(session, emptyList(), "One", dark = false, leftHanded = leftHanded, asksOverlap = false, actions = actions) { _, modifier -> Box(modifier) }
                                }
                            }
                        }
                    }
                }
            }
            ui.openNoteChoices()
            press("+ New")
            waitOutADoubleTap()
            ui.onNodeWithText("Add").performClick()
            val reason = ui.onNodeWithText("Type a name first.")
            ui.waitUntil(5_000) { ui.onAllNodesWithText("Type a name first.").fetchSemanticsNodes().isNotEmpty() }
            ui.waitForIdle()
            reason.assertIsDisplayed()
            val seen = reason.getBoundsInRoot()
            val whole = reason.getUnclippedBoundsInRoot()
            assertTrue("The reason shows ${seen.height} of ${whole.height}", seen.height >= 16.dp && seen.height >= whole.height - 0.5.dp)
            val corner = ui.onNodeWithText("Add").getBoundsInRoot()
            val middle = if (leftHanded) corner.left else corner.right
            val across = middle - middle.coerceIn(seen.left, seen.right)
            val up = corner.bottom - seen.bottom
            assertTrue("The reason lies under the corner", hypot(across.value, up.value) >= corner.width.value - 1f)
        }
    }

    @Test
    fun aTypedCategoryNameIsStillThereAfterBack() {
        open()
        ui.openNoteChoices()
        press("+ New")
        waitOutADoubleTap()
        fun name() = ui.onNode(androidx.compose.ui.test.hasSetTextAction())
        name().performTextInput("Tide")
        back()
        waitOutADoubleTap()
        openPage("More")
        press("+ New")
        waitOutADoubleTap()
        // The cursor stands behind the kept letters.
        name().performTextInput("s")
        name().assertTextContains("Tides")
        ui.onNodeWithText("Add").performClick()
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Save").fetchSemanticsNodes().isNotEmpty() }
        waitOutADoubleTap()
        ui.openNoteChoices()
        press("+ New")
        assertEquals("", name().fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    /** A left hand's Save stands where the lines start, so the lowest line must end above it. A right hand's page stays. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun theCornerLeavesTheStartOfTheLastLineToALeftHand() {
        val long = "The lantern stood on the quay all night. ".repeat(12)
        listOf("" to true, long to true, long to false).forEach { (words, leftHanded) ->
            val session = NoteEditorSessionState.fromNew(ReaderNoteRequest(bookId, 1, 3, "silver lantern")).withBody(words)
            ui.runOnIdle {
                direct = {
                    key(words, leftHanded) {
                        // No bar under the panel, as while the keyboard is open. The corner reads the insets itself.
                        NoBars {
                            Box(Modifier.width(360.dp).height(340.dp)) {
                                InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) {
                                    NotePanel(session, emptyList(), "One", dark = false, leftHanded = leftHanded, asksOverlap = false, actions = quiet { }) { _, modifier -> Box(modifier) }
                                }
                            }
                        }
                    }
                }
            }
            ui.waitForIdle()
            val field = ui.onNodeWithContentDescription("Your note").getBoundsInRoot()
            if (leftHanded) {
                val corner = ui.onNodeWithText("Save").getBoundsInRoot()
                assertTrue("The last line ends at ${field.bottom}, under the button at ${corner.top}", field.bottom <= corner.top + 0.5.dp)
                assertTrue("No whole line stays: ${field.height}", field.height >= 23.dp)
            } else {
                val panel = ui.onNodeWithTag("note_panel").getBoundsInRoot()
                assertEquals("The right hand's words changed their height", (panel.height - 113.dp).value, field.height.value, 1f)
            }
        }
    }

    @Test
    fun nothingInTheListOfALongNoteLiesUnderTheCorner() {
        val passage = "The silver lantern lit the dark harbor quay. ".repeat(4)
        val many = HighlightMarker.entries.map { BookCategory(it.id, "Name ${it.id}", it) }
        val last = many.last().name
        listOf(false, true).forEach { leftHanded ->
            showChoices(passage, many, leftHanded)
            val corner = ui.onNodeWithText("Done").getBoundsInRoot()
            val list = ui.onNode(hasScrollAction() and hasAnyDescendant(hasText(last))).getBoundsInRoot()
            assertClear("The list", list, corner, leftHanded)
            val quote = ui.onNodeWithText(last).performScrollTo()
            val seen = quote.getBoundsInRoot()
            assertEquals("A part of the row is hidden", quote.getUnclippedBoundsInRoot().height.value, seen.height.value, 0.5f)
            assertClear(last, seen, corner, leftHanded)
        }
    }

    /** Two rows, the 84 under them, the 27 above them and the 8 of the panel, as before. */
    @Test
    fun aListThatFitsKeepsThePanelsHeight() {
        showChoices("", listOf(BookCategory("a", "Ideas", HighlightMarker.HONEY)), leftHanded = false)
        assertEquals(221f, ui.onNodeWithTag("note_panel").getBoundsInRoot().height.value, 1f)
    }

    /** The page Category of a new note on a small phone with its keyboard closed. */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun showChoices(passage: String, shown: List<BookCategory>, leftHanded: Boolean) {
        val session = NoteEditorSessionState.fromNew(ReaderNoteRequest(bookId, 1, 3, passage))
        ui.runOnIdle {
            direct = {
                key(passage, leftHanded) {
                    NoBars {
                        Box(Modifier.width(360.dp).height(640.dp)) {
                            InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) {
                                NotePanel(session, shown, "One", dark = false, leftHanded = leftHanded, asksOverlap = false, actions = quiet { }) { _, modifier -> Box(modifier) }
                            }
                        }
                    }
                }
            }
        }
        ui.waitForIdle()
        ui.openNoteChoices()
    }

    private fun assertClear(what: String, area: DpRect, corner: DpRect, leftHanded: Boolean) {
        val middle = if (leftHanded) corner.left else corner.right
        val away = hypot((middle - middle.coerceIn(area.left, area.right)).value, (corner.bottom - area.bottom).value)
        assertTrue("$what comes $away from the middle of a corner of ${corner.width}", away >= corner.width.value - 1f)
    }

    @Test
    fun nothingTakesLettersOrTapsWhileTheNoteIsSaved() {
        var session by mutableStateOf(NoteEditorSessionState.fromNew(ReaderNoteRequest(bookId, 1, 3, "silver lantern")).withBody("Words"))
        val shown = listOf(BookCategory("a", "Ideas", HighlightMarker.HONEY))
        request = null
        val panel = quiet { session = it(session) }
        direct = { NotePanel(session, shown, "One", dark = false, leftHanded = false, asksOverlap = false, actions = panel) { _, modifier -> Box(modifier) } }
        ui.waitForIdle()
        val field = ui.onNodeWithContentDescription("Your note")
        field.performTextInput(" more")
        ui.runOnIdle { session = session.copy(commitStatus = NoteCommitStatus.Saving) }
        ui.waitForIdle()
        assertFalse("The field still takes letters", SemanticsActions.InsertTextAtCursor in field.fetchSemanticsNode().config)
        ui.onNodeWithContentDescription("Star").assertIsNotEnabled()
        ui.runOnIdle { session = session.copy(commitStatus = NoteCommitStatus.Failed(null)) }
        field.performTextInput("!")
        ui.runOnIdle { assertEquals("Words more!", session.body) }
    }

    /** A note that could not be saved, or that changed elsewhere, keeps its words and offers a way on. */
    @Test
    fun aRefusedSaveKeepsTheWordsAndOffersAWayOn() {
        var session by mutableStateOf(NoteEditorSessionState.fromNew(ReaderNoteRequest(bookId, 1, 3, "silver lantern")).withBody("Words"))
        val asked = mutableListOf<String>()
        val panel = quiet { session = it(session) }.copy(onSave = { asked += "again" }, onReloadLatest = { asked += "newer" }, onOverwrite = { asked += "mine over $it" })
        direct = { NotePanel(session, listOf(BookCategory("a", "Ideas", HighlightMarker.HONEY)), "One", dark = false, leftHanded = false, asksOverlap = false, actions = panel) { _, modifier -> Box(modifier) } }
        ui.waitForIdle()
        ui.runOnIdle { session = session.copy(commitStatus = NoteCommitStatus.Failed(null)) }
        ui.onNodeWithText("Try again").performClick()
        ui.runOnIdle { session = session.copy(commitStatus = NoteCommitStatus.StaleRevision(999L)) }
        ui.onNodeWithText("Show the newer one").performClick()
        ui.onNodeWithText("Save this one").performClick()
        assertEquals(listOf("again", "newer", "mine over 999"), asked)
        ui.onNodeWithText("Words").assertIsDisplayed()
    }

    @Test
    fun theCornerNeverCoversTheRowBesideIt() {
        showPanel(leftHanded = true, room = null)
        val save = ui.onNodeWithText("Save").getUnclippedBoundsInRoot()
        assertTrue("Save stands on the left", save.left < 40.dp)
        listOf("Star", "Category, Ideas").forEach { name ->
            val bounds = ui.onNodeWithContentDescription(name).getUnclippedBoundsInRoot()
            assertTrue("$name starts at ${bounds.left}", bounds.left >= 92.dp)
        }
    }

    @Test
    fun aLowWindowKeepsTheWordsAndEveryActionInView() {
        listOf(false, true).forEach { leftHanded ->
            // What a real keyboard leaves on a phone on its side.
            showPanel(leftHanded, room = 118.dp)
            val field = ui.onNodeWithContentDescription("Your note")
            assertTrue("The note has no line", field.getUnclippedBoundsInRoot().height >= 20.dp)
            assertEquals("A part of the line is hidden", field.getUnclippedBoundsInRoot(), field.getBoundsInRoot())
            listOf("Star", "Category, Ideas").forEach { name ->
                val bounds = ui.onNodeWithContentDescription(name).getBoundsInRoot()
                assertTrue("$name has ${bounds.height}", bounds.height >= 47.dp)
            }
            ui.onNodeWithText("Save").assertIsDisplayed()
        }
    }

    /**
     * The panel in a window with [room] left between the status bar and the bar below, which differ from phone to phone.
     * The real keyboard stays closed, because [room] is already what a keyboard leaves.
     */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun showPanel(leftHanded: Boolean, room: Dp?) {
        val session = NoteEditorSessionState.fromNew(ReaderNoteRequest(bookId, 1, 3, "silver lantern")).withBody("Words").withCategory("a")
        val shown = listOf(BookCategory("a", "Ideas", HighlightMarker.HONEY))
        ui.runOnIdle {
            direct = {
                val bars = WindowInsets.systemBars.asPaddingValues()
                Box(if (room == null) Modifier else Modifier.height(room + bars.calculateTopPadding() + bars.calculateBottomPadding())) {
                    InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) {
                        NotePanel(session, shown, "One", dark = false, leftHanded = leftHanded, asksOverlap = false, actions = quiet { }) { _, modifier -> Box(modifier) }
                    }
                }
            }
        }
        ui.waitForIdle()
    }

    /** TalkBack reads the color on the square, and a tap beside the star opens the wheel. */
    @Test
    fun everyButtonOfTheNoteHasAName() {
        open()
        val nameless = ui.onAllNodes(hasClickAction()).fetchSemanticsNodes()
            .filter { SemanticsProperties.Text !in it.config && SemanticsProperties.ContentDescription !in it.config }
        assertTrue("A button has no name at ${nameless.map { it.boundsInRoot }}", nameless.isEmpty())
        // The quote control stands between the color square and the star.
        ui.onNodeWithContentDescription("Star").performTouchInput { click(Offset(-73.dp.toPx(), centerY)) }
        ui.onNodeWithText("Done").assertIsDisplayed()
    }
}
