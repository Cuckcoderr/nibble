package dev.readonmob.reader.notes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.readonmob.reader.ListScrollAnchor
import dev.readonmob.reader.NotesFilterMode
import dev.readonmob.reader.NotesFilterState
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.ReturnOriginBar
import dev.readonmob.reader.RoomAbovePage
import dev.readonmob.reader.StatusNoticeBanner
import dev.readonmob.reader.TappedViews
import dev.readonmob.reader.beside
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.rememberAnchoredLazyListState
import dev.readonmob.reader.rememberMotionSpec

private val ABOVE_FIRST = 6.dp
private val BETWEEN_SLIPS = 10.dp
private val AFTER_BOOK = 24.dp
private val WIDEST_SLIP = 560.dp

/** What the slips in Notes can do. The panel and TalkBack offer the same actions. */
internal class SlipActions(
    val open: (SlipItem) -> Unit,
    val hold: (SlipItem, BookEntity) -> Unit,
    val delete: (SlipItem) -> Unit,
    val named: (SlipItem, BookEntity) -> List<CustomAccessibilityAction>,
    val star: (SlipItem) -> Unit = {},
    val quote: (SlipItem) -> Unit = {},
    /** Goes on writing a draft. */
    val write: (SlipItem) -> Unit = {},
)

/** Every note and highlight beside its book. [list] is null until the first one is ready. [opened] is the slip whose panel is open. */
@Composable
internal fun NotesScreen(
    list: NotesList?,
    words: SlipWords,
    art: BookArt,
    filter: NotesFilterState,
    contentPadding: PaddingValues,
    actions: SlipActions,
    onFilter: (NotesFilterState) -> Unit,
    onOpenFilter: () -> Unit,
    panelOpen: Boolean = false,
    listAnchor: ListScrollAnchor = ListScrollAnchor(),
    onListAnchorChange: (ListScrollAnchor) -> Unit = {},
    focusedNoteId: String? = null,
    focusToken: Int = 0,
    onDismissFocus: () -> Unit = {},
    focusShown: Boolean = false,
    onFocusShown: () -> Unit = {},
    returnBackLabel: String? = null,
    onReturnBack: (() -> Unit)? = null,
    notice: @Composable () -> Unit = {},
    restoredKey: String? = null,
    onRestored: () -> Unit = {},
) {
    BackHandler(enabled = onReturnBack != null && !panelOpen) { onReturnBack?.invoke() }
    val rows = remember(list, filter) { list?.shown(filter).orEmpty() }.let { books -> remember(books) { books.rows() } }
    val state = rememberAnchoredLazyListState(listAnchor, hasContent = rows.isNotEmpty(), onListAnchorChange, resetKey = filter)
    val focusedKey = focusedNoteId?.let { "note:$it" }
    LaunchedEffect(focusedKey, focusToken, rows.isEmpty()) {
        // Back from a later passage must not go to that note again.
        val index = if (focusShown) -1 else rows.indexOfFirst { it.item.key == focusedKey }
        if (index >= 0) {
            state.scrollToItem(index)
            onFocusShown()
        }
    }
    LaunchedEffect(restoredKey, rows) {
        val index = if (restoredKey == null) -1 else rows.indexOfFirst { it.item.key == restoredKey }
        if (index >= 0) {
            if (state.layoutInfo.visibleItemsInfo.none {
                    it.index == index && it.offset >= state.layoutInfo.viewportStartOffset &&
                        it.offset + it.size <= state.layoutInfo.viewportEndOffset
                }
            ) state.scrollToItem(index)
            onRestored()
        }
    }
    // Focus goes back to the slip or the button that opened a panel.
    val opener = remember { FocusRequester() }
    var openedKey by remember { mutableStateOf<String?>(null) }
    var wasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(panelOpen) {
        if (wasOpen && !panelOpen) runCatching { opener.requestFocus() }
        wasOpen = panelOpen
    }

    Column(Modifier.fillMaxSize().padding(contentPadding)) {
        RoomAbovePage(contentPadding.calculateTopPadding())
        if (returnBackLabel != null && onReturnBack != null) {
            ReturnOriginBar(returnBackLabel, onReturnBack, Modifier.padding(horizontal = 28.dp))
        }
        if (filter.isFiltered && list != null) FilterRow(filter, list) { onFilter(NotesFilterState(filter.mode)) }
        if (focusedKey != null && list != null && list.books.none { book -> book.slips.any { it.key == focusedKey } }) {
            StatusNoticeBanner(
                message = stringResource(R.string.notes_missing_focused_note),
                modifier = Modifier.padding(horizontal = 28.dp),
                actionLabel = stringResource(R.string.import_dismiss),
                onAction = onDismissFocus,
            )
        }
        Box(Modifier.weight(1f)) {
            TappedViews(filter.mode, Modifier.fillMaxSize()) { view, isActive ->
                val seen = if (isActive) filter else filter.copy(mode = view)
                val books = remember(list, seen) { list?.shown(seen).orEmpty() }
                val shown = if (isActive) rows else remember(books) { books.rows() }
                when {
                    list == null -> Unit
                    shown.isEmpty() -> NothingHere(list, seen)
                    else -> Slips(
                        shown, books, placeBeside(state, isActive), words, art,
                        named = filter.selectedCategoryId == null,
                        outlined = focusedKey,
                        actions = actions,
                        modifier = Modifier.padding(top = if (filter.isFiltered) 6.dp else 16.dp),
                        opener = { key -> if (isActive && key == openedKey) Modifier.focusRequester(opener) else Modifier },
                        onHold = { row -> openedKey = row.item.key; actions.hold(row.item, row.book.book) },
                    )
                }
            }
            Box(Modifier.align(Alignment.BottomCenter)) { notice() }
        }
        NotesHeader(
            filter = filter,
            enabled = list != null && list.books.isNotEmpty(),
            onMode = { onFilter(filter.copy(mode = it)) },
            onOpenFilter = { openedKey = null; onOpenFilter() },
            filterButton = if (openedKey == null) Modifier.focusRequester(opener) else Modifier,
        )
    }
}

