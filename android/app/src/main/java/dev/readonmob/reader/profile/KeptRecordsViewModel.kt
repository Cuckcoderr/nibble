package dev.readonmob.reader.profile

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.data.of
import dev.readonmob.reader.epub.CoverShapes
import dev.readonmob.reader.library.BookMark
import dev.readonmob.reader.library.BookPageModel
import dev.readonmob.reader.library.PaperTab
import dev.readonmob.reader.notes.HighlightExcerpts
import dev.readonmob.reader.notes.passageOf
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** The passage of the day with its words. [word] is where a tap opens the book. */
internal data class KeptPassage(val bookId: String, val word: Int, val text: String, val madeOn: Long, val color: HighlightMarker, val title: String)

/** [ratios] has the cover shapes of the first two rows, or of every book with [allRatios]. */
internal data class KeptPage(val passage: KeptPassage?, val books: List<FinishedBook>, val tabs: Map<String, List<PaperTab>>, val ratios: Map<String, Float>, val allRatios: Boolean = false)

internal data class FinishedMark(val mark: BookMark, val color: HighlightMarker, val category: String?)

internal data class FinishedPage(
    val book: FinishedBook,
    val reading: LastReading,
    val ratio: Float?,
    val tabs: List<PaperTab>,
    val marks: List<FinishedMark>,
    val words: List<SavedWord>,
    val journal: List<JournalEntryEntity>,
    val readingAgain: Boolean,
    val firstFinishedAtMillis: Long = book.lastFinishedAtMillis,
    val zone: java.time.ZoneId = java.time.ZoneOffset.UTC,
)

/** Reads what Kept and the page of a finished book show. It runs only while one of them is open, and the last results stay. */
internal class KeptRecordsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ReaderApplication
    private val dao = app.database.progressDao()
    private val readerDao = app.database.readerDao()
    private val shapes = CoverShapes(::coverFile)
    private val excerpts = HighlightExcerpts()

    /** The words of each mark that was shown, by its parts. The words of a part never change. */
    private val passages = ConcurrentHashMap<List<HighlightEntity>, String>()

    @Volatile var lastKept: KeptPage? = null
        private set

    @Volatile private var lastFinished: FinishedPage? = null

    fun coverFile(bookId: String): File = app.epubImporter.coverFile(bookId)

    /** The shapes for the whole shelf. Kept has them at once when the reader comes back to an open shelf. */
    suspend fun ratios(bookIds: List<String>): Map<String, Float> = shapes.of(bookIds).also { lastKept = lastKept?.copy(ratios = it, allRatios = true) }
    fun lastFinished(bookId: String): FinishedPage? = lastFinished?.takeIf { it.book.bookId == bookId }

    suspend fun kept(progress: Progress): KeptPage = withContext(Dispatchers.IO) {
        val books = KeptFacts.finishedBooks(progress.finishes)
        val highlights = app.database.highlightDao().observeAll().first().groupBy { it.bookId }
        val notes = readerDao.observeAllNotes().first().groupBy { it.bookId }
        val marks = (highlights.keys + notes.keys).flatMap { book -> BookPageModel.marks(notes[book].orEmpty(), highlights[book].orEmpty()).map { book to it } }
        val all = lastKept?.allRatios == true
        val page = KeptPage(
            passage = passage(marks, books, progress),
            books = books,
            tabs = books.associate { it.bookId to BookPageModel.tabs(highlights[it.bookId].orEmpty(), it.words) },
            ratios = shapes.of((if (all) books else books.take(FinishedBookFacts.AT_FIRST)).map { it.bookId }),
            allRatios = all,
        )
        page.also { lastKept = it }
    }

    private suspend fun passage(marks: List<Pair<String, BookMark>>, finished: List<FinishedBook>, progress: Progress): KeptPassage? {
        val withText = marks.mapTo(HashSet()) { it.first }.filterTo(HashSet()) { app.epubImporter.indexDirectory(it).isDirectory }
        val byId = marks.filter { (book, mark) -> !mark.note?.excerpt.isNullOrBlank() || (mark.highlight != null && book in withText) }.associateBy { it.second.id }
        val places = dao.openReadings().associate { it.bookId to it.place }
        val done = finished.mapTo(HashSet()) { it.bookId }
        val choice = KeptFacts.passage(
            marks = byId.values.map { (book, mark) -> KeptMark(mark.id, book, mark.startWord, Instant.ofEpochMilli(mark.madeAt).atZone(progress.zone).toLocalDate().toEpochDay()) },
            places = byId.values.map { it.first }.filter { it !in done }.associateWith { places[it] },
            today = progress.today,
        ) ?: return null
        val mark = byId.getValue(choice.id).second
        val text = words(mark).ifBlank { return null }
        val title = dao.bookNames().firstOrNull { it.bookId == choice.bookId }?.title ?: return null
        return KeptPassage(choice.bookId, choice.startWord, text, choice.madeOn, mark.color(app.bookCategoryStore.forBook(choice.bookId)), title)
    }

    /** Null when the book has no finished reading. */
    suspend fun finished(bookId: String, progress: Progress, vocabulary: List<VocabularyEntity>): FinishedPage? = withContext(Dispatchers.IO) {
        val book = KeptFacts.finishedBooks(progress.finishes).firstOrNull { it.bookId == bookId } ?: return@withContext null
        val reading = FinishedBookFacts.lastReading(progress.finishes, bookId, progress.zone) ?: return@withContext null
        val highlights = readerDao.observeHighlights(bookId).first()
        val categories = app.bookCategoryStore.forBook(bookId)
        val marks = BookPageModel.marks(readerDao.observeNotes(bookId).first(), highlights).map {
            FinishedMark(it, it.color(categories), categories.of(it.note, it.highlight)?.name)
        }
        // The slips on the first screen have their words at once.
        marks.take(FIRST_SLIPS).forEach { words(it.mark) }
        FinishedPage(
            book = book,
            reading = reading,
            ratio = shapes.of(listOf(bookId))[bookId],
            tabs = BookPageModel.tabs(highlights, book.words),
            marks = marks,
            words = FinishedBookFacts.words(vocabulary, bookId),
            journal = readerDao.observeJournalEntries(bookId).first(),
            readingAgain = readerDao.readingRuns(bookId).any { it.finishedAtMillis == null && it.resumeWord != null },
            firstFinishedAtMillis = progress.finishes.filter { it.run.bookId == bookId }.minOf { it.run.finishedAtMillis },
            zone = progress.zone,
        ).also { lastFinished = it }
    }

    /** Null until [words] has read them. */
    fun known(mark: BookMark): String? = mark.note?.excerpt?.takeIf { it.isNotBlank() } ?: if (mark.parts.isEmpty()) "" else passages[mark.parts]

    /** Empty when the mark has no passage or the book's text is gone. */
    suspend fun words(mark: BookMark): String {
        known(mark)?.let { return it }
        val text = passageOf(mark.parts) { excerpts.read(app.epubImporter.indexDirectory(it.bookId), it) }
        if (text.isNotEmpty()) passages[mark.parts] = text
        return text
    }

    private companion object {
        const val FIRST_SLIPS = 6
    }
}

private val BookMark.madeAt: Long get() = highlight?.createdAtMillis ?: note?.createdAtMillis ?: 0

private fun BookMark.color(categories: List<BookCategory>): HighlightMarker =
    categories.of(note, highlight)?.color ?: FinishedBookFacts.color(highlight?.markerId, note?.paperTone, highlight != null)
