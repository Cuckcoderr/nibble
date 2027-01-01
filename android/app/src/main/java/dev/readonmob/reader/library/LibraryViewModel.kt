package dev.readonmob.reader.library

import android.app.Application
import android.content.SharedPreferences
import android.database.SQLException
import android.util.Log
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ShelfPlacement
import dev.readonmob.reader.data.ShelfPlacementDao
import dev.readonmob.reader.data.openedRun
import dev.readonmob.reader.epub.AddedFiles
import dev.readonmob.reader.epub.CoverShapes
import dev.readonmob.reader.launchSafe
import dev.readonmob.reader.text.CompletionEvaluation
import dev.readonmob.reader.text.CompletionFeedback
import dev.readonmob.reader.text.ReadingPace
import dev.readonmob.reader.text.SavedPlaceResolver
import dev.readonmob.reader.text.SavedPlaceSnippet
import dev.readonmob.reader.text.TextBookIndex
import dev.readonmob.reader.text.evaluateCompletionRequest
import dev.readonmob.reader.text.flushLostVisit
import dev.readonmob.reader.text.noteReadInThisProcess
import java.io.File
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
internal class LibraryViewModel private constructor(
    application: Application,
    private val savedState: SavedStateHandle,
    private val dao: ReaderDao,
    private val placements: ShelfPlacementDao,
    private val indexDirectoryFor: (String) -> File,
    private val wordLimitProvider: () -> Int,
    private val clock: () -> Long,
    private val preferences: SharedPreferences?,
    coverFileFor: (String) -> File,
    private val categoriesForBook: (String) -> Flow<List<BookCategory>>,
    private val noteRead: AtomicBoolean = noteReadInThisProcess,
) : AndroidViewModel(application) {
    constructor(application: Application, savedState: SavedStateHandle) : this(
        application = application,
        savedState = savedState,
        dao = (application as ReaderApplication).database.readerDao(),
        placements = application.database.shelfPlacementDao(),
        indexDirectoryFor = application.epubImporter::indexDirectory,
        wordLimitProvider = { application.readerPreferences.getInt("word_limit", 50).coerceIn(20, 100) },
        clock = System::currentTimeMillis,
        preferences = application.readerPreferences,
        coverFileFor = application.epubImporter::coverFile,
        categoriesForBook = application.bookCategoryStore::observe,
    )

    private val coverShapes = CoverShapes(coverFileFor)
    private val lastOpenedBookId = MutableStateFlow(preferences?.getString(KEY_LAST_OPENED_BOOK, null))
    private val selectedBookId = MutableStateFlow(savedState.get<String>(KEY_SELECTED_BOOK))
    private val completionFeedback = MutableStateFlow<Pair<String, CompletionFeedback>?>(null)
    // Intentionally not persisted across cold launch so personal excerpts start collapsed.
    private val mutableExpandedBookId = MutableStateFlow<String?>(null)
    val expandedBookId: StateFlow<String?> = mutableExpandedBookId.asStateFlow()

    val libraryState: StateFlow<LibraryUiState> = combine(
        dao.observeLibraryBooks(),
        dao.observeShelves(),
        dao.observeShelfBooks(),
        lastOpenedBookId,
        AddedFiles.count,
    ) { books, shelves, memberships, lastOpened, _ ->
        val ratios = coverShapes.of(books.map { it.book.id })
        buildLibraryState(books, shelves, memberships, lastOpened, ratios) as LibraryUiState
    }
        .flowOn(Dispatchers.Default)
        .catch { error ->
            Log.e("ReadOnMob", "Could not read the library", error)
            emit(LibraryUiState.Unavailable)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryUiState.Loading)

    /** Chapter and time left for the first book on the Reading tab. Null until they are read, or when the text is missing. */
    val chapterPlace: StateFlow<ChapterPlace?> = libraryState
        .map { state -> (state as? LibraryUiState.Ready)?.currentlyReading?.firstOrNull()?.let { it.book.id to (it.activeResumeWord ?: 0) } }
        .distinctUntilChanged()
        .combine(AddedFiles.count) { current, _ -> current }
        .mapLatest { current ->
            val (bookId, word) = current ?: return@mapLatest null
            val chapters = runCatching { TextBookIndex(indexDirectoryFor(bookId)).chapters() }.getOrDefault(emptyList())
            CurrentBook.chapterPlace(chapters, word, ReadingPace.saved(preferences))
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The reader opened this book, so it leads the Reading tab from now on. */
    fun bookOpened(bookId: String) {
        if (lastOpenedBookId.value == bookId) return
        lastOpenedBookId.value = bookId
        preferences?.edit { putString(KEY_LAST_OPENED_BOOK, bookId) }
    }

    val bookDetails: StateFlow<BookDetailsState?> = selectedBookId
        .flatMapLatest { bookId ->
            if (bookId == null) flowOf(null)
            else combine(
                dao.observeLibraryBooks(),
                combine(
                    dao.observeNotes(bookId), dao.observeHighlights(bookId), dao.observeVocabulary(bookId), dao.observeJournalEntries(bookId),
                    ::BookRecords,
                ),
                dao.observeShelves(),
                dao.observeShelfBooks(),
                combine(completionFeedback, AddedFiles.count, categoriesForBook(bookId)) { feedback, _, categories -> feedback to categories },
            ) { books, records, shelves, memberships, (feedback, categories) ->
                val item = books.firstOrNull { it.book.id == bookId } ?: return@combine null
                BookDetailsState(
                    item = item,
                    allShelves = shelves,
                    assignedShelfIds = memberships.filter { it.bookId == bookId }.mapTo(HashSet()) { it.shelfId },
                    completionFeedback = feedback?.takeIf { it.first == bookId }?.second,
                    records = records,
                    coverRatio = coverShapes.of(listOf(bookId))[bookId] ?: Hardcover.ORDINARY_RATIO,
                    categories = categories,
                )
            }
        }
        .flowOn(Dispatchers.Default)
        .catch { error ->
            Log.e("ReadOnMob", "Could not read book details", error)
            emit(null)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Chapter and time left for the book page. Null until they are read, or when the text is missing. */
    val bookPlace: StateFlow<BookPlace?> = bookDetails
        .map { details -> details?.item?.takeIf { !it.isFinished }?.let { it.book.id to (it.activeResumeWord ?: 0) } }
        .distinctUntilChanged()
        .combine(AddedFiles.count) { current, _ -> current }
        .mapLatest { current ->
            val (bookId, word) = current ?: return@mapLatest null
            val chapters = runCatching { TextBookIndex(indexDirectoryFor(bookId)).chapters() }.getOrDefault(emptyList())
            BookPageModel.place(chapters, word, ReadingPace.saved(preferences))
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The words at the saved place, for the book page's More. */
    suspend fun savedPlace(bookId: String, word: Int): SavedPlaceSnippet? =
        SavedPlaceResolver.resolveSavedPlace(bookId, indexDirectoryFor(bookId), word, wordLimitProvider())

    /** Null while the saved place is read, and when no row is open. */
    val expandedSnippet: StateFlow<ExpandedPlace?> = combine(
        mutableExpandedBookId,
        libraryState,
    ) { bookId, uiState ->
        val ready = uiState as? LibraryUiState.Ready ?: return@combine null
        val item = ready.currentlyReading.firstOrNull { it.book.id == bookId } ?: return@combine null
        val resumeWord = item.activeResumeWord ?: return@combine null
        item.book.id to resumeWord
    }
        .distinctUntilChanged()
        .flatMapLatest { request ->
            if (request == null) flowOf<ExpandedPlace?>(null)
            else flow<ExpandedPlace?> {
                emit(null)
                val (bookId, resumeWord) = request
                val resolved = SavedPlaceResolver.resolveSavedPlace(
                    bookId = bookId,
                    indexDirectory = indexDirectoryFor(bookId),
                    resumeWord = resumeWord,
                    wordLimit = wordLimitProvider(),
                )
                emit(ExpandedPlace(bookId, resolved))
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun toggleExpandedBook(bookId: String) {
        if (mutableExpandedBookId.value == bookId) {
            mutableExpandedBookId.value = null
            return
        }
        val ready = libraryState.value as? LibraryUiState.Ready
        if (ready != null) {
            val item = ready.currentlyReading.firstOrNull { it.book.id == bookId }
            if (item == null || !LibraryBrowseLayout.canExpandSavedPlace(item)) return
        }
        mutableExpandedBookId.value = bookId
    }

    fun collapseExpandedBook() {
        mutableExpandedBookId.value = null
    }

    fun openDetails(bookId: String) {
        completionFeedback.value = null
        collapseExpandedBook()
        savedState[KEY_SELECTED_BOOK] = bookId
        selectedBookId.value = bookId
    }

    fun closeDetails() {
        completionFeedback.value = null
        savedState.set<String>(KEY_SELECTED_BOOK, null) // Not remove(), see TextReaderViewModel.close().
        selectedBookId.value = null
    }

    fun createShelf(name: String) {
        name.trim().takeIf { it.isNotEmpty() }?.let {
            launchSafe("Could not create shelf") { dao.createShelf(it, createdAtMillis = clock()) }
        }
    }

    fun renameShelf(shelfId: String, name: String) {
        name.trim().takeIf { it.isNotEmpty() }?.let {
            launchSafe("Could not rename shelf") { dao.renameShelf(shelfId, it) }
        }
    }

    fun deleteShelf(shelfId: String) = launchSafe("Could not delete shelf") { dao.deleteShelf(shelfId) }

    fun moveShelf(shelfId: String, direction: Int) =
        launchSafe("Could not reorder shelf") { dao.moveShelf(shelfId, direction) }

    /** Moves a shelf in front of another, or to the end when [before] is null. */
    fun placeShelf(shelfId: String, before: String?) =
        launchSafe("Could not reorder shelf") { placements.moveShelf(shelfId, before) }

    /** The moves that the reader makes by hand on the shelves. */
    val mover = BookMover(dao, placements, clock) { problem, block -> launchSafe(problem, block) }

    fun setBookShelves(bookId: String, shelfIds: Set<String>) =
        launchSafe("Could not update book shelves") { dao.setBookShelves(bookId, shelfIds) }

    fun moveBookOnShelf(shelfId: String, bookId: String, direction: Int) =
        launchSafe("Could not reorder book on shelf") { dao.moveBookOnShelf(shelfId, bookId, direction) }

    fun requestCompletion(bookId: String) = launchSafe("Could not evaluate completion") {
        preferences?.let { flushLostVisit(dao, it, noteRead) }
        val book = dao.book(bookId) ?: return@launchSafe
        val runs = dao.readingRuns(bookId)
        val activeRun = runs.openedRun()?.takeIf { it.finishedAtMillis == null }
        val credited = activeRun?.let { dao.creditedWordCount(it.id) } ?: 0
        when (val evaluation = evaluateCompletionRequest(runs, credited, book.wordCount)) {
            CompletionEvaluation.AlreadyFinished -> Unit
            CompletionEvaluation.Premature -> completionFeedback.value = bookId to CompletionFeedback.NotYet
            is CompletionEvaluation.Eligible -> {
                dao.markRunFinished(evaluation.runId, finishedAtMillis = clock())
                completionFeedback.value = bookId to CompletionFeedback.Celebrated(
                    runNumber = evaluation.runNumber,
                    activeMillis = evaluation.activeMillis,
                )
            }
        }
    }

    fun dismissCompletionFeedback() {
        completionFeedback.value = null
    }

    /** The page to move a book comes back after Android ended the app, and then it still knows the move. */
    private val mutablePlacing = MutableStateFlow(
        Placing(savedState.get<ArrayList<String?>>(KEY_MOVED)?.let { (shelf, book, before, wasAt) -> ShelfPlacement(shelf!!, book!!, before, wasAt?.toInt()) }),
    )
    val placing: StateFlow<Placing> = mutablePlacing.asStateFlow()
    private var placingNow = false
    private var placingVisit = 0

    /**
     * Puts a finished book in front of another on one shelf, or at its end. A second tap while the first is saved does nothing.
     * Only the page for [moving] a book comes back after Android ended the app, so only its move is kept for that.
     */
    fun placeBook(bookId: String, target: PlaceTarget, moving: Boolean = false) {
        if (placingNow || mutablePlacing.value.placed?.bookId == bookId) return
        placingNow = true
        val visit = placingVisit
        launchSafe("Could not place the book") {
            var placed: ShelfPlacement? = null
            try {
                placed = placements.place(target.shelfId, bookId, target.before)
            } finally {
                // The reader can leave before the answer. The next visit then starts empty.
                if (visit == placingVisit) {
                    mutablePlacing.value = Placing(placed, missed = placed == null)
                    savedState[KEY_MOVED] = placed?.takeIf { moving }?.run { arrayListOf(shelfId, bookId, before, wasAt?.toString()) }
                }
                placingNow = false
            }
        }
    }

    fun undoPlacing() {
        if (placingNow) return
        val placed = mutablePlacing.value.placed ?: return
        placingNow = true
        launchSafe("Could not undo the placement") {
            try {
                placements.undo(placed)
                mutablePlacing.value = Placing()
                savedState[KEY_MOVED] = null
            } finally {
                placingNow = false
            }
        }
    }

    fun endPlacing() {
        placingVisit++
        mutablePlacing.value = Placing()
        savedState[KEY_MOVED] = null
    }

    /** How the last finished reading of a book went. Null when it cannot be read, and the page then shows only the book. */
    suspend fun finishFacts(bookId: String): FinishFacts? = withContext(Dispatchers.IO) {
        try {
            val runs = dao.allReadingRuns()
            val run = runs.newestOf(bookId) ?: return@withContext null
            val records = BookRecords(
                dao.notes(bookId), dao.observeHighlights(bookId).first(), dao.observeVocabulary(bookId).first(), dao.observeJournalEntries(bookId).first(),
            )
            val chapters = runCatching { TextBookIndex(indexDirectoryFor(bookId)).chapters() }.getOrDefault(emptyList())
            FinishFacts.of(bookId, runs, dao.creditedWordCount(run.id), records, chapters, ZoneId.systemDefault())
        } catch (error: SQLException) {
            Log.e("ReadOnMob", "Could not read how the book was read", error)
            null
        }
    }

    /** The colored tabs of a book that is not on its own page. */
    suspend fun paperTabs(bookId: String): List<PaperTab> {
        val words = dao.book(bookId)?.wordCount ?: return emptyList()
        return BookPageModel.tabs(dao.observeHighlights(bookId).first(), words)
    }

    internal companion object {
        private const val KEY_SELECTED_BOOK = "selected_book"
        private const val KEY_LAST_OPENED_BOOK = "last_opened_book"
        private const val KEY_MOVED = "moved_book"

        fun createForTest(
            application: Application,
            savedState: SavedStateHandle = SavedStateHandle(),
            dao: ReaderDao,
            placements: ShelfPlacementDao,
            indexDirectoryFor: (String) -> File = { File("/nonexistent") },
            wordLimitProvider: () -> Int = { 50 },
            clock: () -> Long = System::currentTimeMillis,
            preferences: SharedPreferences? = null,
            coverFileFor: (String) -> File = { File("/nonexistent") },
            categoriesForBook: (String) -> Flow<List<BookCategory>> = { flowOf(emptyList()) },
            noteRead: AtomicBoolean = noteReadInThisProcess,
        ): LibraryViewModel =
            LibraryViewModel(application, savedState, dao, placements, indexDirectoryFor, wordLimitProvider, clock, preferences, coverFileFor, categoriesForBook, noteRead)
    }
}
