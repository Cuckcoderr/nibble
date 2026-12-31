package dev.readonmob.reader.epub

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.core.graphics.scale
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlin.math.roundToInt

/*
 * The one place that reads a picture file of a book. Its format comes from its bytes, because books often name it wrong.
 * A new format is added to [pictureFormat], [measurePicture] and [decodePicture] here. SvgDrawing.kt reads drawings.
 */

/** [newer] formats can be read only by later versions of Android, and some phones never read them. */
internal enum class PictureFormat(val newer: Boolean = false) {
    JPEG, PNG, GIF, WEBP, BMP, HEIF(newer = true), AVIF(newer = true),

    /** A file of XML, which may be a drawing. */
    SVG,
}

/** [width] and [height] as the picture is shown. Both are 0 for one that this phone cannot read or will not draw. */
internal class MeasuredPicture(val width: Int, val height: Int)

private const val HEAD_BYTES = 64
private const val MAX_PICTURE_BYTES = 32L * 1024 * 1024
private const val MAX_PICTURE_PIXELS = 64_000_000L

/** The longest side that every phone can draw. */
private const val DRAWABLE_EDGE = 4096

internal fun pictureFormat(head: ByteArray): PictureFormat? {
    fun at(offset: Int, text: String) =
        head.size >= offset + text.length && text.indices.all { head[offset + it] == text[it].code.toByte() }
    return when {
        at(0, "\u00FF\u00D8\u00FF") -> PictureFormat.JPEG
        at(0, "\u0089PNG\r\n\u001A\n") -> PictureFormat.PNG
        at(0, "GIF87a") || at(0, "GIF89a") -> PictureFormat.GIF
        at(0, "RIFF") && at(8, "WEBP") -> PictureFormat.WEBP
        // Two letters are little to go by, so the size of the header after them is checked too.
        at(0, "BM") && head.size > 17 && head[14].toInt() in BMP_HEADERS && (15..17).all { head[it] == 0.toByte() } ->
            PictureFormat.BMP
        at(4, "ftyp") -> {
            // The first brand and the ones it says it can be read as.
            val brands = (8..head.size - 4 step 4).filter { it != 12 }.map { String(head, it, 4, Charsets.ISO_8859_1) }
            when {
                brands.any { it == "avif" || it == "avis" } -> PictureFormat.AVIF
                brands.any { it in HEIF_BRANDS } -> PictureFormat.HEIF
                else -> null
            }
        }
        startsMarkup(head) -> PictureFormat.SVG
        else -> null
    }
}

/** The first letter, after a mark of the encoding and empty room, opens a tag. */
private fun startsMarkup(head: ByteArray): Boolean =
    head.map { (it.toInt() and 0xFF).toChar() }.firstOrNull { it !in BEFORE_A_TAG } == '<'

private const val BEFORE_A_TAG = "\u0000 \t\n\r\u00EF\u00BB\u00BF\u00FE\u00FF"

private val BMP_HEADERS = setOf(12, 40, 52, 56, 64, 108, 124)
private val HEIF_BRANDS = setOf("heic", "heix", "hevc", "hevx", "heim", "heis", "mif1", "msf1")

/** Null for a file that is missing, damaged, huge or no picture that is known. */
internal fun measurePicture(zip: ZipFile, name: String): MeasuredPicture? = try {
    zip.getEntry(name)?.takeIf { !it.isDirectory && it.size <= MAX_PICTURE_BYTES }?.let { entry ->
        val format = pictureFormat(zip.head(entry))
        if (format == null) return null
        if (format == PictureFormat.SVG) return zip.drawing(entry)?.let { MeasuredPicture(it.width, it.height) }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        zip.picture(entry).use { BitmapFactory.decodeStream(it, null, bounds) }
        val width = bounds.outWidth
        val height = bounds.outHeight
        when {
            width <= 0 || height <= 0 -> MeasuredPicture(0, 0).takeIf { format.newer }
            width.toLong() * height > MAX_PICTURE_PIXELS -> null
            format == PictureFormat.JPEG && zip.orientation(entry) >= ExifInterface.ORIENTATION_TRANSPOSE ->
                MeasuredPicture(height, width)
            else -> MeasuredPicture(width, height)
        }
    }
} catch (_: IOException) {
    null
} catch (_: RuntimeException) {
    null
}

/**
 * The picture [name] of the book, turned as its camera says and no larger than [maxWidth] by [maxHeight]. Null when it is
 * missing, damaged, too large for this phone or in a format that this phone cannot read.
 */
