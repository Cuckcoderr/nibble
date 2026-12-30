package dev.readonmob.reader.notes

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.JournalCoverFace
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.JournalPlace
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One entry shown inside a journal book, in its list and in the entry reader. */
@Immutable
internal data class JournalEntryCard(
    val id: String,
    val sectionId: String,
    val reflection: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long = createdAtMillis,
    val noteId: String? = null,
    val bookId: String? = null,
    val bookTitle: String? = null,
    val bookAuthor: String? = null,
    val startWord: Int? = null,
    val excerpt: String? = null,
    val linkedNoteBody: String? = null,
    val isOrphanedLink: Boolean = false,
    val marker: HighlightMarker = HighlightMarker.SKY,
) {
    /** The first line shown in the inside-cover contents list. */
    val headline: String
        get() = firstLine(reflection) ?: firstLine(excerpt) ?: firstLine(linkedNoteBody) ?: ""

    val isLinked: Boolean
        get() = bookTitle != null || !excerpt.isNullOrBlank() || !linkedNoteBody.isNullOrBlank() || isOrphanedLink

    private fun firstLine(text: String?): String? =
        text?.lineSequence()?.map(String::trim)?.firstOrNull { it.isNotEmpty() }
}

/** A recoverable draft belonging to a journal book. */
@Immutable
internal data class JournalDraftCard(
    val id: String,
    val sectionId: String,
    val sectionName: String,
    val preview: String,
    val updatedAtMillis: Long,
)

/**
 * Plain display model for one journal book (one section), decoupled from Room entities until storage lands.
 * Fields mirror `JournalLook` in the storage specification (cloth).
 */
@Immutable
internal data class JournalBookCard(
    val sectionId: String,
    val name: String,
    val cloth: String = "navy",
    val entries: List<JournalEntryCard> = emptyList(),
    /** Optional explicit entry count when entries are paged or summarized. Defaults to [entries].size. */
    val totalEntries: Int = entries.size,
    /** Earliest entry timestamp shown as "since 3 January". Defaults to the oldest entry in [entries]. */
    val firstEntryMillis: Long? = entries.minOfOrNull { it.createdAtMillis },
    /** Total written words across the book's entries; drives shelf size and page thickness. */
    val totalWords: Int = entries.sumOf { countWords(it.reflection) },
    /** Optional relative visual scale weight (0.5..1.0) overriding word-based sizing when supplied. */
    val sizeWeight: Float? = null,
    /** Optional equivalent word count for page thickness when supplied. */
    val thicknessWords: Int? = null,
    /** Where the reader put it, or null for its usual place. */
    val place: JournalPlace? = null,
) {
    val entryCount: Int get() = maxOf(totalEntries, entries.size)
}

internal fun countWords(text: String): Int {
    var count = 0
    var inWord = false
    for (ch in text) {
        if (ch.isWhitespace()) {
            inWord = false
        } else if (!inWord) {
            inWord = true
            count++
        }
    }
    return count
}

internal object JournalBookAppearance {
    private val ANY_COLOR = Regex("#[0-9A-F]{6}")

    /** One of the six names, or any other color as #RRGGBB. */
    fun clothArgb(id: String): Int = ReaderTokens.JournalCloth.cloths[id]
        ?: if (ANY_COLOR.matches(id)) id.drop(1).toInt(16) or (0xFF shl 24) else ReaderTokens.JournalCloth.NAVY

    /** How a color from the wheel is stored. */
    fun clothOf(argb: Int): String = "#%06X".format(Locale.ROOT, argb and 0xFFFFFF)

    /** Darker board color for the open-book spread border (about 0.8x the cloth color, matching round 36). */
    fun boardRimColor(clothId: String): Color {
        val c = clothArgb(clothId)
        val r = ((c shr 16 and 0xFF) * 0.80f).roundToInt().coerceIn(0, 255)
        val g = ((c shr 8 and 0xFF) * 0.80f).roundToInt().coerceIn(0, 255)
        val b = ((c and 0xFF) * 0.81f).roundToInt().coerceIn(0, 255)
        return Color(red = r, green = g, blue = b)
    }

    fun coverFace(cloth: String) = JournalCoverFace(clothArgb(cloth))
}

/** One row of standing journal books sharing a baseline. Sizes are in dp. */
internal data class JournalShelfRow(
    val indices: IntRange,
    val fits: List<Hardcover.Fit>,
) {
    val height: Float = fits.maxOfOrNull { it.height } ?: 0f
}

/**
 * Lays out journal cloth books on baselines, matching docs/design/identity/boards/round-36-build.py:
 * 30 dp side margins, 16 dp between books, 30 dp between rows, alternating 2-book and 3-book rows.
 */
