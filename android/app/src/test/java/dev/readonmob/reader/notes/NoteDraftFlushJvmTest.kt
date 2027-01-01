package dev.readonmob.reader.notes

import android.app.Application
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.DraftSaveResult
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.WritingDraftPayload
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The draft that a stopped editor leaves behind holds its last change. */
@OptIn(ExperimentalCoroutinesApi::class)
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class NoteDraftFlushJvmTest {
    private val book = BookEntity("d".repeat(64), "Harbor Stories", "Author", wordCount = 300, importedAtMillis = 10L)
    private val request = ReaderNoteRequest(book.id, 10, 20, "The passage.")
    private val time = AtomicLong(100L)
    /** While it is set, a save waits where it asks for the time. Reading goes on. */
    @Volatile private var held: CountDownLatch? = null
    private lateinit var database: ReaderDatabase
    private lateinit var store: AnnotationStore
    private lateinit var annotations: AnnotationsViewModel

    @Before
    fun open() {
        Dispatchers.setMain(Dispatchers.Default)
        val application: Application = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(application, ReaderDatabase::class.java).build()
        runBlocking { database.readerDao().addBook(book) }
        store = AnnotationStore(database)
        annotations = AnnotationsViewModel.createForTest(application, database.readerDao(), store, clock = {
            held?.await(10, TimeUnit.SECONDS)
            time.incrementAndGet()
        })
    }

    @After
    fun close() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun anEditorThatOpensAgainWaitsForTheLastChange() = runBlocking {
        val saved = save(NoteEditorSessionState.fromNew(request).withBody("Words").copy(draftId = UUID.randomUUID().toString()))
        val release = CountDownLatch(1)
        held = release
        try {
            annotations.flushNoteDraftInBackground(saved.withStarred(true))
            val opened = async { annotations.loadNoteEditorSession(request) }
            assertNull(withTimeoutOrNull(500) { opened.await() })
            release.countDown()
            val found = withTimeout(5_000) { opened.await() }.recoverableDraft
            assertTrue((found?.payload as WritingDraftPayload.NoteDraft).starred)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun aChangeAfterARunningSaveIsNotDropped() = runBlocking {
        val first = save(NoteEditorSessionState.fromNew(request).withBody("Words").copy(draftId = UUID.randomUUID().toString()))
        save(first.withBody("Other words"))

        // The editor stopped before the second save reported its time.
        annotations.flushNoteDraftInBackground(first.withStarred(true))

        val id = checkNotNull(first.draftId)
        suspend fun starred() = (store.getDraft(id)?.payload as WritingDraftPayload.NoteDraft).starred
        withTimeoutOrNull(3_000) { while (!starred()) delay(20) }
        assertTrue(starred())
    }

    @Test
    fun aHighlightRestoredWhileTheDraftWasClosedStaysLinked() = runBlocking {
        val id = UUID.randomUUID().toString()
        val draft = save(NoteEditorSessionState.fromNew(request).withBody("My note").copy(
            draftId = UUID.randomUUID().toString(), linkedHighlightIds = listOf(id),
        ))
        val reopen = request.copy(standaloneDraftId = draft.draftId)
        database.highlightDao().upsertAll(listOf(HighlightEntity(id, id, book.id, 10, 20, 0, 0, 0, 1, 0, 10, "sky", null, 1, 1)))
        assertEquals(listOf(id), annotations.loadNoteEditorSession(reopen).applyRecoverableDraft().linkedHighlightIds)
    }

    @Test
    fun closingAfterAnUndoneChangeThrowsAwayOnlyTheEditorsOwnDraft() = runBlocking {
        val found = save(NoteEditorSessionState.fromNew(request).withBody("Older words").copy(draftId = UUID.randomUUID().toString()))
        val own = UUID.randomUUID().toString()
        val opened = annotations.loadNoteEditorSession(request).writingInto(own)
        val typed = save(opened.withBody("Words"))
        val undone = typed.withBody("")

        assertEquals(NoteClosing.DISCARD, undone.closing)
        assertEquals(own, undone.draftId)
        assertEquals(found.draftId, undone.recoverableDraft?.id)
    }

    /** The older category came back after a turn of the phone, because a change back to the start left the draft as it was. */
    @Test
    fun aChangeBackToTheStartReachesTheDraft() = runBlocking {
        val opened = NoteEditorSessionState.fromNew(request).startingIn("first").copy(draftId = UUID.randomUUID().toString())
        val moved = save(opened.withCategory("second"))

        annotations.flushNoteDraftInBackground(moved.withCategory("first"))

        assertEquals("first", annotations.loadNoteEditorSession(request).startingIn("first").writingInto(checkNotNull(opened.draftId)).categoryId)
    }

    private suspend fun save(state: NoteEditorSessionState): NoteEditorSessionState {
        val result = annotations.saveNoteDraft(state) as DraftSaveResult.Saved
        return state.copy(draftUpdatedAtMillis = result.draft.updatedAtMillis)
    }
}
