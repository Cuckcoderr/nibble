package dev.readonmob.reader.epub

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * A sharper cover for places that show a book large. It is made from the stored EPUB the first time it is needed and
 * sits beside the small `cover.png`, which never changes. Backups leave it out because it can be made again.
 *
 * An empty file records that the EPUB has nothing better, so the book is opened only once to find out.
 */
internal object LargeCovers {
    private const val FILE_NAME = "cover-large.jpg"
    private const val MAX_EDGE = 1080
    private const val JPEG_QUALITY = 88
    private const val SPACE_TO_LEAVE = 32L * 1024 * 1024

    /** One book at a time, so a screen full of new covers never opens many EPUB files at once. */
    private val oneAtATime = Mutex()

    /** The file to show at [neededEdge] pixels on the long side, or null when the book has no cover picture. */
    fun best(cover: File, neededEdge: Int): File? {
        val large = largeFile(cover)
        return when {
            large.length() > 0 && neededEdge > longEdge(cover) -> large
            cover.isFile -> cover
            else -> null
        }
    }

    /** Makes the large cover when the small one is too small for [neededEdge]. Returns true when a new file is ready. */
    suspend fun prepare(
        cover: File,
        neededEdge: Int,
        usableSpace: (File) -> Long = File::getUsableSpace,
    ): Boolean = withContext(Dispatchers.IO) {
        fun needed() = !largeFile(cover).exists() && neededEdge > longEdge(cover)
        if (!needed()) return@withContext false
        oneAtATime.withLock {
            ensureActive()
            val epub = File(cover.parentFile, "book.epub")
            if (!needed() || !epub.isFile || usableSpace(epub) < SPACE_TO_LEAVE) return@withLock false
            try {
                write(epub, cover)
            } catch (_: IOException) {
                // Nothing was replaced, so the small cover stays. The next visit tries again.
                false
            } catch (_: OutOfMemoryError) {
                // A huge picture on a small phone. The small cover is enough.
                false
            }
        }
    }

    private fun largeFile(cover: File) = File(cover.parentFile, FILE_NAME)

    private fun longEdge(file: File): Int {
        if (!file.isFile) return 0
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        return max(bounds.outWidth, bounds.outHeight).coerceAtLeast(0)
    }

    private fun write(epub: File, cover: File): Boolean {
        val picture = readCover(epub, longEdge(cover))
        val unfinished = File(cover.parentFile, "$FILE_NAME.part")
        try {
            unfinished.outputStream().use { output ->
                if (picture != null && !picture.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)) {
                    throw IOException("Could not save the large cover")
                }
            }
            if (!unfinished.renameTo(largeFile(cover))) throw IOException("Could not keep the large cover")
            return picture != null
        } finally {
            picture?.recycle()
            unfinished.delete()
        }
    }

    /** Null when the EPUB has no readable cover or nothing larger than [smallEdge]. */
    private fun readCover(epub: File, smallEdge: Int): Bitmap? = try {
        ZipFile(epub).use { zip ->
            val entry = EpubPackageParser.readPackage(zip).coverEntry?.let(zip::getEntry) ?: return null
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, options) }
            val edge = max(options.outWidth, options.outHeight)
            if (edge <= smallEdge) return null
            options.inJustDecodeBounds = false
            options.inSampleSize = 1
            while (edge / (options.inSampleSize * 2) >= MAX_EDGE) options.inSampleSize *= 2
            zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, options) }?.let(::onWhite)
        }
    } catch (_: IOException) {
        null
    }

    /** Fits the picture inside [MAX_EDGE] on white, because JPEG turns clear parts black. */
    private fun onWhite(source: Bitmap): Bitmap {
        val scale = (MAX_EDGE.toFloat() / max(source.width, source.height)).coerceAtMost(1f)
        val fitted = Bitmap.createScaledBitmap(
            source,
            (source.width * scale).roundToInt().coerceAtLeast(1),
            (source.height * scale).roundToInt().coerceAtLeast(1),
            true,
        )
        if (fitted !== source) source.recycle()
        if (!fitted.hasAlpha()) return fitted
        val flat = Bitmap.createBitmap(fitted.width, fitted.height, Bitmap.Config.ARGB_8888)
        Canvas(flat).apply { drawColor(Color.WHITE); drawBitmap(fitted, 0f, 0f, null) }
        fitted.recycle()
        return flat
    }
}
