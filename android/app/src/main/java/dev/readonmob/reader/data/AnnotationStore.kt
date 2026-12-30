package dev.readonmob.reader.data

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Non-UI persistence API for stage 3.1/3.3 notes, highlight links, recoverable private drafts,
 * revision guards, and atomic delete/undo transactions.
 */
internal class AnnotationStore(private val database: ReaderDatabase) {
    private val readerDao = database.readerDao()
    private val highlightDao = database.highlightDao()
    private val draftDao = database.writingDraftDao()
    private val categoryDao = database.bookCategoryDao()
    private val markStore = HighlightMutationStore(database)

    fun observeHighlightsForBook(bookId: String): Flow<List<HighlightEntity>> =
        highlightDao.observeForBook(bookId)

    suspend fun highlight(id: String): HighlightEntity? = highlightDao.byId(id)

    fun observeAllHighlights(): Flow<List<HighlightEntity>> =
        highlightDao.observeAll()

    fun observeDrafts(kind: WritingDraftKind): Flow<List<WritingDraftRecord>> =
        draftDao.observeByKind(kind.id).map { list -> list.mapNotNull(::decodeEntity) }

    suspend fun getDraft(draftId: String): WritingDraftRecord? =
        draftDao.byId(draftId)?.let(::decodeEntity)

    suspend fun saveDraft(request: DraftSaveRequest): DraftSaveResult {
        if (!AnnotationIds.isValidUuid(request.draftId)) {
            return DraftSaveResult.Invalid("Draft ID must be a lowercase UUID.")
        }
        if (request.targetId != null && !AnnotationIds.isValidUuid(request.targetId)) {
            return DraftSaveResult.Invalid("Draft target ID must be a lowercase UUID.")
        }
        if (request.updatedAtMillis < 0L) {
            return DraftSaveResult.Invalid("Draft timestamp cannot be negative.")
        }
        val expectedKind = when (request.payload) {
            is WritingDraftPayload.NoteDraft -> WritingDraftKind.NOTE
            is WritingDraftPayload.JournalDraft -> WritingDraftKind.JOURNAL_ENTRY
        }
        if (request.kind != expectedKind) {
            return DraftSaveResult.Invalid("Draft kind does not match payload type.")
        }

        return database.withTransaction {
            val existing = draftDao.byId(request.draftId)
            if (request.expectedDraftUpdatedAtMillis != null &&
                existing != null &&
                existing.updatedAtMillis != request.expectedDraftUpdatedAtMillis
            ) {
                return@withTransaction DraftSaveResult.StaleDraft(existing.updatedAtMillis)
            }

            val entity = when (val payload = request.payload) {
                is WritingDraftPayload.NoteDraft -> {
                    val book = readerDao.book(payload.bookId)
                        ?: return@withTransaction DraftSaveResult.Invalid("Draft book does not exist.")
                    if (payload.startWord !in 0..book.wordCount || payload.endWordExclusive !in payload.startWord..book.wordCount) {
                        return@withTransaction DraftSaveResult.Invalid("Draft word anchors are outside the book.")
                    }
                    if (payload.paperTone != null && !AnnotationIds.isValidOptionId(payload.paperTone)) {
                        return@withTransaction DraftSaveResult.Invalid("Invalid paper tone ID.")
                    }
                    if (payload.linkedHighlightIds.any { !AnnotationIds.isValidUuid(it) }) {
                        return@withTransaction DraftSaveResult.Invalid("Invalid linked highlight ID.")
                    }
                    WritingDraftEntity(
                        id = request.draftId,
                        kind = request.kind.id,
                        targetId = request.targetId,
                        bookId = payload.bookId,
                        startWord = payload.startWord,
                        endWordExclusive = payload.endWordExclusive,
                        sectionId = null,
                        payloadVersion = payload.payloadVersion,
                        payloadJson = WritingDraftCodec.encode(payload),
                        updatedAtMillis = request.updatedAtMillis,
                        baseRevisionMillis = request.baseRevisionMillis,
                    )
                }
                is WritingDraftPayload.JournalDraft -> {
                    if (payload.sectionId.isNotEmpty() && !AnnotationIds.isValidUuid(payload.sectionId)) {
                        return@withTransaction DraftSaveResult.Invalid("Invalid draft destination.")
                    }
                    // Keep provisional destinations in the payload. Cascading deletes must not erase writing.
                    WritingDraftEntity(
                        id = request.draftId,
                        kind = request.kind.id,
                        targetId = request.targetId,
                        bookId = null,
                        startWord = payload.startWord,
                        endWordExclusive = null,
                        sectionId = null,
                        payloadVersion = payload.payloadVersion,
                        payloadJson = WritingDraftCodec.encode(payload),
                        updatedAtMillis = request.updatedAtMillis,
                        baseRevisionMillis = request.baseRevisionMillis,
                    )
                }
            }

            draftDao.upsert(entity)
            DraftSaveResult.Saved(
                WritingDraftRecord(
                    id = entity.id,
                    kind = request.kind,
                    targetId = entity.targetId,
                    updatedAtMillis = entity.updatedAtMillis,
                    baseRevisionMillis = entity.baseRevisionMillis,
                    payload = request.payload,
                ),
            )
        }
    }

