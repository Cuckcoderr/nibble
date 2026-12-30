package dev.readonmob.reader.data

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction

/**
 * What a placement did, so that Undo can reverse exactly that. The book stands in front of [before], or at the end when that is null.
 * [wasAt] is null when the book was not on the shelf before.
 */
data class ShelfPlacement(val shelfId: String, val bookId: String, val before: String?, val wasAt: Int?)

/** Puts [id] in front of [before], or at the end when that is null. Null when [before] is not here, so nothing is written. */
internal fun List<String>.placed(id: String, before: String?): List<String>? {
    val others = filter { it != id }
    val at = if (before == null) others.size else others.indexOf(before)
    return if (at < 0) null else others.take(at) + id + others.drop(at)
}

/** One book that leaves the shelf [from], or null when it stands on none. */
data class BookMove(val bookId: String, val from: String?)

/** The books of every shelf that a move changed, before and after it, so that Undo can reverse exactly that. */
data class MovedBooks(val before: Map<String, List<String>>, val after: Map<String, List<String>>)

/**
 * The shelves that change when [moves] go to the shelf [to], in front of [before] or at the end. A null [to] only takes them off.
 * Each book leaves only the shelf it came from, and a book that is already on the new shelf stands there once.
 */
internal fun Map<String, List<String>>.moved(moves: List<BookMove>, to: String?, before: String? = null): Map<String, List<String>> {
    val next = LinkedHashMap(this)
    for (move in moves) move.from?.takeIf { it != to }?.let { from -> next[from] = next[from].orEmpty() - move.bookId }
    if (to != null) {
        val books = moves.map { it.bookId }.distinct()
        val others = next[to].orEmpty().filter { it !in books }
        val at = others.indexOf(before).takeIf { it >= 0 } ?: others.size
        next[to] = others.take(at) + books + others.drop(at)
    }
    return next.filter { (shelf, order) -> order != this[shelf] }
}

/** The order before a move, without a book that was taken away since and with one that came since. */
internal fun undoneOrder(before: List<String>, after: List<String>, now: List<String>): List<String> =
    before.filter { it !in after || it in now } + now.filter { it !in after && it !in before }

/** Places books between others on a shelf, and shelves between others. Each change happens whole or not at all. */
@Dao
abstract class ShelfPlacementDao {
    /**
     * Adds the book to one shelf, or moves it there when it is already on that shelf. Its other shelves stay as they are.
     * Returns null and writes nothing when the shelf or the book it should stand in front of is gone, or the book was
     * never finished.
     */
    @Transaction
    open suspend fun place(shelfId: String, bookId: String, beforeBookId: String?): ShelfPlacement? {
        if (countShelf(shelfId) == 0 || countFinishes(bookId) == 0) return null
        val now = bookIds(shelfId)
        val next = now.placed(bookId, beforeBookId) ?: return null
        write(shelfId, next)
        return ShelfPlacement(shelfId, bookId, beforeBookId, now.indexOf(bookId).takeIf { it >= 0 })
    }

    @Transaction
    open suspend fun undo(placement: ShelfPlacement) {
        if (countShelf(placement.shelfId) == 0) return
        val others = bookIds(placement.shelfId).filter { it != placement.bookId }
        val back = placement.wasAt?.coerceAtMost(others.size)
        if (back == null) remove(placement.shelfId, placement.bookId)
        write(placement.shelfId, if (back == null) others else others.take(back) + placement.bookId + others.drop(back))
    }

    /** Moves books from one shelf to another, as [moved] says. Returns null and writes nothing when nothing would change. */
    @Transaction
    open suspend fun move(moves: List<BookMove>, to: String?, before: String?): MovedBooks? {
        if (to != null && countShelf(to) == 0) return null
        val now = (moves.mapNotNull { it.from } + listOfNotNull(to)).distinct().associateWith { bookIds(it) }
        val real = moves.filter { countFinishes(it.bookId) > 0 && (it.from == null || it.bookId in now.getValue(it.from)) }
        val after = if (real.isEmpty()) emptyMap() else now.moved(real, to, before)
        if (after.isEmpty()) return null
        after.forEach { (shelf, order) -> replace(shelf, order) }
        return MovedBooks(now.filterKeys { it in after }, after)
    }

