package dev.readonmob.reader.notes

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.readonmob.reader.HideKeyboardOnDrag
import dev.readonmob.reader.JournalCoverFace
import dev.readonmob.reader.ListScrollAnchor
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.NotesFilterState
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.library.Quiet
import dev.readonmob.reader.lookup.isDefineEligibleQuery
import dev.readonmob.reader.rememberAnchoredLazyListState
import dev.readonmob.reader.text.containsSearchQuery
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filter

private val FIRST_BOOK = 58.dp
private val EDGE = 28.dp
private val BETWEEN = 11.dp
private val AFTER_BOOK = 26.dp
private val AROUND_FIELD = 12.dp
private val WIDEST_RESULT = 560.dp

/** Words end a little earlier than a slip, so their lines break as in the picture. */
private val WORDS_END = 2.dp

/** Letters of a slip that show before Show more. */
private const val PASSAGE_LETTERS = 90
private const val NOTE_LETTERS = 150

internal class SearchActions(
    val onType: (String) -> Unit = {},
    val onRetry: () -> Unit = {},
    val onShowAll: (String) -> Unit = {},
    val onPassage: (SearchResult.Passage) -> Unit = {},
    val onSlip: (SearchResult.Slip) -> Unit = {},
    val onHoldSlip: (SearchResult.Slip) -> Unit = {},
    val slipActions: (SearchResult.Slip) -> List<CustomAccessibilityAction> = { emptyList() },
    val onPage: (SearchResult.Page) -> Unit = {},
    /** Opens the book where a Journal page came from. */
    val onHoldPage: (SearchResult.Page) -> Unit = {},
    val onDefine: ((String) -> Unit)? = null,
    val onDismissMissing: () -> Unit = {},
    val onFilter: (NotesFilterState) -> Unit = {},
    val onOpenFilter: () -> Unit = {},
)

/** Results beside their books, with the field at the bottom. [openedId] is the result that the reader opened last. */
@Composable
internal fun SearchScreen(
    query: String,
    state: SearchState,
    art: BookArt,
    contentPadding: PaddingValues,
    actions: SearchActions,
    journalFaces: Map<String, JournalCoverFace> = emptyMap(),
    filter: NotesFilterState = NotesFilterState(),
    /** The names of the books and categories, for the line that says what the filter is. */
    names: NotesList? = null,
    listAnchor: ListScrollAnchor = ListScrollAnchor(),
    onListAnchorChange: (ListScrollAnchor) -> Unit = {},
    openedId: String? = null,
    panelOpen: Boolean = false,
    missing: String? = null,
    notice: @Composable () -> Unit = {},
) {
    val words = remember { SearchFieldWords(query) }
    val type by rememberUpdatedState(actions.onType)
    LaunchedEffect(query) { words.hear(query) }
    LaunchedEffect(words) { snapshotFlow { words.field.text.toString() }.collect { words.send(it, type) } }
    val define = actions.onDefine?.takeIf { isDefineEligibleQuery(query) }?.let { { it(query.trim()) } }
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val typing by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    // Once the keyboard is gone the reader looks at the results, so the text cursor goes too.
    val focus = LocalFocusManager.current
    LaunchedEffect(focus) { snapshotFlow { typing }.dropWhile { !it }.filter { !it }.collect { focus.clearFocus() } }
    val filtered = filter != NotesFilterState()
    val shown = remember(state, filter) { if (filtered) state.shown(filter) else state }
    // A phone on its side has no room for it beside the keyboard.
    val defineAbove = typing && LocalConfiguration.current.screenHeightDp >= 480

    Column(Modifier.fillMaxSize().padding(contentPadding).consumeWindowInsets(contentPadding).imePadding()) {
        if (filtered && names != null) FilterRow(filter, names, inSearch = true) { actions.onFilter(NotesFilterState()) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Results(shown, filter, art, journalFaces, contentPadding, actions, listAnchor, onListAnchorChange, openedId, panelOpen, define.takeUnless { defineAbove })
        }
        if (!missing.isNullOrBlank()) {
            NoticeBar(missing, actions.onDismissMissing)
        }
        if (defineAbove && define != null) DefineButton(query, define, Modifier.padding(start = EDGE, end = EDGE, top = 4.dp))
        notice()
        FieldAndFilter(words.field, filtered, state, actions.onOpenFilter)
    }
}

