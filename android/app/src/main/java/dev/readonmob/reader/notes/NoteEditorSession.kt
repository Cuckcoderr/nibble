package dev.readonmob.reader.notes

import dev.readonmob.reader.SavedText
import dev.readonmob.reader.data.DraftSaveRequest
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.NotePaperTone
import dev.readonmob.reader.data.NoteSaveRequest
import dev.readonmob.reader.data.WritingDraftKind
import dev.readonmob.reader.data.WritingDraftPayload
import dev.readonmob.reader.data.WritingDraftRecord

internal sealed interface DraftSaveStatus {
    data object Clean : DraftSaveStatus
    data object Unsaved : DraftSaveStatus
    data object Saving : DraftSaveStatus
    data class Saved(val updatedAtMillis: Long) : DraftSaveStatus
    data class Failed(val reason: String?) : DraftSaveStatus
}

internal sealed interface NoteCommitStatus {
    data object Idle : NoteCommitStatus
    data object Saving : NoteCommitStatus
    data class Saved(val noteId: String) : NoteCommitStatus
    data class StaleRevision(val currentUpdatedAtMillis: Long) : NoteCommitStatus
    data class Failed(val reason: String?) : NoteCommitStatus
}

/** What closing the panel does. [DISCARD] throws away this editor's own draft, never a found one. */
internal enum class NoteClosing { LEAVE, KEEP, DISCARD }

internal data class NoteEditorSnapshot(
    val includeSelection: Boolean,
    val excerpt: String,
    val body: String,
    val categoryId: String?,
    val starred: Boolean,
    val isQuote: Boolean,
    val paperTone: String?,
)

