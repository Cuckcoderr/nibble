package dev.readonmob.reader

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.luminance
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.random.Random

/**
 * The name of a journal book as it is stamped on the cover. A name of 10 to 18 letters and at least three words gets
 * two lines of similar length, and a word of one or two letters goes to the second line: Why / I read. A shorter name
 * and one of two words stay on one line. A longer name wraps where the cover ends.
 */
internal fun formatJournalCoverTitle(title: String): String {
    val words = title.split(' ', '\n').filter { it.isNotEmpty() }
    val cleaned = words.joinToString(" ")
    if (words.size < 3 || cleaned.length !in 10..18) return cleaned
    var bestSplit = 1
    var bestScore = Int.MAX_VALUE
    for (k in 1 until words.size) {
        val first = words.subList(0, k).joinToString(" ")
        val second = words.subList(k, words.size).joinToString(" ")
        val shortTrailPenalty = if (words[k - 1].length <= 2) 40 else 0
        val score = max(first.length, second.length) * 10 + abs(first.length - second.length) + shortTrailPenalty
        if (score < bestScore) {
            bestScore = score
            bestSplit = k
        }
    }
    return words.subList(0, bestSplit).joinToString(" ") + "\n" + words.subList(bestSplit, words.size).joinToString(" ")
}

/** The cloth of one journal book cover, with the ink that its name needs. */
internal data class JournalCoverFace(val clothArgb: Int = ReaderTokens.JournalCloth.NAVY) {
    /** The ink that stands out more. The reader picks any color, and one of the two always has a contrast of 3 or more. */
    val inkArgb: Int get() = listOf(ReaderTokens.JournalCloth.GOLD_INK, ReaderTokens.JournalCloth.DARK_INK)
        .maxBy { ink ->
            val (dark, light) = listOf(ink, clothArgb).map { androidx.compose.ui.graphics.Color(it).luminance() }.sorted()
            (light + 0.05f) / (dark + 0.05f)
        }

    val cacheTag: String get() = "$clothArgb"
}

/** The words stamped on a book that has no cover picture. */
internal class ClothWords(val title: String, val author: String?, val titleFont: Typeface, val authorFont: Typeface)

/** A finished drawing. The front cover's top left corner is at [left], [top] inside [bitmap]. */
internal class HardcoverDrawing(val bitmap: Bitmap, val left: Int, val top: Int)

/**
 * Draws one straight-on hardcover: front cover with its hinge, recessed pages, then the back board. The part before the
 * saved place is in color. The numbers follow the approved drawing in docs/design/identity/boards/round-14-build.py.
 * It is slow enough to belong on a background thread, and every shadow is a mask filter that works on Android 7.
 */
