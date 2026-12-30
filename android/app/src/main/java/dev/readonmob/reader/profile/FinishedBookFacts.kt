package dev.readonmob.reader.profile

import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.NotePaperTone
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.library.BookRow
import dev.readonmob.reader.library.BookShape
import java.time.Instant
import java.time.ZoneId

/** The newest finished reading of a book. [firstDay] is null when it began and ended on one day. */
internal data class LastReading(val firstDay: Long?, val lastDay: Long, val millis: Long?, val times: Int)

internal object FinishedBookFacts {
    /** Room for a paper tab between two books, and for the last one's tab at the right edge. */
    const val GAP = 25f
    const val TAB_ROOM = 9f

    /** Two rows. The rest opens when the reader asks for it. */
    const val AT_FIRST = 7

    private val IN_A_ROW = listOf(3, 4)
    private val ORDINARY = BookShape(words = 80_000)

    fun lastReading(finishes: List<ClassifiedFinish>, bookId: String, zone: ZoneId): LastReading? {
        val readings = finishes.map { it.run }.filter { it.bookId == bookId }
        val last = readings.maxWithOrNull(compareBy({ it.finishedAtMillis }, { it.runId })) ?: return null
        fun day(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toEpochDay()
        val end = day(last.finishedAtMillis)
        return LastReading(day(last.startedAtMillis).takeIf { it < end }, end, last.activeMillis.takeIf { it > 0 }, readings.size)
    }

    /**
     * Rows of three and four take turns, and a longer book is a larger one. Each row fills [room]. A row with fewer books
     * leaves the empty places free, so the last book does not grow.
     */
    fun shelves(books: List<BookShape>, room: Float): List<BookRow> {
        val rows = ArrayList<BookRow>()
        var start = 0
        while (start < books.size) {
            val places = IN_A_ROW[rows.size % IN_A_ROW.size]
            val end = minOf(start + places, books.size)
            fun standing(book: BookShape, scale: Float) = Hardcover.standing(Hardcover.relativeSize(book.words) * scale, book.words, book.ratio)
            val whole = (0 until places).sumOf { standing(books.getOrNull(start + it) ?: ORDINARY, 1f).span.toDouble() }.toFloat()
            val scale = (room - GAP * (places - 1)) / whole
            rows += BookRow(start until end, books.subList(start, end).map { standing(it, scale) })
            start = end
        }
        return rows
    }

    /** The words saved in this book, in the book's order. Each has only its meanings from this book. */
    fun words(vocabulary: List<VocabularyEntity>, bookId: String): List<SavedWord> =
        WordCounts.entries(vocabulary.filter { it.bookId == bookId })
            .sortedWith(compareBy({ word -> word.records.minOf { it.startWord ?: Int.MAX_VALUE } }, { it.records[0].createdAtMillis }))

    /**
     * The color of a mark without a category. A note with only a paper color takes the closest one, as in Notes, and a
     * note that never chose a color was shown on Butter.
     */
    fun color(markerId: String?, paperTone: String?, marked: Boolean): HighlightMarker =
        if (marked) HighlightMarker.fromId(markerId) ?: HighlightMarker.STONE
        else when (NotePaperTone.fromId(paperTone)) {
            NotePaperTone.MINT -> HighlightMarker.SAGE
            NotePaperTone.POWDER -> HighlightMarker.SKY
            NotePaperTone.BLUSH -> HighlightMarker.ROSE
            NotePaperTone.LAVENDER -> HighlightMarker.LILAC
            NotePaperTone.PLAIN -> HighlightMarker.STONE
            NotePaperTone.BUTTER, null -> HighlightMarker.HONEY
        }
}
