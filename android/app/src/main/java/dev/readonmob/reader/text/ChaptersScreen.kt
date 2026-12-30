package dev.readonmob.reader.text

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.PanelBack
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.RoundEnd
import dev.readonmob.reader.RoundEndTabs
import dev.readonmob.reader.TappedViews
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.beside
import dev.readonmob.reader.data.BookmarkEntity
import dev.readonmob.reader.dragDownToClose
import dev.readonmob.reader.rememberPanelDrag
import dev.readonmob.reader.rememberReaderHaptics
import dev.readonmob.reader.solidRoundEnd
import dev.readonmob.reader.tokens
import kotlin.math.ceil
import kotlin.math.roundToInt

private enum class ChaptersTab { CHAPTERS, BOOKMARKS }

/** The chapters of the open book and the reader's bookmarks in it. It covers the page and keeps the reader's bottom bar. */
@Composable
internal fun ChaptersScreen(
    state: TextReaderState.Ready,
    bookmarks: List<BookmarkEntity>,
    sentenceAt: suspend (Int) -> String?,
    onClose: () -> Unit,
    onChapter: (Int) -> Unit,
    onBookmark: (Int) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    onRestoreBookmark: (BookmarkEntity) -> Unit,
    onBackToPlace: () -> Unit,
    bar: @Composable () -> Unit,
    bookmarksFirst: Boolean = false,
) {
    var tab by rememberSaveable { mutableStateOf(if (bookmarksFirst) ChaptersTab.BOOKMARKS else ChaptersTab.CHAPTERS) }
    val drag = rememberPanelDrag(onClose, leaves = true)
    PanelBack(drag)
    var removed by rememberSaveable(stateSaver = RemovedSaver) { mutableStateOf(RemovedBookmarks()) }
    LaunchedEffect(bookmarks) { removed = removed.reconcile(bookmarks) }
    val name = stringResource(R.string.reader_chapters)
    Column(
        Modifier
            .dragDownToClose(drag)
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) { detectTapGestures { } }
            .semantics { paneTitle = name },
    ) {
        ClosePageBar(title = state.bookTitle, below = 1.dp, onClose = onClose)
        RoundEndTabs(
            tabs = listOf(ChaptersTab.CHAPTERS to name, ChaptersTab.BOOKMARKS to stringResource(R.string.reader_bookmarks)),
            selected = tab,
            onSelect = { tab = it },
            modifier = Modifier.besideSideBars().padding(start = 22.dp, bottom = 16.dp),
            small = true,
        )
        TappedViews(tab, Modifier.weight(1f).besideSideBars()) { view, _ ->
            when (view) {
                ChaptersTab.CHAPTERS -> ChapterList(state, onChapter)
                ChaptersTab.BOOKMARKS -> BookmarkList(
                    state = state,
                    rows = removed.rows(bookmarks),
                    sentenceAt = sentenceAt,
                    onOpen = onBookmark,
                    onDelete = {
                        removed = removed.remove(it)
                        onDeleteBookmark(it.id)
                    },
                    onUndo = {
                        removed = removed.undo(it)
                        onRestoreBookmark(it)
                    },
                    onUndoOver = { removed = removed.forget(it) },
                    onBackToPlace = onBackToPlace,
                )
            }
        }
        bar()
    }
}

private val RemovedSaver = Saver<RemovedBookmarks, ArrayList<Any?>>({ it.save() }, { RemovedBookmarks.restore(it) })

@Composable
private fun ChapterList(state: TextReaderState.Ready, onChapter: (Int) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val rows = remember(state.chapters, state.chapterIndex, state.savedChapterIndex, state.wordsPerMinute) {
        chapterRows(state.chapters, state.chapterIndex, state.savedChapterIndex, state.wordsPerMinute)
    }
    val openRow = (rows.indexOfFirst { it.saved } - ChapterStrip.rowsAbove(maxHeight.value, LocalDensity.current.fontScale)).coerceAtLeast(0)
    val list = rememberLazyListState(openRow)
    val numbers = numberColumn(rows)
    LazyColumn(
        Modifier.fillMaxSize().chapterListFade(MaterialTheme.colorScheme.background) { list.canScrollForward },
        list,
    ) {
        items(rows, key = { it.index }) { ChapterLine(it, numbers, state.settings.theme) { onChapter(it.index) } }
    }
    if (rows.size > 1) {
        val share = remember(state.chapters, state.savedChapterIndex, state.savedWord) {
            ChapterStrip.savedShare(state.chapters, state.savedChapterIndex, state.savedWord ?: 0)
        }
        Box(Modifier.fillMaxSize(), contentAlignment = AbsoluteAlignment.CenterRight) {
            BookStrip(rows, list, share, openRow, state.settings.theme.tokens())
        }
    }
}

private fun numberStyle() = ReaderType.ui(fontSize = 17.sp, lineHeight = 23.sp).fullLines()

/** One width for the numbers of all rows, so the names start in one line. Large text also gets more room to the name. */
@Composable
private fun numberColumn(rows: List<ChapterRow>): Dp {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.merge(numberStyle())
    val density = LocalDensity.current
    val digits = remember(rows) { rows.maxOfOrNull { it.number }?.toString()?.length ?: 1 }
    return remember(digits, style, density) {
        // Eight is the widest digit of the font.
        val widest = with(density) { measurer.measure("8".repeat(digits), style, maxLines = 1).size.width.toDp() }
        // As wide as in the picture while three digits fit there.
        if (widest + 3.dp <= 36.dp) 36.dp else widest + (6.dp * density.fontScale).coerceIn(6.dp, 12.dp)
    }
}

