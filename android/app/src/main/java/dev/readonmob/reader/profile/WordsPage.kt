package dev.readonmob.reader.profile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.HideKeyboardOnDrag
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.text.besideSideBars

/** From this text size on, the words are a plain list. */
private const val LIST_TEXT = 1.6f

/** What stands on the page: a line of words, or the open word in its band. */
private sealed interface WallRow {
    val key: String

    data class Line(val words: List<SavedWord>, val sizes: List<Float>) : WallRow {
        override val key get() = "line-" + words[0].key
    }

    data class Open(val word: SavedWord, val size: Float) : WallRow {
        override val key get() = "open"
    }
}

/** Every saved word, and the more often the reader has met one, the larger it is. */
@Composable
internal fun WordsPage(state: SavedWords, onBack: () -> Unit, actions: WordActions) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var finding by rememberSaveable { mutableStateOf(false) }
    val field = rememberTextFieldState()
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(field) { snapshotFlow { field.text.toString() }.collect { query = it } }
    val shown = remember(state.words, query) { WordCounts.matching(state.words, query) }
    val opened = open?.takeIf { key -> shown.any { it.key == key } }
    fun closeFind() {
        finding = false
        field.clearText()
    }
    BackHandler(finding || opened != null) { if (opened != null) open = null else closeFind() }

    Column(Modifier.fillMaxSize().besideSideBars().imePadding()) {
        val saved = pluralStringResource(R.plurals.words_saved, state.words.size, state.words.size)
        WordsHeader(
            title = if (finding && query.isNotBlank()) stringResource(R.string.words_found, shown.size, state.words.size) else saved,
            longest = saved,
            onBack = onBack,
            onFind = if (finding || state.words.isEmpty()) null else ({ finding = true }),
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val list = rememberLazyListState()
            HideKeyboardOnDrag(list)
            when {
                shown.isEmpty() -> ProfileMessage(stringResource(if (state.words.isEmpty()) R.string.words_none else R.string.words_no_match), ProfileEdge.padding(top = 25.dp))
                LocalDensity.current.fontScale >= LIST_TEXT -> WordList(state, shown, list, actions.onOpenWord)
                else -> Wall(state, shown, opened, list, actions) { key -> open = key.takeIf { it != opened } }
            }
        }
        if (finding) FindField(field, onClose = ::closeFind)
    }
}

/** True if a title centered on the page keeps 8 dp to the Find button, which ends 24 dp from the right edge. */
internal fun titleFitsBeside(page: Dp, title: Dp, find: Dp): Boolean = title <= page - (maxOf(find, 48.dp) + 32.dp) * 2

/**
 * Back, the title and Find. A title that does not fit between them takes a line of its own. [longest] is the title without a
 * search. It decides the line, so nothing moves while the reader types in Find.
 */
@Composable
private fun WordsHeader(title: String, longest: String, onBack: () -> Unit, onFind: (() -> Unit)?) {
    val measurer = rememberTextMeasurer()
    val style = ReaderType.title(16.sp, 22.sp)
    val find = stringResource(R.string.words_find)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 5.dp)) {
        val beside = with(LocalDensity.current) {
            fun width(text: String) = measurer.measure(text, style, maxLines = 1).size.width.toDp()
            titleFitsBeside(maxWidth, width(longest), width(find))
        }
        val heading: @Composable (Modifier) -> Unit = {
            Text(title, it.semantics { heading() }, MaterialTheme.colorScheme.onSurface, style = style.fullLines())
        }
        Column {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                Row(Modifier.align(Alignment.BottomStart)) { ProfileBack(onBack) }
                if (beside) Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) { heading(Modifier) }
                if (onFind != null) {
                    WordButton(
                        find, onFind, Modifier.align(Alignment.BottomEnd).padding(end = 28.dp),
                        MaterialTheme.colorScheme.onSurfaceVariant, style = style, contentAlignment = Alignment.CenterEnd,
                    )
                }
            }
            if (!beside) heading(Modifier.padding(horizontal = 28.dp))
        }
    }
}