/** The filter comes with the first words. It stands on the side of the reader's thumb. */
@Composable
private fun FieldAndFilter(field: TextFieldState, filtered: Boolean, state: SearchState, onOpenFilter: () -> Unit) {
    val leftHanded = LocalLeftHanded.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val hasFilter = filtered || state.stage != SearchStage.IDLE
    val button = @Composable {
        FilterButton(
            filtered, { keyboard?.hide(); focus.clearFocus(); onOpenFilter() }, enabled = filtered || state.books.isNotEmpty(),
            label = stringResource(if (filtered) R.string.search_filter_on else R.string.search_filter),
        )
    }
    val beside = if (hasFilter) 17.dp else 22.dp
    Row(
        Modifier.absolutePadding(left = if (leftHanded) beside else 22.dp, right = if (leftHanded) 22.dp else beside).padding(vertical = AROUND_FIELD),
        horizontalArrangement = Arrangement.Absolute.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasFilter && leftHanded) button()
        SearchField(field, Modifier.weight(1f))
        if (hasFilter && !leftHanded) button()
    }
}

@Composable
private fun Results(
    state: SearchState,
    filter: NotesFilterState,
    art: BookArt,
    journalFaces: Map<String, JournalCoverFace>,
    contentPadding: PaddingValues,
    actions: SearchActions,
    anchor: ListScrollAnchor,
    onAnchor: (ListScrollAnchor) -> Unit,
    openedId: String?,
    panelOpen: Boolean,
    define: (() -> Unit)?,
) {
    val items = remember(state.books, state.journal) { state.items() }
    // Results arrive book by book, so the way back waits until its place is there.
    val ready = items.size > anchor.index || state.stage == SearchStage.DONE
    val list = rememberAnchoredLazyListState(anchor, hasContent = ready, onAnchor, resetKey = state.query to filter)
    HideKeyboardOnDrag(list)
    val place = bookPlace(cover = 70.dp, column = 98.dp)
    val top = (FIRST_BOOK - contentPadding.calculateTopPadding()).coerceAtLeast(12.dp)

    // Focus goes back to the result that opened a book, a page or a panel.
    val opener = remember { FocusRequester() }
    var held by remember { mutableStateOf<String?>(null) }
    val focusId = held ?: openedId
    val focusable = !panelOpen && focusId != null && items.any { item -> item.results.any { it.id == focusId } }
    LaunchedEffect(focusable) { if (focusable) runCatching { opener.requestFocus() } }

    if (!place.above) {
        BooksBeside(list, remember(items) { items.map { BesideRow(it.group, it.first, it.last) } }, top, AFTER_BOOK) { group ->
            GroupBook(state, group, art, journalFaces, place)
        }
    }
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(top = top)) {
        itemsIndexed(items, key = { _, item -> item.key }, contentType = { _, item -> item.first }) { _, item ->
            val room = if (item.first && item.last && !place.above) place.cover * 1.5f else 0.dp
            Box(Modifier.fillMaxWidth().padding(bottom = if (item.last) AFTER_BOOK else BETWEEN).heightIn(min = room)) {
                if (item.first && !place.above) {
                    Box(Modifier.matchParentSize()) {
                        Box(Modifier.padding(start = EDGE).width(place.cover).fillMaxHeight().groupHeading(state, item.group))
                    }
                }
                Column {
                    if (item.first && place.above) {
                        GroupBook(state, item.group, art, journalFaces, place, Modifier.padding(start = EDGE, bottom = 12.dp).groupHeading(state, item.group))
                    }
                    Column(
                        Modifier.padding(start = place.slipStart, end = 24.dp).widthIn(max = WIDEST_RESULT),
                        verticalArrangement = Arrangement.spacedBy(BETWEEN),
                    ) {
                        item.results.forEach { result ->
                            Result(result, state.query, actions, { held = it }, if (result.id == focusId) Modifier.focusRequester(opener) else Modifier)
                        }
                    }
                }
            }
        }
        // The last rows have no key. With one, the list would hold on to them while new results push them down.
        item(contentType = "state") { StateLines(state, filter != NotesFilterState(), actions.onRetry) }
        if (define != null && state.stage != SearchStage.IDLE) {
            item(contentType = "define") { DefineButton(state.query, define, Modifier.padding(horizontal = EDGE)) }
        }
    }
}

