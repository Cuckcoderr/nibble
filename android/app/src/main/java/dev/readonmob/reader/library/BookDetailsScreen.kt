package dev.readonmob.reader.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.GlassButton
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderIconButton
import dev.readonmob.reader.StillInProgressDialog
import dev.readonmob.reader.WordButton
import dev.readonmob.reader.behindGlass
import dev.readonmob.reader.notes.HighlightExcerpts
import dev.readonmob.reader.rememberBehindGlass
import dev.readonmob.reader.text.CompletionFeedback
import dev.readonmob.reader.text.SavedPlaceSnippet
import dev.readonmob.reader.text.besideSideBars
import java.io.File
import kotlinx.coroutines.launch

private enum class OpenList { MARKS, WORDS, JOURNAL }

private val CORNER = 122.dp

/** A book's own page. The approved picture shows it closed. The three counts open their lists in place, and More holds the rest. */
@Composable
internal fun BookDetailsScreen(
    state: BookDetailsState,
    coverFile: File,
    onBack: () -> Unit,
    onOpenBook: () -> Unit,
    onMarkFinished: () -> Unit,
    onReread: () -> Unit,
    onCreateShelf: (String) -> Unit,
    onSetBookShelves: (Set<String>) -> Unit,
    onDismissCompletionFeedback: () -> Unit,
    onOpenWord: (Int) -> Unit = {},
    place: BookPlace? = null,
    indexDirectory: File? = null,
    savedPlace: suspend (Int) -> SavedPlaceSnippet? = { null },
) {
    val item = state.item
    val book = item.book
    val leftHanded = LocalLeftHanded.current
    var showAssignShelves by rememberSaveable { mutableStateOf(false) }
    var openList by rememberSaveable(book.id) { mutableStateOf<OpenList?>(null) }
    var showMore by rememberSaveable(book.id) { mutableStateOf(false) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val excerpts = remember(book.id) { HighlightExcerpts() }
    // The slips on the screen keep their words through a restart, so the list has its full height at once. The others are read again.
    val markWords = rememberSaveable(book.id, saver = Saver<MutableMap<String, String>, HashMap<String, String>>(
        save = { all -> list.layoutInfo.visibleItemsInfo.mapNotNull { row -> all[row.key]?.take(MOST_KEPT)?.let { row.key as String to it } }.toMap(HashMap()) },
        restore = { HashMap(it) },
    )) { HashMap() }
    val marks = remember(state.records) { BookPageModel.marks(state.records.notes, state.records.highlights) }
    val tabs = remember(state.records.highlights, book.wordCount) { BookPageModel.tabs(state.records.highlights, book.wordCount) }
    val presentation = remember(item) { resolveBookDetailsPresentation(item) }
    val shelfNames = remember(state.allShelves, state.assignedShelfIds) { resolveShelfNames(state.allShelves, state.assignedShelfIds) }
    // The words at the saved place are read after the page shows. They are also kept with the word they belong to, so that
    // after a turn or a restart the page has its full height at once and stands where the reader left it. They are short.
    var kept by rememberSaveable(book.id) { mutableStateOf<Pair<Int, String>?>(null) }
    LaunchedEffect(showMore, item.activeResumeWord) {
        val word = item.activeResumeWord
        if (showMore && presentation.hasSavedPosition && word != null) kept = savedPlace(word)?.let { word to it.excerpt }
    }
    val placeWords = kept?.takeIf { showMore && presentation.hasSavedPosition && it.first == item.activeResumeWord }?.second

    // The chapter and its time are read late too. Until then the ones of the same saved place stand there.
    var keptPlace by rememberSaveable(book.id) { mutableStateOf<List<Int>?>(null) }
    LaunchedEffect(place, item.activeResumeWord) {
        if (place != null) keptPlace = listOf(item.activeResumeWord ?: 0, place.chapter, place.chapters, place.minutesLeft)
    }
    val shownPlace = place ?: keptPlace?.takeIf { it[0] == (item.activeResumeWord ?: 0) }?.let { BookPlace(it[1], it[2], it[3]) }

    BackHandler(enabled = !showAssignShelves && state.completionFeedback == null, onBack = onBack)

    val glass = rememberBehindGlass()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().behindGlass(glass)) {
            val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            ReaderIconButton(
                icon = ReaderIcon.PREVIOUS,
                contentDescription = stringResource(R.string.book_page_back),
                onClick = onBack,
                modifier = Modifier.besideSideBars().padding(start = 13.dp, top = maxOf(47.dp, statusBar)),
                tint = MaterialTheme.colorScheme.onSurface,
                iconSize = 26.dp,
            )
            LazyColumn(Modifier.fillMaxSize().besideSideBars(), list, PaddingValues(top = 9.dp, bottom = CORNER + 24.dp)) {
                item("book") { BookPageTop(item, coverFile, state.coverRatio, tabs, shownPlace, presentation) }
                fun countRow(which: OpenList, label: Int, count: Int) = item(which.name) {
                    BookPageRow(
                        label = stringResource(label),
                        value = if (count == 0) stringResource(R.string.book_page_no_shelf) else count.toString(),
                        adaptToWidth = true,
                        expanded = (openList == which).takeIf { count > 0 },
                        onClick = if (count > 0) ({ openList = which.takeIf { openList != which } }) else null,
                    )
                }
                countRow(OpenList.MARKS, R.string.book_page_marks, marks.size)
                if (openList == OpenList.MARKS) {
                    items(marks, key = { it.id }) {
                        MarkSlip(it, indexDirectory, excerpts, markWords, BookPageModel.markColor(it, state.categories)) { onOpenWord(it.startWord) }
                    }
                }
                countRow(OpenList.WORDS, R.string.book_page_words, state.records.words.size)
                if (openList == OpenList.WORDS) {
                    items(state.records.words, key = { it.id }) { word ->
                        SavedWordRow(word, word.startWord?.let { at -> { onOpenWord(at) } })
                    }
                }
                countRow(OpenList.JOURNAL, R.string.book_page_journal, state.records.journal.size)
                if (openList == OpenList.JOURNAL) {
                    items(state.records.journal, key = { it.id }) { page ->
                        JournalPageRow(page, page.startWord?.let { at -> { onOpenWord(at) } })
                    }
                }
                if (presentation.showShelvesSection) shelfRow(shelfNames) { showAssignShelves = true }
                item.firstFinishedAtMillis?.let { firstReadRow(it) }
                item("more") {
                    Box(Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 8.dp)) {
                        val said = stringResource(if (showMore) R.string.book_page_open else R.string.book_page_closed)
                        WordButton(
                            label = stringResource(R.string.book_page_more),
                            onClick = {
                                showMore = !showMore
                                if (showMore) scope.launch {
                                    list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "more" }?.let { list.animateScrollToItem(it.index) }
                                }
                            },
                            // The corner stands on the left for a left hand, so the word moves out of its way.
                            modifier = Modifier.align(if (leftHanded) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft)
                                .semantics { stateDescription = said },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (showMore) {
                    item("more-place") { placeWords?.let { SavedPlaceWords(it) } }
                    item("more-actions") { BookPageActions(presentation, onMarkFinished, onReread) }
                }
            }
        }
        GlassButton(
            icon = ReaderIcon.BOOK,
            label = stringResource(if (presentation.hasSavedPosition) R.string.book_page_resume else R.string.details_open_book),
            onClick = onOpenBook,
            modifier = Modifier.align(if (leftHanded) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight),
            leftHanded = leftHanded,
            behind = glass,
        )
    }

    if (showAssignShelves) {
        ManageShelvesOverlay(
            book = book,
            coverFile = coverFile,
            shelves = state.allShelves,
            selectedIds = state.assignedShelfIds,
            onCreateShelf = onCreateShelf,
            onDismiss = { showAssignShelves = false },
            onSave = { showAssignShelves = false; onSetBookShelves(it) },
        )
    }
    if (state.completionFeedback == CompletionFeedback.NotYet) StillInProgressDialog(book.title, onDismissCompletionFeedback)
}

/** A slip longer than this fills the screen, and the rest of it is read again. */
private const val MOST_KEPT = 3_000

private fun LazyListScope.shelfRow(names: List<String>, onChoose: () -> Unit) = item("shelf") {
    BookPageRow(
        label = stringResource(if (names.size > 1) R.string.details_shelves_heading else R.string.book_page_shelf),
        value = names.joinToString(", ").ifEmpty { stringResource(R.string.book_page_no_shelf) },
        onClick = onChoose,
        adaptToWidth = true,
    )
}

private fun LazyListScope.firstReadRow(finishedAtMillis: Long) = item("first-read") {
    BookPageRow(stringResource(R.string.book_page_first_read), finishDate(finishedAtMillis), onClick = null, adaptToWidth = true)
}
