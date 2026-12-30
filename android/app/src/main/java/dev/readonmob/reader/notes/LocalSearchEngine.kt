package dev.readonmob.reader.notes

import dev.readonmob.reader.data.BookCategories
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.text.FoundPassage
import dev.readonmob.reader.text.TextBookIndex
import dev.readonmob.reader.text.containsSearchQuery
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** What one book has. [more] says that More in this book would add passages. [marks] are only looked for when the filter wants them. */
internal data class BookResults(
    val book: BookEntity,
    val passages: List<FoundPassage>,
    val slips: List<SlipItem>,
    val more: Boolean = false,
    val marks: List<FoundMark> = emptyList(),
)

/** A highlight without a note, and the sentence of it that holds the words. */
internal data class FoundMark(val item: SlipItem, val text: String)

/** [text] is the part of the page that holds the words. [fromBook] says that it is the book's text and not the reader's. */
internal data class JournalPage(val entry: JournalEntryEntity, val text: String, val fromBook: Boolean = false)

internal data class JournalResults(val section: JournalSectionEntity, val pages: List<JournalPage>)

/** One thing that a search in work has found. Books come in the order of the library, and the Journal comes last. */
internal sealed interface SearchStep {
    data class InBook(val results: BookResults) : SearchStep
    data class Unreadable(val bookTitle: String) : SearchStep
    data class InJournal(val sections: List<JournalResults>) : SearchStep
}

/** Where a search looks. */
internal interface SearchSource {
    /** [opened] are the books that show every passage. [marks] also looks for highlights without a note. */
    fun search(query: String, opened: Set<String>, marks: Boolean): Flow<SearchStep>

    /** Every result in one book. Null when the book is gone. */
    suspend fun allIn(query: String, bookId: String): BookResults?
}

/** Searches the books, notes and Journal on this phone. It reads a few books at once and reports each one as soon as it can. */
internal class LocalSearchEngine(
    private val dao: ReaderDao,
    private val highlights: suspend () -> List<HighlightEntity>,
    private val categories: suspend () -> BookCategories,
    private val indexDirectory: (String) -> File,
) : SearchSource {

    override fun search(query: String, opened: Set<String>, marks: Boolean): Flow<SearchStep> = flow {
        val books = dao.observeBooks().first()
        val notes = dao.allNotes()
        val entries = dao.allJournalEntries()
        val slips = slips(books, notes.filter { it.holds(query) }, entries)
        val marked = if (marks) marked(books, notes) else emptyMap()
        coroutineScope {
            books.asFlow()
                .map { book -> async { read(book, query, slips[book.id].orEmpty(), all = book.id in opened, marked[book.id].orEmpty()) } }
                .buffer(AHEAD)
                .collect { reading ->
                    val read = reading.await()
                    if (read.results.passages.isNotEmpty() || read.results.slips.isNotEmpty() || read.results.marks.isNotEmpty()) emit(SearchStep.InBook(read.results))
                    if (!read.whole) emit(SearchStep.Unreadable(read.results.book.title))
                }
        }
        val pages = journal(query, notes, entries)
        if (pages.isNotEmpty()) emit(SearchStep.InJournal(pages))
    }.flowOn(Dispatchers.IO)

    override suspend fun allIn(query: String, bookId: String): BookResults? = withContext(Dispatchers.IO) {
        val book = dao.book(bookId) ?: return@withContext null
        val slips = slips(listOf(book), dao.allNotes().filter { it.bookId == bookId && it.holds(query) }, dao.allJournalEntries())
        read(book, query, slips[bookId].orEmpty(), all = true).results
    }

    /** [whole] is false when the book's text could not be read. Its notes are still found. */
    private class Read(val results: BookResults, val whole: Boolean)

    private suspend fun read(book: BookEntity, query: String, slips: List<SlipItem>, all: Boolean, marked: List<SlipItem> = emptyList()): Read {
        val context = currentCoroutineContext()
        // A slip that shows its passage already says these words.
        val said = slips.mapNotNull { it.note }.filter { !it.body.containsSearchQuery(query) }.map { it.startWord until it.endWordExclusive }
        return try {
            val index = TextBookIndex(indexDirectory(book.id))
            val passages = index.passages(
                query = query,
                limit = if (all) Int.MAX_VALUE else SHOWN + 1,
                leaveOut = { word -> said.any { word in it } },
                checkActive = { context.ensureActive() },
            )
            val marks = if (marked.isEmpty()) emptyList() else marks(index, query, marked) { context.ensureActive() }
            Read(BookResults(book, if (all) passages else passages.take(SHOWN), slips, more = !all && passages.size > SHOWN, marks), whole = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Read(BookResults(book, emptyList(), slips), whole = false)
        }
    }

    /** Of two highlights in one sentence, only the first that holds the words is found. */
    private fun marks(index: TextBookIndex, query: String, marked: List<SlipItem>, checkActive: () -> Unit): List<FoundMark> {
        fun at(word: Int) = marked.firstOrNull { slip -> slip.parts.any { word in it.startWord until it.endWordExclusive } }
        return index.passages(query, leaveOut = { at(it) == null }, checkActive = checkActive)
            .mapNotNull { found -> at(found.word)?.let { FoundMark(it, found.text) } }.distinctBy { it.item.key }
    }

    private suspend fun marked(books: List<BookEntity>, notes: List<NoteEntity>): Map<String, List<SlipItem>> =
        NotesListModel.build(books, notes, highlights(), categories()).books.associate { group -> group.book.id to group.slips.filter { it.note == null } }

    private suspend fun slips(books: List<BookEntity>, notes: List<NoteEntity>, entries: List<JournalEntryEntity>): Map<String, List<SlipItem>> {
        if (notes.isEmpty()) return emptyMap()
        val withNotes = notes.mapTo(HashSet()) { it.bookId }
        // A slip asks before it is deleted when its note is on a journal page.
        val journalPages = entries.mapNotNull { it.noteId }.groupingBy { it }.eachCount()
        return NotesListModel.build(books, notes, highlights().filter { it.bookId in withNotes }, categories(), journalPages)
            .books.associate { group -> group.book.id to group.slips.filter { it.note != null } }
    }

    private suspend fun journal(query: String, notes: List<NoteEntity>, entries: List<JournalEntryEntity>): List<JournalResults> {
        val noteText = notes.associate { it.id to it.body }
        val pages = entries.mapNotNull { entry ->
            val own = entry.reflection.takeIf { it.containsSearchQuery(query) } ?: noteText[entry.noteId]?.takeIf { it.containsSearchQuery(query) }
            val quoted = entry.excerpt?.takeIf { it.containsSearchQuery(query) }
            (own ?: quoted)?.let { JournalPage(entry, it.startingNear(query, JOURNAL_LETTERS), fromBook = own == null) }
        }.groupBy { it.entry.sectionId }
        return dao.journalSections().mapNotNull { section -> pages[section.id]?.let { JournalResults(section, it) } }
    }

    private fun NoteEntity.holds(query: String) = body.containsSearchQuery(query) || excerpt?.containsSearchQuery(query) == true

    private companion object {
        /** Passages of a book before More in this book. */
        const val SHOWN = 3

        /** With this many waiting, three books are read at once. */
        const val AHEAD = 1

        const val JOURNAL_LETTERS = 90
    }
}