internal data class NoteEditorSessionState(
    val bookId: String,
    val startWord: Int,
    val endWordExclusive: Int,
    val noteId: String?,
    val baseRevisionMillis: Long?,
    val linkedHighlightIds: List<String>,
    val draftId: String?,
    val draftUpdatedAtMillis: Long?,
    val includeSelection: Boolean,
    val excerpt: String,
    val body: String,
    val categoryId: String?,
    val starred: Boolean,
    val isQuote: Boolean,
    val paperTone: String?,
    val baseline: NoteEditorSnapshot,
    val recoverableDraft: WritingDraftRecord? = null,
    val draftStatus: DraftSaveStatus = DraftSaveStatus.Clean,
    val commitStatus: NoteCommitStatus = NoteCommitStatus.Idle,
    /** Goes up when a draft or a newer copy replaces the words. Only then does the field take words from here. */
    val textsLoaded: Int = 0,
) {
    val isEditingExisting: Boolean get() = noteId != null

    val effectiveExcerpt: String?
        get() = if (includeSelection) excerpt.trim().takeIf { it.isNotEmpty() } else null

    val canSave: Boolean
        get() = (effectiveExcerpt != null || body.trim().isNotEmpty()) && commitStatus !is NoteCommitStatus.Saving

    val currentSnapshot: NoteEditorSnapshot
        get() = NoteEditorSnapshot(
            includeSelection = includeSelection,
            excerpt = excerpt.trim(),
            body = body.trim(),
            categoryId = categoryId,
            starred = starred,
            isQuote = isQuote,
            paperTone = paperTone,
        )

    val hasMeaningfulChanges: Boolean
        get() = currentSnapshot != baseline

    /** The stored draft does not hold this note yet. That is also so when the reader took back a change that was stored. */
    val draftIsBehind: Boolean
        get() = draftStatus !is DraftSaveStatus.Saved && (hasMeaningfulChanges || draftUpdatedAtMillis != null)

    /** Closing keeps these changes as a draft. A new note without words is nothing to keep, also after a star or a category. */
    val keepsADraft: Boolean
        get() = hasMeaningfulChanges && (isEditingExisting || effectiveExcerpt != null || body.isNotBlank())

    val closing: NoteClosing
        get() = when {
            commitStatus is NoteCommitStatus.Saved -> NoteClosing.LEAVE
            keepsADraft -> NoteClosing.KEEP
            // The star alone, or a change the reader undid, may already have a draft, and it would come back as a found one.
            else -> NoteClosing.DISCARD
        }

    fun withIncludeSelection(value: Boolean): NoteEditorSessionState = markEdited(copy(includeSelection = value))

    fun withExcerpt(value: String): NoteEditorSessionState = markEdited(copy(excerpt = value))

    fun withBody(value: String): NoteEditorSessionState = markEdited(copy(body = value))

    fun withCategory(newCategoryId: String?): NoteEditorSessionState = markEdited(copy(categoryId = newCategoryId))

    /** Shows [id] from the start. The reader has not changed anything yet, so it is no reason to keep a draft. */
    fun startingIn(id: String): NoteEditorSessionState =
        if (baseline.categoryId == id) this else copy(categoryId = id, baseline = baseline.copy(categoryId = id))

    fun withPaperTone(newPaperTone: String?): NoteEditorSessionState = markEdited(copy(paperTone = newPaperTone))

    fun withStarred(value: Boolean): NoteEditorSessionState = markEdited(copy(starred = value))

    fun withIsQuote(value: Boolean): NoteEditorSessionState = markEdited(copy(isQuote = value))

    fun applyRecoverableDraft(): NoteEditorSessionState {
        val record = recoverableDraft ?: return this
        val payload = record.payload as? WritingDraftPayload.NoteDraft ?: return this
        val restoredExcerpt = payload.excerpt.orEmpty()
        return copy(
            draftId = record.id,
            draftUpdatedAtMillis = record.updatedAtMillis,
            includeSelection = !payload.excerpt.isNullOrBlank(),
            excerpt = restoredExcerpt,
            body = payload.body,
            categoryId = payload.categoryId,
            starred = payload.starred,
            isQuote = payload.isQuote,
            paperTone = payload.paperTone,
            linkedHighlightIds = (linkedHighlightIds + payload.linkedHighlightIds).distinct(),
            recoverableDraft = null,
            draftStatus = DraftSaveStatus.Saved(record.updatedAtMillis),
            commitStatus = NoteCommitStatus.Idle,
            textsLoaded = textsLoaded + 1,
        )
    }

    /**
     * Writes into the draft [id]. After a turn of the phone that draft holds this editor's own work, so it continues without
     * a question. The field kept its words through the turn and may be ahead of the draft, so nothing is loaded into it.
     */
    fun writingInto(id: String): NoteEditorSessionState =
        if (recoverableDraft?.id == id) applyRecoverableDraft().copy(textsLoaded = textsLoaded) else copy(draftId = id)

    fun dismissRecoverableDraft(): NoteEditorSessionState = copy(recoverableDraft = null)

    fun acceptLatestRevision(latestRevisionMillis: Long): NoteEditorSessionState = copy(
        baseRevisionMillis = latestRevisionMillis,
        commitStatus = NoteCommitStatus.Idle,
    )

    fun toDraftSaveRequest(
        draftIdProvider: () -> String,
        nowMillis: Long,
    ): DraftSaveRequest {
        val activeDraftId = draftId ?: draftIdProvider()
        return DraftSaveRequest(
            draftId = activeDraftId,
            kind = WritingDraftKind.NOTE,
            targetId = noteId,
            payload = WritingDraftPayload.NoteDraft(
                bookId = bookId,
                startWord = startWord,
                endWordExclusive = endWordExclusive,
                excerpt = effectiveExcerpt,
                body = body,
                categoryId = categoryId,
                starred = starred,
                isQuote = isQuote,
                paperTone = paperTone,
                linkedHighlightIds = linkedHighlightIds,
            ),
            updatedAtMillis = nowMillis,
            baseRevisionMillis = baseRevisionMillis,
            expectedDraftUpdatedAtMillis = draftUpdatedAtMillis,
        )
    }

    fun toNoteSaveRequest(
        fallbackNoteId: String,
        nowMillis: Long,
    ): NoteSaveRequest = NoteSaveRequest(
        noteId = noteId ?: fallbackNoteId,
        bookId = bookId,
        startWord = startWord,
        endWordExclusive = endWordExclusive,
        excerpt = effectiveExcerpt,
        body = body.trim(),
        categoryId = categoryId,
        starred = starred,
        isQuote = isQuote,
        paperTone = paperTone,
        linkedHighlightIds = linkedHighlightIds,
        draftIdToClear = draftId,
        expectedBaseRevisionMillis = baseRevisionMillis,
        nowMillis = nowMillis,
    )

    private fun markEdited(updated: NoteEditorSessionState): NoteEditorSessionState = updated.copy(
        draftStatus = if (updated.hasMeaningfulChanges || updated.draftUpdatedAtMillis != null) DraftSaveStatus.Unsaved else DraftSaveStatus.Clean,
        commitStatus = if (updated.commitStatus is NoteCommitStatus.Failed) NoteCommitStatus.Idle else updated.commitStatus,
    )

    companion object {
        fun fromNew(
            request: ReaderNoteRequest,
            recoverableDraft: WritingDraftRecord? = null,
        ): NoteEditorSessionState {
            val cleanExcerpt = request.initialExcerpt
            val includeSelection = cleanExcerpt.isNotBlank()
            val defaultTone = NotePaperPalette.USE_CATEGORY_COLOR
            val baseline = NoteEditorSnapshot(
                includeSelection = includeSelection,
                excerpt = cleanExcerpt.trim(),
                body = "",
                categoryId = null,
                starred = false,
                isQuote = request.initialIsQuote,
                paperTone = defaultTone,
            )
            return NoteEditorSessionState(
                bookId = request.bookId,
                startWord = request.startWord,
                endWordExclusive = request.endWordExclusive,
                noteId = null,
                baseRevisionMillis = null,
                linkedHighlightIds = listOfNotNull(request.highlightId),
                draftId = null,
                draftUpdatedAtMillis = null,
                includeSelection = includeSelection,
                excerpt = cleanExcerpt,
                body = "",
                categoryId = null,
                starred = false,
                isQuote = request.initialIsQuote,
                paperTone = defaultTone,
                baseline = baseline,
                recoverableDraft = recoverableDraft?.takeIf { !matchesBaseline(it, baseline) },
            )
        }

        fun fromExisting(
            request: ReaderNoteRequest,
            existing: NoteEntity,
            existingLinkedHighlightIds: List<String> = emptyList(),
            recoverableDraft: WritingDraftRecord? = null,
        ): NoteEditorSessionState {
            val initialExcerpt = existing.excerpt.orEmpty()
            val includeSelection = initialExcerpt.isNotBlank()
            val effectiveTone = existing.paperTone ?: if (existing.categoryId != null) {
                NotePaperPalette.USE_CATEGORY_COLOR
            } else {
                NotePaperTone.BUTTER.id
            }
            val baseline = NoteEditorSnapshot(
                includeSelection = includeSelection,
                excerpt = initialExcerpt.trim(),
                body = existing.body.trim(),
                categoryId = existing.categoryId,
                starred = existing.starred,
                isQuote = existing.isQuote,
                paperTone = effectiveTone,
            )
            return NoteEditorSessionState(
                bookId = existing.bookId,
                startWord = existing.startWord,
                endWordExclusive = existing.endWordExclusive,
                noteId = existing.id,
                baseRevisionMillis = existing.updatedAtMillis,
                linkedHighlightIds = (existingLinkedHighlightIds + listOfNotNull(request.highlightId)).distinct(),
                draftId = null,
                draftUpdatedAtMillis = null,
                includeSelection = includeSelection,
                excerpt = initialExcerpt,
                body = existing.body,
                categoryId = existing.categoryId,
                starred = existing.starred,
                isQuote = existing.isQuote,
                paperTone = effectiveTone,
                baseline = baseline,
                recoverableDraft = recoverableDraft?.takeIf { !matchesBaseline(it, baseline) },
            )
        }

        private fun matchesBaseline(record: WritingDraftRecord, baseline: NoteEditorSnapshot): Boolean {
            val payload = record.payload as? WritingDraftPayload.NoteDraft ?: return true
            val snapshot = NoteEditorSnapshot(
                includeSelection = !payload.excerpt.isNullOrBlank(),
                excerpt = payload.excerpt.orEmpty().trim(),
                body = payload.body.trim(),
                categoryId = payload.categoryId,
                starred = payload.starred,
                isQuote = payload.isQuote,
                paperTone = payload.paperTone,
            )
            return snapshot == baseline
        }
    }
}

