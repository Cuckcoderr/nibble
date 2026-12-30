package dev.readonmob.reader.notes

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookCategories
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.BookmarkEntity
import dev.readonmob.reader.data.DeletedNoteUndo
import dev.readonmob.reader.data.DraftSaveResult
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.HighlightMutationPlan
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.data.NoteCategoryEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.NoteSaveRequest
import dev.readonmob.reader.data.NoteSaveResult
import dev.readonmob.reader.data.NoteWithMarkResult
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.WritingDraftKind
import dev.readonmob.reader.launchSafe
import dev.readonmob.reader.text.passageBookmark
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class NoteListItem(
    val note: NoteEntity,
    val bookTitle: String,
    val bookAuthor: String?,
    val category: NoteCategoryEntity?,
    val linkedHighlightIds: List<String> = emptyList(),
    val linkedJournalCount: Int = 0,
)

internal data class NotesUiState(
    val books: List<BookEntity> = emptyList(),
    val categories: List<NoteCategoryEntity> = emptyList(),
    val notes: List<NoteListItem> = emptyList(),
    val isLoaded: Boolean = true,
    val highlights: List<HighlightEntity> = emptyList(),
    val bookCategories: BookCategories = BookCategories(emptyMap(), emptyList()),
)

internal data class JournalEntryItem(
    val entry: JournalEntryEntity,
    val bookTitle: String?,
    val isOrphanedLink: Boolean,
    val bookAuthor: String? = null,
    val linkedNoteBody: String? = null,
    /** The color that the linked note has in Notes. */
    val marker: HighlightMarker = HighlightMarker.SKY,
)

internal data class JournalSectionGroup(val section: JournalSectionEntity, val entries: List<JournalEntryItem>)

internal data class JournalUiState(
    val sections: List<JournalSectionGroup> = emptyList(),
    val isLoaded: Boolean = true,
)

