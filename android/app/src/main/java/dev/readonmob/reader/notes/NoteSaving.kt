package dev.readonmob.reader.notes

import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookCategoryStore
import dev.readonmob.reader.data.CategoryChange
import dev.readonmob.reader.data.HighlightCommitResult
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightPlanResult
import dev.readonmob.reader.data.NoteSaveResult
import dev.readonmob.reader.data.NoteWithMarkResult
import dev.readonmob.reader.data.of
import dev.readonmob.reader.text.ReaderHighlightController
import dev.readonmob.reader.text.SavedPlaceResolver
import dev.readonmob.reader.text.TextChapter
import dev.readonmob.reader.text.WordRange

/** How a save ended. The panel stays open for everything but [Saved]. */
internal sealed interface NoteSaving {
    data object Saved : NoteSaving
    /** Some of the words carry another mark. The reader decides, and the save runs again with [NoteStore.save] confirmed. */
    data object AsksOverlap : NoteSaving
    data class Changed(val session: NoteEditorSessionState) : NoteSaving
}

/** Stores a note from the panel, with the mark or the new category that belongs to it. */
internal class NoteStore(
    private val annotations: AnnotationsViewModel,
    private val categories: BookCategoryStore,
    /** Plans and shows marks on the open page. Null in Notes, where no words are chosen. */
    private val marks: ReaderHighlightController? = null,
    private val chapters: List<TextChapter> = emptyList(),
) {
    suspend fun load(request: ReaderNoteRequest, draftId: String): NoteEditorSessionState {
        val first = categories.forBook(request.bookId)
        val session = withEveryPart(annotations.loadNoteEditorSession(request), first)
        val shown = first.of(request.noteId?.let { annotations.reloadNoteRevision(it) }, linkedMark(session))
            ?: first.firstOrNull { it.id == request.categoryId }
            ?: categories.lastUsed(request.bookId)
            ?: first.first()
        return session.startingIn(shown.id).writingInto(draftId)
    }

    /** Both the note and its mark are stored, or neither. */
    suspend fun save(request: ReaderNoteRequest, session: NoteEditorSessionState, confirmed: Boolean): NoteSaving {
        if (session.noteId == null && request.marksWords && marks != null) return saveWithMark(session, marks, confirmed)
        // The words go first. A new category follows with every part of the mark, and can be tried again alone.
        val before = session.baseline.categoryId
        val stored = when (val result = annotations.commitNote(if (session.noteId == null) session else session.copy(categoryId = before))) {
            is NoteSaveResult.Saved -> result.note
            is NoteSaveResult.StaleRevision -> return NoteSaving.Changed(session.copy(commitStatus = NoteCommitStatus.StaleRevision(result.currentUpdatedAtMillis)))
            is NoteSaveResult.Invalid -> return failed(session)
        }
        val category = session.categoryId ?: return NoteSaving.Saved
        val markMoves = linkedMark(session)?.let { it.categoryId != category } ?: false
        if (category == before && !(session.noteId == null && markMoves)) return NoteSaving.Saved
        if (categories.move(stored.bookId, stored.id, session.linkedHighlightIds, category) != null) return NoteSaving.Saved
        return failed(
            session.copy(
                noteId = stored.id,
                baseRevisionMillis = stored.updatedAtMillis,
                baseline = session.currentSnapshot.copy(categoryId = before),
            ),
        )
    }

    suspend fun addCategory(bookId: String, name: String): CategoryChange = categories.add(bookId, name)

    private suspend fun saveWithMark(session: NoteEditorSessionState, marks: ReaderHighlightController, confirmed: Boolean): NoteSaving {
        val category = categories.forBook(session.bookId).firstOrNull { it.id == session.categoryId } ?: return failed(session)
        val words = WordRange(session.startWord, session.endWordExclusive)
        val chapter = SavedPlaceResolver.chapterForWord(chapters, session.startWord) ?: return failed(session)
        return when (val plan = marks.planWords(chapter.index, words, category)) {
            // A mark on exactly these words changes color without a question. When it belongs to another note, that note would lose it.
            is HighlightPlanResult.Ready -> if (!confirmed && plan.plan.overlappingHighlights.any { it.noteId != null }) NoteSaving.AsksOverlap
            else when (val result = annotations.commitNoteWithMark(session, plan.plan, confirmed)) {
                is NoteWithMarkResult.Saved -> {
                    marks.showSaved(result.mark.highlights.mapTo(LinkedHashSet()) { it.id })
                    NoteSaving.Saved
                }
                is NoteWithMarkResult.MarkRefused -> if (result.reason is HighlightCommitResult.ConfirmationRequired) NoteSaving.AsksOverlap else failed(session)
                is NoteWithMarkResult.NoteRefused, null -> failed(session)
            }
            // The words carry this mark already, so the note joins it. A mark with a note of its own keeps that one.
            is HighlightPlanResult.NoChange -> {
                val free = plan.existing.takeIf { it.noteId == null }
                val joined = session.copy(linkedHighlightIds = (session.linkedHighlightIds + listOfNotNull(free?.id)).distinct())
                if (annotations.commitNote(joined) is NoteSaveResult.Saved) NoteSaving.Saved else failed(session)
            }
            is HighlightPlanResult.Invalid, null -> failed(session)
        }
    }

    /**
     * A split highlight is one mark, so the note takes each part that Notes shows on the same slip. A part with another
     * category, or with a note of its own, stays alone.
     */
    private suspend fun withEveryPart(session: NoteEditorSessionState, list: List<BookCategory>): NoteEditorSessionState {
        if (session.linkedHighlightIds.isEmpty()) return session
        val marks = annotations.highlightsOf(session.bookId)
        fun look(mark: HighlightEntity) = mark.originalMarkId to (list.of(null, mark)?.id ?: mark.markerId)
        val linked = marks.filter { it.id in session.linkedHighlightIds }.mapTo(HashSet(), ::look)
        val parts = marks.filter { (it.noteId == null || it.noteId == session.noteId) && look(it) in linked }.map { it.id }
        return session.copy(linkedHighlightIds = (session.linkedHighlightIds + parts).distinct())
    }

    private suspend fun linkedMark(session: NoteEditorSessionState): HighlightEntity? =
        session.linkedHighlightIds.firstOrNull()?.let { annotations.highlight(it) }

    private fun failed(session: NoteEditorSessionState) = NoteSaving.Changed(session.copy(commitStatus = NoteCommitStatus.Failed(null)))
}
