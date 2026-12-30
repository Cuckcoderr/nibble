package dev.readonmob.reader.notes

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.readonmob.reader.NotesFilterState
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.CategoryChange
import dev.readonmob.reader.data.DraftSaveRequest
import dev.readonmob.reader.data.DraftSaveResult
import dev.readonmob.reader.data.HighlightCommitResult
import dev.readonmob.reader.data.HighlightUndoResult
import dev.readonmob.reader.data.HighlightUndoToken
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.NoteSaveRequest
import dev.readonmob.reader.data.NoteSaveResult
import dev.readonmob.reader.data.UndoNoteDeleteResult
import dev.readonmob.reader.data.WritingDraftKind
import dev.readonmob.reader.launchSafe
import dev.readonmob.reader.text.SavedPlaceResolver
import dev.readonmob.reader.text.TextBookIndex
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/** The panel that stands over Notes or Search. */
internal sealed interface NotesPanel {
    /** [pending] is the choice that Show has not applied yet. [inSearch] is the filter of the results. */
    data class Filter(val pending: NotesFilterState, val inSearch: Boolean = false) : NotesPanel
    data class Slip(val item: SlipItem, val book: BookEntity, val showInNotes: Boolean = false, val confirmingDelete: Boolean = false) : NotesPanel
    data class Categories(val book: BookEntity, val filter: NotesFilterState) : NotesPanel
    /** One page of the Journal in Search. */
    data class Page(val result: SearchResult.Page) : NotesPanel
    data class UsualNames(val from: Categories) : NotesPanel
}

/** An action that TalkBack starts on a slip. The panel stays closed. */
internal enum class SlipAction { EDIT, PICTURE, JOURNAL }

internal class SlipRequest(val item: SlipItem, val book: BookEntity?, val action: SlipAction, val showInNotes: Boolean)

/** A change that the reader can take back. [undo] gives false when something changed since. */
internal class NotesNotice(val message: Int, val restoredKey: String?, val undo: (suspend () -> Boolean)?) {
    constructor(message: Int, undo: (suspend () -> Boolean)?) : this(message, null, undo)
}

