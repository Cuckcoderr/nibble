package dev.readonmob.reader.notes

import android.app.Application
import android.net.Uri
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookCategoryStore
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.HighlightMutationStore
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.closeAfterReads
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.text.ReaderHighlightController
import dev.readonmob.reader.text.TextBookIndex
import dev.readonmob.reader.text.TextChapter
import dev.readonmob.reader.textEpub
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule

/** The note panel over a real book. A note on chosen words is stored together with its mark, or not at all. */
internal abstract class NoteWithMarkFixture {
    @get:Rule
    val ui = createComposeRule()

    protected val choices = listOf("Change", "Cancel")
    protected val name = "note-mark-${UUID.randomUUID()}"
    protected val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val application = context.applicationContext as Application
    protected val directory = File(context.cacheDir, name)
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    protected lateinit var database: ReaderDatabase
    protected lateinit var annotations: AnnotationsViewModel
    protected lateinit var categories: BookCategoryStore
    protected lateinit var marks: ReaderHighlightController
    protected lateinit var bookId: String
    protected lateinit var chapters: List<TextChapter>
    private var showing by mutableStateOf(true)
    protected var request by mutableStateOf<ReaderNoteRequest?>(null)
    protected var pressed: OnBackPressedDispatcher? = null
    protected var direct by mutableStateOf<(@Composable () -> Unit)?>(null)

    @Before
    fun openABook() = runBlocking {
        check(directory.mkdirs())
        database = ReaderDatabase.open(context, "$name.db")
        val importer = EpubImporter(context, database.readerDao(), File(directory, "library"))
        importer.importBook(Uri.fromFile(textEpub(directory, "a.epub", "Harbor", listOf("One" to "<p>The silver lantern lit the dark harbor quay.</p>")))) {}
        val book = database.readerDao().observeBooks().first().single()
        bookId = book.id
        val index = TextBookIndex(importer.indexDirectory(bookId))
        chapters = index.chapters()
        val source = index.immutableChapterSource(chapters.single(), book.wordCount)
        val store = AnnotationStore(database)
        categories = BookCategoryStore(database)
        marks = ReaderHighlightController(bookId, scope, store, HighlightMutationStore(database), categories, loadChapterSource = { source })
        annotations = AnnotationsViewModel.createForTest(application, database.readerDao(), annotationStore = store)
        val observed = categories.observe(bookId).stateIn(scope, SharingStarted.Eagerly, emptyList())
        ui.setContent {
            if (!showing) return@setContent
            pressed = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                val list by observed.collectAsState()
                direct?.invoke()
                request?.let { open ->
                    ReaderNoteEditor(open, annotations, remember { NoteStore(annotations, categories, marks, chapters) }, list, "One", dark = false, leftHanded = false, onDismiss = { request = null }) { _, modifier ->
                        Box(modifier)
                    }
                }
            }
        }
    }

    @After
    fun close() {
        // Dispose the editor and its category collector before closing their database.
        ui.runOnIdle { showing = false }
        ui.waitForIdle()
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        database.closeAfterReads()
        context.deleteDatabase("$name.db")
        directory.deleteRecursively()
    }

    /** A page of the panel takes touches only after the time of a double tap. */
    protected fun openPage(word: String) {
        ui.onNodeWithText(word).performClick()
        waitOutADoubleTap()
    }

    protected fun waitOutADoubleTap() = ui.mainClock.advanceTimeBy(600)

    /** The question about an unsaved note, in a window of this size. The real keyboard stays closed. */
    @OptIn(ExperimentalComposeUiApi::class)
    protected fun showQuestion(width: Dp, height: Dp, textScale: Float, leftHanded: Boolean) {
        val session = NoteEditorSessionState.fromNew(ReaderNoteRequest(bookId, 1, 3, "silver lantern")).withBody("Words").withCategory("a")
        ui.runOnIdle {
            direct = {
                val density = LocalDensity.current.density
                NoBars {
                    // Inside, because the window without bars brings the phone's own text size.
                    CompositionLocalProvider(LocalDensity provides Density(density, textScale)) {
                        Box(Modifier.width(width).height(height)) {
                            InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) {
                                NotePanel(session, listOf(BookCategory("a", "Ideas", HighlightMarker.HONEY)), "One", dark = false, leftHanded = leftHanded, asksOverlap = true, actions = quiet { }) { _, modifier -> Box(modifier) }
                            }
                        }
                    }
                }
            }
        }
        ui.waitForIdle()
    }

    /** No status bar and no bar below. The corner reads the insets itself, so consuming them is not enough. */
    @Composable
    protected fun NoBars(content: @Composable () -> Unit) =
        DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(WindowInsetsCompat.Builder().build()), content)

    protected fun quiet(onChange: ((NoteEditorSessionState) -> NoteEditorSessionState) -> Unit) = NotePanelActions(
        onChange = onChange, onSave = {}, onClose = {}, onReloadLatest = {}, onOverwrite = {}, onAddCategory = { throw AssertionError() }, onReplaceMarks = {}, onKeepMarks = {},
    )

    protected fun open(marksWords: Boolean = true) {
        ui.runOnIdle { request = ReaderNoteRequest(bookId, 1, 3, "silver lantern", marksWords = marksWords) }
        ui.waitUntil(5_000) { ui.onAllNodes(SemanticsMatcher("field") { "Your note" in it.config.toString() }).fetchSemanticsNodes().isNotEmpty() }
    }

    /**
     * A phone's keyboard opens and closes in its own time and moves the corner button, so a tap could miss it. This presses the
     * button itself. NoteWithMarkHostTest taps it, without a keyboard.
     */
    protected fun write(body: String, choose: () -> Unit) {
        open()
        ui.onNodeWithContentDescription("Your note").performTextInput(body)
        ui.openNoteChoices()
        choose()
        pressCorner("Done")
        pressCorner("Save")
        ui.waitUntil(5_000) { request == null }
    }

    private fun pressCorner(text: String) {
        ui.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)
        waitOutADoubleTap()
    }

    protected fun insert(words: String) {
        val field = ui.onNodeWithContentDescription("Your note").fetchSemanticsNode()
        requireNotNull(field.config[SemanticsActions.InsertTextAtCursor].action)(AnnotatedString(words))
    }

    protected fun back() {
        ui.runOnUiThread { requireNotNull(pressed).onBackPressed() }
        ui.waitForIdle()
    }

    protected fun press(text: String) = ui.onNodeWithText(text).performScrollTo().performClick()

    protected fun stored(): List<HighlightEntity> = runBlocking { database.highlightDao().forBook(bookId) }

    protected fun notes(): List<NoteEntity> = runBlocking { database.readerDao().notes(bookId) }
}
