package dev.readonmob.reader.notes

import dev.readonmob.reader.data.HighlightMarker

/**
 * Pure Kotlin models for quote card formats, looks, legacy templates, and measured layout.
 */
internal enum class QuoteCardFormat(
    val id: String,
    val widthPx: Int,
    val heightPx: Int,
) {
    PORTRAIT(id = "portrait", widthPx = 1080, heightPx = 1350),
    SQUARE(id = "square", widthPx = 1080, heightPx = 1080),
    STORY(id = "story", widthPx = 1080, heightPx = 1920),
    ;

    val aspectRatio: Float
        get() = widthPx.toFloat() / heightPx.toFloat()

    fun tallerFormats(): List<QuoteCardFormat> = when (this) {
        SQUARE -> listOf(PORTRAIT, STORY)
        PORTRAIT -> listOf(STORY)
        STORY -> emptyList()
    }

    companion object {
        fun fromId(id: String?): QuoteCardFormat =
            entries.firstOrNull { it.id == id } ?: PORTRAIT
    }
}

/** The three approved visual looks for Share a quote (round-42-build.py). */
internal enum class QuoteCardLook(
    val id: String,
    /** Letter spacing of the quote, in ems. The quote is measured and drawn with it. */
    val quoteLetterSpacing: Float,
) {
    CLOTH("cloth", -0.016f),
    BOOK("book", -0.016f),
    MARKED("marked", -0.014f),
    ;

    fun swatchCount(): Int = when (this) {
        CLOTH -> 5
        BOOK -> 4
        MARKED -> 5
    }

    fun clampSwatch(index: Int): Int = index.coerceIn(0, swatchCount() - 1)

    companion object {
        fun fromId(id: String?): QuoteCardLook =
            entries.firstOrNull { it.id == id } ?: CLOTH

        val markedColors: List<HighlightMarker> = listOf(
            HighlightMarker.HONEY,
            HighlightMarker.SAGE,
            HighlightMarker.SKY,
            HighlightMarker.ROSE,
            HighlightMarker.LILAC,
        )
    }
}

internal enum class QuoteCardTemplate(val id: String) {
    PAPER("paper"),
    NIGHT("night"),
    LETTERPRESS("letterpress"),
    ;

    companion object {
        fun defaultForTheme(dark: Boolean): QuoteCardTemplate = if (dark) NIGHT else PAPER

        fun fromId(id: String?): QuoteCardTemplate =
            entries.firstOrNull { it.id == id } ?: PAPER
    }
}

/**
 * Immutable specification for a single quote card render or share.
 * Contains ONLY the chosen excerpt and attribution — never private notes, reflections, or history.
 */
internal data class QuoteCardSpec(
    val excerpt: String,
    val bookTitle: String,
    val bookAuthor: String?,
    val format: QuoteCardFormat = QuoteCardFormat.PORTRAIT,
    val template: QuoteCardTemplate = QuoteCardTemplate.PAPER,
    val includeBrandCredit: Boolean = true,
    /** Non-null uses the approved three-look renderer; null preserves legacy template rendering. */
    val look: QuoteCardLook? = null,
    val swatchIndex: Int = 0,
    val bookId: String? = null,
    val coverFilePath: String? = null,
    val bookWordCount: Int = DEFAULT_QUOTE_BOOK_WORDS,
) {
    fun normalized(): QuoteCardSpec = copy(
        excerpt = excerpt.trim(),
        bookTitle = bookTitle.trim(),
        bookAuthor = bookAuthor?.trim()?.takeIf { it.isNotEmpty() },
        swatchIndex = look?.clampSwatch(swatchIndex) ?: swatchIndex.coerceAtLeast(0),
        bookWordCount = bookWordCount.coerceAtLeast(1),
    )

    fun formatPlainText(): String {
        val clean = normalized()
        if (clean.excerpt.isEmpty()) return ""
        val attribution = buildList {
            if (clean.bookTitle.isNotEmpty()) add(clean.bookTitle)
            clean.bookAuthor?.let { add(it) }
        }.joinToString(", ")
        return if (attribution.isEmpty()) {
            "“${clean.excerpt}”"
        } else {
            "“${clean.excerpt}” — $attribution"
        }
    }

    companion object {
        const val DEFAULT_QUOTE_BOOK_WORDS: Int = 90_000
    }
}

internal data class MeasuredTextBlock(
    val lines: Int,
    val heightPx: Int,
    val maxLineWidthPx: Float,
    val fullyVisible: Boolean,
)

internal fun interface QuoteTextMeasurer {
    fun measure(
        text: String,
        textSizePx: Float,
        maxWidthPx: Int,
        lineSpacingMultiplier: Float,
        bold: Boolean,
        serif: Boolean,
    ): MeasuredTextBlock
}

internal enum class QuoteCardOverflowReason {
    QUOTE_TOO_LONG,
    ATTRIBUTION_TOO_LONG,
}

internal data class QuoteCardMeasuredLayout(
    val spec: QuoteCardSpec,
    val safeLeftPx: Float,
    val safeTopPx: Float,
    val safeRightPx: Float,
    val safeBottomPx: Float,
    val contentWidthPx: Int,
    val ornamentTopPx: Float,
    val quoteTextSizePx: Int,
    val quoteTopPx: Float,
    val quoteHeightPx: Int,
    val quoteLines: Int,
    val dividerY: Float,
    val titleTextSizePx: Int,
    val titleTopPx: Float,
    val titleHeightPx: Int,
    val titleLines: Int,
    val authorTextSizePx: Int,
    val authorTopPx: Float?,
    val authorHeightPx: Int,
    val authorLines: Int,
    val brandBaselineY: Float?,
    val quoteLineSpacing: Float = QuoteCardLayoutEngine.QUOTE_LINE_SPACING,
    val bookCoverWidthPx: Float = 0f,
    val bookCoverBottomPx: Float = 0f,
    val attributionLeftPx: Float = safeLeftPx,
    val attributionWidthPx: Int = contentWidthPx,
) {
    val quoteBottomPx: Float
        get() = quoteTopPx + quoteHeightPx
}

internal sealed interface QuoteCardLayoutResult {
    data class Fitted(val layout: QuoteCardMeasuredLayout) : QuoteCardLayoutResult
    data class Overflow(
        val reason: QuoteCardOverflowReason,
        val suggestedFormat: QuoteCardFormat?,
        val requiredQuoteHeightPx: Int,
        val availableQuoteHeightPx: Int,
    ) : QuoteCardLayoutResult

    data object EmptyExcerpt : QuoteCardLayoutResult
}