internal fun decodePicture(
    book: File,
    name: String,
    maxWidth: Int,
    maxHeight: Int,
    mostPixels: Long,
    longestEdge: Int = DRAWABLE_EDGE,
): Bitmap? = try {
    ZipFile(book).use { zip ->
        InlineDrawing.of(name)?.let { inline ->
            return inline.read(zip)?.let { drawDrawing(it, maxWidth, maxHeight, mostPixels, longestEdge) }
        }
        val entry = zip.getEntry(name)?.takeIf { it.size <= MAX_PICTURE_BYTES } ?: return null
        val format = pictureFormat(zip.head(entry)) ?: return null
        if (format == PictureFormat.SVG) {
            return zip.drawing(entry)?.let { drawDrawing(it, maxWidth, maxHeight, mostPixels, longestEdge) }
        }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        zip.picture(entry).use { BitmapFactory.decodeStream(it, null, options) }
        val width = options.outWidth
        val height = options.outHeight
        if (width <= 0 || height <= 0 || width.toLong() * height > MAX_PICTURE_PIXELS) return null
        val orientation = if (format == PictureFormat.JPEG) zip.orientation(entry) else ExifInterface.ORIENTATION_NORMAL
        // A turned picture is read on its side, so the room is turned too.
        val turned = orientation >= ExifInterface.ORIENTATION_TRANSPOSE
        val roomWidth = if (turned) maxHeight else maxWidth
        val roomHeight = if (turned) maxWidth else maxHeight
        val scale = minOf(roomWidth.toFloat() / width, roomHeight.toFloat() / height, 1f)
        options.inJustDecodeBounds = false
        options.inSampleSize = pictureSample(
            width,
            height,
            (width * scale).roundToInt(),
            (height * scale).roundToInt(),
            mostPixels,
            longestEdge,
        )
        zip.picture(entry).use { BitmapFactory.decodeStream(it, null, options) }
            ?.upright(orientation)?.fitted(maxWidth, maxHeight)
    }
} catch (_: IOException) {
    null
} catch (_: RuntimeException) {
    null
} catch (_: OutOfMemoryError) {
    null
}

/**
 * The power of two that a picture is shrunk by while it is read. It stays at least [neededWidth] by [neededHeight] sharp,
 * unless that is more than [mostPixels] or has a side over [longestEdge].
 */
internal fun pictureSample(
    width: Int,
    height: Int,
    neededWidth: Int,
    neededHeight: Int,
    mostPixels: Long,
    longestEdge: Int = DRAWABLE_EDGE,
): Int {
    var sample = 1
    while (width / (sample * 2) >= maxOf(neededWidth, 1) && height / (sample * 2) >= maxOf(neededHeight, 1)) sample *= 2
    while (
        (width / sample).toLong() * (height / sample) > mostPixels ||
        width / sample > longestEdge || height / sample > longestEdge
    ) {
        sample *= 2
    }
    return sample
}

/** The size of a cover, or null for one that is damaged or over the limits of every other picture. */
internal fun ZipFile.coverBounds(entry: ZipEntry): BitmapFactory.Options? {
    if (entry.size > MAX_PICTURE_BYTES) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    picture(entry).use { BitmapFactory.decodeStream(it, null, bounds) }
    return bounds.takeIf { it.outWidth > 0 && it.outHeight > 0 && it.outWidth.toLong() * it.outHeight <= MAX_PICTURE_PIXELS }
}

/** A damaged book can name a false size for a file, so the bytes themselves are counted too. */
internal fun ZipFile.picture(entry: ZipEntry): InputStream =
    EpubIndexer.LimitedInputStream(getInputStream(entry), MAX_PICTURE_BYTES)

/** One byte more than a drawing may have is enough to refuse it. */
private fun ZipFile.drawing(entry: ZipEntry): Drawing? = getInputStream(entry).use { input ->
    val bytes = ByteArray(MAX_DRAWING_BYTES + 1)
    var length = 0
    while (length < bytes.size) {
        val read = input.read(bytes, length, bytes.size - length)
        if (read < 0) break
        length += read
    }
    readDrawing(bytes.copyOf(length))
}

private fun ZipFile.head(entry: ZipEntry): ByteArray = getInputStream(entry).use { input ->
    val head = ByteArray(HEAD_BYTES)
    var length = 0
    while (length < head.size) {
        val read = input.read(head, length, head.size - length)
        if (read < 0) break
        length += read
    }
    head.copyOf(length)
}

private fun ZipFile.orientation(entry: ZipEntry): Int = try {
    picture(entry).use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
} catch (_: IOException) {
    ExifInterface.ORIENTATION_NORMAL
} catch (_: RuntimeException) {
    ExifInterface.ORIENTATION_NORMAL
}

/** Reading shrinks only by halves, so what is left over is shrunk here. */
private fun Bitmap.fitted(maxWidth: Int, maxHeight: Int): Bitmap {
    val scale = minOf(maxWidth.toFloat() / width, maxHeight.toFloat() / height)
    if (scale >= 1f) return this
    val small = scale(
        (width * scale).roundToInt().coerceAtLeast(1),
        (height * scale).roundToInt().coerceAtLeast(1),
    )
    if (small !== this) recycle()
    return small
}

private fun Bitmap.upright(orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> matrix.apply { setRotate(90f) }.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> matrix.apply { setRotate(270f) }.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
        else -> return this
    }
    val turned = Bitmap.createBitmap(this, 0, 0, width, height, matrix, true)
    if (turned !== this) recycle()
    return turned
}
