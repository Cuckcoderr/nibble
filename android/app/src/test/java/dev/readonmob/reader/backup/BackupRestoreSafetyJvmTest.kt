package dev.readonmob.reader.backup

import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.profile.refreshProgress
import android.content.Context
import android.database.sqlite.SQLiteFullException
import android.graphics.Bitmap
import android.net.Uri
import androidx.room.Room
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.epub.AddedFiles
import dev.readonmob.reader.epub.CoverShapes
import dev.readonmob.reader.epub.EpubImportState
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.epub.EpubIndexer
import dev.readonmob.reader.epub.UnsupportedEpubException
import dev.readonmob.reader.text.RunSelection
import dev.readonmob.reader.text.TextBookIndex
import dev.readonmob.reader.text.selectRunForSession
import dev.readonmob.reader.text.ReadingPace
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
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
class BackupRestoreSafetyJvmTest {
    private class SimulatedProcessCrash(message: String) : Error(message)

    private lateinit var context: Context
    private lateinit var rootDir: File
    private lateinit var sourceDb: ReaderDatabase
    private lateinit var targetDb: ReaderDatabase

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        rootDir = File(context.cacheDir, "backup-safety-${UUID.randomUUID()}").apply { check(mkdirs()) }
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
    fun aCopyWithMoreThanTwentyMegabytesOfNotesOpensAgain() = runBlocking {
        val bookId = "e".repeat(64)
        sourceDb.readerDao().addBook(BookEntity(bookId, "Long Notes", null, wordCount = 100, importedAtMillis = 10L))
        val body = "a".repeat(1_000_000)
        repeat(22) { sourceDb.readerDao().addNote(NoteEntity(UUID.randomUUID().toString(), bookId, 0, 5, "words", body, 1L, 2L)) }
        val archive = File(rootDir, "long-notes.zip")
        manager(sourceDb, File(rootDir, "src-long")).exportBackupToFile(archive, includeEpubs = false)

        val preview = manager(targetDb, File(rootDir, "dst-long")).previewBackupFromFile(archive)
        assertEquals(22, preview.payload.notes.size)
        preview.discard()
    }

    @Test
    fun exportDuringConcurrentBookImportProducesRestorableBackup() = runBlocking {
        val existingBookId = "a".repeat(64)
        sourceDb.readerDao().addBook(BookEntity(existingBookId, "Existing", null, wordCount = 100, importedAtMillis = 10L))
        val basePrefs = context.getSharedPreferences("b1-${UUID.randomUUID()}", Context.MODE_PRIVATE)
        basePrefs.edit().clear().commit()
        val inserted = AtomicBoolean(false)
        val racingPrefs = object : android.content.SharedPreferences by basePrefs {
            override fun contains(key: String?): Boolean {
                // Simulates an import + run creation landing right before the export transaction starts.
                if (key == ReadingPace.KEY && inserted.compareAndSet(false, true)) {
                    val newBookId = "b".repeat(64)
                    runBlocking {
                        sourceDb.readerDao().addBook(BookEntity(newBookId, "Imported", null, wordCount = 120, importedAtMillis = 20L))
                        sourceDb.readerDao().addRun(ReadingRunEntity(UUID.randomUUID().toString(), newBookId, startedAtMillis = 30L))
                    }
                }
                return basePrefs.contains(key)
            }
        }
        val archive = File(rootDir, "during-import.zip")
        LocalBackupManager(context, sourceDb, racingPrefs, libraryDirectory = File(rootDir, "src-b1"), noteRead = AtomicBoolean())
            .exportBackupToFile(archive, includeEpubs = false)

        val preview = manager(targetDb, File(rootDir, "dst-b1")).previewBackupFromFile(archive)
        assertEquals(2, preview.payload.books.size)
        assertEquals(1, preview.payload.readingRuns.size)
        preview.discard()
    }

    @Test
    fun previewingOlderBackupDuringRereadReportsNoReadingPositionConflict() = runBlocking {
        val bookId = "c".repeat(64)
        val book = BookEntity(bookId, "Reread Book", null, wordCount = 600, importedAtMillis = 10L)
        sourceDb.readerDao().addBook(book)
        sourceDb.readerDao().addRun(
            ReadingRunEntity(UUID.randomUUID().toString(), bookId, startedAtMillis = 1_000L, resumeWord = 500),
        )
        val archive = File(rootDir, "older-reread.zip")
        manager(sourceDb, File(rootDir, "src-v1")).exportBackupToFile(archive, includeEpubs = false)

        targetDb.readerDao().addBook(book)
        targetDb.readerDao().addRun(
            ReadingRunEntity(UUID.randomUUID().toString(), bookId, startedAtMillis = 1_000L, finishedAtMillis = 2_000L, resumeWord = 550),
        )
        targetDb.readerDao().addRun(
            ReadingRunEntity(UUID.randomUUID().toString(), bookId, startedAtMillis = 3_000L, finishedAtMillis = null, resumeWord = 100),
        )

        val preview = manager(targetDb, File(rootDir, "dst-v1")).previewBackupFromFile(archive)
        assertTrue(
            "Stale unfinished run must not report a reading-position conflict",
            preview.conflicts.none { it.type == BackupConflictKind.READING_POSITION },
        )
        assertEquals(0, preview.summary.readingPositionConflictCount)
        preview.discard()
    }

