package dev.readonmob.reader.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.readonmob.reader.R
import dev.readonmob.reader.TextPromptDialog
import java.io.File

/** Which shelf dialog is open, by shelf or book ID. It survives rotation. */
@Stable
internal class ShelfDialogState(
    newShelf: MutableState<Boolean>,
    renaming: MutableState<String?>,
    deleting: MutableState<String?>,
    assigning: MutableState<String?>,
    arranging: MutableState<String?>,
    movingBook: MutableState<String?>,
    panel: MutableState<String?>,
) {
    var newShelf by newShelf
    var renaming by renaming
    var deleting by deleting
    var assigning by assigning
    var arranging by arranging

    /** The book being moved on the shelf that is being arranged. */
    var movingBook by movingBook

    /** The shelf whose panel is open. */
    var panel by panel
}

@Composable
internal fun rememberShelfDialogs(): ShelfDialogState {
    val newShelf = rememberSaveable { mutableStateOf(false) }
    val renaming = rememberSaveable { mutableStateOf<String?>(null) }
    val deleting = rememberSaveable { mutableStateOf<String?>(null) }
    val assigning = rememberSaveable { mutableStateOf<String?>(null) }
    val arranging = rememberSaveable { mutableStateOf<String?>(null) }
    val movingBook = rememberSaveable { mutableStateOf<String?>(null) }
    val panel = rememberSaveable { mutableStateOf<String?>(null) }
    return remember { ShelfDialogState(newShelf, renaming, deleting, assigning, arranging, movingBook, panel) }
}

@Composable
internal fun ShelfDialogs(
    open: ShelfDialogState,
    ready: LibraryUiState.Ready?,
    coverFile: (String) -> File,
    onCreateShelf: (String) -> Unit,
    onRenameShelf: (String, String) -> Unit,
    onDeleteShelf: (String) -> Unit,
    onSetBookShelves: (String, Set<String>) -> Unit,
    onMoveBookOnShelf: (String, String, Int) -> Unit,
    moveBook: @Composable (shelfId: String, bookId: String, onLeave: () -> Unit) -> Unit,
) {
    val shelves = ready?.shelves.orEmpty()
    if (open.newShelf) {
        TextPromptDialog(
            title = stringResource(R.string.library_new_shelf),
            label = stringResource(R.string.library_shelf_name_hint),
            onDismiss = { open.newShelf = false },
            onSave = { open.newShelf = false; onCreateShelf(it) },
            nameIsUsed = { name -> shelves.any { it.shelf.name.equals(name, ignoreCase = true) } },
        )
    }

    open.renaming?.let { id ->
        val shelf = ready?.shelves?.firstOrNull { it.shelf.id == id }?.shelf
        if (shelf != null) {
            ShelfRenameDialog(
                currentName = shelf.name,
                onDismiss = { open.renaming = null },
                onSave = { open.renaming = null; onRenameShelf(shelf.id, it) },
                nameIsUsed = { name ->
                    shelves.any { it.shelf.id != id && it.shelf.name.equals(name, ignoreCase = true) }
                },
            )
        } else if (ready != null) {
            open.renaming = null
        }
    }

    open.deleting?.let { id ->
        val namedShelf = ready?.shelves?.firstOrNull { it.shelf.id == id }
        if (namedShelf != null) {
            ShelfDeleteDialog(
                shelfName = namedShelf.shelf.name,
                bookCount = namedShelf.books.size,
                onDismiss = { open.deleting = null },
                onConfirm = { open.deleting = null; if (open.panel == id) open.panel = null; onDeleteShelf(id) },
            )
        } else if (ready != null) {
            open.deleting = null
        }
    }

    open.assigning?.let { bookId ->
        val book = ready?.allBooks?.firstOrNull { it.book.id == bookId }?.book
        if (book != null) {
            ManageShelvesOverlay(
                book = book,
                coverFile = coverFile(book.id),
                shelves = ready.shelves.map { it.shelf },
                selectedIds = ready.shelves.filter { s -> s.books.any { it.book.id == bookId } }.mapTo(HashSet()) { it.shelf.id },
                onCreateShelf = onCreateShelf,
                onDismiss = { open.assigning = null },
                onSave = { open.assigning = null; onSetBookShelves(bookId, it) },
            )
        } else if (ready != null) {
            open.assigning = null
        }
    }

    open.arranging?.let { shelfId ->
        val namedShelf = ready?.shelves?.firstOrNull { it.shelf.id == shelfId }
        if (namedShelf != null) {
            ArrangeShelfOverlay(
                namedShelf = namedShelf,
                coverFile = coverFile,
                onMoveBook = { bookId, dir -> onMoveBookOnShelf(shelfId, bookId, dir) },
                onMoveToGap = { open.movingBook = it },
                onDismiss = { open.arranging = null },
            )
            open.movingBook?.let { bookId -> moveBook(shelfId, bookId) { open.movingBook = null } }
        } else if (ready != null) {
            open.arranging = null
        }
    }
}
