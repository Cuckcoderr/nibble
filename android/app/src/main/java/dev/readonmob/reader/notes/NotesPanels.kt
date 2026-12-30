package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.NotesFilterMode
import dev.readonmob.reader.NotesFilterState
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderPanelHost
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.data.BookCategoryStore
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.NoteEntity
import kotlinx.coroutines.launch

/**
 * The panels of Notes and Search, over the whole screen with its bottom bar. The slip panel, the filter and the categories
 * use one panel, so moving between them changes only its words.
 */
@Composable
internal fun NotesPanels(
    notes: NotesViewModel,
    annotations: AnnotationsViewModel,
    diary: JournalViewModel,
    art: BookArt,
    darkTheme: Boolean,
    categoryStore: BookCategoryStore,
    onFilter: (NotesFilterState) -> Unit,
    onShowInNotes: (NoteEntity) -> Unit,
    onOpenPage: (SearchResult.Page) -> Unit,
    search: SearchViewModel? = null,
) {
    val open = notes.panel
    // The last words stay on the panel while it leaves.
    var shown by remember { mutableStateOf(open) }
    if (open != null) shown = open
    val quote = rememberQuoteShareHostState(defaultDark = darkTheme)
    var request by rememberSaveable(stateSaver = ReaderNoteRequestSaver) { mutableStateOf<ReaderNoteRequest?>(null) }
    val close = { notes.panel = notes.panel?.before() }

    val panel = shown
    val picture = { book: BookEntity, words: String -> quote.open(words, book.title, book.author, book.id, art.coverFile(book.id).path, book.wordCount) }
    ReaderPanelHost(
        open = open != null,
        title = when (panel) {
            is NotesPanel.Filter -> stringResource(if (panel.inSearch) R.string.search_filter else R.string.notes_filter)
            is NotesPanel.Slip -> stringResource(R.string.slip_actions)
            is NotesPanel.Categories -> stringResource(R.string.category_edit)
            is NotesPanel.UsualNames -> stringResource(R.string.category_usual)
            is NotesPanel.Page -> stringResource(R.string.search_journal_page)
            null -> ""
        },
        onClose = close,
        leftHanded = LocalLeftHanded.current,
        corner = { if (panel is NotesPanel.Filter && panel.inSearch) SearchFilterCorner(panel, notes, search) else Corner(panel, notes, onFilter) { request = it } },
        panel = {
            // Only an open panel keeps the list up to date while Search is on the screen.
            val list by notes.list.collectAsStateWithLifecycle()
            val current = list
            when (panel) {
                is NotesPanel.Filter -> if (panel.inSearch) SearchFilter(panel, current, notes, search, art) else if (current != null) {
                    NotesFilterPanel(
                        current, panel.pending, art,
                        onChoose = { notes.panel = NotesPanel.Filter(it) },
                        onEditCategories = {
                            current.books.firstOrNull { it.book.id == panel.pending.selectedBookId }?.let { notes.panel = NotesPanel.Categories(it.book, panel.pending) }
                        },
                        onClear = {
                            val cleared = NotesFilterState(panel.pending.mode)
                            onFilter(cleared)
                            notes.panel = NotesPanel.Filter(cleared)
                        },
                    )
                }
                is NotesPanel.Slip -> SlipBranch(
                    panel, current, notes, picture,
                    onJournal = diary::send,
                    onShowInNotes = onShowInNotes,
                )
                is NotesPanel.Categories -> BookCategoryPanel(panel, current, notes)
                is NotesPanel.UsualNames -> CategoryPanel(
                    stringResource(R.string.category_usual), current?.usual.orEmpty(), marks = { 0 }, CategoryEdits(onRename = notes::renameUsual),
                )
                is NotesPanel.Page -> WidePanel {
                    Column(Modifier.padding(start = 28.dp, end = 28.dp, top = 20.dp, bottom = panelFoot(28.dp))) {
                        Text(
                            stringResource(R.string.search_journal_page),
                            modifier = Modifier.semantics { heading() },
                            style = ReaderType.title(fontSize = 19.sp, lineHeight = 26.sp).fullLines(), color = MaterialTheme.colorScheme.onSurface,
                        )
                        WordButton(stringResource(R.string.notes_open_passage), { notes.panel = null; onOpenPage(panel.result) }, Modifier.padding(top = 8.dp))
                    }
                }
                null -> Unit
            }
        },
    ) {}
    AskedSlipAction(notes, onEdit = { request = it }, onPicture = picture, onJournal = diary::send)
    QuoteCardComposerOverlay(hostState = quote)
    request?.let { active ->
        val state by annotations.notesState.collectAsStateWithLifecycle()
        DisposableEffect(notes) {
            notes.writing = true
            onDispose { notes.writing = false }
        }
        NotesTabEditorOverlay(active, state, annotations, categoryStore, darkTheme) { request = null }
    }
}

