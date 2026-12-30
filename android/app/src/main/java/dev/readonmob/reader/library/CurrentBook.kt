package dev.readonmob.reader.library

import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.text.TextChapter
import kotlin.math.ceil

/** Where the reader is in the current book. [minutesLeft] is the time to the end of this chapter, not of the book. */
internal data class ChapterPlace(val title: String?, val number: Int, val minutesLeft: Int)

internal object CurrentBook {
    /** Picks the current book: the last book opened here, else the newest run with a saved place. */
    fun <T> choose(
        items: List<T>,
        lastOpenedId: String?,
        idOf: (T) -> String,
        hasPlace: (T) -> Boolean,
        startedAt: (T) -> Long,
    ): T? = items.firstOrNull { idOf(it) == lastOpenedId }
        ?: items.filter(hasPlace).maxByOrNull(startedAt)

    /**
     * Puts the current book first and leaves the others in their order. It is the last book opened here. A reader who has
     * not opened one yet gets the newest run with a saved place.
     */
    fun first(unfinished: List<LibraryBookItem>, lastOpenedId: String?): List<LibraryBookItem> {
        val current = choose(
            unfinished,
            lastOpenedId,
            idOf = { it.book.id },
            hasPlace = { it.activeResumeWord != null },
            startedAt = { it.activeStartedAtMillis ?: 0L },
        ) ?: return unfinished
        return listOf(current) + unfinished.filter { it.book.id != current.book.id }
    }

    /** Uses only the saved place and the reader's own speed, so it says nothing about reading credit. */
    fun chapterPlace(chapters: List<TextChapter>, word: Int, wordsPerMinute: Double): ChapterPlace? {
        if (chapters.isEmpty()) return null
        val at = chapters.indexOfLast { it.wordStart <= word }.coerceAtLeast(0)
        val chapter = chapters[at]
        val wordsLeft = (chapter.wordStart + chapter.wordCount - word).coerceAtLeast(1)
        return ChapterPlace(chapter.title?.trim()?.ifEmpty { null }, chapter.index + 1, ceil(wordsLeft / wordsPerMinute).toInt().coerceAtLeast(1))
    }
}
