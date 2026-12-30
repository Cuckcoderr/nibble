package dev.readonmob.reader.notes

import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.R
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookCategoryStore
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.WritingDraftKind
import dev.readonmob.reader.data.WritingDraftPayload
import dev.readonmob.reader.readerColorScheme
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val SENTENCE = "James has waited years for one day."
private const val TIMES = 3

/** Every letter the reader types must reach the field, the draft and the note. */
@RunWith(AndroidJUnit4::class)
class NoteEditorTypingTest : RealKeysTest() {
    private val databaseName = "note-typing-${UUID.randomUUID()}.db"
    private val book = BookEntity("d".repeat(64), "Harbor Stories", "Author", wordCount = 300, importedAtMillis = 10L)
    private val noteLabel = application.getString(R.string.notes_body_hint)
    private val passageLabel = application.getString(R.string.note_edit_words)
    private lateinit var database: ReaderDatabase
    private lateinit var annotations: AnnotationsViewModel

    /** How often the editor asked to be closed. */
    @Volatile private var closed = 0

    @Before
    fun open() = runBlocking {
        database = ReaderDatabase.open(application, databaseName)
        database.readerDao().addBook(book)
        annotations = AnnotationsViewModel.createForTest(
            application = application,
            dao = database.readerDao(),
            annotationStore = AnnotationStore(database),
        )
    }

    @After
    fun close() {
        database.close()
        application.deleteDatabase(databaseName)
    }

    @Test
    fun newNoteKeepsEveryLetterInTheFieldTheDraftAndTheNote() = editing(ReaderNoteRequest(book.id, 10, 20, "The passage. ")) {
        val typed = SENTENCE.repeat(TIMES)
        type(noteLabel, typed)
        assertField(noteLabel, typed)
        inChoices {
            type(passageLabel, SENTENCE)
            assertField(passageLabel, "The passage. $SENTENCE")
        }
        assertField(noteLabel, typed)
        assertDraft(typed, "The passage. $SENTENCE")

        tap(R.string.look_up_save)
        assertNote(typed, "The passage. $SENTENCE")
        assertNull(draft())
    }

    @Test
    fun existingNoteTakesTheNewerCopyOnlyWhenTheReaderAsksForIt() {
        val note = NoteEntity(
            id = UUID.randomUUID().toString(), bookId = book.id, startWord = 10, endWordExclusive = 20, excerpt = "The passage.",
            body = "First. ", createdAtMillis = 100L, updatedAtMillis = 100L,
        )
        runBlocking { database.readerDao().addNote(note) }
        editing(ReaderNoteRequest(book.id, 10, 20, "The passage.", noteId = note.id)) {
            assertField(noteLabel, "First. ")
            type(noteLabel, SENTENCE)
            assertField(noteLabel, "First. $SENTENCE")

            changeElsewhere(note.copy(excerpt = "Newer passage.", body = "Newer. "))
            tap(R.string.look_up_save)
            tap(R.string.note_take_latest)
            assertField(noteLabel, "Newer. ")
            inChoices { assertField(passageLabel, "Newer passage.") }
            type(noteLabel, SENTENCE)
            assertField(noteLabel, "Newer. $SENTENCE")

            changeElsewhere(note.copy(body = "Newest."))
            tap(R.string.look_up_save)
            tap(R.string.note_keep_mine)
            assertNote("Newer. $SENTENCE", "Newer passage.")
        }
    }

    @Test
    fun takingTheLatestNoteForgetsTheOlderDraft() {
        val note = NoteEntity(
            id = UUID.randomUUID().toString(), bookId = book.id, startWord = 10, endWordExclusive = 20, excerpt = "The passage.",
            body = "First. ", createdAtMillis = 100L, updatedAtMillis = 100L,
        )
        runBlocking { database.readerDao().addNote(note) }
        val request = ReaderNoteRequest(book.id, 10, 20, "The passage.", noteId = note.id)
        editing(request) {
            type(noteLabel, SENTENCE)
            assertDraft("First. $SENTENCE", "The passage.")

            changeElsewhere(note.copy(body = "Newer. "))
            tap(R.string.look_up_save)
            tap(R.string.note_take_latest)
            assertField(noteLabel, "Newer. ")
            assertSoon(0) { runBlocking { drafts().size } }
        }
        editing(request) {
            assertField(noteLabel, "Newer. ")
        }
    }

    @Test
    fun foundDraftLoadsOnceAndThenKeepsEveryLetter() {
        val request = ReaderNoteRequest(book.id, 10, 20, "The passage.")
        runBlocking {
            annotations.saveNoteDraft(NoteEditorSessionState.fromNew(request).withBody("From the draft. ").withExcerpt("Draft passage."))
        }
        editing(request) {
            assertField(noteLabel, "From the draft. ")
            inChoices { assertField(passageLabel, "Draft passage.") }
            type(noteLabel, SENTENCE)
            assertField(noteLabel, "From the draft. $SENTENCE")
            assertDraft("From the draft. $SENTENCE", "Draft passage.")
        }
    }

