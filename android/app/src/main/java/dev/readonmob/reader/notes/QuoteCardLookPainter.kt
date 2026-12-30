package dev.readonmob.reader.notes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.PathParser
import androidx.core.graphics.withSave
import dev.readonmob.reader.ClothWeave
import dev.readonmob.reader.coverLight
import dev.readonmob.reader.ClothWords
import dev.readonmob.reader.CoverLook
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.HardcoverPainter
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderTokens
import java.io.File
import kotlin.math.roundToInt

internal data class QuoteCardFonts(
    val bookRegular: Typeface,
    val bookDisplay: Typeface,
    val uiRegular: Typeface,
    val uiMedium: Typeface,
) {
    /** Use Literata's finer display cut above ~24 dp (82 px on 1080 px cards) and the reading cut below. */
    fun quoteTypeface(textSizePx: Float): Typeface =
        if (textSizePx >= DISPLAY_CUT_MIN_PX) bookDisplay else bookRegular

    companion object {
        const val DISPLAY_CUT_MIN_PX: Float = 82f
    }
}

/**
 * Draws the three approved quote picture looks (Gold on cloth, Beside the book, Marked by you)
 * onto a 1080 px bitmap canvas so the live preview and exported PNG are pixel-identical.
 */
internal object QuoteCardLookPainter {
    private const val BRAND_CREDIT_TEXT = "Nibble"
    // Exact swallow motif path from docs/design/identity/boards/round-36-build.py.
    private const val SWALLOW_PATH =
        "M50 14C53 18 56 22 57 28C70 27 87 35 98 57C84 48 71 47 60 50C59 57 58 62 57 67" +
            "C61 77 65 87 69 99C61 90 54 82 50 77C46 82 39 90 31 99C35 87 39 77 43 67" +
            "C42 62 41 57 40 50C29 47 16 48 2 57C13 35 30 27 43 28C44 22 47 18 50 14Z"

    val clothSwatchesArgb: IntArray = intArrayOf(
        ReaderTokens.QuoteCards.CLOTH_TERRACOTTA,
        ReaderTokens.QuoteCards.CLOTH_NAVY,
        ReaderTokens.QuoteCards.CLOTH_FOREST,
        ReaderTokens.QuoteCards.CLOTH_OCHRE,
        ReaderTokens.QuoteCards.CLOTH_PLUM,
    )

    val bookBackdropsArgb: IntArray = intArrayOf(
        ReaderTokens.QuoteCards.BOOK_MIST_BG,
        ReaderTokens.QuoteCards.BOOK_CHARCOAL_BG,
        ReaderTokens.QuoteCards.BOOK_SAND_BG,
        ReaderTokens.QuoteCards.BOOK_PAPER_BG,
    )

    private val bookInksArgb: IntArray = intArrayOf(
        ReaderTokens.QuoteCards.BOOK_MIST_INK,
        ReaderTokens.QuoteCards.BOOK_CHARCOAL_INK,
        ReaderTokens.QuoteCards.BOOK_SAND_INK,
        ReaderTokens.QuoteCards.BOOK_PAPER_INK,
    )

    fun swatchPreviewArgb(look: QuoteCardLook, index: Int): Int = when (look) {
        QuoteCardLook.CLOTH -> clothSwatchesArgb[look.clampSwatch(index)]
        QuoteCardLook.BOOK -> bookBackdropsArgb[look.clampSwatch(index)]
        QuoteCardLook.MARKED -> {
            val marker = QuoteCardLook.markedColors[look.clampSwatch(index)]
            ReaderTokens.slip(marker, dark = false).fill.toArgb()
        }
    }

    fun cardPeekBackgroundArgb(look: QuoteCardLook, swatchIndex: Int): Int = when (look) {
        QuoteCardLook.CLOTH -> clothSwatchesArgb[look.clampSwatch(swatchIndex)]
        QuoteCardLook.BOOK -> bookBackdropsArgb[look.clampSwatch(swatchIndex)]
        QuoteCardLook.MARKED -> ReaderTokens.QuoteCards.MARKED_BG
    }

    private val clothGrainLock = Any()
    @Volatile private var cachedClothGrain: Bitmap? = null

