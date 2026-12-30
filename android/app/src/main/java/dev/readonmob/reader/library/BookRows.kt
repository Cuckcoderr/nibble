package dev.readonmob.reader.library

import dev.readonmob.reader.Hardcover
import kotlin.math.min

/** What decides the size of a standing book. [ratio] is the cover's height divided by its width. */
internal data class BookShape(val words: Int, val ratio: Float = Hardcover.ORDINARY_RATIO)

/** Books that share one baseline. [indices] are their places in the list the row was made from. Sizes are in dp. */
internal data class BookRow(val indices: IntRange, val books: List<Hardcover.Fit>) {
    val height: Float = books.maxOfOrNull { it.height } ?: 0f
}

/** The row sizes of the approved Reading and Library pictures, and of the drawing of 25 December 2026 for the rows under the first. */
internal object BookRows {
    const val GAP = 16f
    const val ROW_GAP = 30f
    const val EDGE = 30f

    /** A wide screen leaves space beside the books rather than letting one book fill the height. */
    const val TALLEST = 380f

    private val LEAD = listOf(1f, 0.5f)

    /**
     * The rows under the first one, written by hand so that they look unplanned. No two are the same, and in rows that follow
     * each other the largest book never stands at the same edge. They start again after [REPEATS_AFTER] books.
     * The place in the list alone decides a book's size, so the page is the same on every visit.
     */
    internal val MIXED = listOf(
        listOf(0.72f, 0.52f, 1f), listOf(1f, 0.66f), listOf(0.54f, 1f), listOf(0.8f, 1f, 0.56f), listOf(1f, 0.62f, 0.84f),
        listOf(0.58f, 1f), listOf(1f, 0.8f, 0.54f), listOf(0.6f, 1f, 0.76f), listOf(1f, 0.52f), listOf(0.7f, 1f),
        listOf(1f, 0.54f, 0.7f), listOf(0.52f, 0.76f, 1f), listOf(1f, 0.74f), listOf(0.66f, 1f, 0.52f), listOf(0.86f, 0.6f, 1f),
        listOf(0.76f, 1f, 0.88f), listOf(1f, 0.56f), listOf(0.62f, 1f), listOf(1f, 0.7f, 0.86f), listOf(0.6f, 1f, 0.86f),
        listOf(0.8f, 1f), listOf(1f, 0.58f), listOf(0.56f, 1f, 0.66f),
    )
    internal val REPEATS_AFTER = MIXED.sumOf { it.size }
    private val ORDINARY = BookShape(words = 80_000)

    /** The current book leads at full size. After it come the [MIXED] rows, and each row fills the width. */
    fun reading(books: List<BookShape>, screenWidth: Float): List<BookRow> {
        val rows = ArrayList<BookRow>()
        var start = 0
        while (start < books.size) {
            val sizes = if (rows.isEmpty()) LEAD else MIXED[(rows.size - 1) % MIXED.size]
            val end = min(start + sizes.size, books.size)
            rows += fill(sizes, books.subList(start, end), start until end, screenWidth - 2 * EDGE)
            start = end
        }
        return rows
    }

    /** A named shelf. A longer book is a larger book, and the row scrolls sideways. [scale] is 1 in the Library. */
    fun shelf(books: List<BookShape>, scale: Float = 1f): BookRow =
        BookRow(books.indices, books.map { Hardcover.standing(Hardcover.relativeSize(it.words) * scale, it.words, it.ratio) })

    /** Empty places count as ordinary books, so the last book of a list does not grow to fill its row. */
    private fun fill(sizes: List<Float>, books: List<BookShape>, indices: IntRange, room: Float): BookRow {
        val whole = sizes.mapIndexed { i, size -> (books.getOrNull(i) ?: ORDINARY).let { Hardcover.standing(size, it.words, it.ratio) } }
        val toFill = (room - GAP * (sizes.size - 1)) / whole.fold(0f) { sum, book -> sum + book.span }
        val scale = min(toFill, TALLEST / whole.maxOf { it.height })
        return BookRow(indices, books.mapIndexed { i, book -> Hardcover.standing(sizes[i] * scale, book.words, book.ratio) })
    }
}
