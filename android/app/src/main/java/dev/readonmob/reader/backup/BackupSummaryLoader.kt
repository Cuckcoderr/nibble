package dev.readonmob.reader.backup

import dev.readonmob.reader.data.ReaderDatabase
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Read-only summary of what a local backup on this phone would include. */
internal data class BackupLibraryStats(
    val books: Int,
    val notesAndHighlights: Int,
    val journalPages: Int,
    val savedWords: Int,
    val readingDays: Int,
    val epubBytes: Long,
)

/**
 * Loads current library counts and EPUB storage size on [Dispatchers.IO].
 * Performs strictly read-only queries and file length checks; writes nothing.
 */
internal object BackupSummaryLoader {
    suspend fun load(
        database: ReaderDatabase,
        editionsDirectory: File,
    ): BackupLibraryStats = withContext(Dispatchers.IO) {
        val dao = database.readerDao()
        val books = dao.allBooks()
        val notes = dao.allNotes()
        val highlights = database.highlightDao().all()
        val journalEntries = dao.allJournalEntries()
        val vocabulary = dao.allVocabulary()
        val readingDays = dao.allReadingActivityDays()
        val standaloneHighlights = highlights.count { it.noteId == null }
        val epubBytes = books.sumOf { book ->
            File(editionsDirectory, "${book.id}/book.epub").takeIf(File::isFile)?.length() ?: 0L
        }
        BackupLibraryStats(
            books = books.size,
            notesAndHighlights = notes.size + standaloneHighlights,
            journalPages = journalEntries.size,
            savedWords = vocabulary.size,
            readingDays = readingDays.size,
            epubBytes = epubBytes,
        )
    }
}
