package dev.readonmob.reader.library

import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.ShelfBookEntity
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.text.CompletionFeedback
import dev.readonmob.reader.text.SavedPlaceSnippet

internal data class NamedShelf(val shelf: ShelfEntity, val books: List<LibraryBookItem>)

/** The saved place of the open row, after it was read. [snippet] is null when the text of the book could not be opened. */
internal data class ExpandedPlace(val bookId: String, val snippet: SavedPlaceSnippet?)

internal sealed interface LibraryUiState {
    data object Loading : LibraryUiState
    data object Unavailable : LibraryUiState
    data class Ready(
        val allBooks: List<LibraryBookItem>,
        val currentlyReading: List<LibraryBookItem>,
        val shelves: List<NamedShelf>,
        val unshelvedFinished: List<LibraryBookItem>,
        /** Height divided by width for each cover picture. Books without one are missing here. */
        val coverRatios: Map<String, Float> = emptyMap(),
    ) : LibraryUiState
}

internal data class BookDetailsState(
    val item: LibraryBookItem,
    val allShelves: List<ShelfEntity>,
    val assignedShelfIds: Set<String>,
    val completionFeedback: CompletionFeedback?,
    val records: BookRecords = BookRecords(),
    val coverRatio: Float = Hardcover.ORDINARY_RATIO,
    val categories: List<BookCategory> = emptyList(),
)

internal fun buildLibraryState(
    books: List<LibraryBookItem>,
    shelves: List<ShelfEntity>,
    memberships: List<ShelfBookEntity>,
    lastOpenedId: String? = null,
    coverRatios: Map<String, Float> = emptyMap(),
): LibraryUiState.Ready {
    val byId = books.associateBy { it.book.id }
    val byShelf = memberships.groupBy { it.shelfId }
    val shelvedIds = HashSet<String>()
    val namedShelves = shelves.map { shelf ->
        val shelfBooks = byShelf[shelf.id].orEmpty().sortedBy { it.position }.mapNotNull { entry ->
            byId[entry.bookId]?.takeIf { it.finishedRunCount > 0 }?.also { shelvedIds.add(it.book.id) }
        }
        NamedShelf(shelf, shelfBooks)
    }
    return LibraryUiState.Ready(
        allBooks = books,
        currentlyReading = CurrentBook.first(books.filter { !it.isFinished }, lastOpenedId),
        shelves = namedShelves,
        // A book that finished after the last move goes to the end.
        unshelvedFinished = books.filter { it.finishedRunCount > 0 && it.book.id !in shelvedIds }.sortedBy { it.book.finishedPlace ?: Int.MAX_VALUE },
        coverRatios = coverRatios,
    )
}
