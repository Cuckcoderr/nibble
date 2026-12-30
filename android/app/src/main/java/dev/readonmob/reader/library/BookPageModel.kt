package dev.readonmob.reader.library

import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.data.of
import dev.readonmob.reader.text.ReadingCreditTracker
import dev.readonmob.reader.text.TextChapter
import kotlin.math.ceil

/** What the reader saved in one book. */
internal data class BookRecords(
    val notes: List<NoteEntity> = emptyList(),
    val highlights: List<HighlightEntity> = emptyList(),
    val words: List<VocabularyEntity> = emptyList(),
    val journal: List<JournalEntryEntity> = emptyList(),
)

/** One highlight, one note, or a highlight with the note written on it. A split highlight has [parts] in reading order. */
internal data class BookMark(
    val id: String,
    val startWord: Int,
    val highlight: HighlightEntity?,
    val note: NoteEntity?,
    val parts: List<HighlightEntity> = listOfNotNull(highlight),
)

/** A paper tab at the edge of the pages. [place] is the share of the book before it, from 0 to 1. */
internal data class PaperTab(val place: Float, val markerId: String)

/** Where the reader is in the whole book. [minutesLeft] is the time to the end of its last chapter. */
internal data class BookPlace(val chapter: Int, val chapters: Int, val minutesLeft: Int)

internal object BookPageModel {
    /** Everything marked in the book, in reading order. Changing a color can split one mark into parts, and it still counts once. */
    fun marks(notes: List<NoteEntity>, highlights: List<HighlightEntity>): List<BookMark> {
        val noteById = notes.associateBy { it.id }
        val used = HashSet<String>()
        val marked = highlights.sortedBy { it.startWord }.groupBy { it.originalMarkId }.values.map { parts ->
            // Two marks can share a note. The note then stands with the first one.
            val note = parts.firstNotNullOfOrNull { noteById[it.noteId] }?.takeIf { used.add(it.id) }
            BookMark(parts.first().id, parts.first().startWord, parts.first(), note, parts)
        }
        val alone = notes.filter { it.id !in used }.map { BookMark(it.id, it.startWord, null, it) }
        return (marked + alone).sortedWith(compareBy({ it.startWord }, { it.id }))
    }

    /** A highlight keeps its own color. A note without one takes its category's color, or none when it has no category. */
    fun markColor(mark: BookMark, categories: List<BookCategory>): HighlightMarker? =
        if (mark.highlight != null) HighlightMarker.fromId(mark.highlight.markerId)
        else categories.of(mark.note, null)?.color

    fun tabs(highlights: List<HighlightEntity>, wordCount: Int): List<PaperTab> {
        if (wordCount <= 0) return emptyList()
        return highlights.sortedBy { it.startWord }
            .map { PaperTab((it.startWord / wordCount.toFloat()).coerceIn(0f, 1f), it.markerId) }
            .distinct()
    }

    /**
     * Leaves out the cover, contents and other pages without the book's own text, so chapter 41 is the one the author
     * numbered 41. Uses only the saved place and the reader's speed, so it says nothing about reading credit.
     */
    fun place(chapters: List<TextChapter>, word: Int, wordsPerMinute: Double): BookPlace? {
        val read = chapters.filterNot(ReadingCreditTracker::isStructuralChapter).ifEmpty { chapters }
        if (read.isEmpty()) return null
        val at = read.indexOfLast { it.wordStart <= word }.coerceAtLeast(0)
        val wordsLeft = read.sumOf { (it.wordStart + it.wordCount - maxOf(word, it.wordStart)).coerceAtLeast(0) }
        return BookPlace(at + 1, read.size, ceil(wordsLeft / wordsPerMinute).toInt().coerceAtLeast(1))
    }
}
