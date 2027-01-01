package dev.readonmob.reader.notes

import android.app.Application
import androidx.core.content.edit
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.foundation.text.input.TextFieldState
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.data.JournalPlace
import dev.readonmob.reader.data.placeJournals
import dev.readonmob.reader.data.*
import dev.readonmob.reader.data.WritingDraftPayload.JournalDraft
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class JournalLocation(
    val section: String? = null,
    val entry: String? = null,
    val scroll: Int = 0,
    val open: Boolean = false,
)

/** What went wrong behind a page that has closed: the book is not as it was, or a change could not be stored. */
internal enum class JournalProblem { BOOK_CHANGED, NOT_SAVED }

internal enum class WritingStatus { READY, SAVING, SAVED, FAILED, CONFLICT }

internal class JournalEditor(val record: WritingDraftRecord) {
    val original = record.payload as JournalDraft
    private val range = journalSelection(original.reflection, original.selectionStart, original.selectionEnd)
    val value = TextFieldState(original.reflection, TextRange(range.first, range.second))
    var section by mutableStateOf(original.sectionId)
    var noteId by mutableStateOf(original.noteId)
    var bookId by mutableStateOf(original.bookId)
    var startWord by mutableStateOf(original.startWord)
    var excerpt by mutableStateOf(original.excerpt)
    var status by mutableStateOf(if (record.updatedAtMillis > 0) WritingStatus.SAVED else WritingStatus.READY)
    var busy by mutableStateOf(false)
    /** The last thing that failed was Save, so Retry must save the entry and not only the draft. */
    var saveFailed = false
    var revision: Long? = record.updatedAtMillis.takeIf { it > 0 }
    var savedPayload: JournalDraft? = original.takeIf { revision != null }
    val dirty get() = revision != null || value.text.toString() != original.reflection || section != original.sectionId ||
        noteId != original.noteId || bookId != original.bookId || startWord != original.startWord || excerpt != original.excerpt
    val canCommit get() = value.text.isNotBlank() || noteId != null || !excerpt.isNullOrBlank()

    fun snapshot() = record.copy(
        updatedAtMillis = maxOf(System.currentTimeMillis(), (revision ?: 0) + 1),
        payload = original.copy(
            reflection = value.text.toString(), sectionId = section,
            noteId = noteId, bookId = bookId, startWord = startWord, excerpt = excerpt,
            selectionStart = value.selection.start, selectionEnd = value.selection.end,
        ),
    )
}

