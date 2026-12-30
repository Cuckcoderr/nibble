package dev.readonmob.reader.backup

import android.content.Context
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.LibraryViewPreference
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.appearance.AppearancePreferences
import dev.readonmob.reader.appearance.AppearanceStyle
import dev.readonmob.reader.appearance.ReadingFont
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.NotePaperTone
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.numberedSentence
import dev.readonmob.reader.text.TextBookIndex
import dev.readonmob.reader.textEpub
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalBackupManagerTest : BackupTestFiles() {
    @Test
    fun exportsAndRestoresTwiceIdempotentlyWithEpubsAndDeduplicatedCredit() = runBlocking {
        val sourceLib = File(rootDir, "src-lib")
        val targetLib = File(rootDir, "dst-lib")
        val sourceDao = sourceDb.readerDao()
        val importer = EpubImporter(context, sourceDao, sourceLib)
        val epub = textEpub(
            rootDir,
            "backup-novel.epub",
            "Backup Novel",
            listOf("Opening" to "<h1>Opening</h1><p>${numberedSentence("river", 25)}</p>"),
        )
        importer.importBook(Uri.fromFile(epub)) {}
        val book = sourceDao.observeBooks().first().single()

        val runId = UUID.randomUUID().toString()
        sourceDao.addRun(ReadingRunEntity(runId, book.id, 100L, finishedAtMillis = 500L, resumeWord = 10, activeMillis = 12_000L))
        sourceDao.addWordCredit(runId, 0, 20)
        val shelf = sourceDao.createShelf("Favorites", createdAtMillis = 150L)
        sourceDao.setBookShelves(book.id, setOf(shelf.id))
        val cat = sourceDao.createNoteCategory("Themes", 0xFFB85D3B, 160L)
        val noteId = UUID.randomUUID().toString()
        sourceDao.addNote(
            NoteEntity(noteId, book.id, 2, 8, "river1", "Original writing", 200L, 200L, cat.id, starred = true, isQuote = true, paperTone = NotePaperTone.MINT.id),
        )
        val highlightId = UUID.randomUUID().toString()
        sourceDb.highlightDao().upsert(
            HighlightEntity(
                id = highlightId, originalMarkId = highlightId, bookId = book.id,
                startWord = 2, endWordExclusive = 8,
                startChapterIndex = 0, startBlockIndex = 1, startCharOffset = 0,
                endChapterIndex = 0, endBlockIndex = 1, endCharOffset = 18,
                markerId = HighlightMarker.SAGE.id, noteId = noteId, createdAtMillis = 205L, updatedAtMillis = 205L,
            ),
        )
        val section = sourceDao.createJournalSection("Reflections", 250L)
        sourceDao.addJournalEntry(section.id, "Deep thought", noteId, book.id, 2, "river1", 260L)
        sourceDao.addVocabulary(VocabularyEntity(UUID.randomUUID().toString(), "river", "en", "/ˈrɪvər/", "n. Stream.", book.id, 2, 300L))
        sourceDao.recordReadingActivity(20_000L, 12_000L, 20)

        val srcPrefs = context.getSharedPreferences("$testId-src", Context.MODE_PRIVATE)
        val expectedStyle = AppearanceStyle(theme = AppTheme.DARK, font = ReadingFont.LITERATA, fontSizeSp = 24)
        AppearancePreferences.write(srcPrefs, expectedStyle, synchronous = true)
        LibraryViewPreference.setGridView(srcPrefs, gridView = false)
        val dstPrefs = context.getSharedPreferences("$testId-dst", Context.MODE_PRIVATE)
        val sourceBackup = LocalBackupManager(context, sourceDb, srcPrefs, libraryDirectory = sourceLib)
        var restoredTheme: Boolean? = null
        val targetBackup = LocalBackupManager(context, targetDb, dstPrefs, { restoredTheme = it }, libraryDirectory = targetLib)

        val archive = File(rootDir, "backup.zip")
        val exported = sourceBackup.exportBackupToFile(archive, includeEpubs = true)
        assertEquals(1, exported.bookCount)
        assertEquals(1, exported.includedEpubCount)

        // Restore #1 into fresh target DB.
        val preview1 = targetBackup.previewBackupFromFile(archive)
        assertTrue(preview1.conflicts.isEmpty())
        assertTrue(preview1.summary.settingsChanges.isNotEmpty())
        val result1 = targetBackup.applyRestore(preview1, RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(1, result1.bookCount)
        assertEquals(1, result1.restoredEpubCount)
        assertEquals(true, restoredTheme)
        assertEquals(expectedStyle, AppearancePreferences.read(dstPrefs))
        assertEquals(false, LibraryViewPreference.isGridView(dstPrefs))

        // Verify restored EPUB was indexed and readable.
        val restoredIndex = TextBookIndex(File(targetLib, "books/${book.id}/index"))
        assertEquals(1, restoredIndex.chapters().size)

        // Restore #2 of exact same archive must be idempotent (identical totals, deduplicated credit).
        val preview2 = targetBackup.previewBackupFromFile(archive)
        val result2 = targetBackup.applyRestore(preview2, RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(0, result2.restoredEpubCount) // Already present locally.
        assertEquals(expectedStyle, AppearancePreferences.read(dstPrefs))
        assertEquals(false, LibraryViewPreference.isGridView(dstPrefs))

        val targetDao = targetDb.readerDao()
        assertEquals(1, targetDao.allBooks().size)
        assertEquals(1, targetDao.allReadingRuns().size)
        assertEquals(20, targetDao.creditedWordCount(runId))
        assertEquals(1, targetDao.allNotes().size)
        assertEquals(NotePaperTone.MINT.id, targetDao.note(noteId)?.paperTone)
        assertEquals(1, targetDb.highlightDao().all().size)
        assertEquals(noteId, targetDb.highlightDao().byId(highlightId)?.noteId)
        assertEquals(1, targetDao.shelves().size)
        assertEquals(1, targetDao.allJournalEntries().size)
        assertEquals(1, targetDao.allVocabulary().size)
        assertEquals(20, targetDao.allReadingActivityDays().single().creditedWords)
    }
}