    suspend fun discardDraft(draftId: String) {
        draftDao.deleteById(draftId)
    }

    suspend fun saveNote(request: NoteSaveRequest): NoteSaveResult {
        if (!AnnotationIds.isValidUuid(request.noteId)) {
            return NoteSaveResult.Invalid("Note ID must be a lowercase UUID.")
        }
        if (request.categoryId != null && !AnnotationIds.isValidUuid(request.categoryId)) {
            return NoteSaveResult.Invalid("Category ID must be a lowercase UUID.")
        }
        if (request.paperTone != null && !AnnotationIds.isValidOptionId(request.paperTone)) {
            return NoteSaveResult.Invalid("Invalid paper tone ID.")
        }
        if (request.nowMillis < 0L) {
            return NoteSaveResult.Invalid("Note timestamp cannot be negative.")
        }
        val cleanExcerpt = request.excerpt?.trim()?.takeIf { it.isNotEmpty() }
        val cleanBody = request.body.trim()
        if (cleanBody.isEmpty() && cleanExcerpt == null) {
            return NoteSaveResult.Invalid("A note needs writing or an excerpt.")
        }
        val distinctHighlightIds = request.linkedHighlightIds.distinct()
        if (distinctHighlightIds.any { !AnnotationIds.isValidUuid(it) }) {
            return NoteSaveResult.Invalid("Linked highlight ID must be a lowercase UUID.")
        }

        return database.withTransaction {
            val book = readerDao.book(request.bookId)
                ?: return@withTransaction NoteSaveResult.Invalid("Unknown book.")
            if (request.startWord !in 0..book.wordCount || request.endWordExclusive !in request.startWord..book.wordCount) {
                return@withTransaction NoteSaveResult.Invalid("Note word anchors are outside the book.")
            }
            if (distinctHighlightIds.isNotEmpty()) {
                val found = highlightDao.byIds(distinctHighlightIds)
                if (found.size != distinctHighlightIds.size) {
                    return@withTransaction NoteSaveResult.Invalid("One or more linked highlights do not exist.")
                }
                if (found.any { it.bookId != request.bookId }) {
                    return@withTransaction NoteSaveResult.Invalid("Linked highlights must belong to the same book as the note.")
                }
            }

            val existing = readerDao.note(request.noteId)
            val savedNote = if (existing == null) {
                if (request.expectedBaseRevisionMillis != null) {
                    return@withTransaction NoteSaveResult.Invalid("Cannot edit a note that no longer exists.")
                }
                val created = NoteEntity(
                    id = request.noteId,
                    bookId = request.bookId,
                    startWord = request.startWord,
                    endWordExclusive = request.endWordExclusive,
                    excerpt = cleanExcerpt,
                    body = cleanBody,
                    createdAtMillis = request.nowMillis,
                    updatedAtMillis = request.nowMillis,
                    categoryId = request.categoryId,
                    starred = request.starred,
                    isQuote = request.isQuote,
                    paperTone = request.paperTone,
                )
                readerDao.addNote(created)
                created
            } else {
                if (existing.bookId != request.bookId) {
                    return@withTransaction NoteSaveResult.Invalid("Cannot move a note to a different book.")
                }
                if (request.expectedBaseRevisionMillis != null &&
                    existing.updatedAtMillis != request.expectedBaseRevisionMillis
                ) {
                    return@withTransaction NoteSaveResult.StaleRevision(existing.updatedAtMillis)
                }
                val updatedAt = maxOf(request.nowMillis, existing.createdAtMillis)
                highlightDao.updateNoteInPlace(
                    id = existing.id,
                    startWord = request.startWord,
                    endWordExclusive = request.endWordExclusive,
                    excerpt = cleanExcerpt,
                    body = cleanBody,
                    updatedAtMillis = updatedAt,
                    categoryId = request.categoryId,
                    starred = request.starred,
                    isQuote = request.isQuote,
                    paperTone = request.paperTone,
                )
                existing.copy(
                    startWord = request.startWord,
                    endWordExclusive = request.endWordExclusive,
                    excerpt = cleanExcerpt,
                    body = cleanBody,
                    updatedAtMillis = updatedAt,
                    categoryId = request.categoryId,
                    starred = request.starred,
                    isQuote = request.isQuote,
                    paperTone = request.paperTone,
                )
            }

            bringCategoryToBook(savedNote)
            for (highlightId in distinctHighlightIds) {
                val hl = highlightDao.byId(highlightId)
                if (hl != null && hl.bookId == savedNote.bookId) {
                    highlightDao.updateNoteLink(highlightId, savedNote.id, maxOf(request.nowMillis, hl.createdAtMillis))
                }
            }
            request.draftIdToClear?.let { draftDao.deleteById(it) }
            NoteSaveResult.Saved(savedNote)
        }
    }