/**
 * Matches recoverable note drafts strictly by source identity so private writing from one passage
 * or highlight is never offered on a different source in the same book.
 */
internal fun findMatchingRecoverableNoteDraft(
    drafts: List<WritingDraftRecord>,
    request: ReaderNoteRequest,
    liveMarks: Set<String> = emptySet(),
): WritingDraftRecord? {
    val noteDrafts = drafts.filter { it.kind == WritingDraftKind.NOTE }
    val targetNoteId = request.noteId
    if (targetNoteId != null) {
        return noteDrafts.firstOrNull { draft ->
            val payload = draft.payload as? WritingDraftPayload.NoteDraft ?: return@firstOrNull false
            draft.targetId == targetNoteId && payload.bookId == request.bookId
        }
    }
    val match = noteDrafts.firstOrNull { draft ->
        val payload = draft.payload as? WritingDraftPayload.NoteDraft ?: return@firstOrNull false
        draft.targetId == null &&
            payload.bookId == request.bookId &&
            payload.startWord == request.startWord &&
            payload.endWordExclusive == request.endWordExclusive &&
            (request.standaloneDraftId?.let { it == draft.id }
                ?: matchesHighlightContext(payload.linkedHighlightIds, request.highlightId))
    } ?: return null
    if (request.standaloneDraftId == null) return match
    // Undo can restore a mark after Notes first showed the standalone draft.
    val payload = match.payload as WritingDraftPayload.NoteDraft
    return match.copy(payload = payload.copy(linkedHighlightIds = payload.linkedHighlightIds.filter { it in liveMarks }))
}