/** Puts the last item at the foot of the page while everything fits. */
private object FootLast : Arrangement.Vertical {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        var top = 0
        sizes.forEachIndexed { i, size ->
            outPositions[i] = if (i == sizes.lastIndex) maxOf(top, totalSize - size) else top
            top += size
        }
    }
}

@Composable
private fun Wall(state: SavedWords, words: List<SavedWord>, opened: String?, list: LazyListState, actions: WordActions, onTap: (String) -> Unit) {
    val density = LocalDensity.current
    val fonts = LocalFontFamilyResolver.current
    val widths = state.widths ?: remember(fonts) { WordWidths(fonts) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = (maxWidth.value.coerceAtMost(READABLE.value) - 48f) / density.fontScale
        val rows = remember(words, state.counts, widths, opened, room, density.fontScale) { wallRows(words, state.counts, widths, opened, room, 48f / density.fontScale) }
        KeepPlace(rows, opened, list, with(density) { (BAND_TOP - 9).dp.roundToPx() })
        LazyColumn(
            Modifier.fillMaxSize(), list, verticalArrangement = FootLast,
            contentPadding = PaddingValues(top = if (opened == null) 20.dp else 0.dp, bottom = if (opened == null) 42.dp else (maxHeight - (BAND_TOP + 300).dp).coerceAtLeast(42.dp)),
        ) {
            items(rows, key = { it.key }, contentType = { it::class }) { row ->
                when (row) {
                    is WallRow.Line -> WordLine(row, state, quiet = opened != null, onTap)
                    is WallRow.Open -> OpenWord(row.word, state, row.size, actions) { onTap(row.word.key) }
                }
            }
            if (opened == null) {
                item("closing") {
                    ProfileMessage(
                        stringResource(if (state.counting) R.string.words_counting else R.string.words_bigger),
                        Modifier.padding(start = 28.dp, end = 28.dp, top = 40.dp).widthIn(max = 320.dp * density.fontScale),
                    )
                }
            }
        }
    }
}

/** The open band starts at most this far below the header, so the words before it stay in view. 9 dp of it are the room over the band. */
private const val BAND_TOP = 188

private fun wallRows(words: List<SavedWord>, counts: Map<String, WordCount>, widths: WordWidths, opened: String?, room: Float, touchWidth: Float): List<WallRow> {
    fun size(word: SavedWord): Float {
        val size = WordCounts.size(counts[word.key]?.weight ?: 0)
        val width = widths.of(word.spelling, size)
        return if (width > room) size * room / width else size
    }

    fun lines(part: List<SavedWord>): List<WallRow> {
        val sizes = part.map(::size)
        return WordWall.lines(part.mapIndexed { i, word -> maxOf(widths.of(word.spelling, sizes[i]), touchWidth) }, room).map { WallRow.Line(part.slice(it), sizes.slice(it)) }
    }
    val at = words.indexOfFirst { it.key == opened }
    if (at < 0) return lines(words)
    val large = OPEN_SIZE.coerceAtMost(OPEN_SIZE * (room - 20f) / widths.of(words[at].spelling, OPEN_SIZE, WordWall.OPEN_SPACING))
    return lines(words.subList(0, at)) + WallRow.Open(words[at], large) + lines(words.subList(at + 1, words.size))
}

private const val OPEN_SIZE = 44f

/** The first word on the screen stays there when the sizes change. An opened word comes into view, and closing it moves nothing. */
@Composable
private fun KeepPlace(rows: List<WallRow>, opened: String?, list: LazyListState, bandTop: Int) {
    val last = remember { arrayOfNulls<Any>(2) }
    @Suppress("UNCHECKED_CAST") val before = last[0] as List<WallRow>?
    if (before === rows) return
    val wasOpen = last[1] as String?
    last[0] = rows
    last[1] = opened
    if (before == null) return
    fun line(key: String) = rows.indexOfFirst { row -> if (row is WallRow.Line) row.words.any { it.key == key } else (row as WallRow.Open).word.key == key }
    val target = opened ?: wasOpen
    if (opened != wasOpen && target != null) {
        val at = line(target)
        if (at >= 0) list.requestScrollToItem(at, -bandTop)
        return
    }
    val first = when (val row = before.getOrNull(list.firstVisibleItemIndex)) {
        is WallRow.Line -> row.words[0].key
        is WallRow.Open -> row.word.key
        null -> return
    }
    val at = line(first)
    if (at >= 0) list.requestScrollToItem(at, list.firstVisibleItemScrollOffset)
}