    @Test
    fun latestFinishedByBookIgnoresMismatchedRunsRemovedOrSkippedByChoice() = runBlocking {
        val bookAId = "a".repeat(64)
        val bookBId = "b".repeat(64)
        val bookA = BookEntity(bookAId, "Book A", null, wordCount = 500, importedAtMillis = 10L)
        val bookB = BookEntity(bookBId, "Book B", null, wordCount = 100, importedAtMillis = 20L)

        // Case A (KEEP_EXISTING): backup has runF finished on Book A, but phone has runF on Book B.
        val runFId = UUID.randomUUID().toString()
        val runUId = UUID.randomUUID().toString()
        sourceDb.readerDao().addBook(bookA)
        sourceDb.readerDao().addBook(bookB)
        sourceDb.readerDao().addRun(ReadingRunEntity(runFId, bookAId, startedAtMillis = 1_000L, finishedAtMillis = 2_000L))
        sourceDb.readerDao().addRun(ReadingRunEntity(runUId, bookAId, startedAtMillis = 1_000L))
        sourceDb.readerDao().addWordCredit(runUId, 0, 300)
        val archiveA = File(rootDir, "mismatch-keep.zip")
        manager(sourceDb, File(rootDir, "src-v2a")).exportBackupToFile(archiveA, includeEpubs = false)

        targetDb.readerDao().addBook(bookA)
        targetDb.readerDao().addBook(bookB)
        targetDb.readerDao().addRun(ReadingRunEntity(runFId, bookBId, startedAtMillis = 500L))
        val dstMgrA = manager(targetDb, File(rootDir, "dst-v2a"))
        dstMgrA.applyRestore(dstMgrA.previewBackupFromFile(archiveA), RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(bookBId, targetDb.readerDao().readingRun(runFId)?.bookId)
        assertEquals(0, targetDb.readerDao().creditedWordCount(runFId))
        assertEquals(bookAId, targetDb.readerDao().readingRun(runUId)?.bookId)
        assertEquals(300, targetDb.readerDao().creditedWordCount(runUId))

        // Case B (USE_BACKUP): phone has runF finished on Book A, but backup moves runF to Book B.
        val db2Src = Room.inMemoryDatabaseBuilder(context, ReaderDatabase::class.java).allowMainThreadQueries().build()
        val db2Dst = Room.inMemoryDatabaseBuilder(context, ReaderDatabase::class.java).allowMainThreadQueries().build()
        try {
            val runF2Id = UUID.randomUUID().toString()
            val runU2Id = UUID.randomUUID().toString()
            db2Src.readerDao().addBook(bookA)
            db2Src.readerDao().addBook(bookB)
            db2Src.readerDao().addRun(ReadingRunEntity(runF2Id, bookBId, startedAtMillis = 500L))
            db2Src.readerDao().addRun(ReadingRunEntity(runU2Id, bookAId, startedAtMillis = 1_000L))
            db2Src.readerDao().addWordCredit(runU2Id, 0, 300)
            val archiveB = File(rootDir, "mismatch-use.zip")
            manager(db2Src, File(rootDir, "src-v2b")).exportBackupToFile(archiveB, includeEpubs = false)

            db2Dst.readerDao().addBook(bookA)
            db2Dst.readerDao().addBook(bookB)
            db2Dst.readerDao().addRun(ReadingRunEntity(runF2Id, bookAId, startedAtMillis = 1_000L, finishedAtMillis = 2_000L))
            val dstMgrB = manager(db2Dst, File(rootDir, "dst-v2b"))
            dstMgrB.applyRestore(dstMgrB.previewBackupFromFile(archiveB), RestoreConflictChoice.USE_BACKUP)
            assertEquals(bookBId, db2Dst.readerDao().readingRun(runF2Id)?.bookId)
            assertEquals(0, db2Dst.readerDao().creditedWordCount(runF2Id))
            assertEquals(bookAId, db2Dst.readerDao().readingRun(runU2Id)?.bookId)
            assertEquals(300, db2Dst.readerDao().creditedWordCount(runU2Id))
        } finally {
            db2Src.close()
            db2Dst.close()
        }
    }

    // A restore cleans up after an Exception only. Nothing in it can run out of memory on demand, so this is the part alone.
    @Test
    fun runningOutOfMemoryOverOneBookBecomesAFailureThatARestoreCatches() {
        val outOfMemory = OutOfMemoryError("Thrown by the test")
        val failure = runCatching { EpubIndexer.withinMemory<Unit> { throw outOfMemory } }.exceptionOrNull()
        assertTrue(failure.toString(), failure is UnsupportedEpubException)
        assertEquals("This book is too large for this phone. Close other apps and try again.", failure?.message)
    }

    @Test
    fun aManifestOverTheLimitIsNeverWritten() = runBlocking {
        val output = ByteArrayOutputStream()
        val refused = runCatching { BackupArchiveCodec.writeArchive(output, "a".repeat(101), emptyList(), maxManifestBytes = 100) }
        assertTrue(refused.exceptionOrNull() is BackupTooLargeException)
        assertEquals(0, output.size())
        BackupArchiveCodec.writeArchive(output, "a".repeat(101), emptyList(), maxManifestBytes = 101)
        assertTrue(output.size() > 0)
    }

    @Test
    fun aRestoreBringsBackTheLooksOfABookThatIsAlreadyHere() = runBlocking {
        val book = restoreLooks("plate_botanical" to "mark_brass", null to null, RestoreConflictChoice.KEEP_EXISTING, times = 2)
        assertEquals("plate_botanical", book.bookplateId)
        assertEquals("mark_brass", book.bookmarkDesignId)
    }

    @Test
    fun aRestoreKeepsALookThatOnlyThisPhoneHas() = runBlocking {
        val book = restoreLooks("plate_botanical" to null, "plate_classic" to "mark_brass", RestoreConflictChoice.USE_BACKUP)
        assertEquals("plate_botanical", book.bookplateId)
        assertEquals("mark_brass", book.bookmarkDesignId)
    }

    @Test
    fun aRestoreThatKeepsThePhonesVersionsKeepsItsLooks() = runBlocking {
        val book = restoreLooks("plate_botanical" to "mark_brass", "plate_classic" to "mark_ribbon", RestoreConflictChoice.KEEP_EXISTING)
        assertEquals("plate_classic", book.bookplateId)
        assertEquals("mark_ribbon", book.bookmarkDesignId)
    }

    /** Restores a copy of a book onto a phone that has it. Each pair is the bookplate and the bookmark design. */
    private suspend fun restoreLooks(
        inCopy: Pair<String?, String?>,
        onPhone: Pair<String?, String?>,
        choice: RestoreConflictChoice,
        times: Int = 1,
    ): BookEntity {
        val book = BookEntity("f".repeat(64), "Looks", null, wordCount = 100, importedAtMillis = 10L)
        sourceDb.readerDao().addBook(book.copy(bookplateId = inCopy.first, bookmarkDesignId = inCopy.second))
        targetDb.readerDao().addBook(book.copy(bookplateId = onPhone.first, bookmarkDesignId = onPhone.second))
        val archive = File(rootDir, "looks.zip")
        manager(sourceDb, File(rootDir, "src-looks")).exportBackupToFile(archive, includeEpubs = false)
        val destination = manager(targetDb, File(rootDir, "dst-looks"))
        val rows = List(times) {
            destination.applyRestore(destination.previewBackupFromFile(archive), choice)
            checkNotNull(targetDb.readerDao().book(book.id))
        }
        assertEquals(1, rows.distinct().size)
        return rows.last()
    }

    @Test
    fun fullBackupRepairsAMissingChapterWithoutReplacingTheBookRecord() = runBlocking {
        val targetLib = File(rootDir, "target-repair")
        val book = importSampleBook(targetDb, targetLib, "repair.epub", "Repair")
        val archive = File(rootDir, "repair.zip")
        val destination = manager(targetDb, targetLib)
        destination.exportBackupToFile(archive, includeEpubs = true)
        val chapter = File(targetLib, "books/${book.id}/index/section-0.json")
        val text = chapter.readText()
        assertTrue(chapter.delete())
        assertFalse(RestoreTransactionStore(targetLib).isCompleteEdition(chapter.parentFile!!.parentFile!!))

        val preview = destination.previewBackupFromFile(archive)
        assertEquals(1, preview.summary.epubsToInstallCount)
        assertEquals(1, destination.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING).restoredEpubCount)
        assertEquals(text, chapter.readText())
        assertEquals(book, targetDb.readerDao().book(book.id))
    }

    @Test
    fun aRestoreInTheMiddleOfAnImportKeepsTheBook() = runBlocking {
        val sourceLib = File(rootDir, "src-race")
        val targetLib = File(rootDir, "dst-race")
        val book = importSampleBook(sourceDb, sourceLib, "race.epub", "Race Book")
        val archive = File(rootDir, "race.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = true)

        val lock = Mutex()
        val destination = manager(targetDb, targetLib, publishLock = lock)
        val preview = destination.previewBackupFromFile(archive)
        var restored = false
        val imported = EpubImporter(context, targetDb.readerDao(), targetLib, publishLock = lock)
            .importBook(Uri.fromFile(File(rootDir, "race.epub"))) { state ->
                // The import has already found no such book, and has not published its own yet.
                if (state is EpubImportState.Saving && !restored) {
                    restored = true
                    runBlocking { destination.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING) }
                }
            }

        assertTrue(restored)
        assertTrue(imported.alreadyInLibrary)
        assertEquals(listOf(book.id), targetDb.readerDao().allBooks().map { it.id })
        assertTrue(File(targetLib, "books/${book.id}/book.epub").isFile)
        assertTrue(File(targetLib, "books/${book.id}/index/index.json").isFile)
    }