@Composable
private fun Result(result: SearchResult, query: String, actions: SearchActions, onHeld: (String) -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    when (result) {
        is SearchResult.Passage -> FoundWords(
            result.found.text, query, passageStyle(), colors.onSurface,
            modifier.fillMaxWidth()
                .combinedClickable(role = Role.Button, onClickLabel = stringResource(R.string.notes_open_passage)) { actions.onPassage(result) }
                .padding(end = WORDS_END),
            passage = true,
        )
        is SearchResult.Slip -> {
            val note = result.item.note
            val inNote = note?.body?.containsSearchQuery(query) == true
            val passage = remember(note, query) { (result.text ?: note?.excerpt?.takeIf { !inNote })?.startingNear(query, PASSAGE_LETTERS) }
            NoteSlip(
                color = result.item.color,
                passage = passage,
                note = remember(note, query) { note?.body?.takeIf { inNote }?.startingNear(query, NOTE_LETTERS) },
                category = null,
                onOpen = { onHeld(result.id); actions.onHoldSlip(result) },
                modifier = modifier,
                onHold = { actions.onSlip(result) },
                actions = remember(result, actions) { actions.slipActions(result) },
                corner = 24.dp,
                find = query,
                small = true,
                tapActs = true,
            )
        }
        is SearchResult.Page -> {
            val source = result.page.entry.bookId != null && result.page.entry.startWord != null
            val created = result.page.entry.createdAtMillis
            val date = remember(created) { JournalDates.entryListDate(created) }
            Column(
                modifier.fillMaxWidth().padding(end = WORDS_END).combinedClickable(
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.search_open_page),
                    onLongClickLabel = if (source) stringResource(R.string.notes_open_passage) else null,
                    onLongClick = if (source) ({ onHeld(result.id); actions.onHoldPage(result) }) else null,
                ) { actions.onPage(result) },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FoundWords(
                    result.page.text, query,
                    if (result.page.fromBook) passageStyle() else ReaderType.ui(fontSize = 16.sp, lineHeight = 24.sp).fullLines(),
                    colors.onSurface,
                    maxLines = 6,
                    passage = result.page.fromBook,
                )
                Quiet(date, 13, 19)
            }
        }
        is SearchResult.More -> WordButton(stringResource(R.string.search_more), { actions.onShowAll(result.book.id) }, modifier, colors.primary)
    }
}

/** The book beside a group of results, or the Journal's own book. */
@Composable
private fun GroupBook(state: SearchState, group: Int, art: BookArt, journalFaces: Map<String, JournalCoverFace>, place: BookPlace, modifier: Modifier = Modifier) {
    val found = state.books.getOrNull(group)
    val section = state.journal.getOrNull(group - state.books.size)?.section
    if (found != null) BesideBook(found.book, art, place, modifier)
    else if (section != null) JournalResultBook(section.id, section.title, journalFaces[section.id], place.cover, modifier)
}

@Composable
private fun Modifier.groupHeading(state: SearchState, group: Int): Modifier {
    val book: BookEntity? = state.books.getOrNull(group)?.book
    val said = if (book != null) {
        listOfNotNull(book.title, book.author?.takeIf { it.isNotBlank() }).joinToString(", ")
    } else {
        stringResource(R.string.search_journal_section, state.journal.getOrNull(group - state.books.size)?.section?.title.orEmpty())
    }
    return semantics { heading(); contentDescription = said }
}

/** What the search is doing, under the last result. */
@Composable
private fun StateLines(state: SearchState, filtered: Boolean, onRetry: () -> Unit) {
    val books = state.books.size
    val line = when (state.stage) {
        SearchStage.IDLE -> stringResource(R.string.search_prompt)
        SearchStage.RUNNING -> stringResource(R.string.search_running)
        SearchStage.FAILED -> stringResource(R.string.search_error_message)
        SearchStage.DONE -> when {
            !state.isEmpty -> null
            filtered -> stringResource(R.string.notes_none_match)
            else -> stringResource(R.string.search_no_results, state.query)
        }
    }
    val said = line ?: when {
        state.journal.isEmpty() -> pluralStringResource(R.plurals.search_found, books, books)
        books == 0 -> stringResource(R.string.search_found_journal)
        else -> pluralStringResource(R.plurals.search_found_both, books, books)
    }
    Column(Modifier.fillMaxWidth().padding(start = EDGE, end = EDGE, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.heightIn(min = 1.dp).fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite; if (line == null) contentDescription = said }) {
            if (line != null) Quiet(line, 17, 25)
        }
        if (state.stage == SearchStage.FAILED) WordButton(stringResource(R.string.search_retry), onRetry, color = MaterialTheme.colorScheme.primary)
        if (state.stage == SearchStage.DONE && state.unreadable.isNotEmpty()) {
            Quiet(pluralStringResource(R.plurals.search_unreadable, state.unreadable.size, state.unreadable.joinToString(", ")), 16, 23)
        }
    }
}

@Composable
private fun DefineButton(query: String, onDefine: () -> Unit, modifier: Modifier) =
    WordButton(stringResource(R.string.search_define, query.trim()), onDefine, modifier, MaterialTheme.colorScheme.primary)
