package dev.readonmob.reader.text

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderType
import dev.readonmob.reader.ReaderType.fullLines
import dev.readonmob.reader.data.BookCategories
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.notes.JournalSource
import dev.readonmob.reader.notes.NoteBin
import dev.readonmob.reader.notes.NoteBinPage
import dev.readonmob.reader.notes.NoteListItem
import dev.readonmob.reader.notes.NoteSlip
import dev.readonmob.reader.notes.NotesListModel
import dev.readonmob.reader.notes.NotesNoticeBar
import dev.readonmob.reader.notes.NotesViewModel
import dev.readonmob.reader.notes.PageSlipPanel
import dev.readonmob.reader.notes.ReaderNoteRequest
import dev.readonmob.reader.notes.SlipActionNames
import dev.readonmob.reader.notes.SlipItem
import dev.readonmob.reader.notes.SlipSigns
import dev.readonmob.reader.notes.heldForBin
import dev.readonmob.reader.notes.leavesFor
import dev.readonmob.reader.notes.rememberNoteBin

/** Where the slips of a slide lead. [onInspect] gets a highlight on the slide. */
internal class PassageNotesActions(
    val onClose: () -> Unit,
    val onEdit: (ReaderNoteRequest) -> Unit,
    val onPicture: (BookEntity, String) -> Unit,
    val onJournal: (JournalSource) -> Unit,
    val onInspect: ((String) -> Unit)?,
)

/**
 * The slips of the slide on a page beside it, between the reader's own [top] and [bar]. A tap on a slip opens the panel that
 * Notes has for it. Nothing is added here. That is for the slide itself. [bookNotes] adds a note that stands elsewhere and has
 * a highlight on this slide.
 */
@Composable
internal fun PassageNotesPage(
    state: TextReaderState.Ready,
    passageNotes: List<NoteListItem>,
    bookNotes: () -> List<NoteListItem>,
    highlights: ReaderHighlightUiState,
    notes: (() -> NotesViewModel)?,
    actions: PassageNotesActions,
    top: @Composable () -> Unit,
    bar: @Composable () -> Unit,
) {
    val model = remember { notes?.invoke() }
    // The list is fresh by the time a slip opens its panel. An old one would not have a new slip and would close it.
    model?.list?.collectAsStateWithLifecycle()
    val name = stringResource(R.string.reader_passage_notes_title)
    BackHandler(onBack = actions.onClose)
    CompositionLocalProvider(LocalLeftHanded provides state.settings.leftHanded) {
        // Behind the panel of a slip TalkBack must not read the page.
        val said = if (model?.covered == true) Modifier.clearAndSetSemantics {} else Modifier.semantics { paneTitle = name }
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).then(said)) {
            top()
            model?.notice?.let { NotesNoticeBar(it, model::undo, model::dismissNotice) }
            PassageSlips(state, passageNotes, bookNotes(), highlights, model, Modifier.weight(1f)) { item, book -> model?.openSlip(item, book) }
            bar()
        }
        if (model != null) {
            PageSlipPanel(
                model, actions.onEdit, actions.onPicture, actions.onJournal,
                onInspect = actions.onInspect?.let { inspect ->
                    { item: SlipItem ->
                        val here = ReaderHighlightGeometry.highlightsForPassage(state.current, item.parts).firstOrNull()?.highlight
                        inspect((here ?: item.parts.first()).id)
                    }
                },
            )
        }
    }
}

