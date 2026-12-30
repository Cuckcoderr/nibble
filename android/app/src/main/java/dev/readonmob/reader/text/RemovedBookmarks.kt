package dev.readonmob.reader.text

import dev.readonmob.reader.data.BookmarkEntity

internal val BookmarkOrder: Comparator<BookmarkEntity> =
    compareBy<BookmarkEntity>({ it.wordOffset }, { it.createdAtMillis }, { it.id })

internal data class BookmarkRow(val bookmark: BookmarkEntity, val removed: Boolean)

/**
 * The bookmarks deleted since the list opened. Each keeps its row, so Undo stands where the bookmark was. The database
 * answers later than the reader taps, so a restored bookmark stays in [restoring] until the database has it again.
 */
internal data class RemovedBookmarks(
    val removed: Map<String, BookmarkEntity> = emptyMap(),
    val restoring: Map<String, BookmarkEntity> = emptyMap(),
) {
    fun rows(stored: List<BookmarkEntity>): List<BookmarkRow> =
        (stored.associateBy { it.id } + restoring + removed).values.sortedWith(BookmarkOrder).map { BookmarkRow(it, it.id in removed) }

    fun remove(bookmark: BookmarkEntity) = RemovedBookmarks(removed + (bookmark.id to bookmark), restoring - bookmark.id)

    fun undo(bookmark: BookmarkEntity) = RemovedBookmarks(removed - bookmark.id, restoring + (bookmark.id to bookmark))

    /** The time for Undo is over. */
    fun forget(bookmark: BookmarkEntity) = copy(removed = removed - bookmark.id)

    fun reconcile(stored: List<BookmarkEntity>): RemovedBookmarks {
        val ids = stored.mapTo(HashSet()) { it.id }
        return copy(restoring = restoring.filterKeys { it !in ids })
    }

    fun save(): ArrayList<Any?> = listOf(removed, restoring).flatMapTo(ArrayList()) { map ->
        listOf<Any?>(map.size) + map.values.flatMap { listOf(it.id, it.bookId, it.wordOffset, it.label, it.createdAtMillis) }
    }

    companion object {
        fun restore(saved: List<Any?>): RemovedBookmarks {
            val values = saved.iterator()
            fun next() = List(values.next() as Int) {
                BookmarkEntity(
                    id = values.next() as String,
                    bookId = values.next() as String,
                    wordOffset = values.next() as Int,
                    label = values.next() as String?,
                    createdAtMillis = values.next() as Long,
                )
            }.associateBy { it.id }
            return RemovedBookmarks(removed = next(), restoring = next())
        }
    }
}

/**
 * The bookmark of the passage from [startWord] to [endWordExclusive]: the first one that stands in it. A new passage
 * length can put it in the middle. Without an end, only the first word counts.
 */
internal fun List<BookmarkEntity>.passageBookmark(startWord: Int, endWordExclusive: Int?): BookmarkEntity? =
    filter { it.wordOffset >= startWord && it.wordOffset < (endWordExclusive ?: (startWord + 1)) }.minByOrNull { it.wordOffset }
