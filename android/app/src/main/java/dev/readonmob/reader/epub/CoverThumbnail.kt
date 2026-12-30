package dev.readonmob.reader.epub

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** The small `cover.png` of a book. An import and a restore make it the same way. */
internal object CoverThumbnail {
    const val COVER_FILE = "cover.png"
    private const val COVER_MAX_EDGE = 384

    fun write(zip: ZipFile, entryName: String, coverFile: File) {
        val entry = zip.getEntry(entryName) ?: return
        val bitmap = try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, bounds) }
            val longestEdge = maxOf(bounds.outHeight, bounds.outWidth)
            if (longestEdge <= 0) return
            var sample = 1
            while (longestEdge / sample > COVER_MAX_EDGE) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, options) }
        } catch (_: IOException) {
            // An unreadable optional image still allows the book to be imported.
            null
        } catch (_: OutOfMemoryError) {
            // So does a picture too large for this phone.
            null
        } ?: return
        try {
            coverFile.outputStream().buffered().use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    throw IOException("Could not save the cover thumbnail")
                }
            }
        } catch (error: IOException) {
            // A half written picture must not stay.
            coverFile.delete()
            throw error
        } finally {
            bitmap.recycle()
        }
    }
}
