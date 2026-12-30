package dev.readonmob.reader.text

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.CategoryRules
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.notes.NoteListItem
import dev.readonmob.reader.notes.NotesViewModel
import dev.readonmob.reader.notes.ReaderNoteRequest
import dev.readonmob.reader.readerColorScheme
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule

internal abstract class PassageNotesFixture {
    @get:Rule
    val compose = createComposeRule()

    protected val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ReaderApplication
    protected val dao = app.database.readerDao()
    private val marks = app.database.highlightDao()
    protected val book = BookEntity("9a55".padEnd(64, '0'), "The glass lamp", "Ada Moss", 90_000, 1)
    private val ideas = CategoryRules.starting[0]
    private val people = CategoryRules.starting[2]
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    protected var back: OnBackPressedDispatcher? = null
    protected var asked: ReaderNoteRequest? = null
    protected var journal: String? = null
    protected var quoted: String? = null
    protected lateinit var controller: ReaderHighlightController

    protected fun uuid(id: String) = UUID.nameUUIDFromBytes("passage-$id".toByteArray()).toString()

    protected val words = "Rain tapped the glass. The lamp stayed lit."
    protected val slide = TextSlide(
        listOf(
            TextParagraph(
                words,
                source = TextParagraphSource(0, 0, 0, words.length, Regex("\\w+").findAll(words).mapIndexed { i, m -> SourceWordSpan(i, m.range.first, m.range.last + 1) }.toList()),
            ),
        ),
        0,
        8,
    )

    private fun mark(id: String, startWord: Int, start: Int, end: Int, category: String, note: String? = null) =
        HighlightEntity(uuid(id), uuid(id), book.id, startWord, startWord + 1, 0, 0, start, 0, 0, end, "sky", note, 10, 10, categoryId = category)

    @Before
    fun seed(): Unit = runBlocking {
        clear()
        dao.insertBookIgnore(book)
        app.database.bookCategoryDao().insertIgnore(CategoryRules.rowsFor(book.id, emptyList(), CategoryRules.starting))
        // A note with its highlight, a highlight alone and a note alone.
        dao.addNote(NoteEntity(uuid("linked"), book.id, 0, 2, "Rain tapped", "Wet evening.", 30, 30, people.id))
        dao.addNote(NoteEntity(uuid("alone"), book.id, 5, 7, "lamp stayed", "Warm light.", 20, 20, ideas.id))
        marks.upsertAll(listOf(mark("noted", 0, 0, 11, people.id, uuid("linked")), mark("bare", 3, 16, 21, ideas.id)))
    }

    @After
    fun clear(): Unit = runBlocking {
        app.database.openHelper.writableDatabase.execSQL("DELETE FROM books WHERE id = '${book.id}'")
    }

    @After
    fun stop() = scope.cancel()

    protected fun show(textSize: Float = 1f, leftHanded: Boolean = false, narrow: Boolean = false) {
        controller = ReaderHighlightController(
            book.id, scope, app.annotationStore, app.highlightMutationStore, app.bookCategoryStore, loadChapterSource = { null },
        )
        val model = NotesViewModel(app as Application)
        val state = TextReaderState.Ready(
            bookId = book.id, bookTitle = book.title, bookAuthor = book.author,
            chapters = listOf(TextChapter(0, "One", 0, 8, "section-0.json")), chapterIndex = 0,
            previous = null, current = slide, next = null, canGoBack = false, canGoForward = false,
            settings = ReaderSettings(leftHanded = leftHanded), isPreview = false,
        )
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            val notes by dao.observeAllNotes().collectAsState(emptyList())
            val here = notes.filter { it.bookId == book.id }.map { NoteListItem(it, book.title, book.author, null) }
            val page: @Composable () -> Unit = {
                CompositionLocalProvider(LocalReaderMotionScale provides 0f, LocalDensity provides Density(LocalDensity.current.density, textSize)) {
                    MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                        Box(Modifier.background(MaterialTheme.colorScheme.background)) {
                            TextReaderScreen(
                                state = state, onClose = {}, onPrevious = {}, onNext = {}, onChapter = {}, onSettings = {},
                                onResumeHere = {}, onReturnToPlace = {}, passageNotes = here, pageNotes = { model },
                                highlightController = controller,
                                readerNoteEditor = { request, _ -> asked = request },
                                onComposeReflection = { journal = it.noteId },
                                onOpenQuoteComposer = { excerpt, _, _ -> quoted = excerpt },
                            )
                        }
                    }
                }
            }
            if (narrow) DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(320.dp, 640.dp))) { page() } else page()
        }
        compose.waitUntil(8_000) { controller.state.value.highlights.size == 2 }
    }

    private fun there(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    protected fun waitFor(text: String, shown: Boolean = true) = compose.waitUntil("$text: $shown", 8_000) { there(text) == shown }
}
