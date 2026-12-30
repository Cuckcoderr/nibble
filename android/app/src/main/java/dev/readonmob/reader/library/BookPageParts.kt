package dev.readonmob.reader.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.StandingBook
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.coverLook
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.profile.fact
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DAY_MONTH_YEAR = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)

private const val COVER = 172f
private const val SMALLEST_COVER = 128f

/** The approved picture sets the title at 32. A title this long would push everything else off the screen. */
private const val LONG_TITLE = 48

/** The cover with its paper tabs, the reader's place beside it, then title and author. */
@Composable
internal fun BookPageTop(
    item: LibraryBookItem,
    coverFile: File,
    coverRatio: Float,
    tabs: List<PaperTab>,
    place: BookPlace?,
    presentation: BookDetailsPresentation,
) {
    val book = item.book
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val chapter = placeLabel(place, presentation)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth.value
        Column {
            val one = remember(book.wordCount, coverRatio) { Hardcover.standing(1f, book.wordCount, coverRatio).span }
            val chapterWidth = chapter?.let {
                with(density) { measurer.measure(it, style = ReaderType.title(18.sp, 24.sp), maxLines = 1, softWrap = false).size.width.toDp().value }
            } ?: 0f
            val room = (width - 28 - 20 - 16 - chapterWidth) / one
            val beside = room >= SMALLEST_COVER && density.fontScale < 1.3f
            val cover = if (beside) room.coerceAtMost(COVER) else COVER.coerceAtMost((width - 56 - PAPER_TAB_OUT) / one)
            val fit = remember(cover, book.wordCount, coverRatio) { Hardcover.standing(cover, book.wordCount, coverRatio) }
            val picture: @Composable () -> Unit = {
                StandingBook(coverFile, book.id, book.title, book.author, remember(item) { item.coverLook() }, fit, Modifier.paperTabs(tabs, fit))
            }
            if (beside) {
                Row(Modifier.padding(start = 28.dp, end = 16.dp).height((cover * Hardcover.ORDINARY_RATIO).dp), verticalAlignment = Alignment.Bottom) {
                    picture()
                    if (chapter != null) PlaceWords(chapter, place, presentation, Modifier.padding(start = 20.dp, bottom = 17.dp))
                }
            } else {
                Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp)) {
                    picture()
                }
            }
            Column(Modifier.padding(start = 28.dp, end = 28.dp, top = 24.dp, bottom = 18.dp)) {
                val long = book.title.length > LONG_TITLE
                Text(
                    text = book.title,
                    modifier = Modifier.semantics { heading() },
                    style = ReaderType.title(fontSize = if (long) 24.sp else 32.sp, lineHeight = if (long) 30.sp else 38.sp)
                        .copy(letterSpacing = (-0.6).sp).fullLines(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                book.author?.takeIf { it.isNotBlank() }?.let { Quiet(it, 17, 24, color = MaterialTheme.colorScheme.fact) }
            }
            if (!beside && chapter != null) {
                PlaceWords(chapter, place, presentation, Modifier.padding(start = 28.dp, end = 28.dp, top = 10.dp, bottom = 28.dp))
            }
        }
    }
}

@Composable
private fun placeLabel(place: BookPlace?, presentation: BookDetailsPresentation): String? =
    when (presentation.status) {
        BookReadingStatus.FINISHED_ONCE -> stringResource(R.string.details_finished_count_one)
        BookReadingStatus.FINISHED_MANY -> stringResource(R.string.details_finished_count_many, presentation.finishedRunCount)
        BookReadingStatus.FINISHED -> stringResource(R.string.library_status_finished)
        BookReadingStatus.READING -> place?.let { stringResource(R.string.book_page_chapter, it.chapter, it.chapters) }
    }

@Composable
private fun PlaceWords(chapter: String, place: BookPlace?, presentation: BookDetailsPresentation, modifier: Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(chapter, color = MaterialTheme.colorScheme.onSurface, style = ReaderType.title(fontSize = 18.sp, lineHeight = 24.sp).fullLines())
        if (presentation.status == BookReadingStatus.READING && place != null) Quiet(timeLeft(place.minutesLeft), 16, 23, color = MaterialTheme.colorScheme.fact)
    }
}

/** A name on the left and what it holds on the right. [expanded] is null for a row that opens nothing in place. */
@Composable
internal fun BookPageRow(label: String, value: String, onClick: (() -> Unit)?, expanded: Boolean? = null, adaptToWidth: Boolean = false) {
    val said = expanded?.let { stringResource(if (it) R.string.book_page_open else R.string.book_page_closed) }
    val labelStyle = ReaderType.title(fontSize = 17.sp, lineHeight = 24.sp)
    val valueStyle = ReaderType.ui(fontSize = 17.sp, lineHeight = 24.sp)
    val row = Modifier.fillMaxWidth()
        .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
        .semantics(mergeDescendants = true) { if (said != null) stateDescription = said }
        .heightIn(min = 49.dp)
        .padding(horizontal = 28.dp, vertical = 4.dp)
    if (adaptToWidth) {
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        BoxWithConstraints(row) {
            val availableWidth = maxWidth - 16.dp
            val widths = measurer.measure(label, style = labelStyle, softWrap = false).size.width +
                measurer.measure(value, style = valueStyle, softWrap = false).size.width
            if (density.fontScale >= 1.3f || widths > with(density) { availableWidth.roundToPx() }) {
                Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(label, color = MaterialTheme.colorScheme.onSurface, style = labelStyle)
                    Text(value, color = MaterialTheme.colorScheme.fact, style = valueStyle)
                }
            } else {
                Row(Modifier.fillMaxWidth().align(Alignment.Center), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(label, color = MaterialTheme.colorScheme.onSurface, style = labelStyle)
                    Text(value, color = MaterialTheme.colorScheme.fact, style = valueStyle)
                }
            }
        }
        return
    }
    Row(
        row,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurface, style = labelStyle)
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.fact,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = valueStyle,
        )
    }
}

/** Mark as finished or Read it again, with what the app knows about earlier readings. */
@Composable
internal fun BookPageActions(presentation: BookDetailsPresentation, onMarkFinished: () -> Unit, onReread: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp)) {
        if (presentation.showMarkFinishedAction) WordButton(stringResource(R.string.reader_mark_finished), onMarkFinished)
        if (presentation.showRereadAction) {
            WordButton(stringResource(R.string.book_page_reread), onReread)
            Quiet(stringResource(R.string.book_page_reread_note), 16, 23)
        }
        if (presentation.showReadingHistory) {
            val times = if (presentation.finishedRunCount == 1) {
                stringResource(R.string.details_finished_count_one)
            } else {
                stringResource(R.string.details_finished_count_many, presentation.finishedRunCount)
            }
            val zone = ZoneId.systemDefault()
            val first = presentation.firstFinishedAtMillis?.let { at ->
                remember(at, zone) { Instant.ofEpochMilli(at).atZone(zone).toLocalDate().format(DAY_MONTH_YEAR) }
            }
            Box(Modifier.padding(top = 12.dp)) {
                Quiet(if (first == null) times else stringResource(R.string.book_page_history, times, first), 16, 23)
            }
        }
    }
}

@Composable
internal fun finishDate(millis: Long): String {
    val zone = ZoneId.systemDefault()
    return remember(millis, zone) { Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().format(DAY_MONTH_YEAR) }
}

@Composable
internal fun Quiet(text: String, size: Int, line: Int, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text, modifier, color,
        style = ReaderType.ui(fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight.Normal).fullLines(),
    )
}
