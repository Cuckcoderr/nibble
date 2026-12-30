package dev.readonmob.reader.library

import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.ShelfPlacement
import kotlin.math.abs

/** A gap on a shelf: in front of the book [before], or the end of the shelf when that is null. */
internal data class PlaceTarget(val shelfId: String, val before: String?)

/** [missed] is true when the last chosen gap was gone, so nothing was written. */
internal data class Placing(val placed: ShelfPlacement? = null, val missed: Boolean = false)

/** Where the placed book stands on [shelf], counted from 0. */
internal data class LandedPlace(val shelf: NamedShelf, val at: Int) {
    val total: Int get() = shelf.books.size
    val previous: LibraryBookItem? get() = shelf.books.getOrNull(at - 1)
}

/** Null until the library shows the book in its new place, so the screen never claims more than is saved. */
internal fun LibraryUiState.Ready.landed(placed: ShelfPlacement?): LandedPlace? {
    val shelf = shelves.firstOrNull { it.shelf.id == placed?.shelfId } ?: return null
    val at = shelf.books.indexOfFirst { it.book.id == placed?.bookId }
    return if (at < 0 || shelf.books.getOrNull(at + 1)?.book?.id != placed?.before) null else LandedPlace(shelf, at)
}

/** The middle of a gap on the screen. */
internal data class GapSpot(val x: Float, val before: String?)

internal fun nearestGap(x: Float, spots: List<GapSpot>): GapSpot? = spots.minByOrNull { abs(it.x - x) }

/** The first book in sight and how much of it is scrolled away. */
internal data class RowPlace(val index: Int, val offset: Float)

/**
 * Where a row starts so that the book at [at] ends [endRoom] before the right edge of [room]. A book near the start needs no
 * scrolling. [spans] are the widths of the books, and [start] is the space before the first.
 */
internal fun landedRow(spans: List<Float>, at: Int, gap: Float, start: Float, room: Float, endRoom: Float): RowPlace {
    val right = start + spans.take(at + 1).sum() + gap * at + endRoom
    var left = (right - room).coerceAtLeast(0f)
    for ((i, span) in spans.withIndex()) {
        if (left < span + gap) return RowPlace(i, left)
        left -= span + gap
    }
    return RowPlace(0, 0f)
}

/** Speed of a list while a book is held near its edge, from -1 to 1. It grows toward the edge and is 0 away from it. */
internal fun edgeSpeed(at: Float, start: Float, end: Float, zone: Float): Float = when {
    at < start + zone -> -((start + zone - at) / zone).coerceAtMost(1f)
    at > end - zone -> ((at - end + zone) / zone).coerceAtMost(1f)
    else -> 0f
}