/** The filter of Notes for the books that the search has found. */
@Composable
private fun SearchFilter(panel: NotesPanel.Filter, all: NotesList?, notes: NotesViewModel, search: SearchViewModel?, art: BookArt) {
    if (all == null || search == null) return
    val found by search.state.collectAsStateWithLifecycle()
    val list = remember(all, found.books) { all.of(found.books) }
    NotesFilterPanel(
        list, panel.pending, art,
        onChoose = { notes.panel = panel.copy(pending = it) },
        onEditCategories = null,
        onClear = {
            search.show(NotesFilterState())
            notes.panel = panel.copy(pending = NotesFilterState())
        },
        inSearch = true,
        nothing = found.hasNothing(panel.pending),
    )
}

/** Highlights are only looked for once that filter is on. */
private fun SearchState.hasNothing(filter: NotesFilterState) = filter.mode != NotesFilterMode.HIGHLIGHTS && shown(filter).isEmpty

@Composable
private fun SearchFilterCorner(panel: NotesPanel.Filter, notes: NotesViewModel, search: SearchViewModel?) {
    if (search == null || panel.pending == NotesFilterState()) return
    val found by search.state.collectAsStateWithLifecycle()
    val nothing = remember(found, panel.pending) { found.hasNothing(panel.pending) }
    PanelCorner(ReaderIcon.CHECK, stringResource(R.string.search_filter_show), { search.show(panel.pending); notes.panel = null }, enabled = !nothing)
}

/** The slip panel of Notes over the open book. It also does what TalkBack starts on a slip there. */
@Composable
internal fun PageSlipPanel(
    notes: NotesViewModel,
    onEdit: (ReaderNoteRequest) -> Unit,
    onPicture: (BookEntity, String) -> Unit,
    onJournal: (JournalSource) -> Unit,
    onInspect: ((SlipItem) -> Unit)?,
) {
    val open = notes.panel as? NotesPanel.Slip
    // The last words stay on the panel while it leaves.
    var shown by remember { mutableStateOf(open) }
    if (open != null) shown = open
    ReaderPanelHost(
        open = open != null,
        title = stringResource(R.string.slip_actions),
        onClose = { notes.panel = notes.panel?.before() },
        leftHanded = LocalLeftHanded.current,
        corner = { Corner(shown, notes, onFilter = {}, onEdit = onEdit) },
        panel = {
            val list by notes.list.collectAsStateWithLifecycle()
            shown?.let { SlipBranch(it, list, notes, onPicture, onJournal, onShowInNotes = {}, onInspect = onInspect) }
        },
    ) {}
    AskedSlipAction(notes, onEdit, onPicture, onJournal)
}

/** The panel of one slip, the same in Notes, in Search and over the open book. */
@Composable
private fun SlipBranch(
    panel: NotesPanel.Slip,
    current: NotesList?,
    notes: NotesViewModel,
    onPicture: (BookEntity, String) -> Unit,
    onJournal: (JournalSource) -> Unit,
    onShowInNotes: (NoteEntity) -> Unit,
    onInspect: ((SlipItem) -> Unit)? = null,
) {
    val item = current?.find(panel.item.key) ?: panel.item
    val gone = current != null && current.find(panel.item.key) == null
    LaunchedEffect(gone) { if (gone && notes.panel is NotesPanel.Slip) notes.panel = null }
    val act = { action: () -> Unit -> { notes.panel = null; action() } }
    val words = notes.words.known(item)
    val readable = remember(item) { notes.words.hasBook(item.bookId) }
    SlipPanel(
        item, panel.book, current?.categoriesOf(item.bookId).orEmpty(), panel.confirmingDelete, notes::chapterLabel,
        SlipPanelActions(
            onCategory = { notes.move(item, it) },
            onStar = { notes.toggleStar(item) },
            onQuote = { notes.toggleQuote(item) },
            onPicture = when {
                !words.isNullOrBlank() -> act { onPicture(panel.book, words) }
                // Not read yet. The tap reads them.
                words == null && readable -> act { notes.asked = SlipRequest(item, panel.book, SlipAction.PICTURE, panel.showInNotes) }
                else -> null
            },
            onJournal = act { notes.withSource(item, onJournal) },
            onShowInNotes = item.note?.takeIf { panel.showInNotes }?.let { act { onShowInNotes(it) } },
            onDelete = {
                if (item.asksBeforeDelete && !panel.confirmingDelete) notes.panel = panel.copy(confirmingDelete = true)
                else {
                    notes.panel = null
                    notes.delete(item)
                }
            },
            onKeep = { notes.panel = panel.copy(confirmingDelete = false) },
            onInspect = onInspect?.takeIf { item.parts.isNotEmpty() }?.let { act { it(item) } },
        ),
    )
}

