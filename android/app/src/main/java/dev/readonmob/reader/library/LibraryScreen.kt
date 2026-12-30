package dev.readonmob.reader.library

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.AppDestination
import dev.readonmob.reader.R
import dev.readonmob.reader.RoomAbovePage
import dev.readonmob.reader.TappedViews
import dev.readonmob.reader.epub.EpubImportState
import dev.readonmob.reader.launchIfThere
import java.io.File
import dev.readonmob.reader.text.chapterListFade
import kotlinx.coroutines.delay

/** Books. Reading has the unfinished books, and Library has the finished ones on the reader's own shelves. */
@Composable
internal fun LibraryScreen(
    state: LibraryUiState,
    importState: EpubImportState,
    coverFile: (String) -> File,
    onImport: (Uri) -> Unit,
    onCancelImport: () -> Unit,
    onDismissImport: () -> Unit,
    onOpenBook: (String) -> Unit,
    onOpenDetails: (String) -> Unit,
    onRereadBook: (String) -> Unit,
    onCreateShelf: (String) -> Unit,
    onRenameShelf: (String, String) -> Unit,
    onDeleteShelf: (String) -> Unit,
    onMoveShelf: (String, Int) -> Unit,
    onSetBookShelves: (String, Set<String>) -> Unit,
    onMoveBookOnShelf: (String, String, Int) -> Unit,
    outerPadding: PaddingValues = PaddingValues(),
    chapterPlace: ChapterPlace? = null,
    expandedBookId: String? = null,
    expandedSnippet: ExpandedPlace? = null,
    onToggleExpandBook: (String) -> Unit = {},
    gridView: Boolean? = null,
    onGridViewChange: ((Boolean) -> Unit)? = null,
    libraryState: LazyListState = rememberLazyListState(),
    onLaunchImportPicker: (() -> Unit)? = null,
    onPlaceShelf: (String, String?) -> Unit = { _, _ -> },
    moveBook: @Composable (shelfId: String, bookId: String, onLeave: () -> Unit) -> Unit = { _, _, _ -> },
    moving: BookMoving = rememberBookMoving(),
    /** From a page that shows the panel of a shelf itself, over its bottom bar. Without it the panel stands here. */
    shelfDialogs: ShelfDialogState? = null,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(onImport) }
    val launchImportPicker: () -> Unit = onLaunchImportPicker ?: { picker.launchIfThere(arrayOf("*/*")) }
    var tab by rememberSaveable { mutableStateOf(BooksTab.READING) }
    var localGridView by rememberSaveable { mutableStateOf(true) }
    val readingState = rememberLazyListState()
    val covers = gridView ?: localGridView
    val setCovers: (Boolean) -> Unit = onGridViewChange ?: { localGridView = it }
    val dialogs = shelfDialogs ?: rememberShelfDialogs()
    val ready = state as? LibraryUiState.Ready
    var showAll by rememberSaveable { mutableStateOf(false) }
    val hasShelves = covers && tab == BooksTab.LIBRARY && !ready?.shelves.isNullOrEmpty()
    val allShelves = showAll && hasShelves
    BackHandler(allShelves) { showAll = false }
    val firstUse = ready != null && ready.allBooks.isEmpty() && ready.shelves.isEmpty()

    val open by rememberUpdatedState<(String) -> Unit> { id -> expandedBookId?.let(onToggleExpandBook); onOpenBook(id) }
    val about by rememberUpdatedState<(String) -> Unit> { id -> expandedBookId?.let(onToggleExpandBook); onOpenDetails(id) }
    val files by rememberUpdatedState(coverFile)
    // One object for the life of the screen, so a change elsewhere never draws the books again.
    val actions = remember { ShelfActions(coverFile = { files(it) }, onOpen = { open(it) }, onAbout = { about(it) }) }

    // The panel stands on the books, so they need room to scroll clear of it.
    var panelHeight by remember { mutableIntStateOf(0) }
    val covered = with(LocalDensity.current) { panelHeight.toDp() }

    Column(Modifier.fillMaxSize().padding(outerPadding)) {
        RoomAbovePage(outerPadding.calculateTopPadding())
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val background = MaterialTheme.colorScheme.background
            Box(Modifier.fillMaxSize().chapterListFade(background) {
                when (tab) {
                    BooksTab.READING -> readingState.canScrollForward
                    BooksTab.LIBRARY -> !allShelves && libraryState.canScrollForward
                }
            }) {
                TappedViews(tab) { view, _ ->
                    when {
                        state == LibraryUiState.Loading -> SlowLoading(Modifier.fillMaxWidth().wrapContentWidth().padding(top = 48.dp))
                        ready == null -> LibraryMessage(R.string.library_unavailable_message)
                        firstUse && view == BooksTab.READING -> FirstBook(launchImportPicker, enabled = !importState.isInProgress, bottom = covered)
                        !covers -> BooksList(
                            tab = view,
                            ready = ready,
                            listState = if (view == BooksTab.READING) readingState else libraryState,
                            coverFile = coverFile,
                            expandedBookId = expandedBookId,
                            expandedSnippet = expandedSnippet,
                            onToggleExpandBook = onToggleExpandBook,
                            actions = actions,
                            dialogs = dialogs,
                            onRereadBook = onRereadBook,
                            onShowCovers = { setCovers(true) },
                            bottom = covered,
                        )
                        view == BooksTab.LIBRARY && showAll && ready.shelves.isNotEmpty() -> Box(Modifier.pinches(closing = false) { showAll = false }) {
                            val shelves by rememberUpdatedState(ready.shelves)
                            val arrange = remember(dialogs, onPlaceShelf, setCovers) {
                                AllShelvesActions(
                                    coverFile = { files(it) },
                                    onOpen = { id ->
                                        showAll = false
                                        libraryState.requestScrollToItem(shelves.indexOfFirst { it.shelf.id == id }.coerceAtLeast(0))
                                    },
                                    onMove = onPlaceShelf, onActions = { dialogs.panel = it }, onDelete = { dialogs.deleting = it },
                                    onNewShelf = { dialogs.newShelf = true }, onShowList = { showAll = false; setCovers(false) },
                                )
                            }
                            AllShelves(ready, arrange)
                        }
                        view == BooksTab.LIBRARY -> LibraryTab(
                            ready, libraryState, actions, moving,
                            onNewShelf = { dialogs.newShelf = true },
                            onShowList = { setCovers(false) },
                            onAllShelves = { if (ready.shelves.isNotEmpty()) showAll = true },
                            onShelf = { dialogs.panel = it },
                            bottom = covered,
                        )
                        ready.currentlyReading.isEmpty() -> LibraryMessage(R.string.library_currently_reading_empty)
                        else -> ReadingTab(ready, chapterPlace, readingState, actions, bottom = covered)
                    }
                }
            }
            moving.mover?.let { MovedBar(it, Modifier.align(Alignment.BottomCenter)) }
            RisingPanel(
                state = importState,
                onCancel = onCancelImport,
                onDismiss = onDismissImport,
                onOpenBook = { onDismissImport(); actions.onOpen(it) },
                onChooseFile = launchImportPicker,
                onHeight = { panelHeight = it },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        BooksHeader(
            tab = tab,
            onSelect = { tab = it; showAll = false; moving.stopPicking() },
            onAdd = if (ready == null || firstUse) null else launchImportPicker,
            addEnabled = !importState.isInProgress,
            background = bottomBarColor(AppDestination.LIBRARY, importState),
            allShelves = allShelves,
            onShelves = if (hasShelves) ({ showAll = !showAll }) else null,
        )
    }

    ShelfDialogs(
        dialogs, ready, coverFile, onCreateShelf, onRenameShelf, onDeleteShelf, onSetBookShelves, onMoveBookOnShelf, moveBook,
    )
    if (shelfDialogs == null) ShelfPanel(dialogs, ready, coverFile, onMoveShelf)
}

/** The books normally arrive before anyone could notice a spinner, so one appears only when they are late. */
@Composable
private fun SlowLoading(modifier: Modifier) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(500)
        late = true
    }
    if (late) CircularProgressIndicator(modifier)
}

@Composable
private fun LibraryMessage(messageId: Int) {
    Text(
        text = stringResource(messageId),
        modifier = Modifier.padding(horizontal = 28.dp, vertical = BOOKS_TOP),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
