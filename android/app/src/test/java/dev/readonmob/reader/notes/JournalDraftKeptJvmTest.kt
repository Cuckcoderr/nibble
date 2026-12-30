package dev.readonmob.reader.notes

import android.os.Looper
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.WritingDraftKind
import dev.readonmob.reader.data.WritingDraftPayload.JournalDraft
import dev.readonmob.reader.data.createJournalBook
import java.util.UUID
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Android can close the screen at any moment. Every letter typed before that must be in the draft. */
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JournalDraftKeptJvmTest {
    private val app get() = RuntimeEnvironment.getApplication() as ReaderApplication
    private val models = ViewModelStore()

    @After
    fun tearDown() = app.database.close()

    @Test
    fun undoFromTheListKeepsTheOtherEntryTheReaderHasSinceOpened() = undoAfterMovingOn(false)

    @Test
    fun undoFromAnOpenEntryKeepsThePageChosenAfterDeletion() = undoAfterMovingOn(true)

    private fun undoAfterMovingOn(fromOpenEntry: Boolean) {
        val section = runBlocking { app.database.createJournalBook("Days") }
        val diary = ViewModelProvider.create(models, ViewModelProvider.AndroidViewModelFactory(app))[JournalViewModel::class.java]
        val entries = List(2) { i ->
            JournalEntryEntity(UUID.randomUUID().toString(), section.id, reflection = "Entry $i", position = i, createdAtMillis = 1, updatedAtMillis = 1)
        }
        runBlocking { entries.forEach { app.database.readerDao().insertJournalEntryIgnore(it) } }
        diary.navigate(JournalLocation(section.id, entry = entries.first().id.takeIf { fromOpenEntry }, open = true))
        diary.deleteEntry(entries.first().id)
        if (fromOpenEntry) diary.navigate(JournalLocation(section.id, entries.last().id, open = true))
        await { diary.notice != null }
        val reading = JournalLocation(section.id, entries.last().id, scroll = 42, open = true)
        diary.navigate(reading)
        val undo = checkNotNull(diary.notice?.undo)
        runBlocking { assertTrue(undo()) }
        assertEquals(2, entries().size)
        assertEquals(reading, diary.location)
    }

    private fun writing(note: NoteEntity? = null): JournalViewModel {
        val section = runBlocking { app.database.createJournalBook("Days") }
        return ViewModelProvider.create(models, ViewModelProvider.AndroidViewModelFactory(app))[JournalViewModel::class.java].also { it.start(section.id, about = note?.asSource()) }
    }

    private fun JournalViewModel.type(words: String) {
        val session = checkNotNull(editor)
        session.value.setTextAndPlaceCursorAtEnd(words)
        Snapshot.sendApplyNotifications()
        change(session.section)
    }

    private fun drafts() = runBlocking { app.annotationStore.observeDrafts(WritingDraftKind.JOURNAL_ENTRY).first() }.map { (it.payload as JournalDraft).reflection }

    private fun assertDraft(words: String) {
        val end = System.currentTimeMillis() + 5_000
        while (drafts() != listOf(words) && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertEquals(listOf(words), drafts())
    }

    private fun await(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!done() && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertTrue(done())
    }

    private fun entries() = runBlocking { app.database.readerDao().allJournalEntries() }

    @Test
    fun aDraftOfADeletedNoteCanStillBeWrittenAndSaved() {
        val dao = app.database.readerDao()
        val book = BookEntity("a".repeat(64), "Harbor", null, wordCount = 100, importedAtMillis = 1L)
        val note = NoteEntity(UUID.randomUUID().toString(), book.id, 2, 8, null, "A note", 1L, 1L)
        runBlocking { dao.addBook(book); dao.addNote(note) }
        val model = writing(note)
        val section = runBlocking { dao.journalSections() }.single()
        model.flush(leave = true)
        await { model.editor == null }
        val draft = runBlocking { app.annotationStore.observeDrafts(WritingDraftKind.JOURNAL_ENTRY).first() }.single()
        runBlocking { dao.deleteNote(note.id) }

        model.resume(draft, listOf(JournalSectionGroup(section, emptyList())))
        model.commit()
        await { model.editor?.busy == false }
        val session = checkNotNull(model.editor)
        assertEquals(WritingStatus.READY, session.status)
        assertFalse(session.canCommit)
        assertEquals(emptyList<String>(), drafts())
        assertEquals(0, entries().size)

        model.type("Still worth keeping")
        model.commit()
        await { model.editor == null }
        assertEquals("Still worth keeping" to null, entries().single().let { it.reflection to it.noteId })
        assertEquals(emptyList<String>(), drafts())
    }

    @Test
    fun retryAfterAFailedSaveSavesTheEntry() {
        val model = writing()
        val database = app.database.openHelper.writableDatabase
        database.execSQL("CREATE TRIGGER fail_entry BEFORE INSERT ON journal_entries BEGIN SELECT RAISE(ABORT, 'Simulated failure'); END")
        model.type("Worth keeping")
        model.commit()
        await { model.editor?.let { it.status == WritingStatus.FAILED && !it.busy } == true }
        database.execSQL("DROP TRIGGER fail_entry")

        model.retry()
        await { model.editor == null }
        assertEquals("Worth keeping", entries().single().reflection)
    }

    @Test
    fun aNewEntryReturnsToItsJournalAndAChangedOneToItself() {
        val model = writing()
        val section = checkNotNull(model.editor).section
        model.type("The first page")
        model.commit()
        await { model.editor == null }
        val entry = entries().single()
        assertEquals(JournalLocation(section, entry = null, open = true), model.location)
        assertEquals(entry.id, model.newEntry)

        model.navigate(JournalLocation(section, entry.id, open = true))
        model.start(section, entry)
        model.type("The first page, again")
        model.commit()
        await { model.editor == null }
        assertEquals(JournalLocation(section, entry.id, open = true), model.location)
    }

    @Test
    fun wordsTypedJustBeforeTheScreenClosesAreKept() {
        writing().type("The last words")
        models.clear()
        assertDraft("The last words")
    }

    @Test
    fun aSaveThatWaitsForTheDatabaseGoesOnAfterTheScreenCloses() {
        val model = writing()
        val busy = CountDownLatch(1); val free = CountDownLatch(1)
        val other = thread { app.database.runInTransaction { busy.countDown(); free.await() } }
        busy.await()
        model.type("Half a line")
        model.flush()
        model.type("Half a line and the rest")
        model.flush()
        models.clear()
        free.countDown(); other.join()
        assertDraft("Half a line and the rest")
    }
}