    fun loadFonts(context: Context?): QuoteCardFonts {
        if (context == null) {
            return QuoteCardFonts(
                bookRegular = Typeface.SERIF,
                bookDisplay = Typeface.SERIF,
                uiRegular = Typeface.SANS_SERIF,
                uiMedium = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD),
            )
        }
        val book = runCatching { ResourcesCompat.getFont(context, R.font.rom_literata_regular) }.getOrNull() ?: Typeface.SERIF
        val bookDisplay = runCatching { ResourcesCompat.getFont(context, R.font.rom_literata_display_regular) }.getOrNull() ?: book
        val uiReg = runCatching { ResourcesCompat.getFont(context, R.font.rom_rubik_regular) }.getOrNull() ?: Typeface.SANS_SERIF
        val uiMed = runCatching { ResourcesCompat.getFont(context, R.font.rom_rubik_medium) }.getOrNull()
            ?: Typeface.create(uiReg, Typeface.BOLD)
        return QuoteCardFonts(bookRegular = book, bookDisplay = bookDisplay, uiRegular = uiReg, uiMedium = uiMed)
    }

    fun drawLookCard(
        canvas: Canvas,
        layout: QuoteCardMeasuredLayout,
        fonts: QuoteCardFonts,
        buildStaticLayout: (String, TextPaint, Int, Float) -> StaticLayout,
    ) {
        val spec = layout.spec
        val look = spec.look ?: return
        val width = spec.format.widthPx.toFloat()
        val height = spec.format.heightPx.toFloat()

        when (look) {
            QuoteCardLook.CLOTH -> drawCloth(canvas, layout, fonts, width, height, buildStaticLayout)
            QuoteCardLook.BOOK -> drawBook(canvas, layout, fonts, width, height, buildStaticLayout)
            QuoteCardLook.MARKED -> drawMarked(canvas, layout, fonts, width, height, buildStaticLayout)
        }
    }

    private fun drawCloth(
        canvas: Canvas,
        layout: QuoteCardMeasuredLayout,
        fonts: QuoteCardFonts,
        width: Float,
        height: Float,
        buildStaticLayout: (String, TextPaint, Int, Float) -> StaticLayout,
    ) {
        val spec = layout.spec
        val s = width / 306f
        val bgColor = clothSwatchesArgb[QuoteCardLook.CLOTH.clampSwatch(spec.swatchIndex)]
        val luminance = 0.30f * Color.red(bgColor) + 0.59f * Color.green(bgColor) + 0.11f * Color.blue(bgColor)
        val inkColor = if (luminance > 135f) ReaderTokens.QuoteCards.CLOTH_DARK_INK else ReaderTokens.QuoteCards.CLOTH_GOLD_INK

        canvas.drawColor(bgColor)
        drawClothWeaveAndSheen(canvas, width, height)

        // Dashed stitched border (inset 14px at 306 wide).
        val inset = 14f * s
        val stitchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * s
            strokeCap = Paint.Cap.ROUND
            pathEffect = DashPathEffect(floatArrayOf(5f * s, 3.5f * s), 0f)
        }
        canvas.drawRoundRect(
            RectF(inset, inset, width - inset, height - inset),
            2f * s,
            2f * s,
            stitchPaint,
        )

        // Swallow stamp in bottom right (cx = w - 66*s, cy = h - 64*s, size 58*s, rot 24 deg).
        drawSwallowStamp(
            canvas = canvas,
            cx = width - 66f * s,
            cy = height - 64f * s,
            sizePx = 58f * s,
            inkColor = inkColor,
        )

        val quoteLayout = buildQuoteLayout(layout, fonts, inkColor, QuoteCardLook.CLOTH, buildStaticLayout)
        canvas.drawLayoutAt(layout.safeLeftPx, layout.quoteTopPx, quoteLayout)

        drawAttribution(canvas, layout, fonts, inkColor, inkColor, buildStaticLayout)
        drawBrandCredit(canvas, layout, fonts, inkColor)
    }

    private fun drawBook(
        canvas: Canvas,
        layout: QuoteCardMeasuredLayout,
        fonts: QuoteCardFonts,
        width: Float,
        height: Float,
        buildStaticLayout: (String, TextPaint, Int, Float) -> StaticLayout,
    ) {
        val spec = layout.spec
        val idx = QuoteCardLook.BOOK.clampSwatch(spec.swatchIndex)
        val bgColor = bookBackdropsArgb[idx]
        val inkColor = bookInksArgb[idx]
        val darkBackdrop = idx == 1 // Charcoal

        canvas.drawColor(bgColor)

        val quoteLayout = buildQuoteLayout(layout, fonts, inkColor, QuoteCardLook.BOOK, buildStaticLayout)
        canvas.drawLayoutAt(layout.safeLeftPx, layout.quoteTopPx, quoteLayout)

        // Draw real hardcover book at full color (place = 1f; never reveal private reading progress).
        val coverBitmap = decodeCoverFile(spec.coverFilePath)
        try {
            val ratio = if (coverBitmap != null && coverBitmap.width > 0) {
                (coverBitmap.height.toFloat() / coverBitmap.width.toFloat()).coerceIn(1.05f, 1.85f)
            } else {
                Hardcover.ORDINARY_RATIO
            }
            val coverWidth = layout.bookCoverWidthPx.coerceAtLeast(160f)
            val fit = Hardcover.standing(coverWidth, spec.bookWordCount, ratio)
            val painter = HardcoverPainter(
                fit = fit,
                look = CoverLook(words = spec.bookWordCount, place = 1f),
                dark = darkBackdrop,
                density = 2.8f,
                seed = (spec.bookId ?: spec.bookTitle).hashCode(),
            )
            val clothWords = ClothWords(
                title = spec.bookTitle.ifEmpty { "Book" },
                author = spec.bookAuthor,
                titleFont = fonts.uiMedium,
                authorFont = fonts.uiRegular,
            )
            val drawing = painter.draw(coverBitmap, clothWords)
            try {
                val drawLeft = layout.safeLeftPx - drawing.left
                val drawTop = layout.bookCoverBottomPx - fit.height - drawing.top
                canvas.drawBitmap(drawing.bitmap, drawLeft, drawTop, null)
            } finally {
                drawing.bitmap.recycle()
            }
        } finally {
            coverBitmap?.recycle()
        }

        drawBrandCredit(canvas, layout, fonts, inkColor)
    }

    private fun drawMarked(
        canvas: Canvas,
        layout: QuoteCardMeasuredLayout,
        fonts: QuoteCardFonts,
        width: Float,
        @Suppress("UNUSED_PARAMETER") height: Float,
        buildStaticLayout: (String, TextPaint, Int, Float) -> StaticLayout,
    ) {
        val spec = layout.spec
        val s = width / 318f
        val marker = QuoteCardLook.markedColors[QuoteCardLook.MARKED.clampSwatch(spec.swatchIndex)]
        val slip = ReaderTokens.slip(marker, dark = false)
        val fillArgb = slip.fill.toArgb()
        val underlineArgb = slip.line.toArgb()
        val inkColor = ReaderTokens.QuoteCards.MARKED_INK

        canvas.drawColor(ReaderTokens.QuoteCards.MARKED_BG)

        val quoteLayout = buildQuoteLayout(layout, fonts, inkColor, QuoteCardLook.MARKED, buildStaticLayout)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillArgb }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = underlineArgb }
        val padX = 4.5f * s
        val topCorner = 7f * s
        val bottomCorner = 2f * s
        val underlineH = 2.5f * s
        val fm = quoteLayout.paint.fontMetrics

        // Paint per-line marker highlight + darker underline behind the exact measured line width.
        canvas.withSave {
            translate(layout.safeLeftPx, layout.quoteTopPx)
            for (i in 0 until quoteLayout.lineCount) {
                val lineLeft = quoteLayout.getLineLeft(i)
                val lineRight = quoteLayout.getLineRight(i)
                if (lineRight <= lineLeft) continue
                val baseline = quoteLayout.getLineBaseline(i).toFloat()
                val boxTop = baseline + fm.ascent
                val boxBottom = baseline + fm.descent
                val left = lineLeft - padX
                val right = lineRight + padX
                val path = Path().apply {
                    addRoundRect(
                        RectF(left, boxTop, right, boxBottom),
                        floatArrayOf(topCorner, topCorner, topCorner, topCorner, bottomCorner, bottomCorner, bottomCorner, bottomCorner),
                        Path.Direction.CW,
                    )
                }
                drawPath(path, fillPaint)
                withSave {
                    clipPath(path)
                    drawRect(left, boxBottom - underlineH, right, boxBottom, linePaint)
                }
            }
            quoteLayout.draw(this)
        }

        drawAttribution(canvas, layout, fonts, inkColor, inkColor, buildStaticLayout)
        drawBrandCredit(canvas, layout, fonts, inkColor)
    }

    private fun drawAttribution(
        canvas: Canvas,
        layout: QuoteCardMeasuredLayout,
        fonts: QuoteCardFonts,
        titleColor: Int,
        authorColor: Int,
        buildStaticLayout: (String, TextPaint, Int, Float) -> StaticLayout,
    ) {
        val spec = layout.spec
        if (spec.bookTitle.isNotEmpty() && layout.titleTextSizePx > 0) {
            val titlePaint = textPaint(titleColor, layout.titleTextSizePx.toFloat(), fonts.uiMedium)
            val titleLayout = buildStaticLayout(spec.bookTitle, titlePaint, layout.attributionWidthPx, QuoteCardLayoutEngine.LOOK_ATTRIBUTION_LINE_SPACING)
            canvas.drawLayoutAt(layout.attributionLeftPx, layout.titleTopPx, titleLayout)
        }
        val author = spec.bookAuthor
        val authorTop = layout.authorTopPx
        if (author != null && authorTop != null && layout.authorTextSizePx > 0) {
            val authorPaint = textPaint(authorColor, layout.authorTextSizePx.toFloat(), fonts.uiRegular)
            val authorLayout = buildStaticLayout(author, authorPaint, layout.attributionWidthPx, QuoteCardLayoutEngine.LOOK_ATTRIBUTION_LINE_SPACING)
            canvas.drawLayoutAt(layout.attributionLeftPx, authorTop, authorLayout)
        }
    }

    private fun buildQuoteLayout(
        layout: QuoteCardMeasuredLayout,
        fonts: QuoteCardFonts,
        inkColor: Int,
        look: QuoteCardLook,
        buildStaticLayout: (String, TextPaint, Int, Float) -> StaticLayout,
    ): StaticLayout {
        val quoteSize = layout.quoteTextSizePx.toFloat()
        val quotePaint = textPaint(inkColor, quoteSize, fonts.quoteTypeface(quoteSize), look.quoteLetterSpacing)
        return buildStaticLayout(layout.spec.excerpt, quotePaint, layout.contentWidthPx, layout.quoteLineSpacing)
    }

    private fun Canvas.drawLayoutAt(x: Float, y: Float, layout: StaticLayout) {
        withSave {
            translate(x, y)
            layout.draw(this)
        }
    }

    private fun drawBrandCredit(
        canvas: Canvas,
        layout: QuoteCardMeasuredLayout,
        fonts: QuoteCardFonts,
        inkColor: Int,
    ) {
        val baseline = layout.brandBaselineY ?: return
        if (!layout.spec.includeBrandCredit) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            alpha = 175
            typeface = fonts.uiRegular
            textSize = QuoteCardLayoutEngine.BRAND_TEXT_SIZE_PX
        }
        canvas.drawText(BRAND_CREDIT_TEXT, layout.attributionLeftPx, baseline, paint)
    }

    private fun clothGrainBitmap(): Bitmap {
        cachedClothGrain?.takeIf { !it.isRecycled }?.let { return it }
        return synchronized(clothGrainLock) {
            cachedClothGrain?.takeIf { !it.isRecycled } ?: ClothWeave.drawFrequency(
                width = 306,
                height = 544,
                across = 0.7f,
                down = 0.36f,
            ).also { cachedClothGrain = it }
        }
    }

    private fun drawClothWeaveAndSheen(canvas: Canvas, width: Float, height: Float) {
        // Exact SVG feTurbulence cloth weave (baseFrequency 0.7 0.36, 2 octaves, seed 6, opacity 0.5)
        // computed once at card dp scale off the main thread and shared by preview and exported PNG.
        val s = width / 306f
        val grain = clothGrainBitmap()
        val srcHeight = (height / s).roundToInt().coerceIn(1, grain.height)
        val grainPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 128 }
        canvas.drawBitmap(grain, Rect(0, 0, grain.width, srcHeight), RectF(0f, 0f, width, height), grainPaint)
        // Subtle diagonal sheen from top-left white 12% to bottom-right black 14%.
        val sheenPaint = Paint().apply {
            shader = coverLight(
                width, height, 0.8f,
                intArrayOf(Color.argb(30, 255, 255, 255), Color.TRANSPARENT, Color.argb(36, 0, 0, 0)), floatArrayOf(0f, 0.5f, 1f),
            )
        }
        canvas.drawRect(0f, 0f, width, height, sheenPaint)
    }

    private fun drawSwallowStamp(canvas: Canvas, cx: Float, cy: Float, sizePx: Float, inkColor: Int) {
        val path = PathParser.createPathFromPathData(SWALLOW_PATH)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            style = Paint.Style.FILL
        }
        canvas.withSave {
            translate(cx, cy)
            rotate(24f)
            scale(sizePx / 100f, sizePx / 100f)
            translate(-50f, -50f)
            drawPath(path, paint)
        }
    }

    private fun decodeCoverFile(path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > 1200 && bounds.outHeight / sample > 1600) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun textPaint(
        colorArgb: Int,
        textSizePx: Float,
        typeface: Typeface,
        letterSpacing: Float = 0f,
    ): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = colorArgb
        textSize = textSizePx
        this.typeface = typeface
        this.letterSpacing = letterSpacing
    }
}
