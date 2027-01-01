package dev.readonmob.reader.backup

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReaderDatabase
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupSessionJvmTest {
    private lateinit var context: Context
    private lateinit var dir: File
    private lateinit var library: File
    private lateinit var database: ReaderDatabase
    private lateinit var manager: LocalBackupManager
    private lateinit var documents: Documents
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefs by lazy { context.getSharedPreferences("session-${dir.name}", 0) }

    /** The other app that holds the file of a copy. */
    class Documents : ContentProvider() {
        lateinit var folder: File
        var mayDelete = true
        var breaks = false
        private var broke = false
        var full = false
        var blockedFile: String? = null
        val blockedFiles = mutableSetOf<String>()
        /** Android 10 and later do not shorten a file on "w". */
        var knownModes = setOf("r", "w", "wt")
        override fun onCreate() = true
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = File(folder, checkNotNull(uri.lastPathSegment))
            if (!file.exists() && mode == "r") throw FileNotFoundException()
            require(mode in knownModes) { "Unknown mode $mode" }
            if ((full || file.name == blockedFile || file.name in blockedFiles) && mode != "r") {
                throw FileNotFoundException("open failed: ENOSPC (No space left on device)")
            }
            if (breaks && !broke && mode != "r") {
                broke = true
                // The first bytes arrive, and then the storage takes no more.
                file.writeText("half")
                return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            return ParcelFileDescriptor.open(file, when (mode) {
                "r" -> ParcelFileDescriptor.MODE_READ_ONLY
                "w" -> ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE
                else -> ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
            })
        }
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            check(mayDelete) { "This app does not delete files." }
            @Suppress("DEPRECATION") val uri = checkNotNull(checkNotNull(extras).getParcelable<Uri>("uri"))
            check(method == "android:deleteDocument" && File(folder, checkNotNull(uri.lastPathSegment)).delete())
            return Bundle()
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?) = null
        override fun getType(uri: Uri) = "application/zip"
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        dir = File(context.cacheDir, "session-${UUID.randomUUID()}").apply { check(mkdirs()) }
        library = File(dir, "library")
        documents = Robolectric.setupContentProvider(Documents::class.java, "test.documents").also { it.folder = dir }
        database = Room.inMemoryDatabaseBuilder(context, ReaderDatabase::class.java).allowMainThreadQueries().build()
        manager = LocalBackupManager(context, database, prefs, libraryDirectory = library)
        runBlocking {
            database.readerDao().addBook(BookEntity(book, "Invented Book", null, 100, 1L))
            database.readerDao().addNote(NoteEntity(note, book, 0, 5, "words", "first", 1L, 2L))
        }
    }

    @After
    fun tearDown() {
        // A restore counts the books again after its result. That must not meet a closed database.
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        database.close(); dir.deleteRecursively()
    }

    private val book = "a".repeat(64)
    private val note = UUID.randomUUID().toString()
    private fun document(name: String) = Uri.parse("content://test.documents/$name")
    private fun session(db: ReaderDatabase = database) =
        BackupSession(context, db, manager, scope)
    private fun until(what: String, happened: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!happened()) { check(System.currentTimeMillis() < end) { "Never: $what" }; Thread.sleep(10) }
    }
    private fun BackupSession.rest() = until("the work ends") { !busy }
    private fun staged() = File(library, RestoreTransactionStore.STAGING_DIR_NAME).listFiles().orEmpty().size

    /** Saves over a longer file and returns the length of the saved file and of the same copy in a new file. */
    private fun lengthsAfterSavingOverALongerFile(): Pair<Long, Long> {
        File(dir, "copy.zip").writeBytes(ByteArray(200_000) { 7 })
        for (name in listOf("new.zip", "copy.zip")) {
            val session = session()
            session.export(document(name), includeEpubs = false); session.rest()
            assertFalse(session.status, session.statusIsError)
        }
        return File(dir, "copy.zip").length() to File(dir, "new.zip").length()
    }

    @Test
    fun aSaveOverALongerFileHoldsOnlyTheNewCopy() {
        val (saved, new) = lengthsAfterSavingOverALongerFile()
        assertEquals(new, saved)
    }

    @Test
    fun aSaveOverALongerFileIsWholeInAnAppThatKnowsOnlyOneWayToWrite() {
        documents.knownModes = setOf("r", "w")
        val (saved, new) = lengthsAfterSavingOverALongerFile()
        assertEquals(new, saved)
    }

    @Test
    fun aSavedCopyOpensAndTheResultStays() {
        val session = session()
        session.export(document("copy.zip"), includeEpubs = true); session.rest()
        assertEquals("Backup saved (1 book, 0 EPUBs).", session.status)
        assertFalse(session.statusIsError)
        assertTrue(prefs.all.isEmpty())
        session.selectRestoreFile(document("copy.zip"))
        assertEquals("Checking backup file…", session.status)
        until("the comparison") { session.pendingPreview != null }; session.rest()
        assertNotNull(session.pendingComparison)
        assertNull(session.status)
        session.confirmRestore(RestoreConflictChoice.KEEP_EXISTING)
        assertNotNull("The page stays and says Restoring", session.pendingPreview)
        session.rest()
        assertNull(session.pendingPreview)
        assertEquals("Restored 1 book (0 EPUBs, 1 note).", session.status)
        assertEquals(0, staged())
    }

    @Test
    fun aBrokenSaveRemovesItsFileAndSaysSo() {
        documents.breaks = true
        val session = session()
        session.export(document("copy.zip"), includeEpubs = false); session.rest()
        assertFalse(File(dir, "copy.zip").exists())
        assertEquals("The backup was not saved. Its unfinished file is removed. Try again.", session.status)
        assertTrue(session.statusIsError)
    }

    @Test
    fun aSaveWithoutFreeSpaceSaysSo() {
        val older = session()
        older.export(document("copy.zip"), includeEpubs = false); older.rest()
        val bytes = File(dir, "copy.zip").readBytes()
        documents.full = true
        val session = session()
        session.export(document("copy.zip"), includeEpubs = false); session.rest()
        assertEquals("Not enough free space to save this backup.", session.status)
        assertTrue(session.statusIsError)
        assertArrayEquals(bytes, File(dir, "copy.zip").readBytes())
    }

    @Test
    fun aBrokenSaveOverAnOlderCopyBringsTheOlderCopyBack() {
        val session = session()
        session.export(document("copy.zip"), includeEpubs = false); session.rest()
        val older = File(dir, "copy.zip").readBytes()
        documents.breaks = true
        session.export(document("copy.zip"), includeEpubs = false); session.rest()
        assertArrayEquals(older, File(dir, "copy.zip").readBytes())
        assertTrue(session.statusIsError)
        assertEquals("The backup was not saved. Its unfinished file is removed. Try again.", session.status)
        assertTrue(prefs.all.isEmpty())
        assertFalse(File(context.noBackupFilesDir, "older-backup").exists())
    }

    @Test
    fun theNextStartBringsBackTheOlderCopyThatAndroidCutOff() {
        File(dir, "copy.zip").writeText("half")
        File(context.noBackupFilesDir, "older-backup").writeText("older whole copy")
        prefs.edit().putString("unfinishedBackupSave", document("copy.zip").toString()).commit()
        val session = session()
        until("the words") { session.status != null }
        assertEquals("older whole copy", File(dir, "copy.zip").readText())
        assertFalse(File(context.noBackupFilesDir, "older-backup").exists())
    }

    @Test
    fun aFailedRestoreOfTheOlderCopyKeepsItForTheNextStart() {
        File(dir, "copy.zip").writeText("half")
        File(context.noBackupFilesDir, "older-backup").writeText("older whole copy")
        prefs.edit().putString("unfinishedBackupSave", document("copy.zip").toString()).commit()
        documents.full = true

        val first = session()
        until("the words") { first.status != null }
        assertTrue(first.statusIsError)
        assertTrue("Target file must not be deleted when putting the older copy back fails", File(dir, "copy.zip").exists())
        assertTrue("Older copy must stay on disk when putting it back fails", File(context.noBackupFilesDir, "older-backup").exists())
        assertTrue("Unfinished save note must remain for the next start", prefs.contains("unfinishedBackupSave"))

        documents.full = false
        val second = session()
        until("the words") { second.status != null }
        assertEquals("older whole copy", File(dir, "copy.zip").readText())
        assertFalse(File(context.noBackupFilesDir, "older-backup").exists())
        assertFalse(prefs.contains("unfinishedBackupSave"))
    }

    @Test
    fun savingAgainAfterFailedRestorePreservesOlderCopyAcrossSameAndOtherFile() {
        // 1. Put back fails, then Save to the same file succeeds -> new save replaces it and cleans up.
        File(dir, "copy.zip").writeText("half")
        File(context.noBackupFilesDir, "older-backup").writeText("older whole copy")
        prefs.edit().putString("unfinishedBackupSave", document("copy.zip").toString()).commit()
        documents.full = true
        val s1 = session()
        until("first failure") { s1.status != null }
        documents.full = false
        s1.export(document("copy.zip"), includeEpubs = false); s1.rest()
        assertFalse(s1.status.orEmpty(), s1.statusIsError)
        assertFalse(File(context.noBackupFilesDir, "older-backup").exists())
        assertFalse(prefs.contains("unfinishedBackupSave"))

        // 2. Put back fails, then Save to the same file fails -> older copy survives for a later start.
        File(dir, "copy.zip").writeText("half")
        File(context.noBackupFilesDir, "older-backup").writeText("older whole copy 2")
        prefs.edit().putString("unfinishedBackupSave", document("copy.zip").toString()).commit()
        documents.full = true
        val s2 = session()
        until("second failure") { s2.status != null }
        s2.export(document("copy.zip"), includeEpubs = false); s2.rest()
        assertTrue(s2.statusIsError)
        assertEquals("older whole copy 2", File(context.noBackupFilesDir, "older-backup").readText())
        documents.full = false
        val s2Next = session()
        until("second recovery") { s2Next.status != null }
        assertEquals("older whole copy 2", File(dir, "copy.zip").readText())
        assertFalse(File(context.noBackupFilesDir, "older-backup").exists())

        // 3. Put back fails, then Save to another file succeeds -> older copy for first file survives for a later start.
        File(dir, "copy.zip").writeText("half")
        File(context.noBackupFilesDir, "older-backup").writeText("older whole copy 3")
        prefs.edit().putString("unfinishedBackupSave", document("copy.zip").toString()).commit()
        documents.blockedFile = "copy.zip"
        val s3 = session()
        until("third failure") { s3.status != null }
        s3.export(document("other.zip"), includeEpubs = false); s3.rest()
        assertFalse(s3.status.orEmpty(), s3.statusIsError)
        assertTrue(File(dir, "other.zip").exists())
        assertTrue(File(context.noBackupFilesDir, "older-backup").exists())
        assertTrue(prefs.contains("unfinishedBackupSave"))
        documents.blockedFile = null
        val s3Next = session()
        until("third recovery") { s3Next.status != null }
        assertEquals("older whole copy 3", File(dir, "copy.zip").readText())
        assertFalse(File(context.noBackupFilesDir, "older-backup").exists())
    }

    @Test
    fun savingToAThirdFileWhileBothSlotsAreStrandedFailsWithoutLosingEitherOlderCopy() {
        File(dir, "copyA.zip").writeText("half A")
        File(dir, "copyB.zip").writeText("half B")
        File(context.noBackupFilesDir, "older-backup").writeText("older A")
        File(context.noBackupFilesDir, "older-backup-next").writeText("older B")
        prefs.edit()
            .putString("unfinishedBackupSave", document("copyA.zip").toString())
            .putString("unfinishedBackupSaveNext", document("copyB.zip").toString())
            .commit()
        documents.blockedFiles.addAll(listOf("copyA.zip", "copyB.zip"))

        val session = session()
        until("startup failure") { session.status != null }
        session.export(document("copyC.zip"), includeEpubs = false); session.rest()
        assertTrue(session.statusIsError)
        assertEquals("The backup was not saved. Its unfinished file is removed. Try again.", session.status)
        assertFalse("Third file must not be touched when both slots are stranded", File(dir, "copyC.zip").exists())
        assertEquals("older A", File(context.noBackupFilesDir, "older-backup").readText())
        assertEquals("older B", File(context.noBackupFilesDir, "older-backup-next").readText())

        documents.blockedFiles.clear()
        val next = session()
        until("recovery") { next.status != null }
        assertEquals("older A", File(dir, "copyA.zip").readText())
        assertEquals("older B", File(dir, "copyB.zip").readText())
        assertFalse(File(context.noBackupFilesDir, "older-backup").exists())
        assertFalse(File(context.noBackupFilesDir, "older-backup-next").exists())
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun aGoodSaveOverAnOlderCopyLeavesNothingBehind() {
        val session = session()
        repeat(2) {
            session.export(document("copy.zip"), includeEpubs = false); session.rest()
            assertFalse(session.status, session.statusIsError)
        }
        assertFalse(File(context.noBackupFilesDir, "older-backup").exists())
        assertFalse(File(context.noBackupFilesDir, "older-backup.part").exists())
    }

    @Test
    fun aFileThatMayNotBeRemovedIsEmptiedAndNamed() {
        documents.mayDelete = false
        documents.breaks = true
        val session = session()
        session.export(document("copy.zip"), includeEpubs = false); session.rest()
        assertEquals(0L, File(dir, "copy.zip").length())
        assertEquals("The backup was not saved. Its unfinished file could not be removed. Delete it and try again.", session.status)
    }

    @Test
    fun theNextStartRemovesTheFileThatAndroidCutOff() {
        File(dir, "copy.zip").writeText("half")
        prefs.edit().putString("unfinishedBackupSave", document("copy.zip").toString()).commit()
        val session = session()
        until("the words") { session.status != null }
        assertFalse(File(dir, "copy.zip").exists())
        assertTrue(session.statusIsError)
        assertTrue(prefs.all.isEmpty())
        // The same words must not come back at the start after that.
        val next = session(); next.export(document("copy.zip"), includeEpubs = false); next.rest()
        assertFalse(next.statusIsError)
    }

    @Test
    fun anOldErrorGoesWhenAGoodFileIsOpenedAndTheWordsAreForReaders() {
        val session = session()
        File(dir, "bad.zip").writeText("not a zip")
        session.selectRestoreFile(document("bad.zip")); session.rest()
        assertEquals("This file is not a valid Nibble backup. Nothing on this phone was changed.", session.status)
        assertTrue(session.statusIsError)
        session.export(document("copy.zip"), includeEpubs = false); session.rest()
        session.selectRestoreFile(document("bad.zip")); session.rest()
        session.selectRestoreFile(document("copy.zip")); until("the comparison") { session.pendingPreview != null }; session.rest()
        session.discardPreview()
        assertNull(session.status); assertFalse(session.statusIsError); assertNull(session.pendingComparison)
        until("the files are gone") { staged() == 0 }
    }

    @Test
    fun aCopyOverTheSizeLimitSaysSo() {
        ZipOutputStream(File(dir, "large.zip").outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            val block = ByteArray(1024 * 1024) { 'a'.code.toByte() }
            repeat(BackupManifestCodec.MAX_MANIFEST_BYTES / block.size + 1) { zip.write(block) }
            zip.closeEntry()
        }
        val session = session()
        session.selectRestoreFile(document("large.zip")); session.rest()
        assertEquals("This backup is too large.", session.status)
        assertTrue(session.statusIsError)
        assertEquals(0, staged())
    }

    @Test
    fun aComparisonThatCannotBeBuiltLeavesNoFiles() {
        val copy = session(); copy.export(document("copy.zip"), includeEpubs = false); copy.rest()
        runBlocking { database.highlightDao().updateNoteInPlace(note, 0, 5, "words", "changed", 9L, null, false, false, null) }
        val closed = Room.inMemoryDatabaseBuilder(context, ReaderDatabase::class.java).build().apply { openHelper.writableDatabase; close() }
        val session = session(db = closed)
        session.selectRestoreFile(document("copy.zip")); session.rest()
        assertNull(session.pendingPreview)
        assertEquals(0, staged())
    }
}
