package dev.readonmob.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.min
import kotlin.math.roundToInt

/** The front of a book as one picture. The room that it leaves on a page is filled with [board], a color of its own foot. */
internal class CoverPicture(val bookId: String, private val drawn: DrawnBook) {
    val board = drawn.foot
    private val start = IntOffset(drawn.left, drawn.top)
    private val whole = IntSize(drawn.fit.width.roundToInt().coerceAtLeast(1), drawn.fit.height.roundToInt().coerceAtLeast(1))

    /** Its width for a height of 1. */
    val shape = whole.width / whole.height.toFloat()

    /** The whole front inside [room], or stretched over it with [fill]. */
    fun draw(scope: DrawScope, room: Rect, alpha: Float = 1f, fill: Boolean = false) = with(scope) {
        val scale = min(room.width / whole.width, room.height / whole.height)
        val art = if (fill) room.size else Size(whole.width * scale, whole.height * scale)
        if (!fill) drawRect(board, room.topLeft, room.size, alpha)
        val corner = room.center - Offset(art.width / 2, art.height / 2)
        // drawImage takes only whole pixels. A cover on its way would jump from one to the next and seem to shake.
        withTransform({
            translate(corner.x, corner.y)
            scale(art.width / whole.width, art.height / whole.height, Offset.Zero)
        }) { drawImage(drawn.image, start, whole, IntOffset.Zero, whole, alpha) }
    }

    companion object {
        /** From memory or drawn in the background. Null when memory is too short. */
        suspend fun load(context: Context, request: BookCoverRequest): CoverPicture? {
            val drawn = BookCoverCache.load(context, request, moves = true) ?: return null
            // The picture shrinks to a quarter on its way. Without smaller copies its fine lines would flicker.
            drawn.image.asAndroidBitmap().setHasMipMap(true)
            return CoverPicture(request.bookId, drawn)
        }
    }
}

/** The color of the lowest part of the front. */
internal fun footOf(bitmap: Bitmap, left: Int, top: Int, fit: Hardcover.Fit): Color {
    val width = fit.width.roundToInt()
    val y = (top + fit.height * 0.985f).roundToInt().coerceIn(0, bitmap.height - 1)
    val from = (left + width / 10).coerceIn(0, bitmap.width - 1)
    val row = IntArray((width * 8 / 10).coerceIn(1, bitmap.width - from))
    bitmap.getPixels(row, 0, row.size, from, y, row.size, 1)
    fun part(of: (Int) -> Int) = row.sumOf { of(it).toLong() }.toFloat() / row.size / 255
    return Color(part(AndroidColor::red), part(AndroidColor::green), part(AndroidColor::blue))
}