    @Transaction
    open suspend fun undo(move: MovedBooks) {
        for ((shelf, before) in move.before) {
            if (countShelf(shelf) == 0) continue
            // A book that was deleted from the app since cannot come back.
            replace(shelf, undoneOrder(before, move.after.getValue(shelf), bookIds(shelf)).filter { countFinishes(it) > 0 })
        }
    }

    /** Stores the order of the finished books on no shelf. Returns the places they had, for [placeFinished]. */
    @Transaction
    open suspend fun orderFinished(bookIds: List<String>): Map<String, Int?> {
        val before = bookIds.associateWith { finishedPlace(it) }
        placeFinished(bookIds.withIndex().associate { (at, id) -> id to at })
        return before
    }

    @Transaction
    open suspend fun placeFinished(places: Map<String, Int?>) = places.forEach { (id, place) -> setFinishedPlace(id, place) }

    @Query("SELECT finishedPlace FROM books WHERE id = :bookId")
    protected abstract suspend fun finishedPlace(bookId: String): Int?

    @Query("UPDATE books SET finishedPlace = :place WHERE id = :bookId")
    protected abstract suspend fun setFinishedPlace(bookId: String, place: Int?)

    /** Moves a shelf in front of another, or to the end. Returns false when either is gone. */
    @Transaction
    open suspend fun moveShelf(shelfId: String, beforeShelfId: String?): Boolean {
        val now = shelfIds()
        if (shelfId !in now) return false
        val next = now.placed(shelfId, beforeShelfId) ?: return false
        next.forEachIndexed { at, id -> setShelfPosition(id, at) }
        return true
    }

    private suspend fun replace(shelfId: String, bookIds: List<String>) {
        bookIds(shelfId).filter { it !in bookIds }.forEach { remove(shelfId, it) }
        write(shelfId, bookIds)
    }

    private suspend fun write(shelfId: String, bookIds: List<String>) =
        bookIds.forEachIndexed { at, bookId -> if (setPosition(shelfId, bookId, at) == 0) insert(shelfId, bookId, at) }

    @Query("SELECT COUNT(*) FROM shelves WHERE id = :shelfId")
    protected abstract suspend fun countShelf(shelfId: String): Int

    @Query("SELECT COUNT(*) FROM reading_runs WHERE bookId = :bookId AND finishedAtMillis IS NOT NULL")
    protected abstract suspend fun countFinishes(bookId: String): Int

    @Query("SELECT id FROM shelves ORDER BY position, createdAtMillis, id")
    protected abstract suspend fun shelfIds(): List<String>

    @Query("SELECT bookId FROM shelf_books WHERE shelfId = :shelfId ORDER BY position, bookId")
    protected abstract suspend fun bookIds(shelfId: String): List<String>

    @Query("UPDATE shelf_books SET position = :position WHERE shelfId = :shelfId AND bookId = :bookId")
    protected abstract suspend fun setPosition(shelfId: String, bookId: String, position: Int): Int

    @Query("UPDATE shelves SET position = :position WHERE id = :shelfId")
    protected abstract suspend fun setShelfPosition(shelfId: String, position: Int)

    @Query("INSERT INTO shelf_books(shelfId, bookId, position) VALUES(:shelfId, :bookId, :position)")
    protected abstract suspend fun insert(shelfId: String, bookId: String, position: Int)

    @Query("DELETE FROM shelf_books WHERE shelfId = :shelfId AND bookId = :bookId")
    protected abstract suspend fun remove(shelfId: String, bookId: String)
}
