package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.readonmob.reader.ListScrollAnchor
import dev.readonmob.reader.NavigationState
import dev.readonmob.reader.NotesFilterState
import dev.readonmob.reader.missingSearchResultText

/** What a result opens outside Search. The word in the field goes along, so Back can bring it back. */
internal class SearchExits(
    val passage: (id: String, bookId: String, title: String, word: Int) -> Unit,
    val note: (id: String, bookId: String, title: String, word: Int) -> Unit,
    val page: (id: String, entryId: String) -> Unit,
    val define: (String) -> Unit,
)

/** Connects the Search screen to its view model, to the slip panel and to the way back. */
@Composable
internal fun SearchDestination(
    search: SearchViewModel,
    notes: NotesViewModel,
    art: BookArt,
    contentPadding: PaddingValues,
    navigation: NavigationState,
    active: Boolean,
    exits: SearchExits,
    onType: () -> Unit,
    onAnchorChange: (ListScrollAnchor) -> Unit,
    onDismissMissing: () -> Unit,
) {
    val query by search.query.collectAsStateWithLifecycle()
    val state by search.state.collectAsStateWithLifecycle()
    val journalFaces by search.journalFaces.collectAsStateWithLifecycle()
    val filter by search.filter.collectAsStateWithLifecycle()
    // The list of all notes is only made when its names are needed.
    val names = if (filter != NotesFilterState()) notes.list.collectAsStateWithLifecycle().value else null
    LaunchedEffect(search, active) { if (active) search.keepUpToDate() }
    val open by rememberUpdatedState(exits)
    val typed by rememberUpdatedState(onType)
    val dismiss by rememberUpdatedState(onDismissMissing)
    val listening by rememberUpdatedState(active)
    val context = LocalContext.current
    val actions = remember(search, notes, context) {
        val names = SlipActionNames(context)
        SearchActions(
            onType = { words ->
                if (listening) {
                    typed()
                    search.type(words)
                }
            },
            onRetry = search::retry,
            onShowAll = search::showAll,
            onPassage = { open.passage(it.id, it.book.id, it.book.title, it.found.word) },
            onSlip = { open.note(it.id, it.book.id, it.book.title, it.item.startWord) },
            onHoldSlip = { notes.openSlip(it.item, it.book, showInNotes = true) },
            slipActions = { names.of(it.item, it.book, notes, showInNotes = true) },
            onPage = { open.page(it.id, it.page.entry.id) },
            onHoldPage = { notes.panel = NotesPanel.Page(it) },
            onDefine = { open.define(it) },
            onDismissMissing = { dismiss() },
            onFilter = search::show,
            onOpenFilter = { if (listening) notes.panel = NotesPanel.Filter(search.filter.value, inSearch = true) },
        )
    }
    SearchScreen(
        query = query, state = state, art = art, contentPadding = contentPadding, actions = actions, journalFaces = journalFaces.orEmpty(),
        filter = filter, names = names,
        listAnchor = navigation.searchAnchor, onListAnchorChange = onAnchorChange,
        openedId = navigation.focusedSearchResultId, panelOpen = notes.panel != null,
        missing = navigation.missingSearchResultKind?.let { missingSearchResultText(it) },
        notice = { notes.notice?.let { NotesNoticeBar(it, notes::undo, notes::dismissNotice) } },
    )
}