private fun matchesHighlightContext(draftHighlightIds: List<String>, requestHighlightId: String?): Boolean =
    if (requestHighlightId != null) {
        requestHighlightId in draftHighlightIds
    } else {
        draftHighlightIds.isEmpty()
    }

internal object ReaderNoteRequestCodec {
    private const val VERSION = 4

    fun encode(request: ReaderNoteRequest): String = buildString {
        append(VERSION).append(';')
        appendString(request.bookId)
        append(request.startWord).append(';')
        append(request.endWordExclusive).append(';')
        appendString(request.initialExcerpt)
        append(if (request.initialIsQuote) 1 else 0).append(';')
        appendNullableString(request.noteId)
        appendNullableString(request.highlightId)
        append(if (request.marksWords) 1 else 0).append(';')
        appendNullableString(request.categoryId)
        appendNullableString(request.standaloneDraftId)
    }

    fun decode(raw: String): ReaderNoteRequest? = runCatching {
        val reader = SavedText(raw)
        val version = reader.readInt()
        if (version !in 1..VERSION) return null
        ReaderNoteRequest(
            bookId = reader.readString(),
            startWord = reader.readInt(),
            endWordExclusive = reader.readInt(),
            initialExcerpt = reader.readString(),
            initialIsQuote = reader.readInt() != 0,
            noteId = reader.readNullableString(),
            highlightId = reader.readNullableString(),
            marksWords = version > 1 && reader.readInt() != 0,
            categoryId = if (version > 2) reader.readNullableString() else null,
            standaloneDraftId = if (version > 3) reader.readNullableString() else null,
        )
    }.getOrNull()

    private fun StringBuilder.appendString(value: String) {
        append(value.length).append(':').append(value).append(';')
    }

    private fun StringBuilder.appendNullableString(value: String?) {
        if (value == null) append("-1;") else appendString(value)
    }
}