internal class JournalViewModel @JvmOverloads constructor(
    application: Application,
    private val saved: SavedStateHandle = SavedStateHandle(),
) : AndroidViewModel(application) {
    private val app = application as ReaderApplication
    private val prefs = app.readerPreferences
    private val store = JournalStore(app.database)
    private val draftsStore = app.annotationStore
    private val writes = Mutex()
    private val dressings = Mutex()
    /** Outlives the screen. Android can close it right after the last letter, and those words must still be stored. */
    private val saving = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pending: Job? = null

    val drafts = draftsStore.observeDrafts(WritingDraftKind.JOURNAL_ENTRY)
        .flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    var editor by mutableStateOf<JournalEditor?>(null)
        private set
    var location by mutableStateOf(
        JournalLocation(prefs.getString("journalSection", null), prefs.getString("journalEntry", null),
            prefs.getInt("journalScroll", 0)),
    )
        private set
    var problem by mutableStateOf<JournalProblem?>(null)
    private var books = emptyList<JournalBook>()
    var bookLooks by mutableStateOf<Map<String, JournalLook>>(emptyMap())
        private set
    var dressing by mutableStateOf(saved.get<ArrayList<String>>(NEW_BOOK)?.let(JournalDressing::from))
        private set
    var coverLoaded by mutableStateOf(false)
        private set

    init {
        viewModelScope.launch {
            app.database.observeJournalBooks().collect {
                show(it)
                coverLoaded = true
            }
        }
    }

    private fun show(all: List<JournalBook>) {
        books = all
        bookLooks = all.associate { it.section.id to it.look }
    }

    /** Opens the wheel for the cover of one journal book. */
    fun dressCover(sectionId: String) = dress {
        books.find { it.section.id == sectionId }?.let { JournalDressing(sectionId, it.look, it.section.title) }
    }

    /** Opens the wheel for a book that does not exist yet. Done makes it and opens its page, with the first entry above it for [thenWrite]. */
    fun newBook(name: String, thenWrite: Boolean) =
        dress { JournalDressing("", JournalLooks.start("", books.map { it.look }), name, thenWrite).also { saved[NEW_BOOK] = it.keep() } }

    /** Waits for the changes of the page that closed last, so the next one starts from them. */
    private fun dress(open: () -> JournalDressing?) {
        saving.launch { dressings.withLock { if (dressing == null && coverLoaded) dressing = open() } }
    }

    /** Stores the page as it is now, after everything the reader changed before. A failed change is tried again with it. */
    fun storeDressing() {
        val session = dressing ?: return
        if (session.unmade) {
            saved[NEW_BOOK] = session.keep()
            return
        }
        val look = session.look
        val name = session.name
        saving.launch {
            dressings.withLock {
                try {
                    session.store(app.database, look, name)
                    session.failed = false
                    show(app.database.observeJournalBooks().first())
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    session.failed = true
                    if (dressing !== session) problem = if (error is JournalBookGone) JournalProblem.BOOK_CHANGED else JournalProblem.NOT_SAVED
                }
            }
        }
    }

    fun leaveDressing() {
        storeDressing()
        dressing = null
        saved[NEW_BOOK] = null
    }

    /** Done makes a new book. For every other book it only closes the page. */
    fun finishDressing() {
        val session = dressing ?: return
        if (session.unmade) makeBook(session) else leaveDressing()
    }

    private fun makeBook(session: JournalDressing) {
        saving.launch {
            dressings.withLock {
                // A second tap on Done, or the cross, came first.
                if (dressing !== session || !session.unmade) return@withLock
                try {
                    session.make(app.database)
                    saved[NEW_BOOK] = null
                    show(app.database.observeJournalBooks().first())
                    navigate(JournalLocation(session.sectionId, open = true))
                    // The cross came while the book was made, so the reader does not want to write now.
                    if (dressing !== session) return@withLock
                    dressing = null
                    if (session.thenWrite) start(session.sectionId)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    session.failed = true
                }
            }
        }
    }

    fun attach(source: JournalSource) {
        val session = editor ?: return
        if (session.busy || session.status == WritingStatus.CONFLICT) return
        session.noteId = source.noteId
        session.bookId = source.bookId
        session.startWord = source.startWord
        session.excerpt = source.excerpt
        change(session.section)
    }

    fun removeAttachedPassage() {
        val session = editor ?: return
        if (session.busy || session.status == WritingStatus.CONFLICT) return
        session.noteId = null
        session.bookId = null
        session.startWord = null
        session.excerpt = null
        change(session.section)
    }

    var lastFocus: Pair<String, Int>? = null
    /** The entry from Search that the reader deleted. It is gone, but not missing. */
    var deletedFocus: Pair<String, Int>? = null
    private val listPlaces = mutableMapOf<String, LazyListState>()

    /** Where the entry list of each journal book stands, so Back from an entry finds it there. */
    fun listPlace(sectionId: String) = listPlaces.getOrPut(sectionId) { LazyListState() }

    var savedEntryId by mutableStateOf<String?>(null)
    /** The entry that was just written, until its journal's page has shown it. */
    var newEntry by mutableStateOf<String?>(null)
    var restoredDraftId by mutableStateOf<String?>(null)

    fun navigate(next: JournalLocation) {
        if (location == next) return
        location = next
        prefs.edit {
            putString("journalSection", next.section)
            putString("journalEntry", next.entry)
            putInt("journalScroll", next.scroll)
        }
    }

    /** What the reader just deleted, with the way back. */
    var notice by mutableStateOf<NotesNotice?>(null)
        private set

    fun dismissNotice() {
        notice = null
    }

    fun undo() {
        val undo = notice?.undo ?: return
        notice = null
        change { if (!undo()) notice = NotesNotice(R.string.slip_undo_failed, null) }
    }

    fun deleteEntry(id: String) = change {
        val deletedOpenEntry = location.entry == id
        val entry = store.deleteEntry(id) ?: return@change
        val afterDeletion = location
        notice = NotesNotice(R.string.diary_entry_deleted) {
            store.restoreEntry(entry).also { restored ->
                if (restored && location.section == entry.sectionId) {
                    if (location.entry == null) newEntry = entry.id
                    else if (deletedOpenEntry && location == afterDeletion) navigate(location.copy(entry = entry.id, scroll = 0))
                }
            }
        }
    }

    fun deleteDraft(record: WritingDraftRecord) = change {
        draftsStore.discardDraft(record.id)
        notice = NotesNotice(R.string.diary_draft_deleted) {
            val again = DraftSaveRequest(record.id, record.kind, record.targetId, record.payload, record.updatedAtMillis, record.baseRevisionMillis)
            (draftsStore.saveDraft(again) is DraftSaveResult.Saved).also { saved ->
                if (saved) restoredDraftId = record.id
            }
        }
    }

    private fun change(action: suspend () -> Unit) {
        saving.launch {
            try {
                action()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                problem = JournalProblem.NOT_SAVED
            }
        }
    }

    /** Keeps where the reader put the journals on the shelf. */
    fun place(places: Map<String, JournalPlace>) = change { app.database.placeJournals(places) }

    /** Deletes the journal whose look is open, and goes back to the shelf. */
    fun deleteDressed(to: String?, count: Int) {
        val id = dressing?.sectionId ?: return
        dressing = null
        if (location.section == id) navigate(JournalLocation())
        removeSection(id, to, count)
    }

    fun removeSection(id: String, to: String?, count: Int) {
        viewModelScope.launch {
            try {
                store.removeSection(id, to, count)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                problem = JournalProblem.BOOK_CHANGED
            }
        }
    }

    /** A passage that waits until the reader has chosen its journal. */
    var sending by mutableStateOf<JournalSource?>(null)

    /** Writes about [source]. With more than one journal the reader chooses one first. */
    fun send(source: JournalSource) {
        if (books.size > 1) sending = source else start(books.firstOrNull()?.section?.id.orEmpty(), about = source)
    }

    fun start(section: String, entry: JournalEntryEntity? = null, about: JournalSource? = null) {
        if (editor != null) return
        val payload = JournalDraft(section, entry?.noteId ?: about?.noteId, entry?.bookId ?: about?.bookId,
            entry?.startWord ?: about?.startWord, entry?.excerpt ?: about?.excerpt, entry?.reflection.orEmpty())
        editor = JournalEditor(WritingDraftRecord(UUID.randomUUID().toString(), WritingDraftKind.JOURNAL_ENTRY,
            entry?.id, 0, entry?.updatedAtMillis, payload))
    }

    fun resume(record: WritingDraftRecord, sections: List<JournalSectionGroup>) {
        if (editor != null) return
        val session = JournalEditor(record)
        val group = sections.find { it.section.id == session.section }
        val revision = group?.entries?.find { it.entry.id == record.targetId }?.entry?.updatedAtMillis
        val missing = group == null && (session.section.isNotEmpty() || sections.isNotEmpty())
        if (needsJournalCopy(missing, record.baseRevisionMillis, revision)) session.status = WritingStatus.CONFLICT
        editor = session
    }

    fun saveCopy(section: String) {
        val old = editor ?: return
        editor = JournalEditor(old.snapshot().copy(targetId = null, baseRevisionMillis = null)).also {
            it.section = section
            it.revision = old.revision
        }
        commit()
    }

    fun closeRecovered() {
        val session = editor ?: return
        session.status = WritingStatus.READY
        flush(leave = true)
    }

    fun createDestination(title: String) {
        val session = editor ?: return
        if (session.busy || session.record.targetId != null) return
        session.busy = true
        serialize(session) {
            val destination = app.database.createJournalBook(title)
            session.busy = false
            change(destination.id)
        }
    }

    fun change(section: String) {
        val session = editor ?: return
        if (session.busy) return
        if (session.status == WritingStatus.CONFLICT) return
        session.saveFailed = false
        session.section = section
        pending?.cancel()
        if (!session.dirty && session.status == WritingStatus.READY) return
        session.status = WritingStatus.SAVING
        pending = viewModelScope.launch {
            delay(450)
            flush()
        }
    }

    fun flush(leave: Boolean = false) {
        val session = editor ?: return
        if (session.busy || session.status == WritingStatus.CONFLICT) return
        if (leave) session.busy = true
        serialize(session, terminal = leave) {
            val record = session.snapshot()
            val input = record.payload as JournalDraft
            if (session.savedPayload != input) {
                session.status = WritingStatus.SAVING
                val result = withContext(Dispatchers.IO) {
                    draftsStore.saveDraft(DraftSaveRequest(record.id, record.kind, record.targetId, input,
                        record.updatedAtMillis, record.baseRevisionMillis, session.revision))
                }
                check(result is DraftSaveResult.Saved)
                session.revision = result.draft.updatedAtMillis
                session.savedPayload = input
            }
            session.saveFailed = false
            if (session.snapshot().payload == input) session.status = WritingStatus.SAVED
            if (leave) editor = null
        }
    }

    fun discard() {
        val session = editor ?: return
        if (session.busy) return
        session.busy = true
        serialize(session) {
            draftsStore.discardDraft(session.record.id)
            editor = null
        }
    }

    fun commit() {
        val session = editor ?: return
        if (session.busy || !session.canCommit) return
        session.busy = true
        serialize(session) {
            // Stays set only when something below throws.
            session.saveFailed = true
            if (dropDeadLink(session)) {
                session.saveFailed = false
                return@serialize
            }
            val result = store.commit(session.snapshot(), app.getString(R.string.journal_title))
            session.saveFailed = false
            if (result == null) {
                session.status = WritingStatus.CONFLICT
            } else {
                // A new entry shows in its journal. A changed one stays open.
                val isNew = session.record.targetId == null
                if (isNew) newEntry = result.id
                navigate(JournalLocation(result.sectionId, result.id.takeUnless { isNew }, open = true))
                savedEntryId = result.id
                editor = null
            }
        }
    }

    /**
     * An entry that only links a note which is gone holds nothing and could never be saved. The link goes, with the draft
     * that keeps it. Call it inside [serialize].
     */
    private suspend fun dropDeadLink(session: JournalEditor): Boolean {
        val noteId = session.noteId ?: return false
        if (session.value.text.isNotBlank() || !session.excerpt.isNullOrBlank() || app.database.readerDao().note(noteId) != null) return false
        draftsStore.discardDraft(session.record.id)
        session.revision = null
        session.savedPayload = null
        session.noteId = null
        session.bookId = null
        session.startWord = null
        session.excerpt = null
        session.status = WritingStatus.READY
        return true
    }

    fun retry() {
        if (editor?.saveFailed == true) commit() else flush()
    }

    // Serialize idle saves, lifecycle flushes and terminal actions. An old job cannot recreate a committed draft.
    private fun serialize(session: JournalEditor, terminal: Boolean = true, action: suspend () -> Unit) {
        pending?.cancel()
        saving.launch {
            writes.withLock {
                if (editor !== session) return@withLock
                try {
                    action()
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    session.status = WritingStatus.FAILED
                } finally {
                    if (terminal) session.busy = false
                }
            }
        }
    }

    override fun onCleared() {
        if (editor?.dirty == true) flush()
        storeDressing()
    }

    private companion object {
        const val NEW_BOOK = "new_journal_book"
    }
}