    @Test
    fun anImportWaitsUntilARestoreHasPublishedItsBooks() = runBlocking {
        val sourceLib = File(rootDir, "src-lock")
        importSampleBook(sourceDb, sourceLib, "lock.epub", "Lock Book")
        val archive = File(rootDir, "lock.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = true)

        val lock = Mutex()
        var held = false
        val hooks = object : RestoreTestHooks {
            override suspend fun afterDbCommitBeforeFilePublish(txDir: File) {
                held = lock.isLocked
            }
        }
        val destination = manager(targetDb, File(rootDir, "dst-lock"), hooks = hooks, publishLock = lock)
        destination.applyRestore(destination.previewBackupFromFile(archive), RestoreConflictChoice.KEEP_EXISTING)

        assertTrue(held)
        assertFalse(lock.isLocked)
    }

    @Test
    fun aRestoredBookOpensAtThePlaceOfTheCopy() = runBlocking {
        val (archive, bookId) = copyWithAPlace(onPhone = null)
        val destination = manager(targetDb, File(rootDir, "dst-place"))
        val rows = List(2) {
            destination.applyRestore(destination.previewBackupFromFile(archive), RestoreConflictChoice.KEEP_EXISTING)
            targetDb.readerDao().readingRuns(bookId)
        }
        assertEquals(60, openedPlace(targetDb, bookId))
        assertEquals(rows[0], rows[1])
    }

    @Test
    fun twoPlacesInOneBookAreAskedAbout() = runBlocking {
        val (archive, bookId) = copyWithAPlace(onPhone = 5)
        val destination = manager(targetDb, File(rootDir, "dst-keep"))
        val preview = destination.previewBackupFromFile(archive)
        assertEquals(BackupConflictKind.READING_POSITION, preview.conflicts.single().type)
        destination.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(5, openedPlace(targetDb, bookId))

        targetDb.close()
        targetDb = Room.inMemoryDatabaseBuilder(context, ReaderDatabase::class.java).allowMainThreadQueries().build()
        copyWithAPlace(onPhone = 5)
        val other = manager(targetDb, File(rootDir, "dst-use"))
        other.applyRestore(other.previewBackupFromFile(archive), RestoreConflictChoice.USE_BACKUP)
        assertEquals(60, openedPlace(targetDb, bookId))
    }

    /** A copy with a reading at word 60. The target has a later reading of the same book, at [onPhone]. */
    private suspend fun copyWithAPlace(onPhone: Int?): Pair<File, String> {
        val book = BookEntity("9".repeat(64), "Two Phones", null, wordCount = 100, importedAtMillis = 10L)
        if (sourceDb.readerDao().book(book.id) == null) {
            sourceDb.readerDao().addBook(book)
            sourceDb.readerDao().addRun(ReadingRunEntity(UUID.randomUUID().toString(), book.id, 1_000L, resumeWord = 60))
        }
        targetDb.readerDao().addBook(book)
        targetDb.readerDao().addRun(ReadingRunEntity(UUID.randomUUID().toString(), book.id, 5_000L, resumeWord = onPhone))
        val archive = File(rootDir, "place.zip")
        if (!archive.exists()) manager(sourceDb, File(rootDir, "src-place")).exportBackupToFile(archive, includeEpubs = false)
        return archive to book.id
    }

    private suspend fun openedPlace(db: ReaderDatabase, bookId: String): Int? =
        (selectRunForSession(db.readerDao().readingRuns(bookId), startNewRun = false) as RunSelection.Reuse).run.resumeWord

    @Test
    fun aRestoredBookKeepsTheShapeOfItsCover() = runBlocking {
        val sourceLib = File(rootDir, "src-cover")
        val targetLib = File(rootDir, "dst-cover")
        val square = ByteArrayOutputStream().also {
            Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val book = importSampleBook(sourceDb, sourceLib, "cover.epub", "Square Cover", cover = square)
        val archive = File(rootDir, "cover.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = true)

        val destination = manager(targetDb, targetLib)
        val before = AddedFiles.count.value
        destination.applyRestore(destination.previewBackupFromFile(archive), RestoreConflictChoice.KEEP_EXISTING)
        assertEquals("The screens hear that the files have arrived", before + 1, AddedFiles.count.value)

        val importer = EpubImporter(context, targetDb.readerDao(), targetLib)
        assertTrue(importer.coverFile(book.id).isFile)
        assertEquals(1f, checkNotNull(CoverShapes(importer::coverFile).of(listOf(book.id))[book.id]), 0.01f)
    }

    @Test
    fun restoreTwiceKeepsGoalsAndDayTotals() = runBlocking {
        val day = java.time.LocalDate.now().toEpochDay()
        val goal = dev.readonmob.reader.data.GoalRevisionEntity(UUID.randomUUID().toString(),
            "daily_time", "daily_time", 1, day, zoneId = "UTC", createdAtMillis = 42)
        sourceDb.progressDao().applyGoalSchedule(dev.readonmob.reader.data.GoalScheduleWrite(insertRevision = goal))
        sourceDb.readerDao().recordReadingActivity(day, 60000, 40)
        sourceDb.refreshProgress()
        val archive = File(rootDir, "goals.zip")
        manager(sourceDb, File(rootDir, "source")).exportBackupToFile(archive, false)
        val dest = manager(targetDb, File(rootDir, "dest"))
        repeat(2) {
            dest.applyRestore(dest.previewBackupFromFile(archive), RestoreConflictChoice.KEEP_EXISTING)
            val dao = targetDb.progressDao()
            assertEquals(goal, dao.goalRevisions().single())
            assertEquals(sourceDb.progressDao().goalPeriods().single().copy(seen = true), dao.goalPeriods().single())
            assertEquals(40, dao.activityDays().single().creditedWords)
        }
    }

    @Test
    fun mergingOverlappingRunCreditPreservesLocalRangesWithoutDoubleCounting() = runBlocking {
        val sourceLib = File(rootDir, "src-credit")
        val targetLib = File(rootDir, "dst-credit")
        val bookId = "a".repeat(64)
        val runId = UUID.randomUUID().toString()
        val book = BookEntity(bookId, "Harbor Tales", "Author", wordCount = 100, importedAtMillis = 10L)

        sourceDb.readerDao().addBook(book)
        sourceDb.readerDao().addRun(ReadingRunEntity(runId, bookId, 100L, finishedAtMillis = null, resumeWord = 20, activeMillis = 5_000L))
        sourceDb.readerDao().addWordCredit(runId, 10, 25)

        targetDb.readerDao().addBook(book)
        targetDb.readerDao().addRun(ReadingRunEntity(runId, bookId, 90L, finishedAtMillis = null, resumeWord = 10, activeMillis = 8_000L))
        targetDb.readerDao().addWordCredit(runId, 0, 15)

        val srcBackup = manager(sourceDb, sourceLib)
        val dstBackup = manager(targetDb, targetLib)
        val archive = File(rootDir, "credit-merge.zip")
        srcBackup.exportBackupToFile(archive, includeEpubs = false)

        val preview = dstBackup.previewBackupFromFile(archive)
        assertEquals(1, preview.conflicts.size)
        assertEquals(1, preview.summary.readingPositionConflictCount)
        dstBackup.applyRestore(preview, RestoreConflictChoice.USE_BACKUP)

        assertEquals(25, targetDb.readerDao().creditedWordCount(runId))
        assertEquals(20, targetDb.readerDao().readingRun(runId)?.resumeWord)
        assertEquals(8_000L, targetDb.readerDao().readingRun(runId)?.activeMillis)

        // Repeat restore must remain strictly idempotent.
        val previewAgain = dstBackup.previewBackupFromFile(archive)
        dstBackup.applyRestore(previewAgain, RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(25, targetDb.readerDao().creditedWordCount(runId))
        assertEquals(8_000L, targetDb.readerDao().readingRun(runId)?.activeMillis)
    }

    @Test
    fun updatingConflictingNoteViaUseBackupPreservesJournalEntryLink() = runBlocking {
        val sourceLib = File(rootDir, "src-note")
        val targetLib = File(rootDir, "dst-note")
        val bookId = "b".repeat(64)
        val noteId = UUID.randomUUID().toString()
        val book = BookEntity(bookId, "Sea Log", "Author", wordCount = 100, importedAtMillis = 10L)

        sourceDb.readerDao().addBook(book)
        sourceDb.readerDao().addNote(NoteEntity(noteId, bookId, 0, 5, "excerpt", "Backup updated text", 100L, 200L))

        targetDb.readerDao().addBook(book)
        targetDb.readerDao().addNote(NoteEntity(noteId, bookId, 0, 5, "excerpt", "Local text", 100L, 150L))
        val section = targetDb.readerDao().createJournalSection("Log", 120L)
        val entry = targetDb.readerDao().addJournalEntry(section.id, "My reflection", noteId, bookId, 0, "excerpt", 130L)

        val archive = File(rootDir, "note-link.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = false)

        val dstBackup = manager(targetDb, targetLib)
        val preview = dstBackup.previewBackupFromFile(archive)
        assertEquals(1, preview.summary.noteConflictCount)
        dstBackup.applyRestore(preview, RestoreConflictChoice.USE_BACKUP)

        assertEquals("Backup updated text", targetDb.readerDao().note(noteId)?.body)
        val storedEntry = targetDb.readerDao().allJournalEntries().single { it.id == entry.id }
        assertEquals(noteId, storedEntry.noteId)
    }

    @Test
    fun detectsNoteStarredAndQuoteEditsAsConflicts() = runBlocking {
        val sourceLib = File(rootDir, "src-star")
        val targetLib = File(rootDir, "dst-star")
        val bookId = "c".repeat(64)
        val noteId = UUID.randomUUID().toString()
        val book = BookEntity(bookId, "Star Book", null, wordCount = 100, importedAtMillis = 10L)

        sourceDb.readerDao().addBook(book)
        sourceDb.readerDao().addNote(NoteEntity(noteId, bookId, 0, 5, "quote", "Same body", 100L, 200L, starred = true, isQuote = true))

        targetDb.readerDao().addBook(book)
        targetDb.readerDao().addNote(NoteEntity(noteId, bookId, 0, 5, "quote", "Same body", 100L, 150L, starred = false, isQuote = false))

        val archive = File(rootDir, "star-conflict.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = false)

        val preview = manager(targetDb, targetLib).previewBackupFromFile(archive)
        assertEquals(1, preview.conflicts.size)
        assertEquals(BackupConflictKind.NOTE_EDIT, preview.conflicts.single().type)
        preview.discard()
    }

    @Test
    fun restoresMinimalVersion1ArchiveWithoutOptionalArrays() = runBlocking {
        val targetLib = File(rootDir, "dst-v1")
        val bookId = "d".repeat(64)
        val runId = UUID.randomUUID().toString()
        val noteId = UUID.randomUUID().toString()
        val minimalManifest = """
            {
              "format": "readonmob.local-backup",
              "version": 1,
              "books": [
                {"id": "$bookId", "title": "Minimal V1", "author": "V1 Author", "wordCount": 80, "importedAtMillis": 1000}
              ],
              "readingRuns": [
                {"id": "$runId", "bookId": "$bookId", "startedAtMillis": 1100, "finishedAtMillis": null, "resumeWord": 12}
              ],
              "readWordRanges": [
                {"runId": "$runId", "startWord": 0, "endWordExclusive": 15}
              ],
              "notes": [
                {"id": "$noteId", "bookId": "$bookId", "startWord": 2, "endWordExclusive": 6, "excerpt": "hello", "body": "v1 note", "createdAtMillis": 1200, "updatedAtMillis": 1200}
              ],
              "includedEpubs": []
            }
        """.trimIndent()
        val archive = File(rootDir, "minimal-v1.zip")
        ZipOutputStream(archive.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(minimalManifest.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }

        val dstBackup = manager(targetDb, targetLib)
        val preview = dstBackup.previewBackupFromFile(archive)
        assertTrue(preview.conflicts.isEmpty())
        assertEquals(1, preview.summary.missingEpubCount)
        val result = dstBackup.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(1, result.bookCount)
        assertEquals(0, result.restoredEpubCount)
        assertEquals(1, result.noteCount)
        assertEquals(1, result.missingEpubCount)
        assertEquals(15, targetDb.readerDao().creditedWordCount(runId))
        assertNotNull(targetDb.readerDao().note(noteId))
    }

    @Test
    fun failedDatabaseWriteRollsBackDatabaseRetainsPriorFilesAndCleansStaging() = runBlocking {
        val sourceLib = File(rootDir, "src-dbfail")
        val targetLib = File(rootDir, "dst-dbfail")
        val book = importSampleBook(sourceDb, sourceLib, "db-fail.epub", "DB Fail Book")
        val archive = File(rootDir, "dbfail.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = true)

        // Put an existing prior file in target library to ensure it is never touched before DB commit.
        val existingBookDir = File(targetLib, "books/${book.id}").apply { mkdirs() }
        val sentinelFile = File(existingBookDir, "prior-sentinel.txt").apply { writeText("keep-me") }

        val failingHooks = object : RestoreTestHooks {
            override suspend fun insideDbTransaction() {
                throw IOException("Simulated SQLite write failure")
            }
        }
        val dstBackup = manager(targetDb, targetLib, hooks = failingHooks)
        val preview = dstBackup.previewBackupFromFile(archive)
        val failure = runCatching { dstBackup.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertTrue(targetDb.readerDao().allBooks().isEmpty())
        assertEquals("keep-me", sentinelFile.readText())
        assertFalse(File(existingBookDir, "index/index.json").exists())
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    @Test
    fun failedFileReplacementRetainsPriorFilesAndCompletesOnStartupRecovery() = runBlocking {
        val sourceLib = File(rootDir, "src-filefail")
        val targetLib = File(rootDir, "dst-filefail")
        val book = importSampleBook(sourceDb, sourceLib, "replace-fail.epub", "Replace Book")
        val archive = File(rootDir, "replace-fail.zip")
        val srcPrefs = newPrefs().apply { edit().putBoolean("dark", true).commit() }
        manager(sourceDb, sourceLib, prefs = srcPrefs).exportBackupToFile(archive, includeEpubs = true)

        // Pre-populate an incomplete prior directory (e.g. cover + epub, missing index) that restore must replace safely.
        val priorDir = File(targetLib, "books/${book.id}").apply { mkdirs() }
        val priorSentinel = File(priorDir, "cover.png").apply { writeText("old-cover") }

        val failMoveToLive = AtomicBoolean(true)
        val flakyOps = object : BackupFileOps by DefaultBackupFileOps {
            override fun moveDirectory(source: File, destination: File) {
                if (failMoveToLive.get() && destination == priorDir && source.parentFile?.name == "editions") {
                    throw IOException("Simulated file replacement I/O failure")
                }
                DefaultBackupFileOps.moveDirectory(source, destination)
            }
        }

        var restoredTheme: Boolean? = null
        val dstPrefs = newPrefs()
        val dstBackup = manager(targetDb, targetLib, prefs = dstPrefs, onTheme = { restoredTheme = it }, fileOps = flakyOps)
        val preview = dstBackup.previewBackupFromFile(archive)
        val failure = runCatching { dstBackup.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull()

        assertTrue(failure is BackupPublishException)
        // Prior files MUST be restored immediately — old library was NOT discarded!
        assertTrue(priorSentinel.isFile)
        assertEquals("old-cover", priorSentinel.readText())
        // Committed transaction stays pending on disk for startup recovery.
        assertTrue(LocalBackupManager.hasPendingRestoreWork(targetLib))
        assertNull(restoredTheme)

        // Now storage recovers and app restarts -> startup recovery finishes publishing cleanly.
        failMoveToLive.set(false)
        val reopenedManager = manager(targetDb, targetLib, prefs = dstPrefs, onTheme = { restoredTheme = it })
        val recovery = reopenedManager.recoverInterruptedRestores()

        assertEquals(1, recovery.completedTransactions)
        assertTrue(File(targetLib, "books/${book.id}/book.epub").isFile)
        assertTrue(File(targetLib, "books/${book.id}/index/index.json").isFile)
        assertEquals(1, TextBookIndex(File(targetLib, "books/${book.id}/index")).chapters().size)
        assertEquals(true, restoredTheme)
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    @Test
    fun simulatedProcessCrashBeforeDbCommitPreservesOldLibraryAndCleansOnRecovery() = runBlocking {
        val sourceLib = File(rootDir, "src-crash-pre")
        val targetLib = File(rootDir, "dst-crash-pre")
        val book = importSampleBook(sourceDb, sourceLib, "crash-pre.epub", "Crash Pre")
        val archive = File(rootDir, "crash-pre.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = true)

        val crashHooks = object : RestoreTestHooks {
            override suspend fun beforeDbTransaction(txDir: File) {
                throw SimulatedProcessCrash("SIGKILL before DB transaction")
            }
        }
        val dstBackup = manager(targetDb, targetLib, hooks = crashHooks)
        val preview = dstBackup.previewBackupFromFile(archive)
        val crashed = runCatching { dstBackup.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull()
        assertTrue(crashed is SimulatedProcessCrash)
        assertTrue(targetDb.readerDao().allBooks().isEmpty())
        assertTrue(LocalBackupManager.hasPendingRestoreWork(targetLib))

        // Reopen app -> recovery removes uncommitted PREPARED transaction and orphaned staging.
        val recovery = manager(targetDb, targetLib).recoverInterruptedRestores()
        assertEquals(0, recovery.completedTransactions)
        assertEquals(1, recovery.cleanedTransactions)
        assertEquals(1, recovery.cleanedStagingDirectories)
        assertTrue(targetDb.readerDao().allBooks().isEmpty())
        assertFalse(File(targetLib, "books/${book.id}").exists())
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    @Test
    fun simulatedProcessCrashAfterDbCommitRecoversAndPublishesBookOnReopen() = runBlocking {
        val sourceLib = File(rootDir, "src-crash-post")
        val targetLib = File(rootDir, "dst-crash-post")
        val book = importSampleBook(sourceDb, sourceLib, "crash-post.epub", "Crash Post")
        val srcPrefs = newPrefs().apply { edit().putBoolean("dark", true).commit() }
        val archive = File(rootDir, "crash-post.zip")
        manager(sourceDb, sourceLib, prefs = srcPrefs).exportBackupToFile(archive, includeEpubs = true)

        val crashHooks = object : RestoreTestHooks {
            override suspend fun afterDbCommitBeforeFilePublish(txDir: File) {
                throw SimulatedProcessCrash("SIGKILL after DB commit before file publish")
            }
        }
        val dstPrefs = newPrefs()
        val dstBackup = manager(targetDb, targetLib, prefs = dstPrefs, hooks = crashHooks)
        val preview = dstBackup.previewBackupFromFile(archive)
        val crashed = runCatching { dstBackup.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull()
        assertTrue(crashed is SimulatedProcessCrash)
        assertNotNull(targetDb.readerDao().book(book.id))
        assertFalse(File(targetLib, "books/${book.id}/book.epub").exists())
        assertTrue(LocalBackupManager.hasPendingRestoreWork(targetLib))

        var recoveredTheme: Boolean? = null
        val recovery = manager(targetDb, targetLib, prefs = dstPrefs, onTheme = { recoveredTheme = it }).recoverInterruptedRestores()
        assertEquals(1, recovery.completedTransactions)
        assertTrue(File(targetLib, "books/${book.id}/book.epub").isFile)
        assertEquals(1, TextBookIndex(File(targetLib, "books/${book.id}/index")).chapters().size)
        assertEquals(true, recoveredTheme)
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    @Test
    fun simulatedProcessCrashRightAfterDbCommitBeforeJournalUpdateRecoversNewBook() = runBlocking {
        val sourceLib = File(rootDir, "src-crash-win")
        val targetLib = File(rootDir, "dst-crash-win")
        val book = importSampleBook(sourceDb, sourceLib, "crash-win.epub", "Crash Window")
        val archive = File(rootDir, "crash-win.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = true)

        val crashHooks = object : RestoreTestHooks {
            override suspend fun afterDbCommitBeforeJournalUpdate(txDir: File) {
                throw SimulatedProcessCrash("SIGKILL between DB commit and journal update")
            }
        }
        val dstBackup = manager(targetDb, targetLib, hooks = crashHooks)
        val preview = dstBackup.previewBackupFromFile(archive)
        val crashed = runCatching { dstBackup.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull()
        assertTrue(crashed is SimulatedProcessCrash)

        val recovery = manager(targetDb, targetLib).recoverInterruptedRestores()
        assertEquals(1, recovery.completedTransactions)
        assertTrue(File(targetLib, "books/${book.id}/book.epub").isFile)
        assertTrue(File(targetLib, "books/${book.id}/index/index.json").isFile)
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    @Test
    fun simulatedProcessCrashAfterMovingPriorRestoresPriorIfStagedLostOrFinishesPublishIfIntact() = runBlocking {
        val sourceLib = File(rootDir, "src-crash-prior")
        val targetLib = File(rootDir, "dst-crash-prior")
        val book = importSampleBook(sourceDb, sourceLib, "crash-prior.epub", "Crash Prior")
        val archive = File(rootDir, "crash-prior.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = true)

        val priorDir = File(targetLib, "books/${book.id}").apply { mkdirs() }
        File(priorDir, "prior.marker").writeText("old-library")

        var capturedTxDir: File? = null
        val crashHooks = object : RestoreTestHooks {
            override suspend fun afterPriorMovedBeforePublish(bookId: String, txDir: File) {
                capturedTxDir = txDir
                throw SimulatedProcessCrash("SIGKILL after moving prior aside")
            }
        }
        val dstBackup = manager(targetDb, targetLib, hooks = crashHooks)
        val preview = dstBackup.previewBackupFromFile(archive)
        assertTrue(runCatching { dstBackup.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull() is SimulatedProcessCrash)

        // Simulate catastrophic loss of staged files before reopen -> recovery MUST restore prior files instead of losing them!
        File(capturedTxDir!!, "editions/${book.id}").deleteRecursively()
        val recovery = manager(targetDb, targetLib).recoverInterruptedRestores()
        assertEquals(1, recovery.restoredPriorEditions)
        assertEquals("old-library", File(targetLib, "books/${book.id}/prior.marker").readText())
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    @Test
    fun simulatedProcessCrashMidMultiBookPublishFinishesRemainingEditionOnRecovery() = runBlocking {
        val sourceLib = File(rootDir, "src-multi")
        val targetLib = File(rootDir, "dst-multi")
        val book1 = importSampleBook(sourceDb, sourceLib, "multi-1.epub", "Multi One", wordSeed = "oak")
        val book2 = importSampleBook(sourceDb, sourceLib, "multi-2.epub", "Multi Two", wordSeed = "pine")
        val archive = File(rootDir, "multi.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = true)

        val publishedSoFar = AtomicInteger(0)
        val crashHooks = object : RestoreTestHooks {
            override suspend fun afterEditionPublished(bookId: String, txDir: File) {
                if (publishedSoFar.incrementAndGet() == 1) {
                    throw SimulatedProcessCrash("SIGKILL after first of two books published")
                }
            }
        }
        val dstBackup = manager(targetDb, targetLib, hooks = crashHooks)
        val preview = dstBackup.previewBackupFromFile(archive)
        assertTrue(runCatching { dstBackup.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull() is SimulatedProcessCrash)

        val recovery = manager(targetDb, targetLib).recoverInterruptedRestores()
        assertEquals(1, recovery.completedTransactions)
        assertTrue(File(targetLib, "books/${book1.id}/index/index.json").isFile)
        assertTrue(File(targetLib, "books/${book2.id}/index/index.json").isFile)
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    @Test
    fun cancellationDuringPreviewAndPrepareCleansStagingAndRethrowsCancellationException() = runBlocking {
        val sourceLib = File(rootDir, "src-cancel")
        val targetLib = File(rootDir, "dst-cancel")
        importSampleBook(sourceDb, sourceLib, "cancel.epub", "Cancel Book")
        val archive = File(rootDir, "cancel.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = true)

        val dstBackup = manager(targetDb, targetLib)
        // Cancel before preview starts.
        var previewError: Throwable? = null
        coroutineScope {
            val job = launch {
                cancel("User cancelled preview")
                try {
                    dstBackup.previewBackupFromFile(archive)
                } catch (e: Throwable) {
                    previewError = e
                    throw e
                }
            }
            job.join()
        }
        assertTrue(previewError is CancellationException)
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))

        // Cancel during applyRestore before DB transaction.
        val preview = dstBackup.previewBackupFromFile(archive)
        var applyError: Throwable? = null
        coroutineScope {
            val job = launch {
                cancel("User cancelled restore")
                try {
                    dstBackup.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING)
                } catch (e: Throwable) {
                    applyError = e
                    throw e
                }
            }
            job.join()
        }
        assertTrue(applyError is CancellationException)
        assertTrue(targetDb.readerDao().allBooks().isEmpty())
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))

        // Cancel mid-prepare (after EPUB staging & indexing, before DB transaction).
        val cancelHook = object : RestoreTestHooks {
            override suspend fun beforeDbTransaction(txDir: File) {
                throw CancellationException("Cancelled mid-prepare")
            }
        }
        val midCancelMgr = manager(targetDb, targetLib, hooks = cancelHook)
        val preview2 = midCancelMgr.previewBackupFromFile(archive)
        val midCancelErr = runCatching {
            midCancelMgr.applyRestore(preview2, RestoreConflictChoice.KEEP_EXISTING)
        }.exceptionOrNull()
        assertTrue(midCancelErr is CancellationException)
        assertTrue(targetDb.readerDao().allBooks().isEmpty())
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    @Test
    fun lowSpaceDuringPreviewPrepareAndDbWriteRejectsCleanlyWithoutTouchingLibrary() = runBlocking {
        val sourceLib = File(rootDir, "src-space")
        val targetLib = File(rootDir, "dst-space")
        importSampleBook(sourceDb, sourceLib, "space.epub", "Space Book")
        val archive = File(rootDir, "space.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = true)

        // 1. Low space during preview staging.
        val zeroSpaceOps = object : BackupFileOps by DefaultBackupFileOps {
            override fun usableSpaceBytes(directory: File): Long = 512L
        }
        val lowSpacePreviewMgr = manager(targetDb, targetLib, fileOps = zeroSpaceOps)
        val previewFailure = runCatching { lowSpacePreviewMgr.previewBackupFromFile(archive) }.exceptionOrNull()
        assertTrue(previewFailure is BackupInsufficientSpaceException)
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))

        // 2. Preview succeeds, then space drops before indexing in applyRestore.
        var allowSpace = true
        val droppingSpaceOps = object : BackupFileOps by DefaultBackupFileOps {
            override fun usableSpaceBytes(directory: File): Long = if (allowSpace) 100L * 1024 * 1024 else 512L
        }
        val droppingMgr = manager(targetDb, targetLib, fileOps = droppingSpaceOps)
        val preview = droppingMgr.previewBackupFromFile(archive)
        allowSpace = false
        val prepareFailure = runCatching { droppingMgr.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull()
        assertTrue(prepareFailure is BackupInsufficientSpaceException)
        assertTrue(targetDb.readerDao().allBooks().isEmpty())
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))

        // 3. SQLiteFullException inside DB transaction translates to BackupInsufficientSpaceException & cleans up.
        val sqliteFullHooks = object : RestoreTestHooks {
            override suspend fun insideDbTransaction() {
                throw SQLiteFullException("database or disk is full")
            }
        }
        val fullDbMgr = manager(targetDb, targetLib, hooks = sqliteFullHooks)
        val preview2 = fullDbMgr.previewBackupFromFile(archive)
        val dbFullFailure = runCatching { fullDbMgr.applyRestore(preview2, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull()
        assertTrue(dbFullFailure is BackupInsufficientSpaceException)
        assertTrue(targetDb.readerDao().allBooks().isEmpty())
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    @Test
    fun previewReportsActualCountsMissingEpubsAndConflictCategoriesAndResolvesBothChoices() = runBlocking {
        val sourceLib = File(rootDir, "src-preview")
        val targetLib = File(rootDir, "dst-preview")

        // Book 1: EPUB included in archive, NOT installed on target -> epubsToInstall = 1
        val book1 = importSampleBook(sourceDb, sourceLib, "b1.epub", "Book Included", wordSeed = "river")
        // Book 2: Metadata-only in archive (no EPUB file in sourceLib), ALREADY installed on target -> alreadyInstalled = 1
        val book2 = importSampleBook(targetDb, targetLib, "b2.epub", "Book Local", wordSeed = "forest")
        sourceDb.readerDao().addBook(book2)
        // Book 3: Metadata-only in archive, NOT installed on target -> missingEpub = 1
        val book3 = BookEntity("f".repeat(64), "Book Missing EPUB", "Anon", 60, 50L)
        sourceDb.readerDao().addBook(book3)

        // Conflicts:
        // (1) Reading position conflict on book2
        val sharedRunId = UUID.randomUUID().toString()
        sourceDb.readerDao().addRun(ReadingRunEntity(sharedRunId, book2.id, 100L, null, resumeWord = 12, activeMillis = 1000L))
        targetDb.readerDao().addRun(ReadingRunEntity(sharedRunId, book2.id, 100L, null, resumeWord = 4, activeMillis = 1000L))
        // (2) Cross-book run ID mismatch (same UUID points to book3 in backup, book2 locally)
        val mismatchRunId = UUID.randomUUID().toString()
        sourceDb.readerDao().addRun(ReadingRunEntity(mismatchRunId, book3.id, 200L, null, resumeWord = 5, activeMillis = 500L))
        sourceDb.readerDao().addWordCredit(mismatchRunId, 0, 10)
        targetDb.readerDao().addRun(ReadingRunEntity(mismatchRunId, book2.id, 200L, null, resumeWord = 2, activeMillis = 500L))
        targetDb.readerDao().addWordCredit(mismatchRunId, 0, 6)
        // (3) Note edit conflict on book2
        val noteId = UUID.randomUUID().toString()
        sourceDb.readerDao().addNote(NoteEntity(noteId, book2.id, 0, 4, "forest", "Backup note", 300L, 400L))
        targetDb.readerDao().addNote(NoteEntity(noteId, book2.id, 0, 4, "forest", "Local note", 300L, 350L))

        val archive = File(rootDir, "mixed-preview.zip")
        // Remove book2 from sourceLib so only book1's EPUB is packaged in archive.
        File(sourceLib, "books/${book2.id}").deleteRecursively()
        val exported = manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = true)
        assertEquals(3, exported.bookCount)
        assertEquals(1, exported.includedEpubCount)

        val dstMgr = manager(targetDb, targetLib)
        val preview = dstMgr.previewBackupFromFile(archive)
        assertEquals(3, preview.summary.bookCount)
        assertEquals(1, preview.summary.includedEpubCount)
        assertEquals(1, preview.summary.epubsToInstallCount)
        assertEquals(1, preview.summary.alreadyInstalledEpubCount)
        assertEquals(1, preview.summary.missingEpubCount)
        assertEquals(setOf(book3.id), preview.missingEpubBookIds)
        assertEquals(3, preview.summary.totalConflictCount)
        assertEquals(1, preview.summary.readingPositionConflictCount)
        assertEquals(1, preview.summary.noteConflictCount)
        assertEquals(1, preview.summary.bookMismatchConflictCount)

        // Apply with KEEP_EXISTING: preserves local position, local note, and local book2 run + credit.
        val resultKeep = dstMgr.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(3, resultKeep.bookCount)
        assertEquals(1, resultKeep.restoredEpubCount)
        assertEquals(1, resultKeep.missingEpubCount)
        assertEquals(3, resultKeep.resolvedConflictCount)
        assertEquals(4, targetDb.readerDao().readingRun(sharedRunId)?.resumeWord)
        assertEquals(book2.id, targetDb.readerDao().readingRun(mismatchRunId)?.bookId)
        assertEquals(6, targetDb.readerDao().creditedWordCount(mismatchRunId))
        assertEquals("Local note", targetDb.readerDao().note(noteId)?.body)

        // Apply again with USE_BACKUP: replaces conflicting position, note, and mismatched run.
        val previewUse = dstMgr.previewBackupFromFile(archive)
        assertEquals(0, previewUse.summary.epubsToInstallCount) // book1 is now installed!
        assertEquals(2, previewUse.summary.alreadyInstalledEpubCount)
        assertEquals(1, previewUse.summary.missingEpubCount)
        dstMgr.applyRestore(previewUse, RestoreConflictChoice.USE_BACKUP)
        assertEquals(12, targetDb.readerDao().readingRun(sharedRunId)?.resumeWord)
        assertEquals(book3.id, targetDb.readerDao().readingRun(mismatchRunId)?.bookId)
        assertEquals(10, targetDb.readerDao().creditedWordCount(mismatchRunId))
        assertEquals("Backup note", targetDb.readerDao().note(noteId)?.body)
    }

    @Test
    fun repeatRestoreDoesNotDoubleCountCreditActivityOrActiveTime() = runBlocking {
        val sourceLib = File(rootDir, "src-repeat")
        val targetLib = File(rootDir, "dst-repeat")
        val book = importSampleBook(sourceDb, sourceLib, "repeat.epub", "Repeat Book")
        val runId = UUID.randomUUID().toString()
        sourceDb.readerDao().addRun(ReadingRunEntity(runId, book.id, 100L, 500L, 10, 15_000L))
        sourceDb.readerDao().addWordCredit(runId, 0, 20)
        sourceDb.readerDao().recordReadingActivity(20_000L, 15_000L, 20)
        sourceDb.readerDao().addVocabulary(VocabularyEntity(UUID.randomUUID().toString(), "river", "en", "/r/", "stream", book.id, 1, 200L))

        val archive = File(rootDir, "repeat.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = true)

        val dstMgr = manager(targetDb, targetLib)
        val r1 = dstMgr.applyRestore(dstMgr.previewBackupFromFile(archive), RestoreConflictChoice.KEEP_EXISTING)
        val r2 = dstMgr.applyRestore(dstMgr.previewBackupFromFile(archive), RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(1, r1.restoredEpubCount)
        assertEquals(0, r2.restoredEpubCount)
        assertEquals(20, targetDb.readerDao().creditedWordCount(runId))
        assertEquals(15_000L, targetDb.readerDao().readingRun(runId)?.activeMillis)
        assertEquals(20, targetDb.readerDao().allReadingActivityDays().single().creditedWords)
        assertEquals(15_000L, targetDb.readerDao().allReadingActivityDays().single().activeMillis)
        assertEquals(1, targetDb.readerDao().allVocabulary().size)
    }

    @Test
    fun recoveryCleansOrphanedStagingWhilePreservingActiveInMemoryPreview() = runBlocking {
        val sourceLib = File(rootDir, "src-active")
        val targetLib = File(rootDir, "dst-active")
        importSampleBook(sourceDb, sourceLib, "active.epub", "Active Preview")
        val archive = File(rootDir, "active.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = true)

        val orphanStaging = File(targetLib, "restore-staging/orphan-old-process").apply { mkdirs() }
        File(orphanStaging, "stale.tmp").writeText("stale")

        val dstMgr = manager(targetDb, targetLib)
        val activePreview = dstMgr.previewBackupFromFile(archive)
        val recovery = dstMgr.recoverInterruptedRestores()

        assertEquals(1, recovery.cleanedStagingDirectories)
        assertFalse(orphanStaging.exists())
        assertTrue(activePreview.stagingDirectory.isDirectory)

        val result = dstMgr.applyRestore(activePreview, RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(1, result.restoredEpubCount)
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    @Test
    fun midStreamCancellationDuringArchiveStagingRethrowsCancellationException() = runBlocking {
        val sourceLib = File(rootDir, "src-midstream")
        importSampleBook(sourceDb, sourceLib, "midstream.epub", "Mid Stream")
        val archive = File(rootDir, "midstream.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = true)

        val stagingDir = File(rootDir, "midstream-staging").apply { mkdirs() }
        var caught: Throwable? = null
        coroutineScope {
            val job = launch {
                val cancellingStream = object : FilterInputStream(archive.inputStream()) {
                    private var reads = 0
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (++reads >= 2) this@launch.cancel("Cancelled mid-stream")
                        return super.read(b, off, len)
                    }
                }
                try {
                    cancellingStream.use { input ->
                        BackupArchiveCodec.readAndStageArchive(
                            input = input,
                            stagingDirectory = stagingDir,
                            requireSpace = { _, _ -> },
                            minFreeSpaceBytes = 0L,
                        )
                    }
                } catch (e: Throwable) {
                    caught = e
                    throw e
                }
            }
            job.join()
        }
        assertTrue(caught is CancellationException)
    }

    @Test
    fun recoveryRestoresPriorEditionWhenJournalIsCorruptedOrFallsBackToBackupJournal() = runBlocking {
        val sourceLib = File(rootDir, "src-corrupt-j")
        val targetLib = File(rootDir, "dst-corrupt-j")
        val book = importSampleBook(sourceDb, sourceLib, "journal-fb.epub", "Journal Fallback")
        val archive = File(rootDir, "journal-fb.zip")
        val srcPrefs = newPrefs().apply { edit().putBoolean("dark", true).commit() }
        manager(sourceDb, sourceLib, prefs = srcPrefs).exportBackupToFile(archive, includeEpubs = true)

        // Case 1: Corrupted journal.json with retained prior files -> restores prior and cleans tx.
        val corruptTxDir = File(targetLib, "restore-tx/corrupt-tx").apply { mkdirs() }
        File(corruptTxDir, RestoreTransactionStore.JOURNAL_FILE_NAME).writeText("{truncated-json")
        val corruptPrior = File(corruptTxDir, "prior/${book.id}").apply { mkdirs() }
        File(corruptPrior, "prior.keep").writeText("kept-old-library")

        val recovery1 = manager(targetDb, targetLib).recoverInterruptedRestores()
        assertEquals(1, recovery1.cleanedTransactions)
        assertEquals(1, recovery1.restoredPriorEditions)
        assertEquals("kept-old-library", File(targetLib, "books/${book.id}/prior.keep").readText())
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))

        // Case 2: Crash during atomic journal swap leaving only journal.json.bak -> completes committed tx.
        var capturedTx: File? = null
        val crashHooks = object : RestoreTestHooks {
            override suspend fun afterDbCommitBeforeFilePublish(txDir: File) {
                capturedTx = txDir
                throw SimulatedProcessCrash("Crash during journal swap")
            }
        }
        val dstPrefs = newPrefs()
        val dstBackup = manager(targetDb, targetLib, prefs = dstPrefs, hooks = crashHooks)
        val preview = dstBackup.previewBackupFromFile(archive)
        assertTrue(runCatching { dstBackup.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull() is SimulatedProcessCrash)

        val txDir = requireNotNull(capturedTx)
        val primaryJournal = File(txDir, RestoreTransactionStore.JOURNAL_FILE_NAME)
        val backupJournal = File(txDir, "${RestoreTransactionStore.JOURNAL_FILE_NAME}.bak")
        assertTrue(primaryJournal.renameTo(backupJournal))
        assertFalse(primaryJournal.exists())

        var recoveredTheme: Boolean? = null
        val recovery2 = manager(targetDb, targetLib, prefs = dstPrefs, onTheme = { recoveredTheme = it })
            .recoverInterruptedRestores()
        assertEquals(1, recovery2.completedTransactions)
        assertTrue(File(targetLib, "books/${book.id}/index/index.json").isFile)
        assertEquals(true, recoveredTheme)
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    @Test
    fun metadataOnlyCrashAfterDbCommitAppliesThemeSettingOnStartupRecovery() = runBlocking {
        val sourceLib = File(rootDir, "src-meta-theme")
        val targetLib = File(rootDir, "dst-meta-theme")
        val bookId = "9".repeat(64)
        sourceDb.readerDao().addBook(BookEntity(bookId, "Meta Theme", null, 50, 100L))
        val srcPrefs = newPrefs().apply { edit().putBoolean("dark", true).commit() }
        val archive = File(rootDir, "meta-theme.zip")
        manager(sourceDb, sourceLib, prefs = srcPrefs).exportBackupToFile(archive, includeEpubs = false)

        val crashHooks = object : RestoreTestHooks {
            override suspend fun afterDbCommitBeforeFilePublish(txDir: File) {
                throw SimulatedProcessCrash("Crash before darkTheme preference write")
            }
        }
        val dstPrefs = newPrefs()
        val dstBackup = manager(targetDb, targetLib, prefs = dstPrefs, hooks = crashHooks)
        val preview = dstBackup.previewBackupFromFile(archive)
        assertTrue(runCatching { dstBackup.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull() is SimulatedProcessCrash)
        assertFalse(dstPrefs.getBoolean("dark", false))

        var recoveredTheme: Boolean? = null
        val recovery = manager(targetDb, targetLib, prefs = dstPrefs, onTheme = { recoveredTheme = it })
            .recoverInterruptedRestores()
        assertEquals(1, recovery.completedTransactions)
        assertEquals(true, recoveredTheme)
        assertTrue(dstPrefs.getBoolean("dark", false))
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    @Test
    fun rejectsBackupBookWithMismatchedWordCountAgainstExistingLibrary() = runBlocking {
        val sourceLib = File(rootDir, "src-wc")
        val targetLib = File(rootDir, "dst-wc")
        val bookId = "8".repeat(64)
        sourceDb.readerDao().addBook(BookEntity(bookId, "Mismatch Book", null, wordCount = 120, importedAtMillis = 10L))
        targetDb.readerDao().addBook(BookEntity(bookId, "Mismatch Book", null, wordCount = 100, importedAtMillis = 10L))

        val archive = File(rootDir, "wc-mismatch.zip")
        manager(sourceDb, sourceLib).exportBackupToFile(archive, includeEpubs = false)

        val err = runCatching { manager(targetDb, targetLib).previewBackupFromFile(archive) }.exceptionOrNull()
        assertTrue(err is BackupFormatException)
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    private fun newPrefs() = context.getSharedPreferences("prefs-${UUID.randomUUID()}", Context.MODE_PRIVATE)

    private fun manager(
        db: ReaderDatabase,
        libDir: File,
        prefs: android.content.SharedPreferences = newPrefs(),
        onTheme: (Boolean) -> Unit = {},
        fileOps: BackupFileOps = DefaultBackupFileOps,
        hooks: RestoreTestHooks = RestoreTestHooks.None,
        publishLock: Mutex = Mutex(),
    ) = LocalBackupManager(
        context = context,
        database = db,
        preferences = prefs,
        onThemeChanged = onTheme,
        libraryDirectory = libDir,
        fileOps = fileOps,
        hooks = hooks,
        publishLock = publishLock,
    )

    private suspend fun importSampleBook(
        db: ReaderDatabase,
        libDir: File,
        fileName: String,
        title: String,
        wordSeed: String = "lantern",
        cover: ByteArray? = null,
    ): BookEntity {
        val epub = createMinimalTextEpub(rootDir, fileName, title, wordSeed, words = 25, cover = cover)
        EpubImporter(context, db.readerDao(), libDir).importBook(Uri.fromFile(epub)) {}
        return db.readerDao().observeBooks().first().first { it.title == title }
    }

    private fun createMinimalTextEpub(
        dir: File,
        fileName: String,
        title: String,
        seed: String,
        words: Int,
        cover: ByteArray? = null,
    ): File {
        val coverItem = if (cover == null) "" else """<item id="cover" href="cover.png" media-type="image/png" properties="cover-image"/>"""
        val sentence = "$seed ${(2..words).joinToString(" ") { "$seed$it" }}."
        val ch0 = """
            <html xmlns="http://www.w3.org/1999/xhtml">
              <head><title>Opening</title></head>
              <body><h1>Opening</h1><p>$sentence</p></body>
            </html>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val nav = """
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
              <head><title>Nav</title></head>
              <body><nav epub:type="toc"><ol><li><a href="text/ch0.xhtml">Opening</a></li></ol></nav></body>
            </html>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val opf = """
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:identifier id="id">urn:uuid:${UUID.randomUUID()}</dc:identifier>
                <dc:title>$title</dc:title><dc:creator>Fixture Author</dc:creator><dc:language>en</dc:language>
              </metadata>
              <manifest>
                $coverItem
                <item id="c0" href="text/ch0.xhtml" media-type="application/xhtml+xml"/>
                <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
              </manifest>
              <spine><itemref idref="c0"/></spine>
            </package>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val container = """
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles><rootfile full-path="OPS/package.opf" media-type="application/oebps-package+xml"/></rootfiles>
            </container>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val out = File(dir, fileName)
        ZipOutputStream(out.outputStream()).use { zip ->
            val mime = "application/epub+zip".toByteArray(Charsets.UTF_8)
            zip.putNextEntry(
                ZipEntry("mimetype").apply {
                    method = ZipEntry.STORED
                    size = mime.size.toLong()
                    crc = CRC32().apply { update(mime) }.value
                },
            )
            zip.write(mime)
            zip.closeEntry()
            fun writeEntry(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            writeEntry("META-INF/container.xml", container)
            writeEntry("OPS/package.opf", opf)
            writeEntry("OPS/nav.xhtml", nav)
            writeEntry("OPS/text/ch0.xhtml", ch0)
            if (cover != null) writeEntry("OPS/cover.png", cover)
        }
        return out
    }
}