internal object JournalBookRows {
    const val GAP = 16f
    const val ROW_GAP = 30f
    const val EDGE = 30f
    const val MAX_SINGLE_WIDTH = 226f
    const val TALLEST = 360f

    private val TWO_RHYTHM = listOf(1.0f, 0.60f)
    private val THREE_RHYTHM = listOf(0.78f, 0.62f, 0.50f)

    /** Equivalent word count for hardcover thickness: scales smoothly for journal length. */
    fun equivalentWords(book: JournalBookCard): Int {
        book.thicknessWords?.let { return it.coerceIn(8_000, 350_000) }
        val fromWords = book.totalWords * 20
        val fromEntries = book.entryCount * 2_850
        return maxOf(fromWords, fromEntries).coerceIn(14_000, 260_000)
    }

    fun layout(books: List<JournalBookCard>, screenWidth: Float): List<JournalShelfRow> {
        if (books.isEmpty()) return emptyList()
        val room = (screenWidth - 2f * EDGE).coerceAtLeast(120f)
        if (books.size == 1) {
            val words = equivalentWords(books[0])
            val unitSpan = Hardcover.standing(1f, words, Hardcover.ORDINARY_RATIO).span
            val maxCover = min(MAX_SINGLE_WIDTH, room / unitSpan)
            val width = min(maxCover, TALLEST / Hardcover.ORDINARY_RATIO)
            return listOf(JournalShelfRow(0..0, listOf(Hardcover.standing(width, words, Hardcover.ORDINARY_RATIO))))
        }

        val maxWords = books.maxOf { maxOf(it.totalWords, it.entryCount * 120) }.coerceAtLeast(1)
        val uniform = books.all { it.totalWords == books[0].totalWords && it.entryCount == books[0].entryCount }
        val rows = ArrayList<JournalShelfRow>()
        var start = 0
        var rowIndex = 0
        while (start < books.size) {
            val template = if (rowIndex % 2 == 0) TWO_RHYTHM else THREE_RHYTHM
            val count = min(template.size, books.size - start)
            val slice = books.subList(start, start + count)
            val factors = slice.mapIndexed { i, book ->
                book.sizeWeight?.coerceIn(0.45f, 1.15f)
                    ?: if (uniform) template[i]
                    else {
                        val weight = maxOf(book.totalWords, book.entryCount * 120)
                        (0.22f + 0.78f * sqrt((weight.toFloat() / maxWords).coerceIn(0f, 1f))).coerceIn(0.50f, 1.0f)
                    }
            }
            val wordsList = slice.map(::equivalentWords)
            // Pad missing slots on an incomplete last row with an ordinary neighbor so a lone last book does not stretch wide.
            val allFactors = factors + template.drop(count)
            val allWords = wordsList + List(template.size - count) { 40_000 }
            val unitSum = allFactors.indices.sumOf { i ->
                Hardcover.standing(allFactors[i], allWords[i], Hardcover.ORDINARY_RATIO).span.toDouble()
            }.toFloat()
            val gaps = GAP * (template.size - 1)
            val rawScale = ((room - gaps) / unitSum).coerceAtLeast(10f)
            val maxFactor = factors.maxOf { it }
            val scale = min(rawScale, TALLEST / (maxFactor * Hardcover.ORDINARY_RATIO))
            val fits = slice.indices.map { i ->
                Hardcover.standing(factors[i] * scale, wordsList[i], Hardcover.ORDINARY_RATIO)
            }
            rows += JournalShelfRow(start until (start + count), fits)
            start += count
            rowIndex += 1
        }
        return rows
    }
}

/** Consistent date strings across Inside Cover ("19 December", "3 January") and Writing ("Tuesday 22 December"). */
internal object JournalDates {
    private val dayMonth = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)
    private val dayMonthYear = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
    private val shortDayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val shortDayMonthYear = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val weekdayDayMonth = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
    private val weekdayDayMonthYear = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)

    fun entryListDate(millis: Long, nowYear: Int = LocalDate.now().year, zone: ZoneId = ZoneId.systemDefault()): String {
        val date = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        return date.format(if (date.year == nowYear) dayMonth else dayMonthYear)
    }

    fun coverDate(
        millis: Long,
        short: Boolean,
        nowYear: Int? = null,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val date = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        val format = if (date.year == nowYear) {
            if (short) shortDayMonth else dayMonth
        } else {
            if (short) shortDayMonthYear else dayMonthYear
        }
        return date.format(format)
    }

    fun writeHeaderDate(millis: Long, nowYear: Int = LocalDate.now().year, zone: ZoneId = ZoneId.systemDefault()): String {
        val date = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        return date.format(if (date.year == nowYear) weekdayDayMonth else weekdayDayMonthYear)
    }
}
