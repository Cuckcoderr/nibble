package dev.readonmob.reader.backup

import dev.readonmob.reader.data.HighlightDao
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.endPosition
import dev.readonmob.reader.data.overlapsCoordinates
import dev.readonmob.reader.data.startPosition

/**
 * Isolated conflict detection and transactional merge logic for notes (with paperTone) and
 * exact highlight fragments during local backup restore.
 */
internal object BackupAnnotationMerger {
    fun notesDiffer(existing: NoteEntity, incoming: NoteEntity): Boolean =
        existing.startWord != incoming.startWord ||
            existing.endWordExclusive != incoming.endWordExclusive ||
            existing.excerpt != incoming.excerpt ||
            existing.body != incoming.body ||
            existing.categoryId != incoming.categoryId ||
            existing.starred != incoming.starred ||
            existing.isQuote != incoming.isQuote ||
            existing.paperTone != incoming.paperTone

    suspend fun detectHighlightConflicts(
        payloadHighlights: List<HighlightEntity>,
        highlightDao: HighlightDao,
    ): List<BackupConflict> = buildList {
        val localByBook = HashMap<String, List<HighlightEntity>>()
        for (highlight in payloadHighlights) {
            val existing = highlightDao.byId(highlight.id)
            when {
                existing != null && existing.bookId != highlight.bookId -> add(
                    BackupConflict(
                        "Highlight",
                        highlight.id,
                        "Highlight ID references a different book.",
                        BackupConflictKind.HIGHLIGHT_BOOK_MISMATCH,
                    ),
                )
                existing != null && existing != highlight.withCategoryFrom(existing) -> add(
                    BackupConflict(
                        "Highlight",
                        highlight.id,
                        "Existing highlight differs from backup.",
                        BackupConflictKind.HIGHLIGHT_EDIT,
                    ),
                )
                existing == null -> {
                    val bookHighlights = localByBook.getOrPut(highlight.bookId) {
                        highlightDao.forBook(highlight.bookId)
                    }
                    val overlapsLocal = bookHighlights.any { local ->
                        local.overlapsCoordinates(highlight.startPosition(), highlight.endPosition())
                    }
                    if (overlapsLocal) {
                        add(
                            BackupConflict(
                                "Highlight",
                                highlight.id,
                                "Backup highlight overlaps an existing highlight.",
                                BackupConflictKind.HIGHLIGHT_EDIT,
                            ),
                        )
                    }
                }
            }
        }
    }

    /** Counts what [mergeHighlights] leaves out or replaces because of an overlap, for the page that asks the reader first. */
    suspend fun countOverlap(payloadHighlights: List<HighlightEntity>, highlightDao: HighlightDao): HighlightOverlap {
        val replaced = HashSet<String>()
        var leftOut = 0
        for ((bookId, incoming) in payloadHighlights.groupBy { it.bookId }) {
            val local = highlightDao.forBook(bookId)
            val byId = local.associateBy { it.id }
            for (highlight in incoming) {
                val existing = byId[highlight.id]
                if (existing != null && existing == highlight.withCategoryFrom(existing)) continue
                val others = local.filter {
                    it.id != highlight.id && it.overlapsCoordinates(highlight.startPosition(), highlight.endPosition())
                }
                if (others.isNotEmpty()) leftOut++
                others.mapTo(replaced) { it.id }
            }
        }
        return HighlightOverlap(leftOut, replaced.size)
    }

    suspend fun mergeNotes(
        payloadNotes: List<NoteEntity>,
        conflictChoice: RestoreConflictChoice,
        dao: ReaderDao,
        highlightDao: HighlightDao,
    ) {
        payloadNotes.forEach { note ->
            val existing = dao.note(note.id)
            when {
                existing == null -> dao.addNote(note)
                conflictChoice == RestoreConflictChoice.USE_BACKUP && existing != note -> {
                    if (existing.bookId == note.bookId) {
                        // In-place SQL UPDATE preserves both journal_entries.noteId and highlights.noteId links.
                        highlightDao.updateNoteInPlace(
                            id = note.id,
                            startWord = note.startWord,
                            endWordExclusive = note.endWordExclusive,
                            excerpt = note.excerpt,
                            body = note.body,
                            updatedAtMillis = maxOf(note.updatedAtMillis, existing.createdAtMillis),
                            categoryId = note.categoryId,
                            starred = note.starred,
                            isQuote = note.isQuote,
                            paperTone = note.paperTone,
                        )
                    } else {
                        dao.updateNote(note)
                    }
                }
            }
        }
    }

    suspend fun mergeHighlights(
        payloadHighlights: List<HighlightEntity>,
        conflictChoice: RestoreConflictChoice,
        dao: ReaderDao,
        highlightDao: HighlightDao,
    ) {
        for (incoming in payloadHighlights) {
            val safeNoteId = incoming.noteId?.takeIf { noteId ->
                dao.note(noteId)?.bookId == incoming.bookId
            }
            val existing = highlightDao.byId(incoming.id)
            val candidate = incoming.copy(noteId = safeNoteId).let { mark -> existing?.let(mark::withCategoryFrom) ?: mark }
            if (existing == candidate) continue
            if (existing != null && conflictChoice != RestoreConflictChoice.USE_BACKUP) continue
            val overlapping = highlightDao.forBook(candidate.bookId)
                .filter { it.id != candidate.id && it.overlapsCoordinates(candidate.startPosition(), candidate.endPosition()) }
                .map { it.id }
            if (overlapping.isNotEmpty()) {
                if (conflictChoice != RestoreConflictChoice.USE_BACKUP) continue
                highlightDao.deleteByIds(overlapping)
            }
            highlightDao.upsert(candidate)
        }
    }
}
