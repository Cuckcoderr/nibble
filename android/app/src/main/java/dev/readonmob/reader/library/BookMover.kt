package dev.readonmob.reader.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.readonmob.reader.data.BookMove
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ShelfPlacementDao

/** Where moved books go. */
internal sealed interface MoveTo {
    /** In front of the book [before], or at the end when that is null. */
    data class Shelf(val id: String, val name: String, val before: String? = null) : MoveTo
    data class NewShelf(val name: String) : MoveTo
    data object OffShelf : MoveTo

    /** The new [order] of the finished books on no shelf. */
    data class Finished(val name: String, val order: List<String>) : MoveTo
}

/** What just happened, and how to take it back. [shelf] is null for books that were taken off. */
internal class MovedNotice(val shelf: String?, val undo: suspend () -> Unit)

/** Stores the moves that the reader makes by hand in Library, and takes back the last one. */
internal class BookMover(
    private val dao: ReaderDao,
    private val placements: ShelfPlacementDao,
    private val clock: () -> Long,
    private val launch: (problem: String, block: suspend () -> Unit) -> Unit,
) {
    var notice by mutableStateOf<MovedNotice?>(null)
        private set

    fun move(books: List<BookMove>, to: MoveTo) = launch("Could not move the books") {
        if (books.isEmpty()) return@launch
        notice = null
        notice = when (to) {
            is MoveTo.Shelf -> placements.move(books, to.id, to.before)?.let { MovedNotice(to.name) { placements.undo(it) } }
            MoveTo.OffShelf -> placements.move(books, null, null)?.let { MovedNotice(null) { placements.undo(it) } }
            is MoveTo.Finished -> placements.orderFinished(to.order).let { MovedNotice(to.name) { placements.placeFinished(it) } }
            is MoveTo.NewShelf -> {
                val shelf = dao.createShelf(to.name, createdAtMillis = clock())
                placements.move(books, shelf.id, null)?.let {
                    MovedNotice(shelf.name) {
                        placements.undo(it)
                        // The reader may have put another book on the new shelf since.
                        if (dao.shelfBooks(shelf.id).isEmpty()) dao.deleteShelf(shelf.id)
                    }
                }
            }
        }
    }

    fun undo() {
        val last = notice ?: return
        notice = null
        launch("Could not undo the move") { last.undo() }
    }

    fun forget() {
        notice = null
    }
}