    @Test
    fun turningThePhoneAndLeavingTheAppKeepTheWords() = editing(ReaderNoteRequest(book.id, 10, 20, "The passage. ")) {
        inChoices { type(passageLabel, "More.") }
        type(noteLabel, SENTENCE)
        assertField(noteLabel, SENTENCE)

        turn()
        assertField(noteLabel, SENTENCE)
        inChoices { assertField(passageLabel, "The passage. More.") }
        type(noteLabel, SENTENCE)
        assertField(noteLabel, SENTENCE.repeat(2))

        leave()
        assertDraft(SENTENCE.repeat(2), "The passage. More.")
        assertEquals(1, runBlocking { drafts().size })
        comeBack()
    }

    @Test
    fun keepDraftWaitsForASaveThatIsStillRunning() = editing(ReaderNoteRequest(book.id, 10, 20, "The passage.")) {
        type(noteLabel, SENTENCE)
        assertDraft(SENTENCE, "The passage.")
        whileWritesWait {
            type(noteLabel, SENTENCE)
            // Long enough for the automatic save to start.
            SystemClock.sleep(1_500)
            tap(R.string.reader_close)
        }
        assertSoon(1) { closed }
        assertDraft(SENTENCE.repeat(2), "The passage.")
    }

    @Test
    fun aStarWithoutWordsClosesWithoutAQuestionAndLeavesNoDraft() = editing(ReaderNoteRequest(book.id, 10, 10, "")) {
        tap(R.string.notes_star)
        // The star alone is kept as a draft after a pause.
        assertSoon(true) { draft() != null }
        tap(R.string.reader_close)
        assertSoon(1) { closed }
        assertNull(draft())
    }

    @Test
    fun anUndoneChangeClosesWithoutAQuestionAndLeavesNoDraft() = editing(ReaderNoteRequest(book.id, 10, 20, "The passage.")) {
        type(noteLabel, "x")
        assertDraft("x", "The passage.")
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DEL)
        assertField(noteLabel, "")
        tap(R.string.reader_close)
        assertSoon(1) { closed }
        assertNull(draft())
    }

    @Test
    fun turningThePhoneKeepsTheNameOfANewCategory() = editing(ReaderNoteRequest(book.id, 10, 20, "The passage.")) {
        val nameLabel = application.getString(R.string.fan_name)
        openChoices()
        tap(R.string.fan_new)
        type(nameLabel, "Tides")
        assertField(nameLabel, "Tides")

        turn(nameLabel)
        assertField(nameLabel, "Tides")
        type(nameLabel, "x")
        assertField(nameLabel, "Tidesx")
    }

    /** Holds the database, so every write that starts during [steps] is still running when they end. */
    private fun whileWritesWait(steps: () -> Unit) {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = thread { database.runInTransaction { started.countDown(); release.await() } }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            steps()
        } finally {
            release.countDown()
            holder.join()
        }
    }

    /** The note's copied words stand behind the color and More. */
    private fun inChoices(steps: () -> Unit) {
        openChoices()
        steps()
        tap(R.string.note_done)
    }

    private fun openChoices() {
        // This test reads the screen as TalkBack does, so the list stands in for the wheel.
        val none = application.getString(R.string.note_category_none)
        val chosen = application.getString(R.string.note_category_named, "Ideas")
        tap(eventually("No color") { listOf(none, chosen).firstOrNull { node(it) != null } })
    }

    private fun editing(request: ReaderNoteRequest, steps: Editor.() -> Unit) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            Editor(scenario, request).apply { show(); steps() }
        }
    }

    private inner class Editor(private val scenario: ActivityScenario<ComponentActivity>, private val request: ReaderNoteRequest) {
        /** [open] is the label of the field that the panel shows. */
        fun show(open: String = noteLabel) {
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                        val store = remember { BookCategoryStore(database) }
                        val categories by remember { store.observe(book.id) }.collectAsState(emptyList())
                        ReaderNoteEditor(
                            request, annotations, remember { NoteStore(annotations, store) }, categories, book.title,
                            dark = false, leftHanded = false, onDismiss = { closed++ },
                        ) { _, modifier -> Box(modifier) }
                    }
                }
            }
            eventually("The editor did not open") { field(open) }
        }

        /** Android makes a new activity from the saved state, as it does after a turn or after closing the app. */
        fun turn(open: String = noteLabel) {
            scenario.recreate()
            show(open)
        }

        fun leave() {
            scenario.moveToState(Lifecycle.State.CREATED)
        }

        /** Closing an activity that is still stopped takes Android 45 seconds. */
        fun comeBack() {
            scenario.moveToState(Lifecycle.State.RESUMED)
        }
    }

    private fun changeElsewhere(note: NoteEntity) =
        runBlocking { database.readerDao().updateNote(note.copy(updatedAtMillis = System.currentTimeMillis())) }

    private fun assertDraft(body: String, passage: String) = assertSoon(body to passage) {
        (draft()?.payload as? WritingDraftPayload.NoteDraft)?.let { it.body to it.excerpt }
    }

    private fun assertNote(body: String, passage: String) = assertSoon(body to passage) {
        runBlocking { database.readerDao().notes(book.id) }.singleOrNull()?.let { it.body to it.excerpt }
    }

    private suspend fun drafts() = AnnotationStore(database).observeDrafts(WritingDraftKind.NOTE).first()

    private fun draft() = runBlocking { drafts().firstOrNull() }
}
