package dev.readonmob.reader.backup

import android.content.Context
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.changeJournalLook
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.numberedSentence
import dev.readonmob.reader.text.TextBookIndex
import dev.readonmob.reader.textEpub
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class BackupRecoveryTest : BackupTestFiles() {
    @Test
    fun journalCoverAndEntryResolveTogetherAndRestoreTwice() = runBlocking {
        val source = LocalBackupManager(context, sourceDb, context.getSharedPreferences("$testId-src", 0),
            libraryDirectory = File(rootDir, "journal-src"))
        val target = LocalBackupManager(context, targetDb, context.getSharedPreferences("$testId-dst", 0),
            libraryDirectory = File(rootDir, "journal-dst"))
        val section = sourceDb.readerDao().createJournalSection("Sketches", 100)
        val entry = sourceDb.readerDao().addJournalEntry(section.id, "Archive")
        val look = checkNotNull(sourceDb.changeJournalLook(section.id, 200) { it.copy(cloth = "forest", coverTitle = "Field notes") })
        val archive = File(rootDir, "journal.zip")
        source.exportBackupToFile(archive, includeEpubs = false)
        targetDb.readerDao().insertJournalSectionIgnore(section)
        val local = entry.copy(reflection = "On device")
        targetDb.readerDao().insertJournalEntryIgnore(local)
        val mine = checkNotNull(targetDb.changeJournalLook(section.id, 300) { it.copy(cloth = "sand") })
        val preview = target.previewBackupFromFile(archive)
        assertEquals(2, preview.summary.journalConflictCount)
        target.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(local, targetDb.readerDao().allJournalEntries().single())
        assertEquals(mine, targetDb.journalBookDao().looks().single())
        repeat(2) {
            target.applyRestore(target.previewBackupFromFile(archive), RestoreConflictChoice.USE_BACKUP)
            assertEquals(look, targetDb.journalBookDao().looks().single())
            assertEquals(entry, targetDb.readerDao().allJournalEntries().single())
        }
    }

    @Test
    fun detectsEditableNoteConflictAndRejectsTamperedOrTraversalArchives() = runBlocking {
        val sourceLib = File(rootDir, "c-src")
        val targetLib = File(rootDir, "c-dst")
        val sourceDao = sourceDb.readerDao()
        val targetDao = targetDb.readerDao()
        val bookId = "e".repeat(64)
        val noteId = UUID.randomUUID().toString()
        val book = dev.readonmob.reader.data.BookEntity(bookId, "Meta Book", null, wordCount = 50, importedAtMillis = 10)
        sourceDao.addBook(book)
        sourceDao.addNote(NoteEntity(noteId, bookId, 0, 5, "excerpt", "Backup body", 100, 100))

        targetDao.addBook(book)
        targetDao.addNote(NoteEntity(noteId, bookId, 0, 5, "excerpt", "Local body", 100, 110))

        val srcBackup = LocalBackupManager(context, sourceDb, context.getSharedPreferences("$testId-src", Context.MODE_PRIVATE), libraryDirectory = sourceLib)
        val dstBackup = LocalBackupManager(context, targetDb, context.getSharedPreferences("$testId-dst", Context.MODE_PRIVATE), libraryDirectory = targetLib)
        val archive = File(rootDir, "meta.zip")
        srcBackup.exportBackupToFile(archive, includeEpubs = false)

        val previewKeep = dstBackup.previewBackupFromFile(archive)
        assertEquals(1, previewKeep.conflicts.size)
        dstBackup.applyRestore(previewKeep, RestoreConflictChoice.KEEP_EXISTING)
        assertEquals("Local body", targetDao.note(noteId)?.body)

        val previewUse = dstBackup.previewBackupFromFile(archive)
        dstBackup.applyRestore(previewUse, RestoreConflictChoice.USE_BACKUP)
        assertEquals("Backup body", targetDao.note(noteId)?.body)

        // Path traversal archive is rejected without touching DB.
        val badZip = File(rootDir, "bad.zip")
        ZipOutputStream(badZip.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("../evil.txt"))
            zip.write("nope".toByteArray())
            zip.closeEntry()
        }
        val failure = runCatching { dstBackup.previewBackupFromFile(badZip) }.exceptionOrNull()
        assertTrue(failure is BackupFormatException)
    }

    @Test
    fun failedFileReplacementPreservesPriorFilesAndRecoversOnReopen() = runBlocking {
        val sourceLib = File(rootDir, "rec-src")
        val targetLib = File(rootDir, "rec-dst")
        val importer = EpubImporter(context, sourceDb.readerDao(), sourceLib)
        val epub = textEpub(
            rootDir,
            "recover-novel.epub",
            "Recover Novel",
            listOf("Opening" to "<h1>Opening</h1><p>${numberedSentence("harbor", 20)}</p>"),
        )
        importer.importBook(Uri.fromFile(epub)) {}
        val book = sourceDb.readerDao().observeBooks().first().single()

        val srcPrefs = context.getSharedPreferences("$testId-src", Context.MODE_PRIVATE)
        val dstPrefs = context.getSharedPreferences("$testId-dst", Context.MODE_PRIVATE)
        val archive = File(rootDir, "recover.zip")
        LocalBackupManager(context, sourceDb, srcPrefs, libraryDirectory = sourceLib)
            .exportBackupToFile(archive, includeEpubs = true)

        val priorDir = File(targetLib, "books/${book.id}").apply { mkdirs() }
        val priorMarker = File(priorDir, "cover.png").apply { writeText("existing-cover") }
        var failPublish = true
        val flakyOps = object : BackupFileOps by DefaultBackupFileOps {
            override fun moveDirectory(source: File, destination: File) {
                if (failPublish && destination == priorDir && source.parentFile?.name == "editions") {
                    throw java.io.IOException("Simulated file publish failure")
                }
                DefaultBackupFileOps.moveDirectory(source, destination)
            }
        }
        val failingTarget = LocalBackupManager(context, targetDb, dstPrefs, libraryDirectory = targetLib, fileOps = flakyOps)
        val preview = failingTarget.previewBackupFromFile(archive)
        assertEquals(1, preview.summary.epubsToInstallCount)
        assertEquals(0, preview.summary.missingEpubCount)
        val publishErr = runCatching { failingTarget.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull()
        assertTrue(publishErr is BackupPublishException)
        assertEquals("existing-cover", priorMarker.readText())
        assertTrue(LocalBackupManager.hasPendingRestoreWork(targetLib))

        failPublish = false
        val recovery = LocalBackupManager(context, targetDb, dstPrefs, libraryDirectory = targetLib)
            .recoverInterruptedRestores()
        assertEquals(1, recovery.completedTransactions)
        assertEquals(1, TextBookIndex(File(targetLib, "books/${book.id}/index")).chapters().size)
    }
}
