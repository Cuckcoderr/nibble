package dev.readonmob.reader.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AnnotationPersistenceJvmTest {
    private lateinit var context: Context
    private lateinit var db: ReaderDatabase
    private lateinit var store: AnnotationStore
    private lateinit var tempDir: File

    private val bookA = BookEntity("a".repeat(64), "Harbor Light", "Author A", wordCount = 200, importedAtMillis = 100L)
    private val bookB = BookEntity("b".repeat(64), "River Song", "Author B", wordCount = 150, importedAtMillis = 110L)

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        tempDir = File(context.cacheDir, "annot-persist-${UUID.randomUUID()}").apply { check(mkdirs()) }
        db = Room.inMemoryDatabaseBuilder(context, ReaderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = AnnotationStore(db)
    }

    @After
    fun tearDown() {
        db.close()
        tempDir.deleteRecursively()
    }

    @Test
    fun movingEntriesPreservesOrderAndRejectsAnOldEditWithoutChangingTheSource() = runBlocking {
        val dao = db.readerDao()
        dao.addBook(bookA)
        val section = dao.createJournalSection("Letters", 1)
        val target = dao.createJournalSection("Ideas", 2)
        val note = NoteEntity(UUID.randomUUID().toString(), bookA.id, 2, 8, "Harbor", "A note", 3, 3)
        dao.addNote(note)
        val first = dao.addJournalEntry(section.id, "First reflection", note.id, bookA.id, 2, "Harbor", 4)
        val second = dao.addJournalEntry(section.id, "Second reflection", createdAtMillis = 5)
        val earlier = dao.addJournalEntry(target.id, "Earlier", createdAtMillis = 6)
        val journal = JournalStore(db)
        val payload = WritingDraftPayload.JournalDraft(section.id, note.id, bookA.id, 2, "Harbor", "Changed")
        val edit = WritingDraftRecord(UUID.randomUUID().toString(), WritingDraftKind.JOURNAL_ENTRY,
            first.id, 10, first.updatedAtMillis, payload)
        val saved = requireNotNull(journal.commit(edit, "Journal", now = 4))
        assertTrue(saved.updatedAtMillis > first.updatedAtMillis)
        assertEquals(first.createdAtMillis, saved.createdAtMillis)
        assertNull(journal.commit(edit, "Journal"))
        assertTrue(runCatching { journal.removeSection(section.id, target.id, 1) }.isFailure)
        assertEquals(2, dao.journalEntries(section.id).size)
        journal.removeSection(section.id, target.id, 2)
        assertEquals(listOf(earlier.id, first.id, second.id), dao.journalEntries(target.id).map { it.id })
        assertEquals(note, dao.note(note.id))
        assertNull(journal.commit(edit.copy(baseRevisionMillis = saved.updatedAtMillis), "Journal"))
        assertEquals("Changed", dao.journalEntries(target.id)[1].reflection)
    }

    @Test
    fun migratesV6ToV7() = runBlocking {
        val dbName = "v6.db"
        val dbFile = context.getDatabasePath(dbName).apply { parentFile?.mkdirs() }
        val noteId = UUID.randomUUID().toString()
        val sectionId = UUID.randomUUID().toString()
        val entryId = UUID.randomUUID().toString()
        val runId = UUID.randomUUID().toString()

        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { v6 ->
            version6Schema.forEach(v6::execSQL)
            v6.execSQL("INSERT INTO books VALUES ('${bookA.id}', 'Harbor Light', 'Author A', 200, 100, 'plate_1', 'mark_1')")
            v6.execSQL("INSERT INTO reading_runs VALUES ('$runId', '${bookA.id}', 120, NULL, 25, 4000)")
            v6.execSQL("INSERT INTO read_word_ranges VALUES ('$runId', 0, 30)")
            v6.execSQL("INSERT INTO notes VALUES ('$noteId', '${bookA.id}', 10, 18, 'old quote', 'old note', 200, 210, NULL, 1, 1)")
            v6.execSQL("INSERT INTO journal_sections VALUES ('$sectionId', 'Notebook', 0, 300)")
            v6.execSQL("INSERT INTO journal_entries VALUES ('$entryId', '$sectionId', '$noteId', '${bookA.id}', 10, 'old quote', 'reflection', 0, 310, 310)")
            v6.version = 6
        }

        val migrated = Room.databaseBuilder(context, ReaderDatabase::class.java, dbName)
            .addMigrations(
                ReaderDatabase.MIGRATION_1_2,
                ReaderDatabase.MIGRATION_2_3,
                ReaderDatabase.MIGRATION_3_4,
                ReaderDatabase.MIGRATION_4_5,
                ReaderDatabase.MIGRATION_5_6,
                ReaderDatabase.MIGRATION_6_7,
                ReaderDatabase.MIGRATION_7_8,
                ReaderDatabase.MIGRATION_8_9,
                ReaderDatabase.MIGRATION_9_10,
                ReaderDatabase.MIGRATION_10_11,
                ReaderDatabase.MIGRATION_11_12,
                ReaderDatabase.MIGRATION_12_13,
                ReaderDatabase.MIGRATION_13_14,
            )
            .allowMainThreadQueries()
            .build()
        try {
            val migratedNote = requireNotNull(migrated.readerDao().note(noteId))
            assertEquals("old note", migratedNote.body)
            assertEquals(10, migratedNote.startWord)
            assertEquals(18, migratedNote.endWordExclusive)
            assertNull(migratedNote.paperTone)
            assertTrue(migratedNote.starred)
            assertTrue(migratedNote.isQuote)
            assertEquals(30, migrated.readerDao().creditedWordCount(runId))
            assertEquals(noteId, migrated.readerDao().allJournalEntries().single().noteId)

            val highlightId = UUID.randomUUID().toString()
            migrated.highlightDao().upsert(
                HighlightEntity(
                    id = highlightId,
                    originalMarkId = highlightId,
                    bookId = bookA.id,
                    startWord = 10,
                    endWordExclusive = 18,
                    startChapterIndex = 0,
                    startBlockIndex = 1,
                    startCharOffset = 4,
                    endChapterIndex = 0,
                    endBlockIndex = 1,
                    endCharOffset = 42,
                    markerId = HighlightMarker.SAGE.id,
                    noteId = noteId,
                    createdAtMillis = 400L,
                    updatedAtMillis = 400L,
                ),
            )
            assertEquals(highlightId, migrated.highlightDao().forNote(noteId).single().id)

            val migratedStore = AnnotationStore(migrated)
            val savedDraft = migratedStore.saveDraft(
                DraftSaveRequest(
                    draftId = UUID.randomUUID().toString(),
                    kind = WritingDraftKind.NOTE,
                    targetId = noteId,
                    payload = WritingDraftPayload.NoteDraft(
                        bookId = bookA.id,
                        startWord = 10,
                        endWordExclusive = 18,
                        excerpt = "old quote",
                        body = "draft revision",
                        categoryId = null,
                        starred = true,
                        isQuote = true,
                        paperTone = NotePaperTone.BUTTER.id,
                    ),
                    updatedAtMillis = 450L,
                    baseRevisionMillis = migratedNote.updatedAtMillis,
                ),
            )
            assertTrue(savedDraft is DraftSaveResult.Saved)
            migrated.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use {
                assertFalse(it.moveToFirst())
            }
        } finally {
            migrated.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun atomicNoteSaveLinksHighlightsRemovesDraftPreservesJournalAndGuardsStaleRevisions() = runBlocking {
        db.readerDao().addBook(bookA)
        db.readerDao().addBook(bookB)
        val section = db.readerDao().createJournalSection("Diary", 100L)

        val highlightA = HighlightEntity(
            id = UUID.randomUUID().toString(),
            originalMarkId = UUID.randomUUID().toString(),
            bookId = bookA.id,
            startWord = 5,
            endWordExclusive = 10,
            startChapterIndex = 0,
            startBlockIndex = 0,
            startCharOffset = 10,
            endChapterIndex = 0,
            endBlockIndex = 0,
            endCharOffset = 35,
            markerId = HighlightMarker.HONEY.id,
            noteId = null,
            createdAtMillis = 200L,
            updatedAtMillis = 200L,
        )
        val highlightB = highlightA.copy(
            id = UUID.randomUUID().toString(),
            originalMarkId = UUID.randomUUID().toString(),
            bookId = bookB.id,
        )
        db.highlightDao().upsertAll(listOf(highlightA, highlightB))

        // Save recoverable note draft first.
        val draftId = UUID.randomUUID().toString()
        val draftRes = store.saveDraft(
            DraftSaveRequest(
                draftId = draftId,
                kind = WritingDraftKind.NOTE,
                targetId = null,
                payload = WritingDraftPayload.NoteDraft(
                    bookId = bookA.id,
                    startWord = 5,
                    endWordExclusive = 10,
                    excerpt = "harbor lantern",
                    body = "initial draft",
                    categoryId = null,
                    starred = false,
                    isQuote = true,
                    paperTone = NotePaperTone.MINT.id,
                    linkedHighlightIds = listOf(highlightA.id),
                ),
                updatedAtMillis = 250L,
                baseRevisionMillis = null,
            ),
        )
        assertTrue(draftRes is DraftSaveResult.Saved)

        // Attempting to link a highlight from another book fails atomically and preserves the draft.
        val crossBookFail = store.saveNote(
            NoteSaveRequest(
                noteId = UUID.randomUUID().toString(),
                bookId = bookA.id,
                startWord = 5,
                endWordExclusive = 10,
                excerpt = "harbor lantern",
                body = "should fail",
                categoryId = null,
                starred = false,
                isQuote = true,
                paperTone = NotePaperTone.MINT.id,
                linkedHighlightIds = listOf(highlightB.id),
                draftIdToClear = draftId,
                nowMillis = 300L,
            ),
        )
        assertTrue(crossBookFail is NoteSaveResult.Invalid)
        assertNotNull(store.getDraft(draftId))
        assertTrue(db.readerDao().allNotes().isEmpty())

        // Valid atomic save creates note, links highlightA, and deletes draft in one transaction.
        val noteId = UUID.randomUUID().toString()
        val created = store.saveNote(
            NoteSaveRequest(
                noteId = noteId,
                bookId = bookA.id,
                startWord = 5,
                endWordExclusive = 10,
                excerpt = "harbor lantern",
                body = "first saved body",
                categoryId = null,
                starred = true,
                isQuote = true,
                paperTone = NotePaperTone.MINT.id,
                linkedHighlightIds = listOf(highlightA.id),
                draftIdToClear = draftId,
                nowMillis = 320L,
            ),
        )
        assertTrue(created is NoteSaveResult.Saved)
        assertNull(store.getDraft(draftId))
        assertEquals(noteId, db.highlightDao().byId(highlightA.id)?.noteId)
        assertEquals(NotePaperTone.MINT.id, db.readerDao().note(noteId)?.paperTone)

        // Link a journal entry to this note, then edit the note in place: both journal & highlight links MUST survive!
        val journalEntry = db.readerDao().addJournalEntry(section.id, "thought", noteId, bookA.id, 5, "harbor lantern", 350L)
        val editResult = store.saveNote(
            NoteSaveRequest(
                noteId = noteId,
                bookId = bookA.id,
                startWord = 5,
                endWordExclusive = 10,
                excerpt = "harbor lantern",
                body = "edited body",
                categoryId = null,
                starred = true,
                isQuote = true,
                paperTone = NotePaperTone.POWDER.id,
                expectedBaseRevisionMillis = 320L,
                nowMillis = 400L,
            ),
        )
        assertTrue(editResult is NoteSaveResult.Saved)
        val edited = requireNotNull(db.readerDao().note(noteId))
        assertEquals(320L, edited.createdAtMillis)
        assertEquals(400L, edited.updatedAtMillis)
        assertEquals(NotePaperTone.POWDER.id, edited.paperTone)
        assertEquals(noteId, db.highlightDao().byId(highlightA.id)?.noteId)
        assertEquals(noteId, db.readerDao().allJournalEntries().single { it.id == journalEntry.id }.noteId)

        // Stale revision edit is rejected without mutating the note.
        val staleEdit = store.saveNote(
            NoteSaveRequest(
                noteId = noteId,
                bookId = bookA.id,
                startWord = 5,
                endWordExclusive = 10,
                excerpt = "harbor lantern",
                body = "stale overwrite",
                categoryId = null,
                starred = false,
                isQuote = false,
                paperTone = NotePaperTone.PLAIN.id,
                expectedBaseRevisionMillis = 320L,
                nowMillis = 450L,
            ),
        )
        assertTrue(staleEdit is NoteSaveResult.StaleRevision)
        assertEquals("edited body", db.readerDao().note(noteId)?.body)
    }

    @Test
    fun noteDeletionClearsLinksPreservingHighlightAndJournalAndUndoRestoresEverything() = runBlocking {
        db.readerDao().addBook(bookA)
        val section = db.readerDao().createJournalSection("Notes", 100L)
        val noteId = UUID.randomUUID().toString()
        val highlightId = UUID.randomUUID().toString()

        db.readerDao().addNote(
            NoteEntity(noteId, bookA.id, 2, 8, "excerpt", "private writing", 200L, 200L, paperTone = NotePaperTone.BLUSH.id),
        )
        db.highlightDao().upsert(
            HighlightEntity(
                id = highlightId,
                originalMarkId = highlightId,
                bookId = bookA.id,
                startWord = 2,
                endWordExclusive = 8,
                startChapterIndex = 0,
                startBlockIndex = 0,
                startCharOffset = 0,
                endChapterIndex = 0,
                endBlockIndex = 0,
                endCharOffset = 20,
                markerId = HighlightMarker.ROSE.id,
                noteId = noteId,
                createdAtMillis = 210L,
                updatedAtMillis = 210L,
            ),
        )
        val entry = db.readerDao().addJournalEntry(section.id, "linked reflection", noteId, bookA.id, 2, "excerpt", 220L)

        val undo = requireNotNull(store.deleteNoteWithUndo(noteId))
        assertNull(db.readerDao().note(noteId))
        // Highlight and journal entry remain intact with noteId cleared.
        val detachedHighlight = requireNotNull(db.highlightDao().byId(highlightId))
        assertNull(detachedHighlight.noteId)
        val preservedEntry = db.readerDao().allJournalEntries().single { it.id == entry.id }
        assertNull(preservedEntry.noteId)
        assertEquals("excerpt", preservedEntry.excerpt)

        // Undo restores note, paperTone, highlight link, and journal link atomically.
        assertEquals(UndoNoteDeleteResult.Restored, store.undoDeleteNote(undo))
        assertEquals(NotePaperTone.BLUSH.id, db.readerDao().note(noteId)?.paperTone)
        assertEquals(noteId, db.highlightDao().byId(highlightId)?.noteId)
        assertEquals(noteId, db.readerDao().allJournalEntries().single { it.id == entry.id }.noteId)
    }

    @Test
    fun undoOfADeletedNoteBringsItsDraftBack() = runBlocking {
        db.readerDao().addBook(bookA)
        val noteId = addNoteForDraft()
        val otherNoteId = addNoteForDraft()
        val draftId = UUID.randomUUID().toString()
        val otherDraftId = UUID.randomUUID().toString()
        saveNoteDraft(draftId, noteId, "newer words")
        saveNoteDraft(otherDraftId, otherNoteId, "other words")
        val stored = requireNotNull(db.writingDraftDao().byId(draftId))

        val undo = requireNotNull(store.deleteNoteWithUndo(noteId))
        assertNull(db.writingDraftDao().byId(draftId))
        assertNotNull(db.writingDraftDao().byId(otherDraftId))

        assertEquals(UndoNoteDeleteResult.Restored, store.undoDeleteNote(undo))
        assertEquals(stored, db.writingDraftDao().byId(draftId))
    }

    @Test
    fun undoDoesNotReplaceANewerDraftWithTheSameId() = runBlocking {
        db.readerDao().addBook(bookA)
        val noteId = addNoteForDraft()
        val draftId = UUID.randomUUID().toString()
        saveNoteDraft(draftId, noteId, "older words")

        val undo = requireNotNull(store.deleteNoteWithUndo(noteId))
        saveNoteDraft(draftId, null, "newer words")
        val newer = requireNotNull(db.writingDraftDao().byId(draftId))

        assertEquals(UndoNoteDeleteResult.Restored, store.undoDeleteNote(undo))
        assertEquals(newer, db.writingDraftDao().byId(draftId))
    }

    private suspend fun addNoteForDraft(): String {
        val noteId = UUID.randomUUID().toString()
        db.readerDao().addNote(NoteEntity(noteId, bookA.id, 2, 8, "excerpt", "saved words", 200L, 200L))
        return noteId
    }

    private suspend fun saveNoteDraft(draftId: String, noteId: String?, body: String) {
        val result = store.saveDraft(
            DraftSaveRequest(
                draftId = draftId,
                kind = WritingDraftKind.NOTE,
                targetId = noteId,
                payload = WritingDraftPayload.NoteDraft(
                    bookId = bookA.id,
                    startWord = 2,
                    endWordExclusive = 8,
                    excerpt = "excerpt",
                    body = body,
                    categoryId = null,
                    starred = false,
                    isQuote = false,
                    paperTone = NotePaperTone.PLAIN.id,
                ),
                updatedAtMillis = 250L,
                baseRevisionMillis = noteId?.let { 200L },
            ),
        )
        assertTrue(result is DraftSaveResult.Saved)
    }

    @Test
    fun journalDraftSaveRevisionGuardDiscardAndAtomicCommitWorkEndToEnd() = runBlocking {
        db.readerDao().addBook(bookA)
        val section = db.readerDao().createJournalSection("Reflections", 100L)
        val draftId = UUID.randomUUID().toString()

        val firstSave = store.saveDraft(
            DraftSaveRequest(
                draftId = draftId,
                kind = WritingDraftKind.JOURNAL_ENTRY,
                targetId = null,
                payload = WritingDraftPayload.JournalDraft(
                    sectionId = section.id,
                    noteId = null,
                    bookId = bookA.id,
                    startWord = 12,
                    excerpt = "quiet sea",
                    reflection = "draft 1",
                ),
                updatedAtMillis = 200L,
                baseRevisionMillis = null,
            ),
        )
        assertTrue(firstSave is DraftSaveResult.Saved)

        // Stale draft update is rejected cleanly.
        val staleDraft = store.saveDraft(
            DraftSaveRequest(
                draftId = draftId,
                kind = WritingDraftKind.JOURNAL_ENTRY,
                targetId = null,
                payload = WritingDraftPayload.JournalDraft(section.id, null, bookA.id, 12, "quiet sea", "stale"),
                updatedAtMillis = 250L,
                baseRevisionMillis = null,
                expectedDraftUpdatedAtMillis = 150L,
            ),
        )
        assertTrue(staleDraft is DraftSaveResult.StaleDraft)

        // Atomic journal commit creates entry and clears draft.
        val entryId = UUID.randomUUID().toString()
        val commit = store.saveJournalEntry(
            JournalEntrySaveRequest(
                entryId = entryId,
                sectionId = section.id,
                noteId = null,
                bookId = bookA.id,
                startWord = 12,
                excerpt = "quiet sea",
                reflection = "final reflection",
                draftIdToClear = draftId,
                nowMillis = 300L,
            ),
        )
        assertTrue(commit is JournalEntrySaveResult.Saved)
        assertNull(store.getDraft(draftId))
        assertEquals("final reflection", db.readerDao().journalEntries(section.id).single().reflection)

        // Edit existing journal entry with stale revision fails; fresh revision succeeds preserving createdAt & position.
        val staleJournalEdit = store.saveJournalEntry(
            JournalEntrySaveRequest(
                entryId = entryId,
                sectionId = section.id,
                noteId = null,
                bookId = bookA.id,
                startWord = 12,
                excerpt = "quiet sea",
                reflection = "stale edit",
                expectedBaseRevisionMillis = 100L,
                nowMillis = 350L,
            ),
        )
        assertTrue(staleJournalEdit is JournalEntrySaveResult.StaleRevision)

        val goodJournalEdit = store.saveJournalEntry(
            JournalEntrySaveRequest(
                entryId = entryId,
                sectionId = section.id,
                noteId = null,
                bookId = bookA.id,
                startWord = 12,
                excerpt = "quiet sea",
                reflection = "updated reflection",
                expectedBaseRevisionMillis = 300L,
                nowMillis = 400L,
            ),
        )
        assertTrue(goodJournalEdit is JournalEntrySaveResult.Saved)
        val stored = db.readerDao().journalEntries(section.id).single()
        assertEquals(300L, stored.createdAtMillis)
        assertEquals(400L, stored.updatedAtMillis)
        assertEquals("updated reflection", stored.reflection)

        // Unsupported draft payload version decodes safely as null rather than crashing.
        assertNull(WritingDraftCodec.decode(WritingDraftKind.NOTE, payloadVersion = 99, payloadJson = "{}"))
    }

    private val version6Schema = listOf(
        "CREATE TABLE IF NOT EXISTS `books` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `author` TEXT, `wordCount` INTEGER NOT NULL, `importedAtMillis` INTEGER NOT NULL, `bookplateId` TEXT DEFAULT NULL, `bookmarkDesignId` TEXT DEFAULT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `reading_runs` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `startedAtMillis` INTEGER NOT NULL, `finishedAtMillis` INTEGER, `resumeWord` INTEGER, `activeMillis` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_reading_runs_bookId` ON `reading_runs` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `notes` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `startWord` INTEGER NOT NULL, `endWordExclusive` INTEGER NOT NULL, `excerpt` TEXT, `body` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, `categoryId` TEXT DEFAULT NULL, `starred` INTEGER NOT NULL DEFAULT 0, `isQuote` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_notes_bookId` ON `notes` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `read_word_ranges` (`runId` TEXT NOT NULL, `startWord` INTEGER NOT NULL, `endWordExclusive` INTEGER NOT NULL, PRIMARY KEY(`runId`, `startWord`), FOREIGN KEY(`runId`) REFERENCES `reading_runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE TABLE IF NOT EXISTS `shelves` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `position` INTEGER NOT NULL, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `shelf_books` (`shelfId` TEXT NOT NULL, `bookId` TEXT NOT NULL, `position` INTEGER NOT NULL, PRIMARY KEY(`shelfId`, `bookId`), FOREIGN KEY(`shelfId`) REFERENCES `shelves`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_shelf_books_shelfId` ON `shelf_books` (`shelfId`)",
        "CREATE INDEX IF NOT EXISTS `index_shelf_books_bookId` ON `shelf_books` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `note_categories` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `colorArgb` INTEGER NOT NULL, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `wordOffset` INTEGER NOT NULL, `label` TEXT, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_bookmarks_bookId` ON `bookmarks` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `journal_sections` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `position` INTEGER NOT NULL, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `journal_entries` (`id` TEXT NOT NULL, `sectionId` TEXT NOT NULL, `noteId` TEXT, `bookId` TEXT, `startWord` INTEGER, `excerpt` TEXT, `reflection` TEXT NOT NULL, `position` INTEGER NOT NULL, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`sectionId`) REFERENCES `journal_sections`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL, FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
        "CREATE INDEX IF NOT EXISTS `index_journal_entries_sectionId` ON `journal_entries` (`sectionId`)",
        "CREATE INDEX IF NOT EXISTS `index_journal_entries_noteId` ON `journal_entries` (`noteId`)",
        "CREATE INDEX IF NOT EXISTS `index_journal_entries_bookId` ON `journal_entries` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `vocabulary` (`id` TEXT NOT NULL, `word` TEXT NOT NULL, `language` TEXT NOT NULL, `pronunciation` TEXT, `definition` TEXT NOT NULL, `bookId` TEXT, `startWord` INTEGER, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
        "CREATE INDEX IF NOT EXISTS `index_vocabulary_bookId` ON `vocabulary` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `reading_activity_days` (`dayEpoch` INTEGER NOT NULL, `activeMillis` INTEGER NOT NULL, `creditedWords` INTEGER NOT NULL, PRIMARY KEY(`dayEpoch`))",
        "CREATE TABLE IF NOT EXISTS `earned_badges` (`badgeId` TEXT NOT NULL, `earnedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`badgeId`))",
        "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
        "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '991cb2a80ce38fa437f415f8d5f0a7eb')",
    )
}