internal class HardcoverPainter(
    private val fit: Hardcover.Fit,
    private val look: CoverLook,
    private val dark: Boolean,
    private val density: Float,
    seed: Int,
    private val blank: Boolean = false,
    private val journal: Boolean = false,
    private val journalFace: JournalCoverFace? = null,
) {
    private val u = fit.unit
    private val w = fit.width
    private val h = fit.height
    private val pagesStart = w + Hardcover.BOARD * u
    private val pagesEnd = pagesStart + fit.pages
    private val backStart = pagesEnd + Hardcover.PAGE_RECESS * u
    private val right = backStart + Hardcover.BACK_BOARD * u
    private val inset = 1.1f * u
    private val random = Random(seed)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /**
     * Gray, a little flatter and lighter, for the part after the saved place. Each painter has its own: Android makes the inside
     * of a filter at its first use without a lock, and two painters that shared one closed the app.
     */
    private val unread = ColorMatrixColorFilter(
        ColorMatrix().apply {
            setSaturation(0f)
            val gain = 0.82f * 1.16f
            val lift = (0.5f - 0.5f * 0.82f) * 255 * 1.16f
            postConcat(ColorMatrix(floatArrayOf(gain, 0f, 0f, 0f, lift, 0f, gain, 0f, 0f, lift, 0f, 0f, gain, 0f, lift, 0f, 0f, 0f, 1f, 0f)))
        },
    )

    fun draw(cover: Bitmap?, cloth: ClothWords?): HardcoverDrawing {
        val left = ceil(if (dark) 3 * density else 12 * u).toInt()
        val top = ceil(if (dark) 3 * density else 6 * u).toInt()
        val after = ceil(if (dark) 3 * density else 22 * u).toInt()
        val bitmap = Bitmap.createBitmap(
            left + ceil(right).toInt() + after,
            top + ceil(h).toInt() + after,
            Bitmap.Config.ARGB_8888,
        )
        val canvas = Canvas(bitmap)
        canvas.translate(left.toFloat(), top.toFloat())
        val board = boardColor(cover)
        val front = frontBoard()
        val back = backBoard()
        if (dark) lightEdge(canvas, front, back) else shadow(canvas)
        fill(canvas, back, if (blank) board else tone(board, 1.15f))
        line(canvas, backStart, inset + 0.4f * u, backStart, h - inset - 0.4f * u, 0.35f * u, white(0.28f))
        rect(canvas, pagesEnd - 0.2f * u, inset + 0.6f * u, backStart - 0.2f * u, h - inset - 0.6f * u, black(0.28f))
        pages(canvas)
        fill(canvas, front, if (blank) board else tone(board, 0.8f))
        canvas.withClip(coverShape()) { front(this, cover, cloth) }
        return HardcoverDrawing(bitmap, left, top)
    }

    private fun shadow(canvas: Canvas) {
        val ground = Path().apply {
            moveTo(3 * u, h - 6 * u); lineTo(right, h - 6 * u); lineTo(right + 7 * u, h - 2 * u)
            lineTo(right + 7 * u, h); lineTo(3 * u, h); close()
        }
        blurred(canvas, ground, 2.6f * u, black(0.3f))
        val cast = Path().apply { addRoundRect(RectF(6 * u, 8 * u, right + 6 * u, h - u), 3 * u, 3 * u, Path.Direction.CW) }
        blurred(canvas, cast, 6 * u, withAlpha(ReaderTokens.Hardcover.SHADOW, 0.2f))
    }

    /** A shadow is invisible on a dark page, so a faint light edge separates the book from it. */
    private fun lightEdge(canvas: Canvas, front: Path, back: Path) {
        blurred(canvas, coverShape(), 0.7f * density, white(0.62f))
        blurred(canvas, front, 0.7f * density, white(0.62f))
        blurred(canvas, back, 0.7f * density, white(0.62f))
    }

    private fun backBoard() = Path().apply {
        val start = w - 4 * u
        moveTo(start, inset)
        lineTo(right - 3.2f * u, inset); quadTo(right, inset, right, inset + 3.6f * u)
        lineTo(right, h - inset - 3.6f * u); quadTo(right, h - inset, right - 3.2f * u, h - inset)
        lineTo(start, h - inset); close()
    }

    private fun frontBoard() = Path().apply {
        moveTo(w - 3 * u, 0f)
        lineTo(pagesStart - 4 * u, 0f); quadTo(pagesStart, 0f, pagesStart, 4.4f * u)
        lineTo(pagesStart, h - 4.4f * u); quadTo(pagesStart, h, pagesStart - 4 * u, h)
        lineTo(w - 3 * u, h); close()
    }

    private fun coverShape() = Path().apply {
        moveTo(2.4f * u, 0f)
        lineTo(w - 4.4f * u, 0f); quadTo(w, 0f, w, 4.4f * u)
        lineTo(w, h - 4.4f * u); quadTo(w, h, w - 4.4f * u, h)
        lineTo(2.4f * u, h); quadTo(0f, h, 0f, h - 2.6f * u)
        lineTo(0f, 2.6f * u); quadTo(0f, 0f, 2.4f * u, 0f); close()
    }

    /** Pages set back from the boards, slightly hollow, with fine uneven lines. */
    private fun pages(canvas: Canvas) {
        val top = 2.7f * u
        val start = w - 3 * u
        val middle = (pagesStart + pagesEnd) / 2
        rect(canvas, start, inset, pagesEnd, h - inset, withAlpha(ReaderTokens.Hardcover.PAGE_WELL, 0.62f))
        val block = Path().apply {
            moveTo(start, top); lineTo(pagesStart, top); quadTo(middle, top + 1.1f * u, pagesEnd, top + 0.5f * u)
            lineTo(pagesEnd, h - top - 0.5f * u); quadTo(middle, h - top - 1.1f * u, pagesStart, h - top)
            lineTo(start, h - top); close()
        }
        paint.shader = LinearGradient(
            start, 0f, pagesEnd, 0f,
            ReaderTokens.Hardcover.pages, floatArrayOf(0f, 0.16f, 0.42f, 0.72f, 0.93f, 1f), Shader.TileMode.CLAMP,
        )
        fill(canvas, block, Color.BLACK)
        val lines = max(2, (fit.pages / (1.05f * max(density, u * 0.62f))).toInt())
        for (i in 1 until lines) {
            val x = pagesStart + fit.pages * (i + random.nextDouble(-0.25, 0.25).toFloat()) / lines
            val color = withAlpha(ReaderTokens.Hardcover.PAGE_LINE, random.nextDouble(0.18, 0.5).toFloat())
            line(canvas, x, top + 0.9f * u, x, h - top - 0.9f * u, LINE_WIDTHS.random(random) * density / 2, color)
        }
        paint.shader = shade(0f, top, 0f, h - top, 0f to black(0.3f), 0.03f to black(0f), 0.9f to black(0f), 1f to black(0.34f))
        fill(canvas, block, Color.BLACK)
    }

    private fun front(canvas: Canvas, cover: Bitmap?, cloth: ClothWords?) {
        face(canvas, cover, cloth, read = look.place >= 1f)
        if (look.place > 0f && look.place < 1f) {
            val edge = Hardcover.pageEdge(w, look.place)
            val turn = Path().apply { moveTo(edge.x, 0f); quadTo(edge.x + 2 * edge.bulge, h / 2, edge.x, h) }
            val readPart = Path(turn).apply { lineTo(0f, h); lineTo(0f, 0f); close() }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 6 * u
            blurred(canvas, turn, 2.2f * u, black(0.34f))
            paint.style = Paint.Style.FILL
            canvas.withClip(readPart) { face(this, cover, cloth, read = true) }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = max(0.7f * density, 0.45f * u)
            fill(canvas, turn, white(0.62f))
            paint.style = Paint.Style.FILL
        }
        // The hinge beside the spine, a soft light from the top left, then thin light and dark edges.
        paint.shader = shade(
            0f, 0f, w, 0f,
            0f to black(0.42f), 0.012f to white(0.2f), 0.034f to white(0.06f), 0.05f to black(0.1f), 0.062f to black(0.36f),
            0.074f to black(0.12f), 0.086f to white(0.2f), 0.115f to white(0.03f), 0.5f to white(0f), 0.96f to black(0f),
            1f to black(0.16f),
        )
        rect(canvas, 0f, 0f, w, h, Color.BLACK)
        paint.shader = coverLight(w, h, 0.7f, intArrayOf(white(0.13f), white(0f), black(0.1f)), floatArrayOf(0f, 0.45f, 1f))
        rect(canvas, 0f, 0f, w, h, Color.BLACK)
        // The name lies on top of the light, so its gold has one color all over the cover.
        if (cover == null && !blank && (journal || journalFace != null)) cloth?.let { stamp(canvas, it, (journalFace ?: JournalCoverFace()).inkArgb) }
        line(canvas, 0f, 0.35f * u, w, 0.35f * u, 0.7f * u, white(0.3f))
        line(canvas, w - 0.3f * u, 2 * u, w - 0.3f * u, h - 2 * u, 0.6f * u, white(0.34f))
        line(canvas, 0f, h - 0.4f * u, w, h - 0.4f * u, 0.8f * u, black(0.3f))
    }

    private fun face(canvas: Canvas, cover: Bitmap?, cloth: ClothWords?, read: Boolean) {
        if (cover != null) {
            paint.color = Color.BLACK
            paint.colorFilter = if (read) null else unread
            canvas.drawBitmap(cover, null, RectF(0f, 0f, w, h), paint)
            paint.colorFilter = null
        } else if (blank) {
            rect(canvas, 0f, 0f, w, h, ReaderTokens.Hardcover.BLANK)
        } else if (journal || journalFace != null) {
            val face = journalFace ?: JournalCoverFace()
            rect(canvas, 0f, 0f, w, h, face.clothArgb)
            val weave = ClothWeave.draw(ceil(w).toInt(), ceil(h).toInt(), density, u)
            paint.color = black(ClothWeave.OPACITY)
            canvas.drawBitmap(weave, 0f, 0f, paint)
            weave.recycle()
        } else {
            rect(canvas, 0f, 0f, w, h, if (read) ReaderTokens.Hardcover.CLOTH else ReaderTokens.Hardcover.CLOTH_UNREAD)
            cloth?.let { words(canvas, it) }
        }
    }

    /** Title in the upper half and author at the foot, centered on the part of the cover right of the hinge. */
    private fun words(canvas: Canvas, cloth: ClothWords) {
        val start = 15 * u
        val room = (w - start - 7 * u).toInt().coerceAtLeast(1)
        val authorSize = 8.6f * u
        val showAuthor = !cloth.author.isNullOrBlank() && authorSize >= SMALLEST_AUTHOR * density
        val author = if (showAuthor) block(cloth.author.orEmpty(), cloth.authorFont, authorSize, room, 2) else null
        val authorTop = h - 14 * u - (author?.height ?: 0)
        val title = block(cloth.title, cloth.titleFont, (if (cloth.title.length < 40) 14f else 12f) * u, room, 5)
        canvas.withTranslation(start, minOf(26 * u, authorTop - title.height - 4 * u).coerceAtLeast(6 * u)) { title.draw(this) }
        author?.let { canvas.withTranslation(start, authorTop) { it.draw(this) } }
    }

    /** The title of a Journal book in foil ink with a short line under it. */
    private fun stamp(canvas: Canvas, cloth: ClothWords, ink: Int) {
        val formatted = formatJournalCoverTitle(cloth.title)
        val middle = 0.54f * w
        val room = (0.72f * w).toInt().coerceAtLeast(1)
        val maxWord = formatted.split(' ', '\n').maxOfOrNull { it.length } ?: formatted.length
        val size = (if (formatted.length <= 12 || (formatted.length <= 14 && maxWord < 11)) 15f else 12.5f) * u
        val title = block(formatted, cloth.titleFont, size, room, 3, ink, balanced = true)
        val pitch = 1.16f * size
        // A third line starts higher, so the short line stays where it is under two lines.
        val ty = 0.27f * h - (title.lineCount - 2).coerceAtLeast(0) * pitch
        for (i in 0 until title.lineCount) {
            val lineTop = title.getLineTop(i).toFloat()
            val lineBottom = title.getLineBottom(i).toFloat()
            val dy = (ty + i * pitch) - title.getLineBaseline(i)
            canvas.withTranslation(middle - room / 2f, dy) {
                canvas.withClip(0f, lineTop, room.toFloat(), lineBottom) {
                    title.draw(this)
                }
            }
        }
        val under = (ty + title.lineCount * pitch + u).coerceAtMost((if (title.lineCount > 2) 0.46f else 0.49f) * h)
        line(canvas, middle - 9 * u, under, middle + 9 * u, under, 0.7f * u, ink)
    }

    private fun block(
        text: String,
        font: Typeface,
        size: Float,
        room: Int,
        lines: Int,
        ink: Int = Color.WHITE,
        balanced: Boolean = false,
    ): StaticLayout {
        val type = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = font
            textSize = size
            color = ink
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, type, room)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, 1.08f)
            .setIncludePad(false)
            .setMaxLines(lines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .apply {
                if (balanced && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED)
                }
            }
            .build()
    }

    /** The board takes a dark tone from the outer edge of the cover. It is gray until the book is finished. */
    private fun boardColor(cover: Bitmap?): Int {
        if (blank) return ReaderTokens.Hardcover.BLANK_BOARD
        val clothBase = journalFace?.clothArgb ?: if (journal) ReaderTokens.JournalCloth.NAVY else ReaderTokens.Hardcover.CLOTH
        val color = if (cover == null) scaled(clothBase, 0.9f) else scaled(averageOuterEdge(cover), 0.62f)
        if (look.place >= 1f) return color
        val gray = (0.3f * Color.red(color) + 0.59f * Color.green(color) + 0.11f * Color.blue(color)).toInt()
        return Color.rgb(gray, gray, gray)
    }

    private fun averageOuterEdge(cover: Bitmap): Int {
        val columns = (cover.width / 12).coerceAtLeast(1)
        val rows = (cover.height * 7 / 10).coerceAtLeast(1)
        val pixels = IntArray(columns * rows)
        cover.getPixels(pixels, 0, columns, cover.width - columns, 0, columns, rows)
        return Color.rgb(
            pixels.sumOf { Color.red(it).toLong() }.div(pixels.size).toInt(),
            pixels.sumOf { Color.green(it).toLong() }.div(pixels.size).toInt(),
            pixels.sumOf { Color.blue(it).toLong() }.div(pixels.size).toInt(),
        )
    }

    /** Very dark covers get a slightly lighter board, so its edge stays visible. */
    private fun tone(color: Int, share: Float): Int {
        val brightest = maxOf(Color.red(color), Color.green(color), Color.blue(color), 1)
        return scaled(color, max(1f, 46f / brightest) * share)
    }

    private fun scaled(color: Int, by: Float): Int = Color.rgb(
        (Color.red(color) * by).toInt().coerceAtMost(255),
        (Color.green(color) * by).toInt().coerceAtMost(255),
        (Color.blue(color) * by).toInt().coerceAtMost(255),
    )

    private fun fill(canvas: Canvas, path: Path, color: Int) {
        paint.color = color
        canvas.drawPath(path, paint)
        paint.shader = null
    }

    private fun rect(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, color: Int) {
        paint.color = color
        canvas.drawRect(left, top, right, bottom, paint)
        paint.shader = null
    }

    private fun line(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, width: Float, color: Int) {
        paint.color = color
        paint.strokeWidth = width
        canvas.drawLine(x1, y1, x2, y2, paint)
    }

    /** [spread] is a standard deviation, as in the approved drawing. Android takes a radius instead. */
    private fun blurred(canvas: Canvas, path: Path, spread: Float, color: Int) {
        paint.maskFilter = BlurMaskFilter(((spread - 0.5f) / 0.57735f).coerceAtLeast(0.5f), BlurMaskFilter.Blur.NORMAL)
        fill(canvas, path, color)
        paint.maskFilter = null
    }

    private fun shade(x1: Float, y1: Float, x2: Float, y2: Float, vararg stops: Pair<Float, Int>) = LinearGradient(
        x1, y1, x2, y2,
        IntArray(stops.size) { stops[it].second }, FloatArray(stops.size) { stops[it].first }, Shader.TileMode.CLAMP,
    )

    private fun black(opacity: Float) = withAlpha(Color.BLACK, opacity)
    private fun white(opacity: Float) = withAlpha(Color.WHITE, opacity)
    private fun withAlpha(color: Int, opacity: Float) =
        Color.argb((opacity * 255).toInt(), Color.red(color), Color.green(color), Color.blue(color))

    private companion object {
        const val SMALLEST_AUTHOR = 5f
        val LINE_WIDTHS = listOf(0.6f, 0.8f, 1.1f)
    }
}
