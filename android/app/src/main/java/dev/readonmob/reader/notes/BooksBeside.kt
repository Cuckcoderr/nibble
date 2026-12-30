package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.CoverLook
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.LocalCoverLooks
import dev.readonmob.reader.StandingBook
import dev.readonmob.reader.data.BookEntity
import java.io.File

/** Where a book stands in a list of its slips. In [above] the book has a line of its own and the slips use the full width. */
internal data class BookPlace(val cover: Dp, val column: Dp, val above: Boolean) {
    /** Where the slips start. */
    val slipStart: Dp get() = if (above) EDGE else EDGE + column
}

private val EDGE = 28.dp

/** A thick book or a wide cover shrinks to leave this much before the slips. */
private val BEFORE_SLIPS = 8.dp

/** Large text needs the width of the screen, so the book gets smaller and then moves above its slips. */
@Composable
internal fun bookPlace(cover: Dp, column: Dp): BookPlace {
    val text = LocalDensity.current.fontScale
    val narrow = LocalConfiguration.current.screenWidthDp <= 360
    return when {
        text >= 1.99f -> BookPlace(cover, column, above = true)
        text >= 1.29f && narrow -> BookPlace(56.dp, column - (cover - 56.dp), above = false)
        else -> BookPlace(cover, column, above = false)
    }
}

/** What a list needs to draw its books. [ratio] is the height of each cover divided by its width. */
internal class BookArt(val coverFile: (String) -> File, val ratio: Map<String, Float>) {
    fun fit(bookId: String, look: CoverLook, place: BookPlace): Hardcover.Fit {
        val fit = Hardcover.standing(place.cover.value, look.words, ratio[bookId] ?: Hardcover.ORDINARY_RATIO)
        val room = (place.column - BEFORE_SLIPS).value
        return if (fit.span <= room) fit else fit.copy(fit.width * room / fit.span, fit.height * room / fit.span, fit.unit * room / fit.span, fit.pages * room / fit.span)
    }
}

@Composable
internal fun BesideBook(book: BookEntity, art: BookArt, place: BookPlace, modifier: Modifier = Modifier) {
    val look = LocalCoverLooks.current[book.id] ?: CoverLook(book.wordCount, 0f)
    val fit = remember(book.id, look.words, art, place) { art.fit(book.id, look, place) }
    StandingBook(art.coverFile(book.id), book.id, book.title, book.author, look, fit, modifier)
}

/** About as many rows as a phone shows at once. */
private const val ROWS_AT_FIRST = 5

/** A row of the list belongs to the book at [book]. [first] and [last] say where that book's rows start and end. */
internal class BesideRow(val book: Int, val first: Boolean, val last: Boolean)

/**
 * The books behind a list of their rows. A book stays at the top while its rows scroll past, and the next book pushes it away.
 * The places are read while placing, so scrolling does not compose anything until another book comes into view. The rows
 * read the books aloud, so nothing here speaks. [top] is the space above the first row, and [gap] the space after a book.
 */
@Composable
internal fun BooksBeside(
    list: LazyListState,
    rows: List<BesideRow>,
    top: Dp,
    gap: Dp,
    modifier: Modifier = Modifier,
    book: @Composable (Int) -> Unit,
) {
    val seen by remember(list, rows) {
        derivedStateOf {
            val items = list.layoutInfo.visibleItemsInfo.mapNotNull { rows.getOrNull(it.index)?.book }
            // Before the list has a place on the screen, the books of its first rows are ready, so they come with those rows.
            items.ifEmpty { rows.drop(list.firstVisibleItemIndex).take(ROWS_AT_FIRST).map { it.book } }.let {
                if (it.isEmpty()) IntRange.EMPTY else it.first()..it.last()
            }
        }
    }
    Layout(
        content = { for (index in seen) key(index) { Box { book(index) } } },
        modifier = modifier.fillMaxSize().clipToBounds(),
    ) { books, constraints ->
        val drawn = books.map { it.measure(Constraints()) }
        val shown = seen
        layout(constraints.maxWidth, constraints.maxHeight) {
            val items = list.layoutInfo.visibleItemsInfo
            drawn.forEachIndexed { n, placeable ->
                val own = items.filter { rows.getOrNull(it.index)?.book == shown.first + n }
                val first = own.firstOrNull() ?: return@forEachIndexed
                val last = own.last()
                val start = if (rows[first.index].first) first.offset.coerceAtLeast(0) else 0
                val end = if (rows[last.index].last) last.offset + last.size - gap.roundToPx() else Int.MAX_VALUE
                placeable.placeRelative(EDGE.roundToPx(), top.roundToPx() + minOf(start, end - placeable.height))
            }
        }
    }
}