    /**
     * Stores a new mark and its note together, or neither. Both must name the same book and category.
     * To undo, take the mark back with its undo token first and then delete the note.
     */
    suspend fun saveNoteWithMark(
        note: NoteSaveRequest,
        mark: HighlightMutationPlan,
        confirmedOverlapReplacement: Boolean = false,
    ): NoteWithMarkResult {
        if (note.bookId != mark.bookId || note.categoryId != mark.categoryId) {
            return NoteWithMarkResult.NoteRefused(NoteSaveResult.Invalid("The note and its mark name different books or categories."))
        }
        return try {
            database.withTransaction {
                // The new note takes the mark, so a note that had it before stays in its own category.
                val applied = markStore.commitHighlightPlan(mark.copy(carriedNoteId = null), confirmedOverlapReplacement)
                if (applied !is HighlightCommitResult.Applied) return@withTransaction NoteWithMarkResult.MarkRefused(applied)
                val marked = applied.highlights.first {
                    it.startPosition() == mark.selectionRange.start && it.endPosition() == mark.selectionRange.endExclusive
                }
                val saved = saveNote(note.copy(linkedHighlightIds = note.linkedHighlightIds + marked.id))
                if (saved !is NoteSaveResult.Saved) throw NoteRefusedAfterMark(saved)
                // Linking the note changed the mark, and Undo compares the mark with what is stored.
                val stored = applied.highlights.map { requireNotNull(highlightDao.byId(it.id)) }
                NoteWithMarkResult.Saved(saved.note, applied.copy(highlights = stored, undoToken = applied.undoToken.copy(expectedAfterState = stored)))
            }
        } catch (refused: NoteRefusedAfterMark) {
            NoteWithMarkResult.NoteRefused(refused.reason)
        }
    }

    /** Thrown inside the transaction, so the mark goes back with the note that was refused. */
    private class NoteRefusedAfterMark(val reason: NoteSaveResult) : RuntimeException()

    /** Gives the book its own categories. One made in the New category dialog joins the book when a note first uses it. */
    private suspend fun bringCategoryToBook(note: NoteEntity) {
        val rows = categoryDao.start(note.bookId, note.updatedAtMillis)
        val category = note.categoryId?.takeIf { id -> rows.none { it.id == id } } ?: return
        val old = readerDao.noteCategories().firstOrNull { it.id == category } ?: return
        categoryDao.insertIgnore(listOf(CategoryRules.rowOf(note.bookId, old, rows.maxOf { it.position } + 1)))
    }

    suspend fun saveJournalEntry(request: JournalEntrySaveRequest): JournalEntrySaveResult {
        if (!AnnotationIds.isValidUuid(request.entryId)) {
            return JournalEntrySaveResult.Invalid("Journal entry ID must be a lowercase UUID.")
        }
        val cleanReflection = request.reflection.trim()
        val cleanExcerpt = request.excerpt?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanReflection.isEmpty() && cleanExcerpt == null && request.noteId == null) {
            return JournalEntrySaveResult.Invalid("A journal entry needs writing or a linked quote.")
        }
        if (request.nowMillis < 0L) {
            return JournalEntrySaveResult.Invalid("Journal entry timestamp cannot be negative.")
        }