/** An action that TalkBack started on a slip, once its passage is read. */
@Composable
private fun AskedSlipAction(
    notes: NotesViewModel,
    onEdit: (ReaderNoteRequest) -> Unit,
    onPicture: (BookEntity, String) -> Unit,
    onJournal: (JournalSource) -> Unit,
) {
    val asked = notes.asked ?: return
    LaunchedEffect(asked) {
        val item = asked.item
        val passage = notes.words.read(item)
        when (asked.action) {
            SlipAction.EDIT -> onEdit(item.editRequest(passage))
            // The panel says what is still possible when the book's file is gone.
            SlipAction.PICTURE -> asked.book?.let { book -> if (passage.isBlank()) notes.openSlip(item, book, asked.showInNotes) else onPicture(book, passage) }
            SlipAction.JOURNAL -> notes.withSource(item, onJournal)
        }
        notes.asked = null
    }
}

/** Back goes from the names to the categories, from there to the filter, and then out. */
private fun NotesPanel.before(): NotesPanel? = when (this) {
    is NotesPanel.Categories -> NotesPanel.Filter(filter)
    is NotesPanel.UsualNames -> from
    is NotesPanel.Slip -> if (confirmingDelete) copy(confirmingDelete = false) else null
    is NotesPanel.Filter, is NotesPanel.Page -> null
}

@Composable
private fun BookCategoryPanel(panel: NotesPanel.Categories, list: NotesList?, notes: NotesViewModel) {
    val book: BookEntity = panel.book
    val slips = list?.books?.firstOrNull { it.book.id == book.id }?.slips.orEmpty()
    CategoryPanel(
        title = stringResource(R.string.category_in_book, book.title),
        categories = list?.categoriesOf(book.id).orEmpty(),
        marks = { id -> slips.count { it.category?.id == id } },
        edits = CategoryEdits(
            onRename = { id, name -> notes.renameCategory(book.id, id, name) },
            onAdd = { name -> notes.addCategory(book.id, name) },
            onDelete = { id, moveTo ->
                notes.deleteCategory(book.id, id, moveTo)
                if (panel.filter.selectedCategoryId == id) notes.panel = panel.copy(filter = panel.filter.copy(selectedCategoryId = null))
            },
            usedBefore = notes::namesUsedBefore,
            onUsual = { notes.panel = NotesPanel.UsualNames(panel) },
        ),
    )
}

@Composable
private fun Corner(panel: NotesPanel?, notes: NotesViewModel, onFilter: (NotesFilterState) -> Unit, onEdit: (ReaderNoteRequest) -> Unit) {
    when (panel) {
        is NotesPanel.Filter -> if (panel.pending.selectedBookId != null) {
            val list by notes.list.collectAsStateWithLifecycle()
            val count = remember(list, panel.pending) { list?.count(panel.pending) ?: 0 }
            PanelCorner(ReaderIcon.CHECK, stringResource(R.string.notes_filter_show, count), { onFilter(panel.pending); notes.panel = null }, enabled = count > 0)
        }
        is NotesPanel.Slip -> if (!panel.confirmingDelete) {
            val scope = rememberCoroutineScope()
            val list by notes.list.collectAsStateWithLifecycle()
            val item = list?.find(panel.item.key) ?: panel.item
            PanelCorner(
                if (item.isHighlight) ReaderIcon.NOTE else ReaderIcon.PENCIL,
                stringResource(if (item.isHighlight) R.string.slip_write_note else R.string.slip_edit_note),
                {
                    val known = notes.words.known(item)
                    if (known != null) {
                        onEdit(item.editRequest(known))
                        notes.panel = null
                    } else {
                        scope.launch {
                            onEdit(item.editRequest(notes.words.read(item)))
                            notes.panel = null
                        }
                    }
                },
            )
        }
        is NotesPanel.Categories, is NotesPanel.UsualNames, is NotesPanel.Page, null -> Unit
    }
}

/** What the note editor needs. It edits the slip's note, or starts one for a highlight that has none. */
internal fun SlipItem.editRequest(passage: String): ReaderNoteRequest = note?.let {
    ReaderNoteRequest(
        it.bookId, it.startWord, it.endWordExclusive, it.excerpt.orEmpty(), it.isQuote,
        noteId = it.id.takeUnless { isOnlyDraft },
        standaloneDraftId = it.id.takeIf { isOnlyDraft },
    )
} ?: parts.first().noteRequest(null, passage)
