package dev.readonmob.reader.data

import dev.readonmob.reader.text.TextSourcePosition
import dev.readonmob.reader.text.TextSourceRange
import dev.readonmob.reader.text.WordRange
import org.json.JSONArray
import org.json.JSONObject

internal enum class HighlightMarker(val id: String) {
    HONEY("honey"),
    SAGE("sage"),
    SKY("sky"),
    ROSE("rose"),
    LILAC("lilac"),
    TEAL("teal"),
    PEACH("peach"),
    STONE("stone");

    companion object {
        fun fromId(id: String?): HighlightMarker? =
            id?.trim()?.lowercase()?.let { normalized -> entries.firstOrNull { it.id == normalized } }
    }
}

internal enum class NotePaperTone(val id: String) {
    BUTTER("butter"),
    MINT("mint"),
    POWDER("powder"),
    BLUSH("blush"),
    LAVENDER("lavender"),
    PLAIN("plain");

    companion object {
        fun fromId(id: String?): NotePaperTone? =
            id?.trim()?.lowercase()?.let { normalized -> entries.firstOrNull { it.id == normalized } }
    }
}

internal enum class WritingDraftKind(val id: String) {
    NOTE("note"),
    JOURNAL_ENTRY("journal_entry");

    companion object {
        fun fromId(id: String?): WritingDraftKind? =
            id?.trim()?.lowercase()?.let { normalized -> entries.firstOrNull { it.id == normalized } }
    }
}

internal object AnnotationIds {
    val UUID_REGEX = Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")
    const val MAX_OPTION_ID_LENGTH = 64

    fun isValidUuid(id: String): Boolean = id.matches(UUID_REGEX)

    fun isValidOptionId(id: String): Boolean =
        id.isNotBlank() && id == id.trim() && id.length <= MAX_OPTION_ID_LENGTH
}

internal fun HighlightEntity.startPosition(): TextSourcePosition =
    TextSourcePosition(startChapterIndex, startBlockIndex, startCharOffset)

internal fun HighlightEntity.endPosition(): TextSourcePosition =
    TextSourcePosition(endChapterIndex, endBlockIndex, endCharOffset)

internal fun HighlightEntity.toTextSourceRange(): TextSourceRange = TextSourceRange(
    start = startPosition(),
    endExclusive = endPosition(),
    wordRange = WordRange(startWord, endWordExclusive),
)

internal fun HighlightEntity.overlapsCoordinates(start: TextSourcePosition, endExclusive: TextSourcePosition): Boolean =
    startPosition() < endExclusive && start < endPosition()

/** A picked category wins. A plain color keeps the category only while the color stays the same. */
internal fun HighlightEntity.categoryAfter(newMarkerId: String, pickedCategoryId: String?): String? =
    pickedCategoryId ?: categoryId.takeIf { markerId == newMarkerId }

internal sealed interface WritingDraftPayload {
    val payloadVersion: Int

    data class NoteDraft(
        val bookId: String,
        val startWord: Int,
        val endWordExclusive: Int,
        val excerpt: String?,
        val body: String,
        val categoryId: String?,
        val starred: Boolean,
        val isQuote: Boolean,
        val paperTone: String?,
        val linkedHighlightIds: List<String> = emptyList(),
        override val payloadVersion: Int = CURRENT_PAYLOAD_VERSION,
    ) : WritingDraftPayload

    data class JournalDraft(
        val sectionId: String,
        val noteId: String?,
        val bookId: String?,
        val startWord: Int?,
        val excerpt: String?,
        val reflection: String,
        override val payloadVersion: Int = CURRENT_PAYLOAD_VERSION,
        val selectionStart: Int? = null,
        val selectionEnd: Int? = null,
    ) : WritingDraftPayload

    companion object {
        const val CURRENT_PAYLOAD_VERSION = 1
    }
}

internal data class WritingDraftRecord(
    val id: String,
    val kind: WritingDraftKind,
    val targetId: String?,
    val updatedAtMillis: Long,
    val baseRevisionMillis: Long?,
    val payload: WritingDraftPayload,
)

internal object WritingDraftCodec {
    fun encode(payload: WritingDraftPayload): String = when (payload) {
        is WritingDraftPayload.NoteDraft -> JSONObject().apply {
            put("bookId", payload.bookId)
            put("startWord", payload.startWord)
            put("endWordExclusive", payload.endWordExclusive)
            put("excerpt", payload.excerpt ?: JSONObject.NULL)
            put("body", payload.body)
            put("categoryId", payload.categoryId ?: JSONObject.NULL)
            put("starred", payload.starred)
            put("isQuote", payload.isQuote)
            put("paperTone", payload.paperTone ?: JSONObject.NULL)
            put("linkedHighlightIds", JSONArray(payload.linkedHighlightIds))
        }.toString()
        is WritingDraftPayload.JournalDraft -> JSONObject().apply {
            put("sectionId", payload.sectionId)
            put("noteId", payload.noteId ?: JSONObject.NULL)
            put("bookId", payload.bookId ?: JSONObject.NULL)
            put("startWord", payload.startWord ?: JSONObject.NULL)
            put("excerpt", payload.excerpt ?: JSONObject.NULL)
            put("reflection", payload.reflection)
            put("selectionStart", payload.selectionStart)
            put("selectionEnd", payload.selectionEnd)
        }.toString()
    }

