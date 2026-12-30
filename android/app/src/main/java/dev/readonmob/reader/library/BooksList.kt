package dev.readonmob.reader.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.ActionTextButton
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.SectionHeading
import dev.readonmob.reader.data.LibraryBookItem
import java.io.File

/** The plain list, for readers who chose it. It shows titles as text and can preview the saved passage. */
@Composable
internal fun BooksList(
    tab: BooksTab,
    ready: LibraryUiState.Ready,
    listState: LazyListState,
    coverFile: (String) -> File,
    expandedBookId: String?,
    expandedSnippet: ExpandedPlace?,
    onToggleExpandBook: (String) -> Unit,
    actions: ShelfActions,
    dialogs: ShelfDialogState,
    onRereadBook: (String) -> Unit,
    onShowCovers: () -> Unit,
    bottom: Dp = 0.dp,
) {
    val expanded = LibraryBrowseLayout.resolveExpandedBookId(ready.currentlyReading, expandedBookId)
    val emptyLibrary = tab == BooksTab.LIBRARY && ready.shelves.isEmpty() && ready.unshelvedFinished.isEmpty()
    val under = if (emptyLibrary) BOOKS_BOTTOM else BOOKS_TOP
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(ReaderTokens.Spacing.pageEdge, BOOKS_TOP, ReaderTokens.Spacing.pageEdge, under + bottom),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (emptyLibrary) {
            item(key = "new-shelf") {
                NoShelves(
                    nothingFinished = true,
                    onNewShelf = { dialogs.newShelf = true },
                    viewLabel = stringResource(R.string.books_show_covers),
                    onChangeView = onShowCovers,
                    side = 28.dp - ReaderTokens.Spacing.pageEdge,
                )
            }
            return@LazyColumn
        }
        item(key = "view") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionTextButton(stringResource(R.string.books_show_covers), onShowCovers)
                if (tab == BooksTab.LIBRARY) {
                    ActionTextButton(stringResource(R.string.library_new_shelf), { dialogs.newShelf = true }, plus = true)
                }
            }
        }
        if (tab == BooksTab.READING) {
            if (ready.currentlyReading.isEmpty()) message("reading-empty", R.string.library_currently_reading_empty)
            items(ready.currentlyReading, key = { it.book.id }) { item ->
                ReadingListRow(
                    item = item,
                    coverFile = coverFile(item.book.id),
                    expanded = expanded == item.book.id,
                    place = expandedSnippet?.takeIf { it.bookId == item.book.id },
                    onOpenBook = { actions.onOpen(item.book.id) },
                    onToggleExpand = { onToggleExpandBook(item.book.id) },
                    onOpenDetails = { actions.onAbout(item.book.id) },
                    onAssignShelves = if (item.finishedRunCount > 0) ({ dialogs.assigning = item.book.id }) else null,
                    onReread = null,
                )
            }
        } else {
            ready.shelves.forEach { shelf ->
                val id = shelf.shelf.id
                item(key = "name-$id") {
                    ShelfHeaderRow(shelf.shelf.name, onActions = { dialogs.panel = id })
                }
                if (shelf.books.isEmpty()) message("empty-$id", R.string.library_shelf_empty)
                finishedBooks(id, shelf.books, coverFile, actions, dialogs, onRereadBook)
            }
            if (ready.unshelvedFinished.isNotEmpty()) {
                item(key = "finished") { SectionHeading(stringResource(R.string.library_unshelved_finished)) }
                finishedBooks("finished", ready.unshelvedFinished, coverFile, actions, dialogs, onRereadBook)
            }
        }
    }
}

private fun LazyListScope.finishedBooks(
    shelf: String,
    books: List<LibraryBookItem>,
    coverFile: (String) -> File,
    actions: ShelfActions,
    dialogs: ShelfDialogState,
    onReread: (String) -> Unit,
) = items(books, key = { "$shelf-${it.book.id}" }) { item ->
    CompactBookListRow(
        item = item,
        coverFile = coverFile(item.book.id),
        onOpenBook = { actions.onOpen(item.book.id) },
        onOpenDetails = { actions.onAbout(item.book.id) },
        onAssignShelves = { dialogs.assigning = item.book.id },
        onReread = if (item.isFinished) ({ onReread(item.book.id) }) else null,
    )
}

private fun LazyListScope.message(key: String, text: Int) = item(key = key) {
    Text(stringResource(text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
