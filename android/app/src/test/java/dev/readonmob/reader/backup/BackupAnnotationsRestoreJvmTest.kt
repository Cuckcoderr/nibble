package dev.readonmob.reader.backup

import android.content.Context
import android.content.SharedPreferences
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.DraftSaveRequest
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.NotePaperTone
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.WritingDraftKind
import dev.readonmob.reader.data.WritingDraftPayload
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class BackupAnnotationsRestoreJvmTest {
    private class SimulatedProcessCrash(message: String) : Error(message)

    private lateinit var context: Context
    private lateinit var rootDir: File
    private lateinit var sourceDb: ReaderDatabase
    private lateinit var targetDb: ReaderDatabase

    private val bookId = "a".repeat(64)
    private val book = BookEntity(bookId, "Harbor Notes", "Author", wordCount = 120, importedAtMillis = 100L)

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        rootDir = File(context.cacheDir, "backup-annots-${UUID.randomUUID()}").apply { check(mkdirs()) }
        sourceDb = Room.inMemoryDatabaseBuilder(context, ReaderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        targetDb = Room.inMemoryDatabaseBuilder(context, ReaderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        sourceDb.close()
        targetDb.close()
        rootDir.deleteRecursively()
    }

    @Test
    fun exportsAndDoubleRestoresHighlightsAndPaperToneWithoutExportingDraftsAndPreservesMissingEpubs() = runBlocking {
        val sourceLib = File(rootDir, "src-hl")
        val targetLib = File(rootDir, "dst-hl")
        sourceDb.readerDao().addBook(book)
        val noteId = UUID.randomUUID().toString()
        sourceDb.readerDao().addNote(
            NoteEntity(noteId, bookId, 5, 15, "quiet harbor", "My note", 200L, 210L, paperTone = NotePaperTone.MINT.id),
        )
        val originalMarkId = UUID.randomUUID().toString()
        val frag1 = HighlightEntity(
            id = UUID.randomUUID().toString(),
            originalMarkId = originalMarkId,
            bookId = bookId,
            startWord = 5,
            endWordExclusive = 9,
            startChapterIndex = 0,
            startBlockIndex = 0,
            startCharOffset = 10,
            endChapterIndex = 0,
            endBlockIndex = 0,
            endCharOffset = 25,
            markerId = HighlightMarker.SAGE.id,
            noteId = noteId,
            createdAtMillis = 205L,
            updatedAtMillis = 220L,
        )
        val frag2 = frag1.copy(
            id = UUID.randomUUID().toString(),
            startWord = 11,
            endWordExclusive = 15,
            startCharOffset = 35,
            endCharOffset = 52,
        )
        sourceDb.highlightDao().upsertAll(listOf(frag1, frag2))

        // Add private local note & journal drafts that MUST NEVER appear in the backup archive.
        val draftSecret = "SUPER_PRIVATE_UNSAVED_DRAFT_XYZ"
        val section = sourceDb.readerDao().createJournalSection("Diary", 150L)
        val sourceStore = AnnotationStore(sourceDb)
        sourceStore.saveDraft(
            DraftSaveRequest(
                draftId = UUID.randomUUID().toString(),
                kind = WritingDraftKind.NOTE,
                targetId = noteId,
                payload = WritingDraftPayload.NoteDraft(
                    bookId = bookId,
                    startWord = 5,
                    endWordExclusive = 15,
                    excerpt = "quiet harbor",
                    body = draftSecret,
                    categoryId = null,
                    starred = false,
                    isQuote = false,
                    paperTone = NotePaperTone.BLUSH.id,
                ),
                updatedAtMillis = 260L,
                baseRevisionMillis = 210L,
            ),
        )
        sourceStore.saveDraft(
            DraftSaveRequest(
                draftId = UUID.randomUUID().toString(),
                kind = WritingDraftKind.JOURNAL_ENTRY,
                targetId = null,
                payload = WritingDraftPayload.JournalDraft(section.id, null, bookId, 5, null, draftSecret),
                updatedAtMillis = 270L,
            ),
        )

        val archive = File(rootDir, "highlights-meta-only.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = false)

        // Verify manifest contains highlights & paperTone and ZERO draft content.
        val manifestText = ZipFile(archive).use { z -> z.getInputStream(z.getEntry("manifest.json")).bufferedReader().readText() }
        assertFalse(manifestText.contains(draftSecret))
        assertFalse(manifestText.contains("writingDrafts"))
        assertFalse(manifestText.contains("writing_drafts"))
        val rootJson = JSONObject(manifestText)
        assertEquals(2, rootJson.getJSONArray("highlights").length())

        // Restore #1 without EPUB (missing-EPUB support preserves valid word anchors & exact coordinates).
        val dstMgr = manager(targetDb, targetLib)
        val preview1 = dstMgr.previewBackupFromFile(archive)
        assertEquals(2, preview1.summary.highlightCount)
        assertEquals(1, preview1.summary.missingEpubCount)
        assertTrue(preview1.conflicts.isEmpty())
        dstMgr.applyRestore(preview1, RestoreConflictChoice.KEEP_EXISTING)

        assertEquals(NotePaperTone.MINT.id, targetDb.readerDao().note(noteId)?.paperTone)
        assertEquals(listOf(frag1, frag2), targetDb.highlightDao().forBook(bookId))
        assertTrue(targetDb.writingDraftDao().all().isEmpty())

        // Restore #2 of exact same archive must stay strictly idempotent with 0 conflicts and 0 duplicates.
        val preview2 = dstMgr.previewBackupFromFile(archive)
        assertTrue(preview2.conflicts.isEmpty())
        dstMgr.applyRestore(preview2, RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(listOf(frag1, frag2), targetDb.highlightDao().forBook(bookId))
        assertEquals(NotePaperTone.MINT.id, targetDb.readerDao().note(noteId)?.paperTone)
    }

    @Test
    fun detectsDistinctOverlappingHighlightConflictsAndPaperToneConflictsWhilePreservingLinks() = runBlocking {
        val sourceLib = File(rootDir, "src-conflict")
        val targetLib = File(rootDir, "dst-conflict")
        sourceDb.readerDao().addBook(book)
        targetDb.readerDao().addBook(book)

        val noteId = UUID.randomUUID().toString()
        sourceDb.readerDao().addNote(NoteEntity(noteId, bookId, 0, 10, "quote", "body", 100L, 200L, paperTone = NotePaperTone.LAVENDER.id))
        targetDb.readerDao().addNote(NoteEntity(noteId, bookId, 0, 10, "quote", "body", 100L, 150L, paperTone = NotePaperTone.BUTTER.id))
        val section = targetDb.readerDao().createJournalSection("Log", 110L)
        val entry = targetDb.readerDao().addJournalEntry(section.id, "ref", noteId, bookId, 0, "quote", 120L)

        // Distinct highlight IDs overlapping the same span [0:0:5, 0:0:20) vs [0:0:12, 0:0:28).
        val localHlId = UUID.randomUUID().toString()
        val localHl = HighlightEntity(
            id = localHlId,
            originalMarkId = localHlId,
            bookId = bookId,
            startWord = 1,
            endWordExclusive = 4,
            startChapterIndex = 0,
            startBlockIndex = 0,
            startCharOffset = 5,
            endChapterIndex = 0,
            endBlockIndex = 0,
            endCharOffset = 20,
            markerId = HighlightMarker.HONEY.id,
            noteId = noteId,
            createdAtMillis = 130L,
            updatedAtMillis = 130L,
        )
        // Also an unrelated non-overlapping local highlight linked to the same note to verify in-place note update keeps links.
        val untouchedHlId = UUID.randomUUID().toString()
        val untouchedHl = localHl.copy(
            id = untouchedHlId,
            originalMarkId = untouchedHlId,
            startWord = 20,
            endWordExclusive = 25,
            startCharOffset = 80,
            endCharOffset = 100,
        )
        targetDb.highlightDao().upsertAll(listOf(localHl, untouchedHl))

        val backupHlId = UUID.randomUUID().toString()
        val backupHl = HighlightEntity(
            id = backupHlId,
            originalMarkId = backupHlId,
            bookId = bookId,
            startWord = 2,
            endWordExclusive = 6,
            startChapterIndex = 0,
            startBlockIndex = 0,
            startCharOffset = 12,
            endChapterIndex = 0,
            endBlockIndex = 0,
            endCharOffset = 28,
            markerId = HighlightMarker.SKY.id,
            noteId = noteId,
            createdAtMillis = 140L,
            updatedAtMillis = 140L,
        )
        sourceDb.highlightDao().upsert(backupHl)

        val archive = File(rootDir, "overlap-conflict.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = false)

        val dstMgr = manager(targetDb, targetLib)
        val previewKeep = dstMgr.previewBackupFromFile(archive)
        assertEquals(1, previewKeep.summary.noteConflictCount)
        assertEquals(1, previewKeep.summary.highlightConflictCount)

        // KEEP_EXISTING keeps local note paperTone and local overlapping highlight (does not duplicate spans).
        dstMgr.applyRestore(previewKeep, RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(NotePaperTone.BUTTER.id, targetDb.readerDao().note(noteId)?.paperTone)
        assertEquals(setOf(localHlId, untouchedHlId), targetDb.highlightDao().forBook(bookId).map { it.id }.toSet())

        // USE_BACKUP updates note paperTone in place (keeping journal & untouched highlight links!) and replaces overlapping span cleanly.
        val previewUse = dstMgr.previewBackupFromFile(archive)
        dstMgr.applyRestore(previewUse, RestoreConflictChoice.USE_BACKUP)
        assertEquals(NotePaperTone.LAVENDER.id, targetDb.readerDao().note(noteId)?.paperTone)
        assertEquals(noteId, targetDb.readerDao().allJournalEntries().single { it.id == entry.id }.noteId)
        assertEquals(noteId, targetDb.highlightDao().byId(untouchedHlId)?.noteId)
        assertEquals(setOf(backupHlId, untouchedHlId), targetDb.highlightDao().forBook(bookId).map { it.id }.toSet())
    }

    @Test
    fun oldMinimalArchivePreservesLocalHighlightsAndRejectsInvalidHighlightArchives() = runBlocking {
        val targetLib = File(rootDir, "dst-old")
        targetDb.readerDao().addBook(book)
        val localHlId = UUID.randomUUID().toString()
        val localHl = HighlightEntity(
            id = localHlId, originalMarkId = localHlId, bookId = bookId,
            startWord = 0, endWordExclusive = 3,
            startChapterIndex = 0, startBlockIndex = 0, startCharOffset = 0,
            endChapterIndex = 0, endBlockIndex = 0, endCharOffset = 12,
            markerId = HighlightMarker.ROSE.id, noteId = null, createdAtMillis = 50L, updatedAtMillis = 50L,
        )
        targetDb.highlightDao().upsert(localHl)

        val oldNoteId = UUID.randomUUID().toString()
        val oldArchive = writeManifestZip(
            "old-v1.zip",
            """
            {
              "format": "readonmob.local-backup",
              "version": 1,
              "books": [{"id": "$bookId", "title": "Harbor Notes", "author": "Author", "wordCount": 120, "importedAtMillis": 100}],
              "readingRuns": [], "readWordRanges": [],
              "notes": [{"id": "$oldNoteId", "bookId": "$bookId", "startWord": 4, "endWordExclusive": 8, "excerpt": null, "body": "old", "createdAtMillis": 60, "updatedAtMillis": 60}],
              "includedEpubs": []
            }
            """.trimIndent(),
        )
        val dstMgr = manager(targetDb, targetLib)
        dstMgr.applyRestore(dstMgr.previewBackupFromFile(oldArchive), RestoreConflictChoice.KEEP_EXISTING)
        assertNull(targetDb.readerDao().note(oldNoteId)?.paperTone)
        assertEquals(listOf(localHl), targetDb.highlightDao().forBook(bookId))

        // Invalid cross-book highlight->note reference is rejected cleanly without touching DB.
        val otherBookId = "b".repeat(64)
        val otherNoteId = UUID.randomUUID().toString()
        val badCrossBook = writeManifestZip(
            "bad-cross-book.zip",
            """
            {
              "format": "readonmob.local-backup",
              "version": 1,
              "books": [
                {"id": "$bookId", "title": "A", "author": null, "wordCount": 120, "importedAtMillis": 100},
                {"id": "$otherBookId", "title": "B", "author": null, "wordCount": 120, "importedAtMillis": 100}
              ],
              "readingRuns": [], "readWordRanges": [],
              "notes": [{"id": "$otherNoteId", "bookId": "$otherBookId", "startWord": 0, "endWordExclusive": 2, "excerpt": null, "body": "b", "createdAtMillis": 10, "updatedAtMillis": 10}],
              "includedEpubs": [],
              "highlights": [{
                "id": "${UUID.randomUUID()}", "originalMarkId": "${UUID.randomUUID()}", "bookId": "$bookId",
                "startWord": 0, "endWordExclusive": 2,
                "startChapterIndex": 0, "startBlockIndex": 0, "startCharOffset": 0,
                "endChapterIndex": 0, "endBlockIndex": 0, "endCharOffset": 5,
                "markerId": "sage", "noteId": "$otherNoteId", "createdAtMillis": 10, "updatedAtMillis": 10
              }]
            }
            """.trimIndent(),
        )
        assertTrue(runCatching { dstMgr.previewBackupFromFile(badCrossBook) }.exceptionOrNull() is BackupFormatException)
    }

    @Test
    fun restoringNoteWithEarlierUpdatedAtKeepsValidTimestampsForLaterExport() = runBlocking {
        val targetLib = File(rootDir, "dst-b5")
        val noteId = UUID.randomUUID().toString()
        targetDb.readerDao().addBook(book)
        targetDb.readerDao().addNote(
            NoteEntity(noteId, bookId, 0, 5, "excerpt", "local", createdAtMillis = 1_000L, updatedAtMillis = 1_000L),
        )
        val crafted = writeManifestZip(
            "crafted-b5.zip",
            """
            {
              "format": "readonmob.local-backup",
              "version": 1,
              "books": [{"id": "$bookId", "title": "Harbor Notes", "author": "Author", "wordCount": 120, "importedAtMillis": 100}],
              "readingRuns": [], "readWordRanges": [],
              "notes": [{"id": "$noteId", "bookId": "$bookId", "startWord": 0, "endWordExclusive": 5, "excerpt": "excerpt", "body": "backup", "createdAtMillis": 100, "updatedAtMillis": 200}],
              "includedEpubs": []
            }
            """.trimIndent(),
        )
        val dstMgr = manager(targetDb, targetLib)
        dstMgr.applyRestore(dstMgr.previewBackupFromFile(crafted), RestoreConflictChoice.USE_BACKUP)
        val updated = requireNotNull(targetDb.readerDao().note(noteId))
        assertEquals("backup", updated.body)
        assertTrue("updatedAtMillis must not precede createdAtMillis", updated.updatedAtMillis >= updated.createdAtMillis)

        // Exporting and re-previewing the phone's backup must succeed.
        val reExport = File(rootDir, "reexport-b5.zip")
        dstMgr.exportBackupToFile(reExport, includeEpubs = false)
        val preview = dstMgr.previewBackupFromFile(reExport)
        assertEquals(1, preview.payload.notes.size)
        preview.discard()
    }

    @Test
    fun crashAfterCommitBeforeJournalUpdateRecoversHighlightsAndSettings() = runBlocking {
        val sourceLib = File(rootDir, "src-rec")
        val targetLib = File(rootDir, "dst-rec")
        sourceDb.readerDao().addBook(book)
        targetDb.readerDao().addBook(book) // Existing book -> empty expectedNewBookIds!
        val hlId = UUID.randomUUID().toString()
        val hl = HighlightEntity(
            id = hlId, originalMarkId = hlId, bookId = bookId,
            startWord = 1, endWordExclusive = 5,
            startChapterIndex = 0, startBlockIndex = 0, startCharOffset = 4,
            endChapterIndex = 0, endBlockIndex = 0, endCharOffset = 20,
            markerId = HighlightMarker.LILAC.id, noteId = null, createdAtMillis = 100L, updatedAtMillis = 100L,
        )
        sourceDb.highlightDao().upsert(hl)

        val archive = File(rootDir, "hl-crash.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = false)

        val crashHooks = object : RestoreTestHooks {
            override suspend fun afterDbCommitBeforeJournalUpdate(txDir: File) {
                throw SimulatedProcessCrash("Crash after commit")
            }
        }
        val crashingMgr = manager(targetDb, targetLib, hooks = crashHooks)
        assertTrue(
            runCatching { crashingMgr.applyRestore(crashingMgr.previewBackupFromFile(archive), RestoreConflictChoice.KEEP_EXISTING) }
                .exceptionOrNull() is SimulatedProcessCrash,
        )

        val recovery = manager(targetDb, targetLib).recoverInterruptedRestores()
        assertEquals(1, recovery.completedTransactions)
        assertEquals(listOf(hl), targetDb.highlightDao().forBook(bookId))
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    private fun writeManifestZip(name: String, json: String): File = File(rootDir, name).also { out ->
        ZipOutputStream(out.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(json.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
    }

    private fun newPrefs(): SharedPreferences =
        context.getSharedPreferences("annot-backup-${UUID.randomUUID()}", Context.MODE_PRIVATE)

    private fun manager(
        db: ReaderDatabase,
        libDir: File,
        prefs: SharedPreferences = newPrefs(),
        hooks: RestoreTestHooks = RestoreTestHooks.None,
    ) = LocalBackupManager(
        context = context,
        database = db,
        preferences = prefs,
        libraryDirectory = libDir,
        hooks = hooks,
    )
}