        return database.withTransaction {
            if (readerDao.journalSections().none { it.id == request.sectionId }) {
                return@withTransaction JournalEntrySaveResult.Invalid("Unknown journal section.")
            }
            if (request.bookId != null) {
                val book = readerDao.book(request.bookId)
                    ?: return@withTransaction JournalEntrySaveResult.Invalid("Unknown book.")
                if (request.startWord != null && request.startWord !in 0..book.wordCount) {
                    return@withTransaction JournalEntrySaveResult.Invalid("Journal entry word offset is outside the book.")
                }
            }
            val existing = highlightDao.journalEntryById(request.entryId)
            val saved = if (existing == null) {
                if (request.expectedBaseRevisionMillis != null) {
                    return@withTransaction JournalEntrySaveResult.Invalid("Cannot edit a journal entry that no longer exists.")
                }
                readerDao.addJournalEntry(
                    sectionId = request.sectionId,
                    reflection = cleanReflection,
                    noteId = request.noteId,
                    bookId = request.bookId,
                    startWord = request.startWord,
                    excerpt = cleanExcerpt,
                    createdAtMillis = request.nowMillis,
                    id = request.entryId,
                )
            } else {
                if (request.expectedBaseRevisionMillis != null &&
                    existing.updatedAtMillis != request.expectedBaseRevisionMillis
                ) {
                    return@withTransaction JournalEntrySaveResult.StaleRevision(existing.updatedAtMillis)
                }
                val updatedAt = maxOf(request.nowMillis, existing.updatedAtMillis + 1)
                highlightDao.updateJournalEntryInPlace(
                    id = existing.id,
                    sectionId = request.sectionId,
                    noteId = request.noteId,
                    bookId = request.bookId,
                    startWord = request.startWord,
                    excerpt = cleanExcerpt,
                    reflection = cleanReflection,
                    updatedAtMillis = updatedAt,
                )
                existing.copy(
                    sectionId = request.sectionId,
                    noteId = request.noteId,
                    bookId = request.bookId,
                    startWord = request.startWord,
                    excerpt = cleanExcerpt,
                    reflection = cleanReflection,
                    updatedAtMillis = updatedAt,
                )
            }
            request.draftIdToClear?.let { draftDao.deleteById(it) }
            JournalEntrySaveResult.Saved(saved)
        }
    }

    suspend fun deleteNoteWithUndo(noteId: String): DeletedNoteUndo? = database.withTransaction {
        val existing = readerDao.note(noteId) ?: return@withTransaction null
        val linkedHighlights = highlightDao.forNote(noteId).map { it.id }
        val linkedEntries = highlightDao.journalEntryIdsForNote(noteId)
        val drafts = draftDao.forTarget(WritingDraftKind.NOTE.id, noteId)
        readerDao.deleteNote(noteId)
        draftDao.deleteByTarget(WritingDraftKind.NOTE.id, noteId)
        DeletedNoteUndo(existing, linkedHighlights, linkedEntries, drafts)
    }

    suspend fun undoDeleteNote(undo: DeletedNoteUndo): UndoNoteDeleteResult = database.withTransaction {
        if (readerDao.book(undo.note.bookId) == null) return@withTransaction UndoNoteDeleteResult.BookMissing
        if (readerDao.note(undo.note.id) != null) return@withTransaction UndoNoteDeleteResult.AlreadyExists
        readerDao.addNote(undo.note)
        // A draft saved after the delete is newer, so keep it.
        undo.drafts.forEach { if (draftDao.byId(it.id) == null) draftDao.upsert(it) }
        if (undo.linkedHighlightIds.isNotEmpty()) {
            highlightDao.reattachNoteLink(undo.linkedHighlightIds, undo.note.bookId, undo.note.id)
        }
        if (undo.linkedJournalEntryIds.isNotEmpty()) {
            highlightDao.reattachJournalEntriesToNote(undo.linkedJournalEntryIds, undo.note.id)
        }
        UndoNoteDeleteResult.Restored
    }

    private fun decodeEntity(entity: WritingDraftEntity): WritingDraftRecord? {
        val kind = WritingDraftKind.fromId(entity.kind) ?: return null
        val payload = WritingDraftCodec.decode(kind, entity.payloadVersion, entity.payloadJson) ?: return null
        return WritingDraftRecord(
            id = entity.id,
            kind = kind,
            targetId = entity.targetId,
            updatedAtMillis = entity.updatedAtMillis,
            baseRevisionMillis = entity.baseRevisionMillis,
            payload = payload,
        )
    }
}