    fun decode(kind: WritingDraftKind, payloadVersion: Int, payloadJson: String): WritingDraftPayload? {
        if (payloadVersion != WritingDraftPayload.CURRENT_PAYLOAD_VERSION) return null
        return runCatching {
            val obj = JSONObject(payloadJson)
            when (kind) {
                WritingDraftKind.NOTE -> WritingDraftPayload.NoteDraft(
                    bookId = obj.getString("bookId"),
                    startWord = obj.getInt("startWord"),
                    endWordExclusive = obj.getInt("endWordExclusive"),
                    excerpt = obj.optNullableString("excerpt"),
                    body = obj.getString("body"),
                    categoryId = obj.optNullableString("categoryId"),
                    starred = obj.optBoolean("starred", false),
                    isQuote = obj.optBoolean("isQuote", false),
                    paperTone = obj.optNullableString("paperTone"),
                    linkedHighlightIds = obj.optJSONArray("linkedHighlightIds")?.let { arr ->
                        List(arr.length()) { arr.getString(it) }
                    }.orEmpty(),
                    payloadVersion = payloadVersion,
                )
                WritingDraftKind.JOURNAL_ENTRY -> WritingDraftPayload.JournalDraft(
                    sectionId = obj.getString("sectionId"),
                    noteId = obj.optNullableString("noteId"),
                    bookId = obj.optNullableString("bookId"),
                    startWord = if (!obj.has("startWord") || obj.isNull("startWord")) null else obj.getInt("startWord"),
                    excerpt = obj.optNullableString("excerpt"),
                    reflection = obj.getString("reflection"),
                    selectionStart = if (obj.isNull("selectionStart")) null else obj.getInt("selectionStart"),
                    selectionEnd = if (obj.isNull("selectionEnd")) null else obj.getInt("selectionEnd"),
                    payloadVersion = payloadVersion,
                )
            }
        }.getOrNull()
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (!has(key) || isNull(key)) null else getString(key)
}

internal data class DraftSaveRequest(
    val draftId: String,
    val kind: WritingDraftKind,
    val targetId: String?,
    val payload: WritingDraftPayload,
    val updatedAtMillis: Long,
    val baseRevisionMillis: Long? = null,
    val expectedDraftUpdatedAtMillis: Long? = null,
)

internal sealed interface DraftSaveResult {
    data class Saved(val draft: WritingDraftRecord) : DraftSaveResult
    data class StaleDraft(val currentUpdatedAtMillis: Long) : DraftSaveResult
    data class Invalid(val reason: String) : DraftSaveResult
}

internal data class NoteSaveRequest(
    val noteId: String,
    val bookId: String,
    val startWord: Int,
    val endWordExclusive: Int,
    val excerpt: String?,
    val body: String,
    val categoryId: String? = null,
    val starred: Boolean = false,
    val isQuote: Boolean = false,
    val paperTone: String? = null,
    val linkedHighlightIds: List<String> = emptyList(),
    val draftIdToClear: String? = null,
    val expectedBaseRevisionMillis: Long? = null,
    val nowMillis: Long,
)

internal sealed interface NoteSaveResult {
    data class Saved(val note: NoteEntity) : NoteSaveResult
    data class StaleRevision(val currentUpdatedAtMillis: Long) : NoteSaveResult
    data class Invalid(val reason: String) : NoteSaveResult
}

internal sealed interface NoteWithMarkResult {
    data class Saved(val note: NoteEntity, val mark: HighlightCommitResult.Applied) : NoteWithMarkResult
    data class NoteRefused(val reason: NoteSaveResult) : NoteWithMarkResult
    data class MarkRefused(val reason: HighlightCommitResult) : NoteWithMarkResult
}

internal data class JournalEntrySaveRequest(
    val entryId: String,
    val sectionId: String,
    val noteId: String? = null,
    val bookId: String? = null,
    val startWord: Int? = null,
    val excerpt: String? = null,
    val reflection: String,
    val draftIdToClear: String? = null,
    val expectedBaseRevisionMillis: Long? = null,
    val nowMillis: Long,
)

internal sealed interface JournalEntrySaveResult {
    data class Saved(val entry: JournalEntryEntity) : JournalEntrySaveResult
    data class StaleRevision(val currentUpdatedAtMillis: Long) : JournalEntrySaveResult
    data class Invalid(val reason: String) : JournalEntrySaveResult
}

internal data class DeletedNoteUndo(
    val note: NoteEntity,
    val linkedHighlightIds: List<String>,
    val linkedJournalEntryIds: List<String>,
    val drafts: List<WritingDraftEntity>,
)

internal enum class UndoNoteDeleteResult {
    Restored,
    AlreadyExists,
    BookMissing,
}
