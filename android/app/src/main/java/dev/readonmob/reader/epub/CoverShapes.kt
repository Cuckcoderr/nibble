package dev.readonmob.reader.epub

import android.graphics.BitmapFactory
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The height of each cover divided by its width. Shelves need it before a cover is drawn, so that no book moves afterward. */
internal class CoverShapes(private val coverFile: (String) -> File) {
    private val known = ConcurrentHashMap<String, Float>()

    /** Leaves out books without a cover picture. Reads only the first bytes of each file, once. */
    suspend fun of(bookIds: List<String>): Map<String, Float> {
        if (bookIds.any { !known.containsKey(it) }) {
            withContext(Dispatchers.IO) { bookIds.forEach { id -> if (!known.containsKey(id)) read(coverFile(id))?.let { known[id] = it } } }
        }
        return bookIds.mapNotNull { id -> known[id]?.let { id to it } }.toMap()
    }

    private fun read(cover: File): Float? {
        // A book that an older version restored has no small cover, so the large one gives its shape once it is made.
        val file = if (cover.isFile) cover else LargeCovers.best(cover, 1) ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        return if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outHeight / bounds.outWidth.toFloat() else null
    }
}
