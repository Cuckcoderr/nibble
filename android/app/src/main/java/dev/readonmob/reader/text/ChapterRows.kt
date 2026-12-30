package dev.readonmob.reader.text

import kotlin.math.roundToInt

/** One chapter in the list. [title] is null when the book gives none. [finished] chapters come before the saved place. */
internal data class ChapterRow(
    val index: Int,
    val number: Int,
    val title: String?,
    val minutes: Int,
    val finished: Boolean,
    val saved: Boolean,
    val onPage: Boolean,
)

internal fun chapterRows(chapters: List<TextChapter>, onPage: Int, saved: Int, wordsPerMinute: Double): List<ChapterRow> {
    val savedAt = chapters.indexOfFirst { it.index == saved }
    return chapters.mapIndexed { at, chapter ->
        ChapterRow(
            index = chapter.index,
            number = chapter.index + 1,
            title = stripRedundantChapterPrefix(chapter.index + 1, chapter.title),
            minutes = (chapter.wordCount / wordsPerMinute).roundToInt().coerceAtLeast(1),
            finished = at < savedAt,
            saved = at == savedAt,
            onPage = chapter.index == onPage,
        )
    }
}

/**
 * Links the strip beside the chapters to the list. A share runs from 0 at the first chapter to 1 after the last one. A row
 * is the first one in view. The list opens at [openRow] with the thumb on [savedShare], and [lastRow] is as far as it scrolls.
 */
internal class ChapterStrip(val savedShare: Float, openRow: Int, private val lastRow: Int) {
    private val openRow = openRow.coerceIn(0, lastRow.coerceAtLeast(0))

    fun shareAt(row: Float): Float = when {
        lastRow <= 0 -> savedShare
        row < openRow -> savedShare * row / openRow
        openRow == lastRow -> savedShare
        else -> savedShare + (1 - savedShare) * (row - openRow) / (lastRow - openRow)
    }.coerceIn(0f, 1f)

    fun rowAt(share: Float): Float = when {
        lastRow <= 0 -> 0f
        share < savedShare -> openRow * share / savedShare
        savedShare >= 1f -> openRow.toFloat()
        else -> openRow + (lastRow - openRow) * (share - savedShare) / (1 - savedShare)
    }.coerceIn(0f, lastRow.coerceAtLeast(0).toFloat())

    companion object {
        /**
         * How many rows stand above the saved chapter when the list opens. Four, as in the picture, or fewer in a low window
         * and with large text, so the saved chapter is always in view. [height] is the list in dp.
         */
        fun rowsAbove(height: Float, fontScale: Float): Int = ((height - SAVED_ROW * fontScale) / (TWO_LINE_ROW * fontScale)).toInt().coerceIn(0, 4)

        private const val SAVED_ROW = 74f
        private const val TWO_LINE_ROW = 64f

        /** The saved place in the whole book, counted in chapters as the list is. */
        fun savedShare(chapters: List<TextChapter>, savedChapter: Int, savedWord: Int): Float {
            val at = chapters.indexOfFirst { it.index == savedChapter }.coerceAtLeast(0)
            val chapter = chapters.getOrNull(at) ?: return 0f
            val within = (savedWord - chapter.wordStart).toFloat() / chapter.wordCount.coerceAtLeast(1)
            return (at + within.coerceIn(0f, 1f)) / chapters.size
        }
    }
}
