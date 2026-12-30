package dev.readonmob.reader.notes

import dev.readonmob.reader.AndroidHostTest
import org.junit.experimental.categories.Category
import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.DraftSaveResult
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.NotePaperTone
import dev.readonmob.reader.data.NoteSaveResult
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.WritingDraftPayload
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class StickyNotesAndEditorTest {
    @Test
    fun scopedDraftsRevisionAndUndo() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val application = context.applicationContext as Application
        val dbName = "sticky-notes-${UUID.randomUUID()}.db"
        val db = ReaderDatabase.open(context, dbName)
        try {
            val dao = db.readerDao()
            val store = AnnotationStore(db)
            var now = 1_000L
            val vm = AnnotationsViewModel.createForTest(
                application = application,
                dao = dao,
                clock = { now },
                annotationStore = store,
            )

            val bookId = "c".repeat(64)
            dao.addBook(BookEntity(bookId, "Harbor Stories", "Author", wordCount = 300, importedAtMillis = 10L))

            // Save two new drafts at distinct passages in the same book — must never cross-contaminate.
            val req1 = ReaderNoteRequest(bookId, 10, 20, "Passage one")
            val req2 = ReaderNoteRequest(bookId, 80, 95, "Passage two")
            val s1 = vm.loadNoteEditorSession(req1).withBody("Draft one private").withPaperTone(NotePaperTone.MINT.id)
            val s2 = vm.loadNoteEditorSession(req2).withBody("Draft two private").withPaperTone(NotePaperTone.BLUSH.id)
            assertTrue(vm.saveNoteDraft(s1) is DraftSaveResult.Saved)
            now += 100L
            assertTrue(vm.saveNoteDraft(s2) is DraftSaveResult.Saved)

            val reloaded1 = vm.loadNoteEditorSession(req1)
            val reloaded2 = vm.loadNoteEditorSession(req2)
            assertEquals("Draft one private", (reloaded1.recoverableDraft?.payload as WritingDraftPayload.NoteDraft).body)
            assertEquals("Draft two private", (reloaded2.recoverableDraft?.payload as WritingDraftPayload.NoteDraft).body)
            assertNull(vm.loadNoteEditorSession(ReaderNoteRequest(bookId, 140, 155, "Passage three")).recoverableDraft)

            // Commit new note linked to a highlight & clear draft atomically.
            val hlId = UUID.randomUUID().toString()
            db.highlightDao().upsertAll(
                listOf(
                    HighlightEntity(
                        id = hlId,
                        originalMarkId = hlId,
                        bookId = bookId,
                        startWord = 10,
                        endWordExclusive = 20,
                        startChapterIndex = 0,
                        startBlockIndex = 0,
                        startCharOffset = 0,
                        endChapterIndex = 0,
                        endBlockIndex = 0,
                        endCharOffset = 11,
                        markerId = HighlightMarker.SAGE.id,
                        noteId = null,
                        createdAtMillis = 500L,
                        updatedAtMillis = 500L,
                    ),
                ),
            )
            now += 100L
            val resumed1 = reloaded1.applyRecoverableDraft().copy(linkedHighlightIds = listOf(hlId))
            val savedResult = vm.commitNote(resumed1) as NoteSaveResult.Saved
            val createdNote = savedResult.note
            assertEquals(10, createdNote.startWord)
            assertEquals(20, createdNote.endWordExclusive)
            assertEquals(NotePaperTone.MINT.id, createdNote.paperTone)
            assertEquals(createdNote.id, db.highlightDao().byId(hlId)?.noteId)
            assertNull(vm.loadNoteEditorSession(req1).recoverableDraft)

            // Link a journal entry, then edit note preserving ID, createdAt, bounds, and links; stale revision rejected.
            val section = dao.createJournalSection("Log", createdAtMillis = now)
            val journalEntry = dao.addJournalEntry(
                sectionId = section.id,
                reflection = "Reflection",
                noteId = createdNote.id,
                bookId = bookId,
                startWord = 10,
                excerpt = createdNote.excerpt,
                createdAtMillis = now,
            )

            val editReq = ReaderNoteRequest(bookId, 10, 20, createdNote.excerpt.orEmpty(), noteId = createdNote.id)
            val editSessionA = vm.loadNoteEditorSession(editReq).withExcerpt("Trimmed quote").withBody("Edited body")
            val editSessionB = vm.loadNoteEditorSession(editReq).withBody("Conflicting edit")
            now += 200L
            val editSaved = vm.commitNote(editSessionA) as NoteSaveResult.Saved
            assertEquals(createdNote.id, editSaved.note.id)
            assertEquals(createdNote.createdAtMillis, editSaved.note.createdAtMillis)
            assertEquals(10, editSaved.note.startWord)
            assertEquals(20, editSaved.note.endWordExclusive)
            assertEquals("Trimmed quote", editSaved.note.excerpt)

            now += 100L
            val staleResult = vm.commitNote(editSessionB)
            assertTrue(staleResult is NoteSaveResult.StaleRevision)

            // Delete with atomic undo preserves independent highlight & journal snapshot, and Undo restores all links.
            vm.deleteNote(createdNote.id)
            val pending = withTimeout(5_000) { vm.pendingUndoDelete.first { it != null } }
            assertNotNull(pending)
            assertNull(dao.note(createdNote.id))
            assertNull(db.highlightDao().byId(hlId)?.noteId)
            assertNull(db.highlightDao().journalEntryById(journalEntry.id)?.noteId)

            vm.undoDeleteNote()
            withTimeout(5_000) { vm.notesState.first { it.notes.any { item -> item.note.id == createdNote.id } } }
            assertEquals(createdNote.id, db.highlightDao().byId(hlId)?.noteId)
            assertEquals(createdNote.id, db.highlightDao().journalEntryById(journalEntry.id)?.noteId)
        } finally {
            db.close()
            application.deleteDatabase(dbName)
        }
    }
}
