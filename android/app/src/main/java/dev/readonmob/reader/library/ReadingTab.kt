package dev.readonmob.reader.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines

/** From the bottom of the tabs' touch area to the tallest book, so that books start 118 below the top of the screen. */
internal val BOOKS_TOP = 22.dp
internal val BOOKS_BOTTOM = 30.dp

private const val PLACE_TOP = 50f
private const val PLACE_LINE = 21f

/** Unfinished books in mixed sizes. The current book is the largest and has its chapter and time left beside it. */
@Composable
internal fun ReadingTab(ready: LibraryUiState.Ready, place: ChapterPlace?, listState: LazyListState, actions: ShelfActions, bottom: Dp = 0.dp) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screenWidth = maxWidth.value
        val books = ready.currentlyReading
        val rows = remember(books, ready.coverRatios, screenWidth) {
            BookRows.reading(books.map { it.shape(ready.coverRatios) }, screenWidth)
        }
        val copies = remember(ready.allBooks) { copyNumbers(ready.allBooks) }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = BOOKS_TOP, bottom = BOOKS_BOTTOM + bottom),
            verticalArrangement = Arrangement.spacedBy(BookRows.ROW_GAP.dp),
        ) {
            items(rows, key = { books[it.indices.first].book.id }, contentType = { it.books.size }) { row ->
                Box {
                    Row(
                        Modifier.padding(start = BookRows.EDGE.dp).height(row.height.dp),
                        horizontalArrangement = Arrangement.spacedBy(BookRows.GAP.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        row.indices.forEachIndexed { i, index ->
                            val item = books[index]
                            ShelfBook(item, row.books[i], copies[item.book.id], actions)
                        }
                    }
                    if (row.indices.first == 0 && place != null) CurrentPlace(place, row, screenWidth)
                }
            }
        }
    }
}

/**
 * Sits in the space above the second book. The time is never cut. With large text it takes a second line, and the place
 * moves up to make room. When large text would cut the chapter name there, both stand below the row instead.
 */
@Composable
private fun CurrentPlace(place: ChapterPlace, row: BookRow, screenWidth: Float) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val start = BookRows.EDGE + row.books[0].span + BookRows.GAP
    val width = screenWidth - BookRows.EDGE - start + 16f
    val free = row.height - (row.books.getOrNull(1)?.height ?: 0f)
    val time = timeLeft(place.minutesLeft)
    val timeStyle = ReaderType.ui(fontSize = 16.sp, lineHeight = PLACE_LINE.sp).fullLines()
    val timeLines = remember(time, width, density) {
        if (measurer.measure(time, timeStyle, softWrap = false, density = density).size.width > width * density.density) 2 else 1
    }
    fun lines(top: Float) = ((free - 8f - top) / (PLACE_LINE * density.fontScale)).toInt()
    val top = if (lines(PLACE_TOP) > timeLines) PLACE_TOP else 0f
    val chapterLines = (lines(top) - timeLines).coerceAtMost(3)
    val chapter = place.title ?: stringResource(R.string.books_chapter_number, place.number)
    val chapterStyle = ReaderType.ui(fontSize = 16.sp, lineHeight = PLACE_LINE.sp, fontWeight = FontWeight.Medium).fullLines()
    val below = remember(chapter, width, chapterLines, density) {
        density.fontScale > 1f && (chapterLines <= 0 || measurer.measure(
            chapter, chapterStyle, constraints = Constraints(maxWidth = with(density) { width.dp.roundToPx() }), density = density,
        ).lineCount > chapterLines)
    }
    if (below) {
        // Padding, not an offset, so the row grows and the next row makes room.
        Column(Modifier.padding(start = BookRows.EDGE.dp, top = (row.height + 8f).dp, end = BookRows.EDGE.dp).fillMaxWidth()) {
            Text(chapter, color = MaterialTheme.colorScheme.onSurface, style = chapterStyle, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(text = time, style = timeStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else Column(Modifier.offset(start.dp, top.dp).width(width.dp).heightIn(max = free.dp)) {
        if (chapterLines > 0) {
            Text(
                text = chapter,
                style = chapterStyle,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = chapterLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(text = time, style = timeStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = timeLines)
    }
}

@Composable
internal fun timeLeft(minutes: Int): String = when {
    minutes < 60 -> stringResource(R.string.books_minutes_left, minutes)
    minutes % 60 == 0 -> stringResource(R.string.books_hours_left, minutes / 60)
    else -> stringResource(R.string.books_hours_minutes_left, minutes / 60, minutes % 60)
}
