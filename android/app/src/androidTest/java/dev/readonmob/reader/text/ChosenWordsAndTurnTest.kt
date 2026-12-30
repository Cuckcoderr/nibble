package dev.readonmob.reader.text

import android.content.res.Configuration
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookCategoryStore
import dev.readonmob.reader.data.HighlightMutationStore
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.notes.ReaderNoteRequest
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.textEpub
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val WORDS = "silver lantern"

/** Chosen words and an open mark, when the phone turns and when the reader taps beside them. */
@RunWith(AndroidJUnit4::class)
class ChosenWordsAndTurnTest {
    @get:Rule
    val ui = createComposeRule()

    private val name = "chosen-${UUID.randomUUID()}"
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.cacheDir, name)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val phone by lazy { StateRestorationTester(ui) }
    private lateinit var database: ReaderDatabase
    private lateinit var categories: BookCategoryStore
    private lateinit var newMarks: () -> ReaderHighlightController
    private lateinit var marks: ReaderHighlightController
    private lateinit var ready: TextReaderState.Ready
    private lateinit var passage: String
    private lateinit var page: TextLayoutResult
    private var shown by mutableStateOf<TextReaderState.Ready?>(null)
    /** As the app does through a turn. Without it, the next screen is as after the app was closed. */
    private var keepsMarks = false
    private val turns = mutableListOf<String>()
    /** While it is set, a new controller cannot read the book's words. */
    private var held: CompletableDeferred<Unit>? = null
    private val copied = mutableListOf<String>()
    /** What the note panel was last asked to write. */
    private var asked: ReaderNoteRequest? = null

    @Before
    fun openABook() {
        check(directory.mkdirs())
        database = ReaderDatabase.open(context, "$name.db")
        runBlocking {
            val importer = EpubImporter(context, database.readerDao(), File(directory, "library"))
            val body = "<p>The $WORDS lit the dark harbor quay. The $WORDS lit the wide harbor pier.</p>"
            importer.importBook(Uri.fromFile(textEpub(directory, "a.epub", "Harbor Notes", listOf("Harbor" to body)))) {}
            val book = database.readerDao().observeBooks().first().single()
            val index = TextBookIndex(importer.indexDirectory(book.id))
            val chapter = index.chapters().single()
            val source = index.immutableChapterSource(chapter, book.wordCount)
            categories = BookCategoryStore(database)
            newMarks = { ReaderHighlightController(book.id, scope, AnnotationStore(database), HighlightMutationStore(database), categories, loadChapterSource = { held?.await(); source }) }
            ready = TextReaderState.Ready(
                bookId = book.id, bookTitle = book.title, chapters = listOf(chapter), chapterIndex = 0, previous = null,
                current = index.slides(chapter, wordLimit = 50).single(), next = null, canGoBack = true, canGoForward = true,
                settings = ReaderSettings(), isPreview = false,
            )
        }
        passage = ready.current.paragraphs.single().text
        shown = ready
        phone.setContent {
            // A reopened app gets a new controller, which starts without marks and without an open one.
            val controller = remember { if (keepsMarks) marks else newMarks().also { marks = it } }
            DisposableEffect(controller) { onDispose { if (keepsMarks) controller.keepForTurn() } }
            // Large text shows the fan as rows with names, which a test can press.
            val large = Configuration(LocalConfiguration.current).apply { fontScale = 1.6f }
            val real = LocalClipboard.current
            val clipboard = remember(real) {
                object : Clipboard by real {
                    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                        copied += clipEntry?.clipData?.getItemAt(0)?.text.toString()
                    }
                }
            }
            CompositionLocalProvider(LocalConfiguration provides large, LocalClipboard provides clipboard) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    shown?.let {
                        TextReaderScreen(
                            state = it, onClose = {}, onPrevious = { turns += "back" }, onNext = { turns += "on" }, onChapter = {}, onSettings = {},
                            onResumeHere = {}, onReturnToPlace = {}, highlightController = controller,
                            onAddCategory = { new -> categories.add(ready.bookId, new) },
                            onRenameCategory = { id, new -> categories.rename(ready.bookId, id, new) },
                            readerNoteEditor = { request, _ -> SideEffect { asked = request } },
                        )
                    }
                }
            }
        }
        val found = mutableListOf<TextLayoutResult>()
        ui.onNodeWithText(passage).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(found)
        page = found.single()
    }

    @After
    fun close() {
        scope.cancel()
        database.close()
        context.deleteDatabase("$name.db")
        directory.deleteRecursively()
    }

    @Test
    fun chosenWordsStayChosenWhenThePhoneTurns() {
        choose()
        phone.emulateSavedInstanceStateRestore()
        ui.waitUntil(5_000) { isShown("Copy") }
        press("Habits")
        ui.waitUntil(5_000) { marks.state.value.highlights.isNotEmpty() }
        assertEquals("The mark must cover the chosen words", second() to second() + WORDS.length, marks.state.value.highlights.single().let { it.startCharOffset to it.endCharOffset })
        assertTrue("The words stay chosen for a note", isShown("Copy"))
        leaveTheWords()

        // Another turn must not bring the old choice back.
        phone.emulateSavedInstanceStateRestore()
        ui.waitForIdle()
        ui.onNodeWithText("Copy").assertDoesNotExist()
    }

    @Test
    fun undoStaysWhenThePhoneTurns() {
        keepsMarks = true
        choose()
        press("Habits")
        ui.waitUntil(5_000) { marks.state.value.highlights.isNotEmpty() }
        leaveTheWords()
        ui.waitUntil(5_000) { isShown("Undo") }
        phone.emulateSavedInstanceStateRestore()
        ui.waitForIdle()
        ui.onNodeWithText("Undo").assertIsDisplayed().performClick()
        ui.waitUntil(5_000) { marks.state.value.highlights.isEmpty() }
        assertEquals(0, runBlocking { database.highlightDao().all() }.size)
    }

    @Test
    fun aHalfTypedCategoryStaysWhenThePhoneTurns() {
        choose()
        press("+ New")
        field().performTextReplacement("The se")
        phone.emulateSavedInstanceStateRestore()
        ui.waitForIdle()
        field().assertTextEquals("The se")
        field().performTextInput("a")
        ui.onNodeWithText("Add").performClick()
        ui.waitUntil(5_000) { marks.state.value.highlights.isNotEmpty() }
        val mark = marks.state.value.highlights.single()
        assertEquals(second() to second() + WORDS.length, mark.startCharOffset to mark.endCharOffset)
        assertEquals("The sea", marks.state.value.categories.single { it.id == mark.categoryId }.name)
    }

    @Test
    fun aNewNameStaysAfterBackUntilThePanelForTheWordsCloses() {
        choose()
        press("+ New")
        field().performTextReplacement("The se")
        back()
        ui.onNodeWithContentDescription("Rename Habits").performScrollTo().performClick()
        field().assertTextEquals("Habits")
        field().performTextReplacement("Custom")
        back()
        phone.emulateSavedInstanceStateRestore()
        ui.waitForIdle()
        press("+ New")
        field().assertTextEquals("The se")
        back()

        press("Copy")
        ui.waitUntil(5_000) { !isShown("Copy") }
        choose()
        press("+ New")
        field().assertTextEquals("")
    }

    /** What Back and the cross do on the name panel. */
    private fun back() {
        ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).performSemanticsAction(SemanticsActions.Dismiss) { it() }
        ui.waitForIdle()
    }

    @Test
    fun anOpenMarkAndItsHalfTypedNameStayWhenThePhoneTurns() {
        openAMark()
        ui.onNodeWithContentDescription("Rename Habits").performScrollTo().performClick()
        field().performTextReplacement("Custom")
        phone.emulateSavedInstanceStateRestore()
        ui.waitForIdle()
        field().assertTextEquals("Custom")
        ui.onNodeWithText("Save").performClick()
        ui.waitUntil(5_000) { marks.state.value.categories.any { it.name == "Custom" } }
        ui.waitUntil(5_000) { isShown("Remove highlight") }
    }

    @Test
    fun aTapBesideAnOpenMarkOnlyLeavesIt() {
        for (height in listOf(0.2f, 0.3f)) {
            openAMark()
            ui.onRoot().performTouchInput { click(Offset(width - 12f * density, this.height * height)) }
            ui.waitForIdle()
            assertEquals("A tap at $height of the height", emptyList<String>() to null, turns.toList() to marks.state.value.chosenMarkId)
        }
        ui.mainClock.advanceTimeBy(1_000)
        ui.onRoot().performTouchInput { click(Offset(width - 12f * density, height * 0.2f)) }
        ui.waitForIdle()
        assertEquals("The next tap turns the passage again", listOf("back"), turns)
    }

    @Test
    fun copyRightAfterATapOnAMarkCopiesItsWords() {
        choose()
        press("Habits")
        ui.waitUntil(5_000) { marks.state.value.highlights.isNotEmpty() }
        leaveTheWords()
        // A reopened app has not read the mark's words yet.
        held = CompletableDeferred()
        phone.emulateSavedInstanceStateRestore()
        ui.waitUntil(5_000) { marks.state.value.highlights.isNotEmpty() }
        openAMark()
        press("Copy")
        ui.waitForIdle()
        held?.complete(Unit)
        ui.waitUntil(5_000) { copied.isNotEmpty() }
        ui.waitForIdle()
        assertEquals(listOf(WORDS), copied)
    }

    @Test
    fun aSecondTapOnTheSameMarkTakesItAwayAndUndoBringsItBack() {
        openAMark()
        val mark = marks.state.value.highlights.single()
        ui.mainClock.advanceTimeBy(1_000)
        ui.onNodeWithText(passage).performTouchInput { click(page.getBoundingBox(second() + 2).center) }
        ui.waitUntil(5_000) { marks.state.value.highlights.isEmpty() }
        assertEquals("The page stays", emptyList<String>(), turns.toList())
        ui.onNodeWithText("Undo").performClick()
        ui.waitUntil(5_000) { marks.state.value.highlights.isNotEmpty() }
        assertEquals(mark.startCharOffset to mark.endCharOffset, marks.state.value.highlights.single().run { startCharOffset to endCharOffset })
    }

    @Test
    fun itsOwnColorOnTheWheelTakesAMarkAwayToo() {
        openAMark()
        press("Habits")
        ui.waitUntil(5_000) { marks.state.value.highlights.isEmpty() }
    }

    @Test
    fun aSwipeDownClosesTheWheel() {
        choose()
        ui.onNodeWithText("Copy").performTouchInput { swipe(center, center + Offset(0f, 300.dp.toPx()), 250) }
        ui.waitUntil(5_000) { !isShown("Copy") }
        assertEquals(emptyList<String>(), turns.toList())
        assertEquals(0, marks.state.value.highlights.size)
    }

    @Test
    fun aNewPassageLeavesTheOpenMark() {
        openAMark()
        ui.runOnUiThread { shown = ready.copy(current = TextSlide(listOf(TextParagraph("The next words.")), 20, 23)) }
        ui.waitForIdle()
        assertNull(marks.state.value.chosenMarkId)
        ui.onNodeWithText("Remove highlight").assertDoesNotExist()
    }

    private fun second() = passage.lastIndexOf(WORDS)

    private fun field() = ui.onNode(androidx.compose.ui.test.hasSetTextAction())

    private fun choose() {
        val from = page.getBoundingBox(second() + 2).center
        val to = page.getBoundingBox(second() + 10).center
        ui.onNodeWithText(passage).performTouchInput {
            down(from)
            moveTo(from, delayMillis = viewConfiguration.longPressTimeoutMillis + 100L)
            for (step in 1..8) moveTo(from + (to - from) * (step / 8f), delayMillis = 16L)
            up()
        }
        ui.waitUntil(5_000) { isShown("Copy") }
    }

    /** Marked words stay chosen for a note. Back leaves them. */
    private fun leaveTheWords() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        ui.waitUntil(5_000) { ui.onAllNodesWithText("Copy").fetchSemanticsNodes().isEmpty() }
    }

    private fun openAMark() {
        if (marks.state.value.highlights.isEmpty()) {
            choose()
            press("Habits")
            ui.waitUntil(5_000) { marks.state.value.highlights.isNotEmpty() }
            leaveTheWords()
        }
        ui.mainClock.advanceTimeBy(1_000)
        ui.onNodeWithText(passage).performTouchInput { click(page.getBoundingBox(second() + 2).center) }
        ui.waitUntil(5_000) { isShown("Remove highlight") }
    }

    private fun isShown(text: String) = ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun press(text: String) = ui.onNodeWithText(text).performScrollTo().performClick()
}