/** Puts the first line on [baseline], even when the letters could reach above the top. The line above leaves room for them. */
private fun Modifier.onBaseline(baseline: Dp) = layout { measurable, constraints ->
    val text = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    layout(text.width, constraints.maxHeight) { text.place(0, baseline.roundToPx() - text[FirstBaseline]) }
}

@Composable
private fun WordLine(line: WallRow.Line, state: SavedWords, quiet: Boolean, onTap: (String) -> Unit) {
    val scale = LocalDensity.current.fontScale
    val lineHeight = if (quiet) 54f else 62f
    val above = WordWall.above(lineHeight, line.sizes.max())
    val height = above + WordWall.below(lineHeight)
    val color = if (quiet) MaterialTheme.colorScheme.fact else MaterialTheme.colorScheme.onSurface
    Row(Modifier.padding(start = 28.dp).height(height.dp * scale), Arrangement.spacedBy(WordWall.GAP.dp * scale)) {
        line.words.forEachIndexed { i, word ->
            val said = listOfNotNull(word.spelling, metLine(word, state)).joinToString(", ")
            Text(
                word.spelling,
                Modifier.height(height.dp * scale).widthIn(min = 48.dp)
                    .clickable(onClickLabel = stringResource(R.string.words_open), role = Role.Button) { onTap(word.key) }
                    .semantics { contentDescription = said }
                    .onBaseline(above.dp * scale),
                style = wordStyle(line.sizes[i], color), maxLines = 1, softWrap = false,
            )
        }
    }
}

@Composable
private fun wordStyle(size: Float, color: Color): TextStyle =
    if (WordWall.large(size)) ReaderType.bookWord(size.sp, (size * 1.25f).sp, WordWall.SPACING.sp, color)
    else ReaderType.book(size.sp, (size * 1.25f).sp, color = color).copy(letterSpacing = WordWall.SPACING.sp)

@Composable
private fun WordList(state: SavedWords, words: List<SavedWord>, list: LazyListState, onOpen: (String) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(top = 12.dp, bottom = 42.dp)) {
        items(words, key = { it.key }) { word ->
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(word.key) }.padding(horizontal = 28.dp, vertical = 10.dp).widthIn(max = READABLE)) {
                Text(word.spelling, style = wordStyle(23f, MaterialTheme.colorScheme.onSurface))
                QuietLines(listOfNotNull(word.records.firstOrNull()?.let { WordCounts.meaning(it.definition).text }, metLine(word, state)))
            }
        }
        if (state.counting) item("closing") { ProfileMessage(stringResource(R.string.words_counting), ProfileEdge.padding(top = 20.dp)) }
    }
}

/** "Met 9 times in 3 books". Null until the count is complete. */
@Composable
internal fun metLine(word: SavedWord, state: SavedWords): String? {
    if (word.key !in state.ready) return null
    return when (val met = state.counts[word.key]?.met) {
        is Met.Times -> pluralStringResource(R.plurals.words_met_books, met.times, met.times, met.books)
        is Met.InOneBook -> state.books[met.bookId]?.let { stringResource(R.string.words_met_one, it.title) }
        Met.Nowhere, null -> null
    }
}

/** "Once more before Emma ends", for an open word. */
@Composable
internal fun aheadLine(word: SavedWord, state: SavedWords): String? {
    val ahead = state.counts[word.key]?.ahead?.takeIf { word.key in state.ready } ?: return null
    val book = state.books[ahead.bookId]?.title ?: return null
    return when {
        ahead.nearTheEnd -> stringResource(R.string.words_ahead_end, book)
        ahead.places == 1 -> stringResource(R.string.words_ahead_once, book)
        ahead.places == 2 -> stringResource(R.string.words_ahead_twice, book)
        else -> stringResource(R.string.words_ahead_times, ahead.places, book)
    }
}
