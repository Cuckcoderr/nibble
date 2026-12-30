package dev.readonmob.reader.notes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.readonmob.reader.FullScreenDialog
import dev.readonmob.reader.OnChange
import dev.readonmob.reader.R
import dev.readonmob.reader.data.BookCategories
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.of
import dev.readonmob.reader.rememberReaderHaptics

@Composable
internal fun JournalOverlays(
    model: JournalViewModel,
    journal: JournalUiState,
    notes: NotesUiState,
    slips: NotesViewModel,
    art: BookArt,
    onSaved: () -> Unit,
) {
    val haptics = rememberReaderHaptics()
    LaunchedEffect(model.savedEntryId) {
        if (model.savedEntryId != null) {
            haptics.done()
            onSaved()
            model.savedEntryId = null
        }
    }
    JournalDressingHost(model, journal.sections)
    model.editor?.let { session ->
        key(session) {
            JournalEditorDialog(model, session, journal, notes, slips, art)
        }
    }
}

@Composable
private fun JournalEditorDialog(
    model: JournalViewModel,
    session: JournalEditor,
    journal: JournalUiState,
    notes: NotesUiState,
    slips: NotesViewModel,
    art: BookArt,
) {
    val books = remember(journal.sections, model.bookLooks) {
        buildJournalBookCards(journal.sections, model.bookLooks)
    }
    val currentBook = books.firstOrNull { it.sectionId == session.section }
    val title = currentBook?.name ?: stringResource(
        if (journal.sections.isEmpty()) R.string.journal_title else R.string.diary_choose,
    )
    val haptics = rememberReaderHaptics()
    OnChange(session.status) { if (it == WritingStatus.FAILED) haptics.notPossible() }
    val linkedNote = notes.notes.firstOrNull { it.note.id == session.noteId }
    val hasSource = session.noteId != null || session.bookId != null || !session.excerpt.isNullOrBlank()
    val mark = remember(notes.highlights, session.bookId, session.startWord) {
        notes.highlights.firstOrNull { it.bookId == session.bookId && it.startWord == session.startWord }
    }
    val note = linkedNote?.note
    val marker = remember(note, mark, notes.highlights, notes.bookCategories) {
        note?.let { noteMarkerColors(listOf(it), notes.highlights, notes.bookCategories)[it.id] }
            ?: mark?.colorInNotes(notes.bookCategories)
            ?: HighlightMarker.SKY
    }
    val passage = if (hasSource) {
        val bookTitle = linkedNote?.bookTitle
            ?: notes.books.firstOrNull { it.id == session.bookId }?.title
            ?: journal.sections.asSequence().flatMap { it.entries.asSequence() }
                .firstOrNull { it.entry.bookId == session.bookId }?.bookTitle
        JournalAttachedPassage(
            excerpt = session.excerpt,
            bookTitle = bookTitle,
            noteBody = linkedNote?.note?.body,
            isOrphaned = linkedNote == null && mark == null,
            marker = marker,
            source = session.bookId?.let { bookId ->
                session.startWord?.let { JournalSource(session.noteId, bookId, it, session.excerpt) }
            },
        )
    } else {
        null
    }
    val entryDateMillis = remember(session.record.id, session.record.targetId, journal.sections) {
        session.record.targetId?.let { targetId ->
            journal.sections.asSequence().flatMap { it.entries.asSequence() }
                .firstOrNull { it.entry.id == targetId }?.entry?.createdAtMillis
        } ?: System.currentTimeMillis()
    }

    LaunchedEffect(session) {
        snapshotFlow { session.value.text to session.value.selection }.collect {
            if (session.dirty || session.status == WritingStatus.SAVING) model.change(session.section)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        if (session.dirty) model.flush()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (session.dirty) model.flush()
    }

    FullScreenDialog(onDismiss = {
        if (session.dirty) model.flush(leave = true) else model.discard()
    }) {
        JournalWriteScreen(
            textFieldState = session.value,
            bookName = title,
            canChangeBook = session.record.targetId == null,
            books = books,
            dateMillis = entryDateMillis,
            passage = passage,
            currentJournalId = currentBook?.sectionId,
            notes = {
                val list by slips.list.collectAsStateWithLifecycle()
                JournalNotes(list, slips.words, art)
            },
            status = session.status,
            busy = session.busy,
            dirty = session.dirty,
            canSave = session.canCommit,
            actions = JournalWriteActions(
                onSave = model::commit,
                onKeepDraft = { model.flush(leave = true) },
                onDiscard = model::discard,
                onFlushDraft = { model.flush() },
                onSelectBook = model::change,
                onCreateBook = model::createDestination,
                onAttachNote = { slips.withSource(it, model::attach) },
                onRemovePassage = model::removeAttachedPassage,
                onSaveCopyToBook = model::saveCopy,
                onCloseConflict = model::closeRecovered,
                onRetry = model::retry,
            ),
        )
    }
}

/** Matches Notes for category and highlight colors. A note with neither takes [plain]. */
internal fun noteMarkerColors(
    notes: List<NoteEntity>,
    highlights: List<HighlightEntity>,
    bookCategories: BookCategories,
    plain: (NoteEntity) -> HighlightMarker = { HighlightMarker.SKY },
): Map<String, HighlightMarker> {
    if (notes.isEmpty()) return emptyMap()
    val noteIds = notes.mapTo(HashSet(notes.size)) { it.id }
    val firstMarkByNote = HashMap<String, HighlightEntity>()
    if (highlights.isNotEmpty()) {
        val sorted = highlights.sortedWith(compareBy({ it.startWord }, { it.id }))
        val noteOfMark = HashMap<Pair<String, String>, String>()
        for (mark in sorted) {
            val noteId = mark.noteId
            if (noteId != null && noteId in noteIds) noteOfMark[mark.bookId to mark.originalMarkId] = noteId
        }
        for (mark in sorted) {
            val noteId = noteOfMark[mark.bookId to mark.originalMarkId] ?: continue
            if (noteId !in firstMarkByNote) firstMarkByNote[noteId] = mark
        }
    }
    return notes.associate { note ->
        val mark = firstMarkByNote[note.id]
        val color = bookCategories.forBook(note.bookId).of(note, mark)?.color
            ?: mark?.let { HighlightMarker.fromId(it.markerId) ?: HighlightMarker.STONE }
            ?: plain(note)
        note.id to color
    }
}
