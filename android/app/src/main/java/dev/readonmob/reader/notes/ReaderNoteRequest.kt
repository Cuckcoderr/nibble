package dev.readonmob.reader.notes

import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.NoteEntity

/** The source stays fixed when the reader edits the excerpt or writes a private note. */
internal data class ReaderNoteRequest(
    val bookId: String,
    val startWord: Int,
    val endWordExclusive: Int,
    val initialExcerpt: String,
    val initialIsQuote: Boolean = false,
    val noteId: String? = null,
    val highlightId: String? = null,
    /** The words are chosen on the page, so the note is saved together with a mark on them. */
    val marksWords: Boolean = false,
    /** Where a new note starts. Null, or a category the book no longer has, means the one used last. */
    val categoryId: String? = null,
    /** A standalone draft selected in Notes, even if its original highlight is gone. */
    val standaloneDraftId: String? = null,
)

internal fun HighlightEntity.noteRequest(linked: NoteEntity?, excerpt: String) = ReaderNoteRequest(
    bookId = bookId,
    startWord = linked?.startWord ?: startWord,
    endWordExclusive = linked?.endWordExclusive ?: endWordExclusive,
    initialExcerpt = linked?.excerpt ?: excerpt,
    initialIsQuote = linked?.isQuote ?: false,
    noteId = noteId,
    highlightId = id,
)
