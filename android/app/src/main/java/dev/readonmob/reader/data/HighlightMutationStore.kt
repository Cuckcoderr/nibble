package dev.readonmob.reader.data

import androidx.room.withTransaction
import dev.readonmob.reader.notes.NotePaperPalette.USE_CATEGORY_COLOR
import dev.readonmob.reader.text.ExactTextSelection
import java.util.UUID

/**
 * Transactional Room coordinator for highlight creation, overlap confirmation/splitting,
 * in-place recoloring, removal, and exact atomic Undo with stale-state rejection.
 */
internal class HighlightMutationStore(
    private val database: ReaderDatabase,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    private val readerDao = database.readerDao()
    private val highlightDao = database.highlightDao()
    private val categoryDao = database.bookCategoryDao()

    /** When [categoryId] is given, [markerId] must be that category's color. */
    suspend fun planHighlight(
        bookId: String,
        selection: ExactTextSelection,
        markerId: String,
        source: ImmutableBookSource,
        nowMillis: Long,
        categoryId: String? = null,
    ): HighlightPlanResult {
        val book = readerDao.book(bookId) ?: return HighlightPlanResult.Invalid(HighlightRejectionReason.UNKNOWN_BOOK)
        if (source.bookWordCount != book.wordCount) {
            return HighlightPlanResult.Invalid(HighlightRejectionReason.OUT_OF_BOOK_BOUNDS)
        }
        if (!categoryHasColor(bookId, categoryId, markerId)) {
            return HighlightPlanResult.Invalid(HighlightRejectionReason.UNKNOWN_CATEGORY)
        }
        val existing = highlightDao.forBook(bookId)
        return HighlightOverlapEngine.planApply(
            bookId = bookId,
            existingHighlights = existing,
            selection = selection,
            markerId = markerId,
            source = source,
            nowMillis = nowMillis,
            idGenerator = idGenerator,
            categoryId = categoryId,
        )
    }

    suspend fun commitHighlightPlan(
        plan: HighlightMutationPlan,
        confirmedOverlapReplacement: Boolean = false,
    ): HighlightCommitResult {
        if (plan.requiresConfirmation && !confirmedOverlapReplacement) {
            return HighlightCommitResult.ConfirmationRequired(plan)
        }
        if (HighlightMarker.fromId(plan.markerId) == null) {
            return HighlightCommitResult.Invalid(HighlightRejectionReason.UNKNOWN_MARKER)
        }

        return database.withTransaction {
            val book = readerDao.book(plan.bookId)
                ?: return@withTransaction HighlightCommitResult.Invalid(HighlightRejectionReason.UNKNOWN_BOOK)
            val currentOverlapping = highlightDao.forBook(plan.bookId)
                .filter { it.overlapsCoordinates(plan.selectionRange.start, plan.selectionRange.endExclusive) }
                .sortedWith(highlightOrder)
            val expectedOverlapping = plan.overlappingHighlights.sortedWith(highlightOrder)
            if (currentOverlapping != expectedOverlapping) {
                return@withTransaction HighlightCommitResult.StalePlan
            }

            val validatedUpserts = plan.upsertedHighlights.map { candidate ->
                if (!AnnotationIds.isValidUuid(candidate.id) || !AnnotationIds.isValidUuid(candidate.originalMarkId)) {
                    return@withTransaction HighlightCommitResult.Invalid(HighlightRejectionReason.EMPTY_OR_UNMAPPABLE_SELECTION)
                }
                if (candidate.startWord !in 0 until book.wordCount ||
                    candidate.endWordExclusive !in (candidate.startWord + 1)..book.wordCount
                ) {
                    return@withTransaction HighlightCommitResult.Invalid(HighlightRejectionReason.OUT_OF_BOOK_BOUNDS)
                }
                val safeNoteId = candidate.noteId?.takeIf { noteId ->
                    val note = readerDao.note(noteId)
                    note != null && note.bookId == book.id
                }
                candidate.copy(noteId = safeNoteId)
            }

            if (!categoryHasColor(plan.bookId, plan.categoryId, plan.markerId)) {
                return@withTransaction HighlightCommitResult.Invalid(HighlightRejectionReason.UNKNOWN_CATEGORY)
            }
            categoryDao.start(plan.bookId, validatedUpserts.maxOfOrNull { it.updatedAtMillis } ?: 0L)
            if (plan.removedIds.isNotEmpty()) {
                highlightDao.deleteByIds(plan.removedIds)
            }
            if (validatedUpserts.isNotEmpty()) {
                highlightDao.upsertAll(validatedUpserts)
            }

            val undoToken = HighlightUndoToken(
                bookId = plan.bookId,
                previousHighlights = expectedOverlapping,
                createdOrUpdatedIds = validatedUpserts.map { it.id },
                expectedAfterState = validatedUpserts.sortedWith(highlightOrder),
                movedNote = plan.carriedNoteId?.let { moveNote(it, plan.categoryId, validatedUpserts.maxOf { mark -> mark.updatedAtMillis }) },
            )
            HighlightCommitResult.Applied(validatedUpserts, undoToken)
        }
    }

    suspend fun recolorHighlight(
        highlightId: String,
        newMarkerId: String,
        nowMillis: Long,
        categoryId: String? = null,
    ): HighlightCommitResult {
        val normalizedMarker = HighlightMarker.fromId(newMarkerId)?.id
            ?: return HighlightCommitResult.Invalid(HighlightRejectionReason.UNKNOWN_MARKER)
        return database.withTransaction {
            val existing = highlightDao.byId(highlightId)
                ?: return@withTransaction HighlightCommitResult.StalePlan
            if (!categoryHasColor(existing.bookId, categoryId, normalizedMarker)) {
                return@withTransaction HighlightCommitResult.Invalid(HighlightRejectionReason.UNKNOWN_CATEGORY)
            }
            val updated = existing.copy(
                markerId = normalizedMarker,
                categoryId = existing.categoryAfter(normalizedMarker, categoryId),
                updatedAtMillis = maxOf(nowMillis, existing.createdAtMillis),
            )
            categoryDao.start(existing.bookId, updated.updatedAtMillis)
            categoryDao.setHighlightCategory(highlightId, updated.categoryId, normalizedMarker, updated.updatedAtMillis)
            HighlightCommitResult.Applied(
                highlights = listOf(updated),
                undoToken = HighlightUndoToken(
                    bookId = existing.bookId,
                    previousHighlights = listOf(existing),
                    createdOrUpdatedIds = listOf(updated.id),
                    expectedAfterState = listOf(updated),
                ),
            )
        }
    }

    suspend fun removeHighlight(highlightId: String): HighlightCommitResult = database.withTransaction {
        val existing = highlightDao.byId(highlightId)
            ?: return@withTransaction HighlightCommitResult.StalePlan
        highlightDao.deleteById(highlightId)
        HighlightCommitResult.Applied(
            highlights = emptyList(),
            undoToken = HighlightUndoToken(
                bookId = existing.bookId,
                previousHighlights = listOf(existing),
                createdOrUpdatedIds = emptyList(),
                expectedAfterState = emptyList(),
            ),
        )
    }

    suspend fun undoHighlightMutation(undoToken: HighlightUndoToken): HighlightUndoResult =
        database.withTransaction {
            if (readerDao.book(undoToken.bookId) == null) return@withTransaction HighlightUndoResult.StaleUndo

            val currentByIds = if (undoToken.createdOrUpdatedIds.isEmpty()) {
                emptyList()
            } else {
                highlightDao.byIds(undoToken.createdOrUpdatedIds).sortedWith(highlightOrder)
            }
            if (currentByIds != undoToken.expectedAfterState.sortedWith(highlightOrder)) {
                return@withTransaction HighlightUndoResult.StaleUndo
            }
            val moved = undoToken.movedNote
            val movedNow = moved?.let { readerDao.note(it.after.id) }
            if (movedNow != null && movedNow != moved.after) return@withTransaction HighlightUndoResult.StaleUndo

            // Ensure no new overlapping marks were introduced over any restored interval.
            val currentBookHighlights = highlightDao.forBook(undoToken.bookId)
            val replacingIds = undoToken.createdOrUpdatedIds.toSet()
            val foreignHighlights = currentBookHighlights.filter { it.id !in replacingIds }
            for (prev in undoToken.previousHighlights) {
                if (foreignHighlights.any { it.overlapsCoordinates(prev.startPosition(), prev.endPosition()) }) {
                    return@withTransaction HighlightUndoResult.StaleUndo
                }
            }

            if (undoToken.createdOrUpdatedIds.isNotEmpty()) {
                highlightDao.deleteByIds(undoToken.createdOrUpdatedIds)
            }
            val restored = undoToken.previousHighlights.map { prev ->
                val safeNoteId = prev.noteId?.takeIf { noteId ->
                    val note = readerDao.note(noteId)
                    note != null && note.bookId == undoToken.bookId
                }
                prev.copy(noteId = safeNoteId)
            }
            if (restored.isNotEmpty()) {
                highlightDao.upsertAll(restored)
            }
            if (movedNow != null) store(moved.before)
            HighlightUndoResult.Restored
        }

    /** Puts the note in its mark's category. Null when it is there already or is gone. */
    private suspend fun moveNote(noteId: String, categoryId: String?, nowMillis: Long): MovedNote? {
        val before = readerDao.note(noteId) ?: return null
        if (categoryId == null || before.categoryId == categoryId && before.paperTone == USE_CATEGORY_COLOR) return null
        val after = before.copy(categoryId = categoryId, paperTone = USE_CATEGORY_COLOR, updatedAtMillis = maxOf(nowMillis, before.createdAtMillis))
        store(after)
        return MovedNote(before, after)
    }

    private suspend fun store(note: NoteEntity) = categoryDao.setNoteCategory(note.id, note.categoryId, note.paperTone, note.updatedAtMillis)

    private suspend fun categoryHasColor(bookId: String, categoryId: String?, markerId: String): Boolean =
        categoryId == null || categoryDao.rowsOrUsual(bookId, 0L).any {
            it.id == categoryId && it.asCategory().color == HighlightMarker.fromId(markerId)
        }

    private companion object {
        val highlightOrder: Comparator<HighlightEntity> = compareBy<HighlightEntity>(
            { it.startChapterIndex },
            { it.startBlockIndex },
            { it.startCharOffset },
            { it.endChapterIndex },
            { it.endBlockIndex },
            { it.endCharOffset },
            { it.id },
        )
    }
}
