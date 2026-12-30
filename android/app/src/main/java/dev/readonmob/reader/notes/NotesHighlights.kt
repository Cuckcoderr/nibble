package dev.readonmob.reader.notes

import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.ImmutableBookSource
import dev.readonmob.reader.text.TextBookIndex
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Share the most recent chapter between nearby visible rows. Never save the excerpt in the note. */
internal class HighlightExcerpts {
    private val lock = Mutex()
    private var cached: Pair<Pair<String, Int>, ImmutableBookSource>? = null

    suspend fun read(directory: File, mark: HighlightEntity): String? = withContext(Dispatchers.IO) {
        try {
            val source = lock.withLock {
                val key = mark.bookId to mark.startChapterIndex
                cached?.takeIf { it.first == key }?.second ?: run {
                    val index = TextBookIndex(directory)
                    val chapter = index.chapters().first { it.index == mark.startChapterIndex }
                    index.immutableChapterSource(chapter, index.bookWordCount()).also { cached = key to it }
                }
            }
            source.excerpt(mark)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
}