/** The list in Notes, the open panel and every change made from them. It works only while Notes is on the screen. */
internal class NotesViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ReaderApplication
    private val dao = app.database.readerDao()
    val categories = app.bookCategoryStore
    val words = SlipWords(app.epubImporter::indexDirectory)

    /** Null until the first list is ready. The last list stays while another tab is open. */
    val list: StateFlow<NotesList?> = combine(
        dao.observeBooks(),
        dao.observeAllNotes(),
        app.annotationStore.observeAllHighlights(),
        categories.observeAll(),
        combine(dao.observeJournalEntries(), app.annotationStore.observeDrafts(WritingDraftKind.NOTE), ::Pair),
    ) { books, notes, highlights, all, (pages, drafts) ->
        NotesListModel.build(books, notes, highlights, all, pages.mapNotNull { it.noteId }.groupingBy { it }.eachCount(), drafts)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    var panel by mutableStateOf<NotesPanel?>(null)

    /** True while the note panel stands over the list. */
    var writing by mutableStateOf(false)

    /** Something stands over the screen, so TalkBack must not read what is under it. */
    val covered: Boolean get() = panel != null || writing
    var notice by mutableStateOf<NotesNotice?>(null)
        private set
    var restoredSlip by mutableStateOf<String?>(null)
        private set
    var asked by mutableStateOf<SlipRequest?>(null)

    /** The note from Search that the list has already moved to, with the token of that visit. */
    var lastFocus: Pair<String, Int>? = null

    fun shows(noteId: String, filter: NotesFilterState): Boolean = list.value?.find("note:$noteId")?.let(filter::shows) == true

    fun openSlip(item: SlipItem, book: BookEntity, showInNotes: Boolean = false) {
        panel = NotesPanel.Slip(item, book, showInNotes)
    }

    fun move(item: SlipItem, to: BookCategory) = change("Could not move to a category") {
        categories.move(item.bookId, item.note?.id, item.parts.map { it.id }, to.id)
    }

    fun toggleStar(item: SlipItem) = change("Could not change a star") {
        val note = item.note
        if (note != null) dao.toggleNoteStar(note.id, System.currentTimeMillis()) else noteFor(item, starred = true)
    }

    fun toggleQuote(item: SlipItem) = change("Could not change a quote mark") {
        val note = item.note
        if (note != null) app.database.bookCategoryDao().setNoteQuote(note.id, !note.isQuote, System.currentTimeMillis()) else noteFor(item, isQuote = true)
    }

    /** Gives [use] the passage of a slip for a journal entry. A highlight stays a highlight and gets no note. */
    fun withSource(item: SlipItem, use: (JournalSource) -> Unit) = change("Could not send to the journal") {
        val source = item.asSource(if (item.note == null) words.read(item) else "")
        if (source == null) notice = NotesNotice(R.string.notes_highlight_missing, null) else use(source)
    }

    /** The star and the quote sign belong to a note. This one has the passage and no words. */
    private suspend fun noteFor(item: SlipItem, starred: Boolean = false, isQuote: Boolean = false): NoteEntity? {
        val request = NoteSaveRequest(
            UUID.randomUUID().toString(), item.bookId, item.parts.first().startWord, item.parts.last().endWordExclusive,
            excerpt = words.read(item), body = "", categoryId = item.category?.id, starred = starred, isQuote = isQuote,
            linkedHighlightIds = item.parts.map { it.id }, nowMillis = System.currentTimeMillis(),
        )
        val saved = app.annotationStore.saveNote(request) as? NoteSaveResult.Saved
        if (saved == null) notice = NotesNotice(R.string.notes_highlight_missing, null)
        return saved?.note
    }

    /** Deletes a note, a highlight or a draft. A highlight goes with the note that holds its star. */
    fun delete(item: SlipItem) = change("Could not delete") {
        val note = item.note
        val draft = item.draft
        if (draft != null && item.isOnlyDraft) {
            app.annotationStore.discardDraft(draft.id)
            notice = NotesNotice(R.string.diary_draft_deleted, item.key) {
                val again = DraftSaveRequest(draft.id, draft.kind, draft.targetId, draft.payload, draft.updatedAtMillis, draft.baseRevisionMillis)
                app.annotationStore.saveDraft(again) is DraftSaveResult.Saved
            }
            return@change
        }
        val withoutNote = if (note == null) null else app.annotationStore.deleteNoteWithUndo(note.id) ?: return@change
        val removed = if (!item.isHighlight) emptyList() else {
            item.parts.mapNotNull { (app.highlightMutationStore.removeHighlight(it.id) as? HighlightCommitResult.Applied)?.undoToken }
        }
        if (withoutNote == null && removed.isEmpty()) return@change
        notice = NotesNotice(if (item.isHighlight) R.string.slip_highlight_removed else R.string.notes_deleted_message, item.key) {
            (removed.isEmpty() || putBack(removed)) &&
                (withoutNote == null || app.annotationStore.undoDeleteNote(withoutNote) == UndoNoteDeleteResult.Restored)
        }
    }

    private suspend fun putBack(removed: List<HighlightUndoToken>): Boolean {
        val all = removed.first().copy(previousHighlights = removed.flatMap { it.previousHighlights })
        return app.highlightMutationStore.undoHighlightMutation(all) == HighlightUndoResult.Restored
    }

    fun undo() {
        val shown = notice ?: return
        val undo = shown.undo ?: return
        notice = null
        change("Could not undo") {
            if (undo()) restoredSlip = shown.restoredKey
            else notice = NotesNotice(R.string.slip_undo_failed, null)
        }
    }

    fun clearRestoredSlip() {
        restoredSlip = null
    }

    fun dismissNotice() {
        notice = null
    }

    suspend fun addCategory(bookId: String, name: String): CategoryChange = keep { categories.add(bookId, name) }

    suspend fun renameCategory(bookId: String, id: String, name: String): CategoryChange = keep { categories.rename(bookId, id, name) }

    suspend fun renameUsual(id: String, name: String): CategoryChange = keep { categories.renameUsual(id, name) }

    /** Finishes the change also when the panel that asked for it closes first. */
    private suspend fun keep(change: suspend () -> CategoryChange): CategoryChange = viewModelScope.async { change() }.await()

    fun deleteCategory(bookId: String, id: String, moveTo: String?) = change("Could not delete a category") {
        val deleted = categories.delete(bookId, id, moveTo) ?: return@change
        notice = NotesNotice(R.string.category_deleted) { categories.undoDelete(deleted) }
    }

    /** Names the reader used before in any book. */
    suspend fun namesUsedBefore(): List<String> = categories.namesUsedBefore()

    suspend fun chapterLabel(item: SlipItem): String? = withContext(Dispatchers.IO) {
        val directory = app.epubImporter.indexDirectory(item.bookId)
        runCatching {
            val chapter = SavedPlaceResolver.chapterForWord(TextBookIndex(directory).chapters(), item.startWord)
            chapter?.title?.takeIf { it.isNotBlank() }
                ?: chapter?.let { app.getString(R.string.reader_chapter_number, it.index + 1) }
        }.getOrNull()
    }

    private fun change(problem: String, block: suspend () -> Unit) {
        launchSafe(problem) { block() }
    }
}
