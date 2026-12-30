package dev.readonmob.reader.library

import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.text.TextChapter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** The chapter with the most marks. */
internal data class MarkedChapter(val number: Int, val title: String?)

/**
 * How one reading of a book went, for the page that opens when it is finished. Every book gets the same page. A part that is
 * null or 0 is left out.
 */
internal data class FinishFacts(
    val firstDay: Long,
    val lastDay: Long,
    val millis: Long,
    val wordsPerMinute: Int?,
    val marks: Int,
    val mostMarked: MarkedChapter?,
    val notes: Int,
    val words: Int,
    val journalPages: Int,
    /** Which reading of this book it was. */
    val time: Int,
    val booksThisYear: Int,
) {
    val days: Long get() = lastDay - firstDay + 1

    companion object {
        /** Outside these the clock or the credit says nothing about how the reader reads. */
        private val PACE = 40..1_000
        private const val MINUTE = 60_000L
        private const val MARKS_TO_COMPARE = 3

        /** Null until the book has a finished reading. [runs] are those of the whole library, and [credited] the words read in the newest one. */
        fun of(
            bookId: String,
            runs: List<ReadingRunEntity>,
            credited: Int,
            records: BookRecords,
            chapters: List<TextChapter>,
            zone: ZoneId,
        ): FinishFacts? {
            val finished = runs.filter { it.finishedAtMillis != null }
            val run = finished.newestOf(bookId) ?: return null
            val end = checkNotNull(run.finishedAtMillis)
            // A phone whose clock was changed can say that a reading ended before it began.
            val during = minOf(run.startedAtMillis, end)..end
            fun day(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
            val year = day(end).year
            val marks = BookPageModel.marks(emptyList(), records.highlights).filter { it.parts.minOf { part -> part.createdAtMillis } in during }
            return FinishFacts(
                firstDay = day(during.first).toEpochDay(),
                lastDay = day(end).toEpochDay(),
                millis = run.activeMillis,
                wordsPerMinute = if (run.activeMillis < MINUTE) null else (credited * MINUTE.toDouble() / run.activeMillis).roundToInt().takeIf { it in PACE },
                marks = marks.size,
                mostMarked = mostMarked(marks, chapters),
                notes = records.notes.count { it.body.isNotBlank() && it.createdAtMillis in during },
                words = records.words.count { it.createdAtMillis in during },
                journalPages = records.journal.count { it.createdAtMillis in during },
                time = finished.count { it.bookId == bookId },
                booksThisYear = finished.filter { day(checkNotNull(it.finishedAtMillis)).year == year }.distinctBy { it.bookId }.size,
            )
        }

        /** Null when too few marks are there to compare, or when two chapters share the first place. */
        private fun mostMarked(marks: List<BookMark>, chapters: List<TextChapter>): MarkedChapter? {
            val counts = marks.groupingBy { mark -> chapters.indexOfLast { it.wordStart <= mark.startWord } }.eachCount().filterKeys { it >= 0 }
            val most = counts.maxByOrNull { it.value } ?: return null
            if (most.value < MARKS_TO_COMPARE || counts.values.count { it == most.value } > 1) return null
            return MarkedChapter(most.key + 1, chapters[most.key].title)
        }
    }
}

/** The reading of a book that was finished last. */
internal fun List<ReadingRunEntity>.newestOf(bookId: String): ReadingRunEntity? =
    filter { it.bookId == bookId && it.finishedAtMillis != null }.maxWithOrNull(compareBy({ it.finishedAtMillis }, { it.id }))