@Composable
private fun ChapterLine(row: ChapterRow, numbers: Dp, theme: AppTheme, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val faint = theme.tokens().neighbor
    val ink = if (row.saved) colors.onPrimary else if (row.finished) faint else colors.onSurface
    val title = row.title
    val stacked = LocalDensity.current.fontScale > 1.2f
    val time = stringResource(R.string.reader_chapter_minutes, row.minutes)
    val savedPlace = stringResource(R.string.reader_your_place)
    val detail = when {
        row.saved && stacked -> stringResource(R.string.reader_chapter_place_minutes, savedPlace, time)
        row.saved -> savedPlace
        stacked -> time
        else -> null
    }
    val chapter = chapterName(row.number, title)
    val spokenTime = pluralStringResource(R.plurals.reader_chapter_spoken_minutes, row.minutes, row.minutes)
    val spoken = stringResource(
        if (row.saved) R.string.reader_saved_chapter_spoken else R.string.reader_chapter_place_minutes, chapter, spokenTime,
    )
    val number = numberStyle()
    Row(
        modifier = Modifier
            .padding(start = 22.dp, end = 30.dp, bottom = if (row.saved) 6.dp else 0.dp)
            .fillMaxWidth()
            .heightIn(min = if (row.saved) 68.dp else 50.dp)
            .then(if (row.saved) Modifier.solidRoundEnd(colors.primary) else Modifier)
            .clip(RoundEnd)
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = spoken
                if (!row.saved && row.onPage) selected = true
            }
            .padding(start = 14.dp, end = 24.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(row.number.toString(), Modifier.width(numbers).then(if (detail != null) Modifier.align(Alignment.Top) else Modifier), ink, style = number)
        Column(Modifier.weight(1f)) {
            if (title != null) Text(
                text = title,
                color = ink,
                style = number.copy(fontWeight = if (row.onPage && !row.saved) FontWeight.Bold else FontWeight.Medium),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) Text(detail, color = if (row.saved) ink else faint, style = ReaderType.ui(fontSize = 15.sp, lineHeight = 20.sp).fullLines())
        }
        if (!stacked) Text(
            text = time,
            modifier = Modifier.padding(start = 12.dp),
            color = if (row.saved) ink else faint,
            style = ReaderType.ui(fontSize = 16.sp, lineHeight = 23.sp),
            maxLines = 1,
        )
    }
}

/**
 * The whole book beside the list, with the saved place filled in. Dragging it moves the list and names the chapter under the
 * thumb. TalkBack skips it, because the list holds the same chapters.
 */
@Composable
private fun BookStrip(rows: List<ChapterRow>, list: LazyListState, savedShare: Float, openRow: Int, mode: ReaderTokens.Mode) {
    val rowPx = with(LocalDensity.current) { 50.dp.toPx() }
    val inView by remember(list) { derivedStateOf { list.layoutInfo.viewportSize.height / rowPx } }
    val strip = remember(savedShare, openRow, inView, rows.size) { ChapterStrip(savedShare, openRow, ceil(rows.size - inView).toInt()) }
    var held by remember { mutableStateOf<Float?>(null) }
    val haptics = rememberReaderHaptics()
    val share by remember(strip) {
        derivedStateOf { held ?: strip.shareAt(list.firstVisibleItemIndex + list.firstVisibleItemScrollOffset / rowPx) }
    }
    val number = ReaderType.title(fontSize = 17.sp, lineHeight = 24.sp)
    BoxWithConstraints(
        Modifier
            .fillMaxHeight()
            .width(120.dp)
            .padding(top = 4.dp, bottom = 8.dp)
            .clearAndSetSemantics { },
    ) {
        val height = constraints.maxHeight.toFloat()
        fun chapterAt(at: Float) = (at * rows.size).toInt().coerceAtMost(rows.lastIndex)
        fun drag(y: Float) {
            val at = (y / height).coerceIn(0f, 1f)
            if (held?.let(::chapterAt) != chapterAt(at)) haptics.tick()
            held = at
            val row = strip.rowAt(at)
            list.requestScrollToItem(row.toInt(), ((row - row.toInt()) * rowPx).toInt())
        }
        Canvas(
            Modifier
                .align(AbsoluteAlignment.CenterRight)
                .fillMaxHeight()
                .width(30.dp)
                .pointerInput(strip) {
                    detectVerticalDragGestures(
                        onDragStart = { drag(it.y) },
                        onDragEnd = { held = null },
                        onDragCancel = { held = null },
                    ) { change, _ -> drag(change.position.y) }
                },
        ) {
            val wide = 5.dp.toPx()
            val left = size.width - 11.dp.toPx() - wide
            val round = CornerRadius(3.dp.toPx())
            drawRoundRect(mode.strip, Offset(left, 0f), Size(wide, size.height), round)
            drawRoundRect(mode.passed, Offset(left, 0f), Size(wide, size.height * savedShare), round)
            val thumb = Path().apply {
                val top = size.height * share - 17.dp.toPx()
                val right = size.width - 7.dp.toPx()
                val outer = CornerRadius(7.dp.toPx())
                addRoundRect(RoundRect(Rect(right - 13.dp.toPx(), top, right, top + 34.dp.toPx()), round, outer, outer, round))
            }
            drawPath(thumb, mode.blue)
        }
        held?.let { at ->
            val row = rows[chapterAt(at)]
            Text(
                text = row.number.toString(),
                modifier = Modifier
                    .align(AbsoluteAlignment.TopRight)
                    .absoluteOffset { IntOffset(-30.dp.roundToPx(), (height * at - 20.dp.toPx()).roundToInt()) }
                    .solidRoundEnd(mode.blue)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                color = mode.onBlue,
                style = number,
            )
        }
    }
}
