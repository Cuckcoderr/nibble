package dev.readonmob.reader.notes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import dev.readonmob.reader.ReaderTokens
import java.io.File
import java.io.IOException

internal sealed interface QuoteCardRenderResult {
    data class Rendered(
        val bitmap: Bitmap,
        val layout: QuoteCardMeasuredLayout,
    ) : QuoteCardRenderResult

    data class NotFitted(val layoutResult: QuoteCardLayoutResult) : QuoteCardRenderResult
}

internal data class QuoteCardPalette(
    val backgroundArgb: Int,
    val inkArgb: Int,
    val mutedArgb: Int,
    val accentArgb: Int,
    val ruleArgb: Int,
)

/**
 * Shared Android renderer used for BOTH the live scaled preview bitmap and the exported PNG file.
 * Uses real `StaticLayout` measurement at the final output pixel dimensions so preview and export
 * are pixel-identical and never clip or ellipsize text.
 */
internal object QuoteCardRenderer {
    private const val BRAND_CREDIT_TEXT = "Nibble"

    /** A card with a [look] has CSS line heights, and its quote has the letter spacing of the look. */
    internal fun measurerFor(fonts: QuoteCardFonts, look: QuoteCardLook?): QuoteTextMeasurer =
        QuoteTextMeasurer { text, textSizePx, maxWidthPx, lineSpacing, bold, serif ->
            val exactCssLineHeight = look != null
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                color = 0
                textSize = textSizePx
                typeface = when {
                    serif && bold -> Typeface.create(fonts.bookRegular, Typeface.BOLD)
                    serif && exactCssLineHeight -> fonts.quoteTypeface(textSizePx)
                    serif -> fonts.bookRegular
                    bold -> fonts.uiMedium
                    else -> fonts.uiRegular
                }
                if (look != null && serif) {
                    letterSpacing = look.quoteLetterSpacing
                }
            }
            val layout = buildStaticLayout(text, paint, maxWidthPx, lineSpacing, exactCssLineHeight)
            var widest = 0f
            for (i in 0 until layout.lineCount) {
                widest = maxOf(widest, layout.getLineWidth(i))
            }
            MeasuredTextBlock(
                lines = layout.lineCount,
                heightPx = layout.height,
                maxLineWidthPx = widest,
                fullyVisible = true,
            )
        }

    fun paletteFor(template: QuoteCardTemplate): QuoteCardPalette = when (template) {
        QuoteCardTemplate.PAPER -> ReaderTokens.KeptLight
        QuoteCardTemplate.NIGHT -> ReaderTokens.KeptDark
        QuoteCardTemplate.LETTERPRESS -> ReaderTokens.KeptSepia
    }.let { QuoteCardPalette(it.backgroundArgb, it.inkArgb, it.mutedArgb, it.accentArgb, it.ruleArgb) }

    fun renderBitmap(spec: QuoteCardSpec, context: Context? = null): QuoteCardRenderResult {
        val exactCss = spec.look != null
        val fonts = if (exactCss) QuoteCardLookPainter.loadFonts(context) else QuoteCardLookPainter.loadFonts(null)
        val layoutResult = QuoteCardLayoutEngine.measure(spec, measurerFor(fonts, spec.look))
        val fitted = layoutResult as? QuoteCardLayoutResult.Fitted
            ?: return QuoteCardRenderResult.NotFitted(layoutResult)
        val layout = fitted.layout
        val bitmap = Bitmap.createBitmap(
            layout.spec.format.widthPx,
            layout.spec.format.heightPx,
            Bitmap.Config.ARGB_8888,
        )
        try {
            val canvas = Canvas(bitmap)
            if (layout.spec.look != null) {
                QuoteCardLookPainter.drawLookCard(
                    canvas = canvas,
                    layout = layout,
                    fonts = fonts,
                    buildStaticLayout = { t, p, w, ls -> buildStaticLayout(t, p, w, ls, exactCssLineHeight = true) },
                )
            } else {
                drawMeasuredLegacyCard(canvas, layout)
            }
            return QuoteCardRenderResult.Rendered(bitmap, layout)
        } catch (error: Throwable) {
            bitmap.recycle()
            throw error
        }
    }

    fun renderToPngFile(spec: QuoteCardSpec, outputFile: File, context: Context? = null): QuoteCardMeasuredLayout {
        val rendered = renderBitmap(spec, context)
        if (rendered !is QuoteCardRenderResult.Rendered) {
            throw IllegalArgumentException("Quote card layout does not fit: ${(rendered as QuoteCardRenderResult.NotFitted).layoutResult}")
        }
        val parent = outputFile.parentFile
        parent?.mkdirs()
        val tempFile = File(parent ?: outputFile.absoluteFile.parentFile, "${outputFile.name}.tmp")
        try {
            tempFile.outputStream().buffered().use { out ->
                if (!rendered.bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw IOException("Could not encode quote card PNG")
                }
            }
            if (outputFile.exists() && !outputFile.delete()) {
                throw IOException("Could not replace existing quote card PNG")
            }
            if (!tempFile.renameTo(outputFile)) {
                tempFile.copyTo(outputFile, overwrite = true)
                tempFile.delete()
            }
            return rendered.layout
        } catch (error: Throwable) {
            tempFile.delete()
            throw error
        } finally {
            rendered.bitmap.recycle()
        }
    }

    private fun drawMeasuredLegacyCard(canvas: Canvas, layout: QuoteCardMeasuredLayout) {
        val spec = layout.spec
        val palette = paletteFor(spec.template)
        val width = spec.format.widthPx.toFloat()
        val height = spec.format.heightPx.toFloat()

        canvas.drawColor(palette.backgroundArgb)
        drawTemplateDecoration(canvas, spec, palette, width, height, layout)
        drawTopOrnament(canvas, spec, palette, layout)

        val quotePaint = createLegacyTextPaint(palette.inkArgb, layout.quoteTextSizePx.toFloat(), bold = false, serif = true)
        val quoteLayout = buildStaticLayout(spec.excerpt, quotePaint, layout.contentWidthPx, QuoteCardLayoutEngine.QUOTE_LINE_SPACING)
        canvas.save()
        canvas.translate(layout.safeLeftPx, layout.quoteTopPx)
        quoteLayout.draw(canvas)
        canvas.restore()

        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.ruleArgb
            strokeWidth = if (spec.template == QuoteCardTemplate.LETTERPRESS) 3f else 2f
        }
        canvas.drawLine(layout.safeLeftPx, layout.dividerY, layout.safeRightPx, layout.dividerY, dividerPaint)

        if (spec.bookTitle.isNotEmpty()) {
            val titlePaint = createLegacyTextPaint(palette.inkArgb, layout.titleTextSizePx.toFloat(), bold = true, serif = true)
            val titleLayout = buildStaticLayout(spec.bookTitle, titlePaint, layout.contentWidthPx, QuoteCardLayoutEngine.ATTRIBUTION_LINE_SPACING)
            canvas.save()
            canvas.translate(layout.safeLeftPx, layout.titleTopPx)
            titleLayout.draw(canvas)
            canvas.restore()
        }

        val author = spec.bookAuthor
        val authorTop = layout.authorTopPx
        if (author != null && authorTop != null) {
            val authorPaint = createLegacyTextPaint(palette.mutedArgb, layout.authorTextSizePx.toFloat(), bold = false, serif = false)
            val authorLayout = buildStaticLayout(author, authorPaint, layout.contentWidthPx, QuoteCardLayoutEngine.ATTRIBUTION_LINE_SPACING)
            canvas.save()
            canvas.translate(layout.safeLeftPx, authorTop)
            authorLayout.draw(canvas)
            canvas.restore()
        }

        val brandBaselineY = layout.brandBaselineY
        if (spec.includeBrandCredit && brandBaselineY != null) {
            val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.mutedArgb
                alpha = 185
                typeface = Typeface.SANS_SERIF
                textSize = QuoteCardLayoutEngine.BRAND_TEXT_SIZE_PX
            }
            canvas.drawText(BRAND_CREDIT_TEXT, layout.safeLeftPx, brandBaselineY, brandPaint)
        }
    }

    private fun drawTemplateDecoration(
        canvas: Canvas,
        spec: QuoteCardSpec,
        palette: QuoteCardPalette,
        width: Float,
        height: Float,
        layout: QuoteCardMeasuredLayout,
    ) {
        if (spec.template == QuoteCardTemplate.LETTERPRESS) {
            val outerMargin = (layout.safeLeftPx - 48f).coerceAtLeast(36f)
            val innerMargin = outerMargin + 12f
            val outerStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.ruleArgb
                style = Paint.Style.STROKE
                strokeWidth = 3f
            }
            val innerStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.accentArgb
                alpha = 120
                style = Paint.Style.STROKE
                strokeWidth = 1.5f
            }
            canvas.drawRect(RectF(outerMargin, outerMargin, width - outerMargin, height - outerMargin), outerStroke)
            canvas.drawRect(RectF(innerMargin, innerMargin, width - innerMargin, height - innerMargin), innerStroke)
        }
    }

    private fun drawTopOrnament(
        canvas: Canvas,
        spec: QuoteCardSpec,
        palette: QuoteCardPalette,
        layout: QuoteCardMeasuredLayout,
    ) {
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accentArgb
            strokeWidth = 6f
        }
        val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accentArgb
            typeface = Typeface.SERIF
            textSize = if (spec.template == QuoteCardTemplate.LETTERPRESS) 104f else 120f
        }
        when (spec.template) {
            QuoteCardTemplate.LETTERPRESS -> {
                val centerX = (layout.safeLeftPx + layout.safeRightPx) * 0.5f
                val ruleY = layout.ornamentTopPx + 18f
                canvas.drawLine(centerX - 110f, ruleY, centerX - 24f, ruleY, accentPaint)
                canvas.drawLine(centerX + 24f, ruleY, centerX + 110f, ruleY, accentPaint)
                val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.accentArgb }
                canvas.drawCircle(centerX, ruleY, 5f, dotPaint)
                canvas.drawText("“", layout.safeLeftPx - 4f, layout.ornamentTopPx + 84f, markPaint)
            }
            QuoteCardTemplate.PAPER, QuoteCardTemplate.NIGHT -> {
                val ruleY = layout.ornamentTopPx + 34f
                canvas.drawLine(layout.safeLeftPx + 72f, ruleY, layout.safeLeftPx + 204f, ruleY, accentPaint)
                canvas.drawText("“", layout.safeLeftPx - 6f, layout.ornamentTopPx + 98f, markPaint)
            }
        }
    }

    private fun createLegacyTextPaint(
        colorArgb: Int,
        textSizePx: Float,
        bold: Boolean,
        serif: Boolean,
    ): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colorArgb
        textSize = textSizePx
        typeface = when {
            serif && bold -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
            serif -> Typeface.SERIF
            bold -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            else -> Typeface.SANS_SERIF
        }
    }

    internal fun buildStaticLayout(
        text: String,
        paint: TextPaint,
        maxWidthPx: Int,
        lineSpacing: Float,
        exactCssLineHeight: Boolean = false,
    ): StaticLayout {
        val effectiveMultiplier = if (exactCssLineHeight) {
            val fm = paint.fontMetrics
            val natural = (fm.descent - fm.ascent).coerceAtLeast(1f)
            ((paint.textSize * lineSpacing) / natural).coerceAtLeast(0.75f)
        } else {
            lineSpacing
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, maxWidthPx)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(!exactCssLineHeight)
            .setLineSpacing(0f, effectiveMultiplier)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setBreakStrategy(LineBreaker.BREAK_STRATEGY_HIGH_QUALITY)
                }
            }
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .build()
    }
}