/** Only the open view uses [open]. The one that leaves stays at its place, and the one that comes in starts at the top. */
@Composable
private fun placeBeside(open: LazyListState, isActive: Boolean): LazyListState {
    val was = remember { booleanArrayOf(false) }
    val place = remember(isActive) {
        when {
            isActive -> open
            was[0] -> LazyListState(open.firstVisibleItemIndex, open.firstVisibleItemScrollOffset)
            else -> LazyListState()
        }
    }
    SideEffect { was[0] = isActive }
    return place
}

@Composable
private fun Slips(
    rows: List<SlipRow>,
    books: List<BookSlips>,
    state: LazyListState,
    words: SlipWords,
    art: BookArt,
    named: Boolean,
    outlined: String?,
    actions: SlipActions,
    modifier: Modifier,
    opener: (String) -> Modifier,
    onHold: (SlipRow) -> Unit,
) {
    val place = bookPlace(cover = 76.dp, column = 104.dp)
    val bin = rememberNoteBin()
    val move = rememberMotionSpec<IntOffset>(150)
    val fade = rememberMotionSpec<Float>(150)
    val background = MaterialTheme.colorScheme.background
    NoteBinPage(bin, modifier.fillMaxSize()) {
        if (!place.above) {
            BooksBeside(state, remember(rows) { rows.map { BesideRow(it.bookIndex, it.first, it.last) } }, ABOVE_FIRST, AFTER_BOOK) { index ->
                books.getOrNull(index)?.let { BesideBook(it.book, art, place) }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(top = ABOVE_FIRST, bottom = 32.dp)) {
            itemsIndexed(rows, key = { _, row -> row.item.key }, contentType = { _, row -> row.first }) { _, row ->
                val after = if (row.last) AFTER_BOOK else BETWEEN_SLIPS
                val alone = row.first && row.last && !place.above
                Box(Modifier.animateItem(fadeInSpec = fade, placementSpec = move, fadeOutSpec = fade).fillMaxWidth().zIndex(if (bin.key == row.item.key) 1f else 0f).padding(bottom = after).heightIn(min = if (alone) place.cover * 1.5f else 0.dp)) {
                    if (row.first && !place.above) {
                        Box(Modifier.matchParentSize()) {
                            Box(Modifier.padding(start = 28.dp).width(place.cover).fillMaxHeight().bookHeading(row.book))
                        }
                    }
                    Column {
                        if (row.first && place.above) {
                            BesideBook(row.book.book, art, place, Modifier.padding(start = 28.dp, bottom = 12.dp).bookHeading(row.book))
                        }
                        Box(Modifier.padding(start = place.slipStart, end = 24.dp).widthIn(max = WIDEST_SLIP).leavesFor(bin, row.item.key), propagateMinConstraints = true) {
                            Slip(row, words, named, row.item.key == outlined, actions, onHold, bin, opener(row.item.key), scrolling = { state.isScrollInProgress })
                        }
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(32.dp).drawWithCache {
            val gradient = Brush.verticalGradient(listOf(Color.Transparent, background))
            onDrawBehind { drawRect(gradient) }
        })
    }
}

@Composable
private fun Slip(row: SlipRow, words: SlipWords, named: Boolean, outlined: Boolean, actions: SlipActions, onHold: (SlipRow) -> Unit, bin: NoteBin, modifier: Modifier, scrolling: () -> Boolean) {
    val item = row.item
    val passage by produceState(words.known(item), item) { if (value == null) value = words.read(item) }
    val missing = passage == "" && item.note == null
    val quote = stringResource(R.string.notes_quote_badge)
    NoteSlip(
        color = item.color,
        passage = passage,
        note = when {
            !missing -> item.note?.body
            words.hasBook(item.bookId) -> stringResource(R.string.notes_highlight_missing)
            else -> stringResource(R.string.slip_book_file_missing)
        },
        category = item.category?.name?.takeIf { named },
        onOpen = { if (item.isOnlyDraft) actions.write(item) else onHold(row) },
        modifier = modifier.then(if (item.note?.isQuote == true) Modifier.semantics { stateDescription = quote } else Modifier),
        onDouble = { actions.open(item) },
        actions = remember(item, actions) { actions.named(item, row.book.book) },
        starred = item.note?.starred == true,
        outlined = outlined,
        signs = if (item.isOnlyDraft || missing) null else SlipSigns(item.note?.isQuote == true, { actions.quote(item) }, { actions.star(item) }),
        draft = item.draft != null,
        scrolling = scrolling,
        held = Modifier.heldForBin(bin, item.key) { actions.delete(item) },
    )
}

/** The book itself is drawn behind the list and stays silent, so its first slip carries its name. */
@Composable
private fun Modifier.bookHeading(book: BookSlips): Modifier {
    val count = pluralStringResource(R.plurals.notes_in_book, book.slips.size, book.slips.size)
    val said = listOfNotNull(book.book.title, book.book.author?.takeIf { it.isNotBlank() }, count).joinToString(", ")
    return semantics { heading(); contentDescription = said }
}

@Composable
private fun NothingHere(list: NotesList, filter: NotesFilterState) {
    val words = when {
        filter.isFiltered && list.books.isNotEmpty() ->
            if (filter.selectedCategoryId != null && !filter.quotesOnly) R.string.notes_none_in_category else R.string.notes_none_match
        filter.mode == NotesFilterMode.STARRED -> R.string.notes_none_starred
        filter.mode == NotesFilterMode.HIGHLIGHTS -> R.string.notes_none_marked
        else -> R.string.notes_none
    }
    Text(
        text = stringResource(words),
        modifier = Modifier.padding(start = 28.dp, top = 22.dp, end = 28.dp).widthIn(max = 320.dp),
        style = ReaderType.ui(fontSize = 17.sp, lineHeight = 25.sp).fullLines(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
