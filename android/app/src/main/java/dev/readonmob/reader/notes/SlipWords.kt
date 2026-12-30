package dev.readonmob.reader.notes

import dev.readonmob.reader.data.HighlightEntity
import java.io.File

private const val KEPT = 500

/** The words on a slip. A highlight takes them from the book's file, and the last [KEPT] stay in memory. */
internal class SlipWords(
    private val indexDirectory: (String) -> File,
    private val read: suspend (File, HighlightEntity) -> String? = HighlightExcerpts()::read,
) {
    private val kept = object : LinkedHashMap<HighlightEntity, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<HighlightEntity, String>) = size > KEPT
    }

    /** The passage when it is known without reading the book. Null means [read] has to find it. */
    fun known(item: SlipItem): String? {
        item.note?.excerpt?.takeIf { it.isNotBlank() }?.let { return it }
        if (item.parts.isEmpty()) return ""
        val words = synchronized(kept) { item.parts.map { kept[it] ?: return null } }
        return words.together()
    }

    /** The passage, or an empty text when the book no longer has it. */
    suspend fun read(item: SlipItem): String {
        known(item)?.let { return it }
        val directory = indexDirectory(item.bookId)
        return passageOf(item.parts) { part ->
            synchronized(kept) { kept[part] } ?: read(directory, part)?.also { synchronized(kept) { kept[part] = it } }
        }
    }

    fun hasBook(bookId: String): Boolean = indexDirectory(bookId).isDirectory
}

/** The words of a mark's [parts], in their order. Empty when one of them cannot be read. */
internal suspend fun passageOf(parts: List<HighlightEntity>, read: suspend (HighlightEntity) -> String?): String {
    return parts.map { read(it) ?: return "" }.together()
}

private fun List<String>.together() = joinToString(" … ") { it.trim() }
