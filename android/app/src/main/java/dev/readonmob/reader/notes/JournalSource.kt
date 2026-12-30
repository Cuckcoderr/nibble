package dev.readonmob.reader.notes

import dev.readonmob.reader.data.BookCategories
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.of

/** The passage an entry is about. A highlight without a note has no [noteId], and the entry keeps the marked words themselves. */
internal data class JournalSource(val noteId: String?, val bookId: String, val startWord: Int, val excerpt: String?)

internal fun JournalSource.matches(item: SlipItem): Boolean =
    if (noteId != null) item.note?.id == noteId
    else item.note == null && item.bookId == bookId && item.startWord == startWord

internal fun NoteEntity.asSource() = JournalSource(id, bookId, startWord, excerpt)

/** Null when the words of a highlight cannot be read, because then there is nothing to show in the entry. */
internal fun SlipItem.asSource(words: String): JournalSource? =
    note?.asSource() ?: if (words.isBlank()) null else JournalSource(null, bookId, startWord, words)

/** The place of a passage in its book. A highlight has no other name that an entry could keep. */
internal data class PassageStart(val bookId: String, val word: Int)

internal fun List<HighlightEntity>.byStart(): Map<PassageStart, HighlightEntity> = associateBy { PassageStart(it.bookId, it.startWord) }

/** Where the entry's passage starts when it came from a highlight, and not from a note. */
internal val JournalEntryEntity.highlightStart: PassageStart?
    get() = if (noteId == null && bookId != null && startWord != null) PassageStart(bookId, startWord) else null

/** The entry was about a note that is gone. A passage that is still highlighted in the book lost nothing. */
internal fun JournalEntryEntity.lostItsNote(marks: Map<PassageStart, HighlightEntity>): Boolean =
    noteId == null && (bookId != null || excerpt != null) && highlightStart !in marks

/** The color that a highlight without a note has in Notes. */
internal fun HighlightEntity.colorInNotes(categories: BookCategories): HighlightMarker =
    categories.forBook(bookId).of(null, this)?.color ?: HighlightMarker.fromId(markerId) ?: HighlightMarker.STONE
