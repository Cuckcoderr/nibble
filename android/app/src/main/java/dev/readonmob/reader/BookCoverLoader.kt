package dev.readonmob.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.res.ResourcesCompat
import dev.readonmob.reader.epub.LargeCovers
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Everything that decides how one book looks on screen. */
internal data class BookCoverRequest(
    val coverFile: File?,
    val bookId: String,
    val title: String,
    val author: String?,
    val widthPx: Int,
    val heightPx: Int,
    val look: CoverLook = CoverLook.Unknown,
    val dark: Boolean = false,
    val density: Float = 1f,
    /** On a shelf [widthPx] is the width of an ordinary cover. Elsewhere it is the width of the whole space. */
    val onShelf: Boolean = false,
    /** A pale book with nothing on it, for one that is not in the library yet. */
    val blank: Boolean = false,
    /** A Journal section in cloth with a stamped title. The cloth is blue without a [journalFace]. */
    val journal: Boolean = false,
    /** Custom cloth, foil stamp and edge trim for a Journal book. */
    val journalFace: JournalCoverFace? = null,
) {
    val longEdge: Int get() = max(widthPx, heightPx)

    /** The words on a cloth book and the look of a Journal book. They also keep two books apart when neither has an ID. */
    val words: String get() = title + "\n" + author.orEmpty() + (journalFace?.let { "\n" + it.cacheTag } ?: "")
}

/** A drawn book. The front cover's top left corner is at [left], [top] inside [image]. */
internal class DrawnBook(
    val image: ImageBitmap,
    val left: Int,
    val top: Int,
    val fit: Hardcover.Fit,
    /** The color of the foot of its front. It is read here, because nobody can read a picture that is only on the graphics chip. */
    val foot: Color = footOf(image.asAndroidBitmap(), left, top, fit),
)

/** Draws books in the background and keeps the recent ones in memory. */
internal object BookCoverCache {
    private const val MIN_CACHE_BYTES = 4L * 1024 * 1024
    private const val MAX_CACHE_BYTES = 32L * 1024 * 1024

    private val cache = BoundedCoverCache<DrawnBook>(
        maxBytes = (Runtime.getRuntime().maxMemory() / 8L).coerceIn(MIN_CACHE_BYTES, MAX_CACHE_BYTES).toInt(),
    )

    /** Two at a time leaves room for the screen itself while a full page of books is drawn. */
    private val drawing = Dispatchers.IO.limitedParallelism(2)

    @Volatile
    private var fonts: Triple<Typeface, Typeface, Typeface>? = null

    /** The last drawing at this size, which may show an older place until [load] finishes. */
    fun peek(request: BookCoverRequest): DrawnBook? =
        cache.peekLatestForSlot(request.bookId, request.widthPx, request.heightPx, request.dark, request.words)?.second

    /** Lets the older half go. The covers that were seen last stay, so the shelf behind an open book comes back whole. */
    fun giveBackHalf() = cache.trimTo(cache.maxBytes / 2)

    /** Null only when memory is too short to show any picture of the book. A cover that [moves] is drawn at many sizes. */
    suspend fun load(context: Context, request: BookCoverRequest, moves: Boolean = false): DrawnBook? = withContext(drawing) {
        val source = request.coverFile?.let { LargeCovers.best(it, request.longEdge) }
        val key = BookCoverCacheKey(
            editionId = request.bookId,
            revision = CoverRevision(source?.lastModified() ?: 0L, source?.length() ?: 0L, source?.path.orEmpty()),
            targetWidthPx = request.widthPx,
            targetHeightPx = request.heightPx,
            look = request.look,
            dark = request.dark,
            words = request.words,
        )
        cache.get(key)?.let { return@withContext it }
        ensureActive()
        val drawn = try {
            draw(context, request, source).let { if (moves) it else it.onChip() }
        } catch (_: OutOfMemoryError) {
            null
        } ?: return@withContext null
        drawn.image.prepareToDraw()
        cache.put(key, drawn, drawn.image.width * drawn.image.height * 4)
        drawn
    }

    fun clear() = cache.clear()

    /**
     * Android draws from a copy on the graphics chip. This keeps only that copy, so the cover takes its memory once and not
     * twice. Android 8 can lose such pictures. The smaller copies that a moving cover needs do not exist there.
     */
    private fun DrawnBook.onChip(): DrawnBook {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return this
        val drawn = image.asAndroidBitmap()
        val kept = drawn.copy(Bitmap.Config.HARDWARE, false) ?: return this
        drawn.recycle()
        return DrawnBook(kept.asImageBitmap(), left, top, fit, foot)
    }

    private fun draw(context: Context, request: BookCoverRequest, source: File?): DrawnBook {
        val cover = source?.let { decode(it, request) } ?: request.coverFile?.takeIf { it != source && it.isFile }?.let { decode(it, request) }
        val fit = cover?.second ?: fit(request, ratio = 1.5f)
        val flat = cover?.first
        return try {
            val painter = HardcoverPainter(
                fit, request.look, request.dark, request.density, request.bookId.hashCode(),
                request.blank, request.journal, request.journalFace,
            )
            val drawing = painter.draw(flat, if (flat == null && !request.blank) clothWords(context, request) else null)
            flat?.recycle()
            DrawnBook(drawing.bitmap.asImageBitmap(), drawing.left, drawing.top, fit)
        } catch (error: OutOfMemoryError) {
            // The flat cover is already in memory, so show it alone.
            DrawnBook((flat ?: throw error).asImageBitmap(), 0, 0, fit)
        }
    }

    private fun fit(request: BookCoverRequest, ratio: Float) = if (request.onShelf) {
        Hardcover.standing(request.widthPx.toFloat(), request.look.words, ratio)
    } else {
        Hardcover.fit(request.widthPx.toFloat(), request.heightPx.toFloat(), request.look.words, ratio)
    }

    /** Reads the whole cover at the size it will be drawn, never cropped. Null when the file is not a picture. */
    private fun decode(file: File, request: BookCoverRequest): Pair<Bitmap, Hardcover.Fit>? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        val fit = fit(request, options.outHeight / options.outWidth.toFloat())
        val width = fit.width.roundToInt().coerceAtLeast(1)
        val height = fit.height.roundToInt().coerceAtLeast(1)
        options.inJustDecodeBounds = false
        options.inSampleSize = BookCoverSizing.calculateInSampleSize(options.outWidth, options.outHeight, width, height)
        val decoded = BitmapFactory.decodeFile(file.path, options) ?: return null
        val scaled = Bitmap.createScaledBitmap(decoded, width, height, true)
        if (scaled !== decoded) decoded.recycle()
        return scaled to fit
    }

    private fun clothWords(context: Context, request: BookCoverRequest): ClothWords {
        val (title, author, journal) = fonts ?: Triple(
            font(context, R.font.rom_literata_semibold, Typeface.SERIF),
            font(context, R.font.rom_rubik_regular, Typeface.SANS_SERIF),
            font(context, R.font.rom_literata_medium, Typeface.SERIF),
        ).also { fonts = it }
        return ClothWords(request.title, request.author, if (request.journal || request.journalFace != null) journal else title, author)
    }

    private fun font(context: Context, id: Int, fallback: Typeface): Typeface =
        runCatching { ResourcesCompat.getFont(context, id) }.getOrNull() ?: fallback
}