@Composable
private fun PassageSlips(
    state: TextReaderState.Ready,
    passageNotes: List<NoteListItem>,
    bookNotes: List<NoteListItem>,
    highlights: ReaderHighlightUiState,
    notes: NotesViewModel?,
    modifier: Modifier,
    onOpen: (SlipItem, BookEntity) -> Unit,
) {
    val book = remember(state.bookId, state.bookTitle, state.bookAuthor) {
        BookEntity(state.bookId, state.bookTitle, state.bookAuthor, wordCount = 0, importedAtMillis = 0L)
    }
    val onPage = remember(state.current, highlights.highlights) {
        ReaderHighlightGeometry.highlightsForPassage(state.current, highlights.highlights).associate { it.highlight.id to it.excerpt }
    }
    val slips = remember(passageNotes, bookNotes, onPage, highlights.categories) {
        passageSlips(book, passageNotes, bookNotes, highlights.highlights, onPage.keys, highlights.categories)
    }
    val context = LocalContext.current
    val names = remember(context) { SlipActionNames(context) }
    val bin = rememberNoteBin()
    NoteBinPage(bin, modifier.fillMaxWidth()) { Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).besideSideBars().padding(start = 28.dp, end = 28.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Text(
            text = if (slips.isEmpty()) stringResource(R.string.reader_passage_notes_empty) else pluralStringResource(R.plurals.reader_on_slide, slips.size, slips.size),
            modifier = Modifier.semantics { heading() },
            style = ReaderType.ui(fontSize = 16.sp, lineHeight = 22.sp).fullLines(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        slips.forEach { item ->
            key(item.key) {
                val words = item.parts.mapNotNull { onPage[it.id] }.joinToString(" … ")
                Box(Modifier.leavesFor(bin, item.key), propagateMinConstraints = true) {
                    PassageSlip(item, book, words, notes, names, bin) { onOpen(item, book) }
                }
            }
        }
    } }
}

/** [onPage] is the part of the passage that a highlight covers. It shows until the whole highlight is read from the book. */
@Composable
private fun PassageSlip(
    item: SlipItem,
    book: BookEntity,
    onPage: String,
    notes: NotesViewModel?,
    names: SlipActionNames,
    bin: NoteBin,
    onOpen: () -> Unit,
) {
    val passage by produceState(notes?.words?.known(item)?.ifBlank { null } ?: item.note?.excerpt?.ifBlank { null } ?: onPage.ifBlank { null }, item) {
        if (notes != null) notes.words.read(item).ifBlank { null }?.let { value = it }
    }
    val quote = stringResource(R.string.notes_quote_badge)
    val label = stringResource(R.string.slip_actions)
    NoteSlip(
        color = item.color,
        passage = passage,
        note = item.note?.body,
        category = item.category?.name,
        onOpen = onOpen,
        // A tap opens the actions here, so it must not be read as "Open passage".
        modifier = Modifier.semantics {
            onClick(label) { onOpen(); true }
            if (item.note?.isQuote == true) stateDescription = quote
        },
        actions = remember(item, notes) { notes?.let { names.of(item, book, it) }.orEmpty() },
        starred = item.note?.starred == true,
        signs = notes?.let { SlipSigns(item.note?.isQuote == true, { it.toggleQuote(item) }, { it.toggleStar(item) }) },
        draft = item.draft != null,
        held = if (notes == null) Modifier else Modifier.heldForBin(bin, item.key) { notes.delete(item) },
    )
}

/** The slips of one passage, made by the rules of Notes, in reading order. [onPage] names the highlights on the passage. */
private fun passageSlips(
    book: BookEntity,
    passageNotes: List<NoteListItem>,
    bookNotes: List<NoteListItem>,
    highlights: List<HighlightEntity>,
    onPage: Set<String>,
    categories: List<BookCategory>,
): List<SlipItem> {
    val here = highlights.filter { it.id in onPage }
    val whole = here.mapTo(HashSet()) { it.originalMarkId }
    val noted = passageNotes.mapTo(HashSet()) { it.note.id }
    val linked = noted + highlights.filter { it.originalMarkId in whole }.mapNotNull { it.noteId }
    val notes = (passageNotes + bookNotes.filter { it.note.bookId == book.id && it.note.id in linked }).map { it.note }.distinctBy { it.id }
    val marks = highlights.filter { it.originalMarkId in whole || it.noteId in linked }
    val list = NotesListModel.build(listOf(book), notes, marks, BookCategories(mapOf(book.id to categories), categories))
    return list.books.firstOrNull()?.slips.orEmpty()
        .filter { slip -> slip.note?.id in noted || slip.parts.any { it.id in onPage } }
        .sortedWith(compareBy<SlipItem> { it.startWord }.thenBy { it.parts.firstOrNull()?.startCharOffset ?: 0 }.thenBy { it.key })
}