internal class AnnotationsViewModel private constructor(
    application: Application,
    private val dao: ReaderDao,
    private val annotationStore: AnnotationStore,
    private val clock: () -> Long,
    private val bookCategoriesFlow: Flow<BookCategories>,
) : AndroidViewModel(application) {
    constructor(application: Application) : this(
        application = application,
        dao = (application as ReaderApplication).database.readerDao(),
        annotationStore = application.annotationStore,
        clock = System::currentTimeMillis,
        bookCategoriesFlow = application.bookCategoryStore.observeAll(),
    )

    private val highlightsFlow = annotationStore.observeAllHighlights()

    val notesState: StateFlow<NotesUiState> = combine(
        dao.observeBooks(),
        dao.observeNoteCategories(),
        dao.observeAllNotes(),
        highlightsFlow,
        combine(dao.observeJournalEntries(), bookCategoriesFlow, ::Pair),
    ) { books, categories, notes, highlights, (journalEntries, bookCategories) ->
        val booksById = books.associateBy { it.id }
        val catsById = categories.associateBy { it.id }
        val highlightsByNote = highlights.filter { it.noteId != null }.groupBy { it.noteId!! }
        val journalCountByNote = journalEntries.filter { it.noteId != null }.groupingBy { it.noteId!! }.eachCount()
        NotesUiState(
            books = books,
            categories = categories,
            highlights = highlights,
            bookCategories = bookCategories,
            notes = notes.mapNotNull { n ->
                val book = booksById[n.bookId] ?: return@mapNotNull null
                NoteListItem(
                    note = n,
                    bookTitle = book.title,
                    bookAuthor = book.author,
                    category = n.categoryId?.let(catsById::get),
                    linkedHighlightIds = highlightsByNote[n.id].orEmpty().map { it.id },
                    linkedJournalCount = journalCountByNote[n.id] ?: 0,
                )
            },
            isLoaded = true,
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NotesUiState(isLoaded = false))

    val journalState: StateFlow<JournalUiState> = combine(
        dao.observeBooks(),
        dao.observeAllNotes(),
        dao.observeJournalSections(),
        dao.observeJournalEntries(),
        combine(highlightsFlow, bookCategoriesFlow, ::Pair),
    ) { books, notes, sections, entries, (highlights, categories) ->
        val booksById = books.associateBy { it.id }
        val linkedIds = entries.mapNotNullTo(HashSet()) { it.noteId }
        val linked = notes.filter { it.id in linkedIds }
        val notesById = linked.associateBy { it.id }
        val linkedBooks = linked.mapTo(HashSet()) { it.bookId }
        val colors = noteMarkerColors(linked, highlights.filter { it.bookId in linkedBooks }, categories) { NotesListModel.paperColor(it.paperTone) }
        val marks = if (entries.any { it.highlightStart != null }) highlights.byStart() else emptyMap()
        val bySection = entries.groupBy { it.sectionId }
        JournalUiState(
            sections.map { section ->
                JournalSectionGroup(
                    section,
                    bySection[section.id].orEmpty().map { e ->
                        val book = e.bookId?.let(booksById::get)
                        val linkedNote = e.noteId?.let(notesById::get)
                        JournalEntryItem(
                            entry = e,
                            bookTitle = book?.title,
                            isOrphanedLink = e.lostItsNote(marks),
                            bookAuthor = book?.author,
                            linkedNoteBody = linkedNote?.body?.takeIf { it.isNotBlank() },
                            marker = colors[e.noteId] ?: marks[e.highlightStart]?.colorInNotes(categories) ?: HighlightMarker.SKY,
                        )
                    },
                )
            },
            isLoaded = true,
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JournalUiState(isLoaded = false))

    private val bookmarkLock = Mutex()
    private var lastFlush: Job? = null
    private val mutablePendingUndoDelete = MutableStateFlow<DeletedNoteUndo?>(null)
    val pendingUndoDelete: StateFlow<DeletedNoteUndo?> = mutablePendingUndoDelete.asStateFlow()

    fun saveNote(
        bookId: String,
        startWord: Int,
        endWordExclusive: Int,
        excerpt: String?,
        body: String,
        categoryId: String?,
        starred: Boolean,
        isQuote: Boolean,
    ) {
        val cleanExcerpt = excerpt?.trim()?.takeIf { it.isNotEmpty() }
        val cleanBody = body.trim()
        if (cleanExcerpt == null && cleanBody.isEmpty()) return
        launchSafe("Could not save note") {
            val request = NoteSaveRequest(
                UUID.randomUUID().toString(), bookId, startWord, endWordExclusive,
                cleanExcerpt, cleanBody, categoryId, starred, isQuote, nowMillis = clock(),
            )
            check(annotationStore.saveNote(request) is NoteSaveResult.Saved) { "The note was refused." }
        }
    }

    fun toggleNoteStar(noteId: String) =
        launchSafe("Could not toggle star") { dao.toggleNoteStar(noteId, updatedAtMillis = clock()) }

    fun deleteNote(noteId: String) = launchSafe("Could not delete note") {
        val undo = annotationStore.deleteNoteWithUndo(noteId)
        if (undo != null) {
            mutablePendingUndoDelete.value = undo
        }
    }

    fun undoDeleteNote() {
        val undo = mutablePendingUndoDelete.value ?: return
        mutablePendingUndoDelete.value = null
        launchSafe("Could not restore deleted note") {
            annotationStore.undoDeleteNote(undo)
        }
    }

    suspend fun loadNoteEditorSession(request: ReaderNoteRequest): NoteEditorSessionState {
        // After a turn of the phone, the last change may still be on its way into the draft.
        lastFlush?.join()
        return withContext(Dispatchers.IO) {
            val drafts = annotationStore.observeDrafts(WritingDraftKind.NOTE).first()
            val liveMarks = if (request.standaloneDraftId == null) emptySet() else {
                highlightsOf(request.bookId).filter { it.noteId == null }.mapTo(HashSet()) { it.id }
            }
            val matchingDraft = findMatchingRecoverableNoteDraft(drafts, request, liveMarks)
            val existing = request.noteId?.let { dao.note(it) }
            if (existing != null) {
                val linkedHighlights = annotationStore.observeHighlightsForBook(existing.bookId)
                    .first()
                    .filter { it.noteId == existing.id }
                    .map { it.id }
                NoteEditorSessionState.fromExisting(
                    request = request,
                    existing = existing,
                    existingLinkedHighlightIds = linkedHighlights,
                    recoverableDraft = matchingDraft,
                )
            } else {
                NoteEditorSessionState.fromNew(
                    request = request,
                    recoverableDraft = matchingDraft,
                )
            }
        }
    }

    suspend fun saveNoteDraft(state: NoteEditorSessionState): DraftSaveResult =
        withContext(Dispatchers.IO) {
            runCatching {
                annotationStore.saveDraft(state.toDraftSaveRequest(draftIdProvider = { UUID.randomUUID().toString() }, nowMillis = clock()))
            }.getOrElse { err ->
                if (err is CancellationException) throw err
                Log.e("ReadOnMob", "Could not save note draft", err)
                DraftSaveResult.Invalid(err.message ?: "Could not save draft.")
            }
        }

    fun flushNoteDraftInBackground(state: NoteEditorSessionState) {
        if (!state.hasMeaningfulChanges) return
        val earlier = lastFlush
        lastFlush = viewModelScope.launch {
            try {
                // Android can close the screen right after it stops. The last words must still be stored.
                withContext(NonCancellable) {
                    earlier?.join()
                    val request = state.toDraftSaveRequest(draftIdProvider = { UUID.randomUUID().toString() }, nowMillis = clock())
                    val result = annotationStore.saveDraft(request)
                    // A flush comes after the editor's last frame, so its words win over a save that ended meanwhile.
                    if (result is DraftSaveResult.StaleDraft) {
                        annotationStore.saveDraft(request.copy(expectedDraftUpdatedAtMillis = result.currentUpdatedAtMillis))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.e("ReadOnMob", "Could not flush note draft", failure)
            }
        }
    }

    suspend fun discardNoteDraft(draftId: String) = withContext(Dispatchers.IO) {
        runCatching { annotationStore.discardDraft(draftId) }
            .onFailure {
                if (it is CancellationException) throw it
                Log.e("ReadOnMob", "Could not discard note draft", it)
            }
    }

    suspend fun commitNote(state: NoteEditorSessionState): NoteSaveResult =
        withContext(Dispatchers.IO) {
            val request = state.toNoteSaveRequest(
                fallbackNoteId = UUID.randomUUID().toString(),
                nowMillis = clock(),
            )
            runCatching { annotationStore.saveNote(request) }.getOrElse { err ->
                if (err is CancellationException) throw err
                Log.e("ReadOnMob", "Could not save note", err)
                NoteSaveResult.Invalid(err.message ?: "Could not save note.")
            }
        }

    /** Stores a new note and the mark on its words together, or neither. Null when the storage fails. */
    suspend fun commitNoteWithMark(state: NoteEditorSessionState, mark: HighlightMutationPlan, confirmed: Boolean): NoteWithMarkResult? =
        withContext(Dispatchers.IO) {
            val request = state.toNoteSaveRequest(fallbackNoteId = UUID.randomUUID().toString(), nowMillis = clock())
            runCatching { annotationStore.saveNoteWithMark(request, mark, confirmed) }
                .getOrElse { err ->
                    if (err is CancellationException) throw err
                    Log.e("ReadOnMob", "Could not save note and mark", err)
                    null
                }
        }

    suspend fun highlight(id: String): HighlightEntity? = withContext(Dispatchers.IO) { annotationStore.highlight(id) }

    suspend fun highlightsOf(bookId: String): List<HighlightEntity> =
        withContext(Dispatchers.IO) { annotationStore.observeHighlightsForBook(bookId).first() }

    suspend fun reloadNoteRevision(noteId: String): NoteEntity? = withContext(Dispatchers.IO) {
        dao.note(noteId)
    }

    fun toggleBookmark(bookId: String, startWord: Int, endWordExclusive: Int?, label: String?) = launchSafe("Could not toggle bookmark") {
        bookmarkLock.withLock {
            val existing = dao.bookmarks(bookId).passageBookmark(startWord, endWordExclusive)
            if (existing != null) dao.deleteBookmark(existing.id)
            else dao.addBookmark(BookmarkEntity(UUID.randomUUID().toString(), bookId, startWord, label?.trim()?.takeIf { it.isNotEmpty() }, clock()))
        }
    }

    fun deleteBookmark(bookmarkId: String) = launchSafe("Could not delete bookmark") {
        bookmarkLock.withLock { dao.deleteBookmark(bookmarkId) }
    }

    fun restoreBookmark(bookmark: BookmarkEntity) = launchSafe("Could not restore bookmark") {
        bookmarkLock.withLock {
            val book = dao.book(bookmark.bookId) ?: return@withLock
            if (bookmark.wordOffset !in 0 until book.wordCount) return@withLock
            if (dao.bookmarks(bookmark.bookId).none { it.id == bookmark.id }) {
                dao.insertBookmarkIgnore(bookmark)
            }
        }
    }

    fun renameJournalSection(sectionId: String, title: String) {
        title.trim().takeIf { it.isNotEmpty() }?.let {
            launchSafe("Could not rename journal section") { dao.renameJournalSection(sectionId, it) }
        }
    }

    fun deleteJournalSection(sectionId: String) =
        launchSafe("Could not delete journal section") { dao.deleteJournalSection(sectionId) }

    fun moveJournalSection(sectionId: String, direction: Int) =
        launchSafe("Could not reorder journal section") { dao.moveJournalSection(sectionId, direction) }

    internal companion object {
        fun createForTest(
            application: Application,
            dao: ReaderDao,
            annotationStore: AnnotationStore,
            clock: () -> Long = System::currentTimeMillis,
            bookCategoriesFlow: Flow<BookCategories> = flowOf(BookCategories(emptyMap(), emptyList())),
        ): AnnotationsViewModel = AnnotationsViewModel(
            application = application,
            dao = dao,
            annotationStore = annotationStore,
            clock = clock,
            bookCategoriesFlow = bookCategoriesFlow,
        )
    }
}
