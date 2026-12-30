package dev.readonmob.reader

import dev.readonmob.reader.data.LibraryBookItem
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * What a cover shows about its book. [place] is the share of the book before the saved place, from 0 to 1.
 * It comes from the saved word and never from reading credit.
 */
internal data class CoverLook(val words: Int, val place: Float) {
    /** Steps of half a percent. Only a book at its start is 0, and only a finished book is 200. */
    val placeStep: Int
        get() = when {
            place <= 0f -> 0
            place >= 1f -> PLACE_STEPS
            else -> (place * PLACE_STEPS).roundToInt().coerceIn(1, PLACE_STEPS - 1)
        }

    /** The same look with the place rounded, so tiny moves do not redraw the book. */
    val drawn: CoverLook get() = copy(place = placeStep / PLACE_STEPS.toFloat())

    companion object {
        private const val PLACE_STEPS = 200

        /** A book whose length and place are not known here: average thickness and full color. */
        val Unknown = CoverLook(words = 80_000, place = 1f)
    }
}

internal fun LibraryBookItem.coverLook(): CoverLook = CoverLook(
    words = book.wordCount,
    place = when {
        isFinished -> 1f
        book.wordCount <= 0 -> 0f
        // A reader can stand on the last word without having finished.
        else -> ((activeResumeWord ?: 0) / book.wordCount.toFloat()).coerceIn(0f, 0.999f)
    },
)

/** The straight-on hardcover book. All lengths come from one unit, which is 1/110 of an ordinary cover's width. */
internal object Hardcover {
    const val BOARD = 1.5f
    const val PAGE_RECESS = 1.9f
    const val BACK_BOARD = 1.3f
    private const val UNITS = 110f
    private const val BOARDS = BOARD + PAGE_RECESS + BACK_BOARD
    const val ORDINARY_RATIO = 1.5f
    private const val MOST_WORDS = 600_000

    /** Books up to this length share one cover size. Longer ones need a little of it for their pages. */
    private const val SHARED_SIZE_WORDS = 350_000

    /** Thickness of the pages in units. */
    fun thickness(words: Int): Float = 3.2f + 0.034f * words.coerceIn(0, MOST_WORDS) / 1000f

    /** Cover width of a book next to others on a shelf that shows long books larger. */
    fun relativeSize(words: Int): Float = 78f + 44f * min(1f, max(0, words) / 330_000f)

    data class Fit(val width: Float, val height: Float, val unit: Float, val pages: Float) {
        /** From the spine to the back board. */
        val span: Float get() = width + pages + BOARDS * unit

        /** The width an ordinary cover has at this scale. */
        val coverWidth: Float get() = unit * UNITS
    }

    /**
     * Fits a book into a space. [ratio] is the cover's own height divided by its width, which never changes.
     * Covers of other shapes get the area of an ordinary cover, so a square book does not tower over its neighbors.
     */
    fun fit(maxWidth: Float, maxHeight: Float, words: Int, ratio: Float): Fit {
        val pageUnits = thickness(words)
        val ordinaryWidth = maxWidth * UNITS / (UNITS + BOARDS + max(pageUnits, thickness(SHARED_SIZE_WORDS)))
        val unit = ordinaryWidth / UNITS
        val width = ordinaryWidth * sqrt(ORDINARY_RATIO / ratio)
        val book = Fit(width, width * ratio, unit, pageUnits * unit)
        val scale = min(1f, min(maxWidth / book.span, maxHeight / book.height))
        return Fit(book.width * scale, book.height * scale, book.unit * scale, book.pages * scale)
    }

    /** A cover never takes more than this many cover widths, so a very wide picture shrinks instead of filling the shelf. */
    private const val WIDEST = 1.5f

    /**
     * A book on a shelf. An ordinary cover is [coverWidth] wide and half as tall again. Every other shape keeps that height
     * and its own proportion. All sizes grow evenly with [coverWidth].
     */
    fun standing(coverWidth: Float, words: Int, ratio: Float): Fit {
        val unit = coverWidth / UNITS
        val height = min(coverWidth * ORDINARY_RATIO, coverWidth * WIDEST * ratio)
        return Fit(height / ratio, height, unit, thickness(words) * unit)
    }

    /** The turning page between color and gray. It starts at [x], and its middle stands [bulge] further right. */
    data class PageEdge(val x: Float, val bulge: Float)

    /** The bulge covers two thirds of its own box, so the straight part moves back and the colored area equals [place]. */
    fun pageEdge(width: Float, place: Float): PageEdge {
        val bulge = min(0.1f * width, min(place, 1 - place) * width)
        return PageEdge(place * width - bulge * 2 / 3, bulge)
    }
}
