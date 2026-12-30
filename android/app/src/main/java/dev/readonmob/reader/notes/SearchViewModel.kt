package dev.readonmob.reader.notes

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.readonmob.reader.JournalCoverFace
import dev.readonmob.reader.NotesFilterMode
import dev.readonmob.reader.NotesFilterState
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.data.BookCategories
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.observeJournalBooks
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val QUERY = "search_query"
private const val OPENED = "search_opened"
private const val FILTER = "search_filter"

/** The words in the search field and what they found. Both come back after Android closed the app. */
internal class SearchViewModel(
    application: Application,
    private val saved: SavedStateHandle,
    database: ReaderDatabase,
    source: SearchSource,
) : AndroidViewModel(application) {
    constructor(application: Application, saved: SavedStateHandle) : this(application, saved, (application as ReaderApplication).database, application.searchSource())

    private val session = SearchSession(viewModelScope, source) { Log.e("ReadOnMob", "Local search failed", it) }
    val query: StateFlow<String> = saved.getStateFlow(QUERY, "")
    val state: StateFlow<SearchState> = session.state

    /** What the reader wants to see of the results. It stays while the words change and goes with the last of them. */
    private val mutableFilter = MutableStateFlow(saved.get<ArrayList<String?>>(FILTER)?.let(::filterOf) ?: NotesFilterState())
    val filter: StateFlow<NotesFilterState> = mutableFilter.asStateFlow()

    /** The cover of each journal book by the ID of its section. Null until they are read. */
    val journalFaces: StateFlow<Map<String, JournalCoverFace>?> = database.observeJournalBooks()
        .map { books -> books.associate { (section, look) -> section.id to JournalBookAppearance.coverFace(look.cloth) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** True after the reader changed something that a result may show. */
    private val outdated = MutableStateFlow(false)

    init {
        session.marks = filter.value.mode == NotesFilterMode.HIGHLIGHTS
        session.search(query.value, saved.get<ArrayList<String>>(OPENED).orEmpty().toSet())
        val changes = database.invalidationTracker.createFlow(
            "books", "notes", "highlights", "book_categories", "usual_categories", "journal_sections", "journal_entries",
            emitInitialState = false,
        )
        viewModelScope.launch { changes.collect { outdated.value = true } }
    }

    fun type(words: String) {
        if (words == query.value) return
        saved[QUERY] = words
        if (words.trim() == state.value.query) return
        saved[OPENED] = ArrayList<String>()
        if (words.isBlank()) keep(NotesFilterState())
        session.search(words)
    }

    fun show(only: NotesFilterState) {
        val before = session.marks
        keep(only)
        if (session.marks != before) session.search(query.value, session.opened)
    }

    private fun keep(filter: NotesFilterState) {
        mutableFilter.value = filter
        session.marks = filter.mode == NotesFilterMode.HIGHLIGHTS
        saved[FILTER] = arrayListOf(filter.mode.name, filter.selectedBookId, filter.selectedCategoryId, filter.quotesOnly.toString())
    }

    fun retry() = session.search(query.value, session.opened)

    fun refresh() = session.refresh()

    fun showAll(bookId: String) {
        session.showAll(bookId)
        saved[OPENED] = ArrayList(session.opened)
    }

    /** Keeps the results up to date while they are on the screen. A search beside an open book would only take power. */
    suspend fun keepUpToDate() {
        outdated.filter { it }.collect {
            outdated.value = false
            session.refresh()
        }
    }
}

private fun filterOf(saved: List<String?>) =
    NotesFilterState(NotesFilterMode.entries.firstOrNull { it.name == saved[0] } ?: NotesFilterMode.ALL, saved[1], saved[2], saved[3].toBoolean())

private fun ReaderApplication.searchSource() = searchSource(database, epubImporter::indexDirectory, { bookCategoryStore.observeAll().first() })

internal fun searchSource(
    database: ReaderDatabase,
    indexDirectory: (String) -> File,
    categories: suspend () -> BookCategories,
    highlights: suspend () -> List<HighlightEntity> = database.highlightDao()::all,
): SearchSource = LocalSearchEngine(database.readerDao(), highlights, categories, indexDirectory)
