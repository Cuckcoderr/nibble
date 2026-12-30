package dev.readonmob.reader.notes

import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.text.FoundPassage

/** One result, or More in this book. [id] finds it again after the reader comes back. */
internal sealed interface SearchResult {
    val id: String

    /** [number] is the passage's place in the book's list, because two passages can start at the same word. */
    data class Passage(val book: BookEntity, val found: FoundPassage, val number: Int) : SearchResult {
        override val id = "book:${book.id}:${found.chapterIndex}:${found.word}:$number"
    }

    /** [text] is the found sentence of a highlight that has no note. */
    data class Slip(val book: BookEntity, val item: SlipItem, val text: String? = null) : SearchResult {
        override val id = item.key
    }

    data class Page(val page: JournalPage) : SearchResult {
        override val id = "journal:${page.entry.id}"
    }

    data class More(val book: BookEntity) : SearchResult {
        override val id = "more:${book.id}"
    }
}

/**
 * One item of the list. The first item of a book holds up to [TOGETHER] results, so the book beside them always has room.
 * [group] counts the books and Journal sections from the top.
 */
internal class SearchItem(val group: Int, val first: Boolean, val last: Boolean, val results: List<SearchResult>) {
    val key: String get() = results.first().id
}

private const val TOGETHER = 3

internal fun SearchState.items(): List<SearchItem> {
    val groups = books.map { found ->
        found.passages.mapIndexed { i, passage -> SearchResult.Passage(found.book, passage, i) } + found.slips.map { SearchResult.Slip(found.book, it) } +
            found.marks.map { SearchResult.Slip(found.book, it.item, it.text) } +
            listOfNotNull(SearchResult.More(found.book).takeIf { found.more })
    } + journal.map { section -> section.pages.map { SearchResult.Page(it) } }
    return groups.flatMapIndexed { group, results ->
        val parts = listOf(results.take(TOGETHER)) + results.drop(TOGETHER).map { listOf(it) }
        parts.mapIndexed { i, part -> SearchItem(group, first = i == 0, last = i == parts.lastIndex, part) }
    }
}
