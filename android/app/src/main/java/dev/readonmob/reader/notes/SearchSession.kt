package dev.readonmob.reader.notes

import dev.readonmob.reader.NotesFilterMode
import dev.readonmob.reader.NotesFilterState
import dev.readonmob.reader.searchedPart
import dev.readonmob.reader.text.PassageFinder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class SearchStage { IDLE, RUNNING, DONE, FAILED }

/** Everything found for [query] so far. */
internal data class SearchState(
    val query: String = "",
    val books: List<BookResults> = emptyList(),
    val journal: List<JournalResults> = emptyList(),
    val unreadable: List<String> = emptyList(),
    val stage: SearchStage = SearchStage.IDLE,
) {
    val isEmpty: Boolean get() = books.isEmpty() && journal.isEmpty()

    /**
     * The results that [filter] keeps. A book has its passages, its slips and the journal pages that came from it. Stars,
     * categories and quotes belong to slips, so with one of them only slips are left.
     */
    fun shown(filter: NotesFilterState): SearchState {
        val onlySlips = filter.mode != NotesFilterMode.ALL || filter.selectedCategoryId != null || filter.quotesOnly
        val bookId = filter.selectedBookId
        val kept = books.mapNotNull { found ->
            if (bookId != null && found.book.id != bookId) return@mapNotNull null
            val slips = found.slips.filter(filter::shows)
            val marks = if (filter.mode == NotesFilterMode.HIGHLIGHTS) found.marks.filter { filter.shows(it.item) } else emptyList()
            when {
                !onlySlips && (found.passages.isNotEmpty() || slips.isNotEmpty()) -> found.copy(slips = slips, marks = marks)
                onlySlips && (slips.isNotEmpty() || marks.isNotEmpty()) -> BookResults(found.book, emptyList(), slips, marks = marks)
                else -> null
            }
        }
        val pages = when {
            onlySlips -> emptyList()
            bookId == null -> journal
            else -> journal.mapNotNull { section -> section.pages.filter { it.entry.bookId == bookId }.ifEmpty { null }?.let { section.copy(pages = it) } }
        }
        return copy(books = kept, journal = pages)
    }

    operator fun plus(step: SearchStep): SearchState = when (step) {
        is SearchStep.InBook -> copy(books = books + step.results)
        is SearchStep.Unreadable -> copy(unreadable = unreadable + step.bookTitle)
        is SearchStep.InJournal -> copy(journal = step.sections)
    }
}

/** Runs one search at a time. A new query ends the search before it, so an old result never stands under a new word. */
internal class SearchSession(
    private val scope: CoroutineScope,
    private val source: SearchSource,
    private val onError: (Throwable) -> Unit = {},
) {
    private val mutableState = MutableStateFlow(SearchState())
    val state: StateFlow<SearchState> = mutableState.asStateFlow()

    /** Books that show all their passages. */
    var opened: Set<String> = emptySet()
        private set

    /** Whether the search also looks for highlights without a note. */
    var marks = false

    private var running: Job? = null
    /** The "More in this book" jobs since the last [stop]. */
    private val opening = mutableListOf<Job>()
    private var refreshing = false

    fun search(words: String, opened: Set<String> = emptySet()) {
        stop()
        val query = searchedPart(words).trim()
        this.opened = opened
        if (query.isEmpty()) {
            mutableState.value = SearchState()
            return
        }
        mutableState.value = SearchState(query, stage = SearchStage.RUNNING)
        running = safely({ mutableState.update { it.copy(stage = SearchStage.FAILED) } }) {
            source.search(query, opened, marks).collect { step -> mutableState.update { it + step } }
            mutableState.update { it.copy(stage = SearchStage.DONE) }
        }
    }

    /** Searches again after the reader changed something. The old results stay until the new ones are complete. */
    fun refresh() {
        val now = mutableState.value
        when (now.stage) {
            SearchStage.IDLE -> return
            SearchStage.FAILED -> return search(now.query, opened)
            SearchStage.RUNNING, SearchStage.DONE -> Unit
        }
        stop()
        refreshing = true
        running = safely({ search(now.query, opened) }) {
            var next = SearchState(now.query, stage = SearchStage.DONE)
            source.search(now.query, opened, marks).collect { next += it }
            refreshing = false
            mutableState.value = next
        }
    }

    /** More in this book. */
    fun showAll(bookId: String) {
        val query = mutableState.value.query
        opened = opened + bookId
        // A search that started before this tap would bring the short list back.
        if (refreshing) return refresh()
        val before = opening.lastOrNull()
        opening += safely({}) {
            before?.join()
            val all = source.allIn(query, bookId) ?: return@safely
            mutableState.update { now -> now.copy(books = now.books.map { if (it.book.id == bookId) all.copy(marks = it.marks) else it }) }
        }
    }

    private fun stop() {
        running?.cancel()
        // Each one, also those that the next one waits for.
        opening.forEach { it.cancel() }
        opening.clear()
        refreshing = false
    }

    private fun safely(failed: () -> Unit, block: suspend () -> Unit): Job = scope.launch {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            onError(error)
            failed()
        }
    }
}

/** The text from the part that holds [query], when that is further on than [letters]. So a cut text still shows the words. */
internal fun String.startingNear(query: String, letters: Int): String {
    val first = PassageFinder.parts(this, query).firstOrNull() ?: return this
    return if (first.firstHitEnd <= letters) this else "…" + substring(first.start)
}
