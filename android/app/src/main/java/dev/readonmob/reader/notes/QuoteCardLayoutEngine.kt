package dev.readonmob.reader.notes

import kotlin.math.roundToInt

/**
 * Pure Kotlin measured layout engine for quote cards.
 *
 * Supports both the three approved identity looks ([QuoteCardLook]) and legacy templates.
 * Reserves decoration borders, book cover or attribution, and optional brand footer BEFORE
 * measuring the quotation, then runs a bounded binary search so no text is ever clipped or ellipsized.
 */
internal object QuoteCardLayoutEngine {
    const val MAX_QUOTE_TEXT_SIZE_PX: Int = 64
    const val MIN_QUOTE_TEXT_SIZE_PX: Int = 36
    const val QUOTE_LINE_SPACING: Float = 1.38f
    const val ATTRIBUTION_LINE_SPACING: Float = 1.24f
    const val BRAND_TEXT_SIZE_PX: Float = 24f

    const val CLOTH_LINE_SPACING: Float = 49f / 38f
    const val BOOK_LINE_SPACING: Float = 46f / 36f
    const val MARKED_LINE_SPACING: Float = 55f / 36f
    const val LOOK_ATTRIBUTION_LINE_SPACING: Float = 1.4f

    private val attributionSizeSteps: List<Pair<Int, Int>> = listOf(
        36 to 28,
        32 to 25,
        28 to 22,
    )

    fun measure(
        rawSpec: QuoteCardSpec,
        measurer: QuoteTextMeasurer,
        allowFormatSuggestion: Boolean = true,
    ): QuoteCardLayoutResult {
        val spec = rawSpec.normalized()
        if (spec.excerpt.isEmpty()) return QuoteCardLayoutResult.EmptyExcerpt
        val look = spec.look
        if (look != null) {
            return measureLook(spec, look, measurer, allowFormatSuggestion)
        }
        return measureLegacyTemplate(spec, measurer, allowFormatSuggestion)
    }

    private fun measureLook(
        spec: QuoteCardSpec,
        look: QuoteCardLook,
        measurer: QuoteTextMeasurer,
        allowFormatSuggestion: Boolean,
    ): QuoteCardLayoutResult {
        val width = spec.format.widthPx.toFloat()
        val height = spec.format.heightPx.toFloat()

        return when (look) {
            QuoteCardLook.CLOTH -> measureCloth(spec, width, height, measurer, allowFormatSuggestion)
            QuoteCardLook.BOOK -> measureBook(spec, width, height, measurer, allowFormatSuggestion)
            QuoteCardLook.MARKED -> measureMarked(spec, width, height, measurer, allowFormatSuggestion)
        }
    }

    private fun measureCloth(
        spec: QuoteCardSpec,
        width: Float,
        height: Float,
        measurer: QuoteTextMeasurer,
        allowFormatSuggestion: Boolean,
    ): QuoteCardLayoutResult {
        val s = width / 306f
        val safeLeft = 36f * s
        val safeRight = width - 28f * s
        val safeTop = (if (spec.format == QuoteCardFormat.SQUARE) 36f else 44f) * s
        val safeBottom = height - 36f * s
        val contentWidth = (safeRight - safeLeft).roundToInt().coerceAtLeast(160)
        // Reserve right bottom corner for the swallow stamp (center at w - 66*s, size 58*s).
        val attrWidth = (contentWidth - 68f * s).roundToInt().coerceAtLeast(280)
        val attrSteps = listOf(53 to 53, 46 to 44, 38 to 36)
        val maxTextSize = if (spec.format == QuoteCardFormat.SQUARE) (34f * s).roundToInt() else (38f * s).roundToInt()
        return fitLookWithAttribution(
            spec, measurer, allowFormatSuggestion, s, safeLeft, safeTop, safeRight, safeBottom,
            contentWidth, attrLeft = safeLeft, attrWidth = attrWidth, attrSteps = attrSteps,
            quoteBottomLimit = { titleBoxTop -> minOf(titleBoxTop, height - (64f + 34f) * s) - 36f },
            maxTextSize = maxTextSize, lineSpacing = CLOTH_LINE_SPACING, centerInLineHeight = true,
        )
    }

    private fun measureBook(
        spec: QuoteCardSpec,
        width: Float,
        height: Float,
        measurer: QuoteTextMeasurer,
        allowFormatSuggestion: Boolean,
    ): QuoteCardLayoutResult {
        val s = width / 270f
        val safeLeft = 28f * s
        val safeRight = width - 16f * s
        val safeTop = when (spec.format) {
            QuoteCardFormat.STORY -> 44f * s
            QuoteCardFormat.PORTRAIT -> 34f * s
            QuoteCardFormat.SQUARE -> 28f * s
        }
        val bottomMargin = when (spec.format) {
            QuoteCardFormat.STORY -> 34f * s
            QuoteCardFormat.PORTRAIT -> 26f * s
            QuoteCardFormat.SQUARE -> 22f * s
        }
        val safeBottom = height - bottomMargin
        val contentWidth = (safeRight - safeLeft).roundToInt().coerceAtLeast(160)
        val brandHeight = if (spec.includeBrandCredit) 46f else 0f
        val brandBaseline = if (spec.includeBrandCredit) safeBottom - 2f else null
        val bookBottom = safeBottom - brandHeight
        val coverWidth = when (spec.format) {
            QuoteCardFormat.STORY -> 122f * s
            QuoteCardFormat.PORTRAIT -> 84f * s
            QuoteCardFormat.SQUARE -> 62f * s
        }
        val coverHeight = coverWidth * 1.5f
        val quoteBottomLimit = bookBottom - coverHeight - 44f
        val availableQuoteHeight = (quoteBottomLimit - safeTop).roundToInt()
        val maxTextSize = when (spec.format) {
            QuoteCardFormat.STORY -> (36f * s).roundToInt()
            QuoteCardFormat.PORTRAIT -> (31f * s).roundToInt()
            QuoteCardFormat.SQUARE -> (28f * s).roundToInt()
        }
        val emptyAttr = MeasuredAttribution(0, 0, MeasuredTextBlock(0, 0, 0f, true), null, 0)
        return fitQuoteBlock(
            spec = spec,
            measurer = measurer,
            allowFormatSuggestion = allowFormatSuggestion,
            safeLeft = safeLeft,
            safeTop = safeTop,
            safeRight = safeRight,
            safeBottom = safeBottom,
            contentWidth = contentWidth,
            quoteAreaTop = safeTop,
            availableQuoteHeight = availableQuoteHeight,
            minTextSize = MIN_QUOTE_TEXT_SIZE_PX,
            maxTextSize = maxTextSize,
            lineSpacing = BOOK_LINE_SPACING,
            topAlignQuote = true,
            centerInLineHeight = true,
            dividerY = quoteBottomLimit,
            attribution = emptyAttr,
            titleTop = bookBottom,
            authorTop = null,
            brandBaselineY = brandBaseline,
            bookCoverWidthPx = coverWidth,
            bookCoverBottomPx = bookBottom,
        )
    }

    private fun measureMarked(
        spec: QuoteCardSpec,
        width: Float,
        height: Float,
        measurer: QuoteTextMeasurer,
        allowFormatSuggestion: Boolean,
    ): QuoteCardLayoutResult {
        val s = width / 318f
        val safeLeft = 32f * s
        val safeRight = width - 32f * s
        val safeTop = 36.8f * s
        val safeBottom = height - 28f * s
        val contentWidth = (safeRight - safeLeft).roundToInt().coerceAtLeast(160)
        val attrLeft = 28f * s
        val attrWidth = (width - attrLeft - 24f * s).roundToInt().coerceAtLeast(240)
        val attrSteps = listOf(51 to 51, 44 to 42, 36 to 34)
        return fitLookWithAttribution(
            spec, measurer, allowFormatSuggestion, s, safeLeft, safeTop, safeRight, safeBottom,
            contentWidth, attrLeft = attrLeft, attrWidth = attrWidth, attrSteps = attrSteps,
            quoteBottomLimit = { titleBoxTop -> titleBoxTop - 44f },
            maxTextSize = (36f * s).roundToInt(), lineSpacing = MARKED_LINE_SPACING, centerInLineHeight = false,
        )
    }

    private fun measureLegacyTemplate(
        spec: QuoteCardSpec,
        measurer: QuoteTextMeasurer,
        allowFormatSuggestion: Boolean,
    ): QuoteCardLayoutResult {
        val templateExtraInset = if (spec.template == QuoteCardTemplate.LETTERPRESS) 24f else 0f
        val baseHorizontalMargin = when (spec.format) {
            QuoteCardFormat.SQUARE -> 96f
            QuoteCardFormat.PORTRAIT -> 108f
            QuoteCardFormat.STORY -> 108f
        }
        val baseVerticalMargin = when (spec.format) {
            QuoteCardFormat.SQUARE -> 84f
            QuoteCardFormat.PORTRAIT -> 104f
            QuoteCardFormat.STORY -> 156f
        }

        val safeLeft = baseHorizontalMargin + templateExtraInset
        val safeRight = spec.format.widthPx - baseHorizontalMargin - templateExtraInset
        val safeTop = baseVerticalMargin + templateExtraInset
        val safeBottom = spec.format.heightPx - baseVerticalMargin - templateExtraInset
        val contentWidthPx = (safeRight - safeLeft).roundToInt().coerceAtLeast(120)
        val safeHeightPx = (safeBottom - safeTop).coerceAtLeast(120f)

        val ornamentHeight = when (spec.template) {
            QuoteCardTemplate.LETTERPRESS -> 92f
            QuoteCardTemplate.PAPER, QuoteCardTemplate.NIGHT -> 112f
        }
        val quoteAreaTop = safeTop + ornamentHeight

        val brandBlockHeight = if (spec.includeBrandCredit) 52f else 0f
        val brandBaselineY = if (spec.includeBrandCredit) safeBottom - 4f else null
        val attributionBottomLimit = safeBottom - brandBlockHeight

        val dividerToTitleGap = 28f
        val quoteToDividerGap = 36f
        val titleToAuthorGap = 12f
        val maxAttributionHeight = (safeHeightPx * 0.42f).roundToInt()

        val attribution = measureAttribution(
            spec, contentWidthPx, attributionSizeSteps, titleToAuthorGap, ATTRIBUTION_LINE_SPACING, maxAttributionHeight, measurer, titleSerif = true,
        )
        val hasAttribution = attribution.totalHeightPx > 0
        val titleTop = attributionBottomLimit - attribution.totalHeightPx
        val authorTop = if (attribution.authorBlock != null) {
            titleTop + attribution.titleBlock.heightPx +
                if (attribution.titleBlock.heightPx > 0) titleToAuthorGap else 0f
        } else {
            null
        }
        val dividerY = if (hasAttribution) titleTop - dividerToTitleGap else attributionBottomLimit - dividerToTitleGap
        val availableQuoteHeightPx = (dividerY - quoteToDividerGap - quoteAreaTop).roundToInt()

        return fitQuoteBlock(
            spec = spec,
            measurer = measurer,
            allowFormatSuggestion = allowFormatSuggestion,
            safeLeft = safeLeft,
            safeTop = safeTop,
            safeRight = safeRight,
            safeBottom = safeBottom,
            contentWidth = contentWidthPx,
            quoteAreaTop = quoteAreaTop,
            availableQuoteHeight = availableQuoteHeightPx,
            minTextSize = MIN_QUOTE_TEXT_SIZE_PX,
            maxTextSize = MAX_QUOTE_TEXT_SIZE_PX,
            lineSpacing = QUOTE_LINE_SPACING,
            topAlignQuote = false,
            dividerY = dividerY,
            attribution = attribution,
            titleTop = titleTop,
            authorTop = authorTop,
            brandBaselineY = brandBaselineY,
        )
    }

    private fun fitLookWithAttribution(
        spec: QuoteCardSpec,
        measurer: QuoteTextMeasurer,
        allowFormatSuggestion: Boolean,
        scale: Float,
        safeLeft: Float,
        safeTop: Float,
        safeRight: Float,
        safeBottom: Float,
        contentWidth: Int,
        attrLeft: Float,
        attrWidth: Int,
        attrSteps: List<Pair<Int, Int>>,
        quoteBottomLimit: (titleBoxTop: Float) -> Float,
        maxTextSize: Int,
        lineSpacing: Float,
        centerInLineHeight: Boolean,
    ): QuoteCardLayoutResult {
        val brandHeight = if (spec.includeBrandCredit) 44f else 0f
        val brandBaseline = if (spec.includeBrandCredit) safeBottom - 2f else null
        val attr = measureAttribution(
            spec, attrWidth, attrSteps, 0f, LOOK_ATTRIBUTION_LINE_SPACING,
            ((safeBottom - safeTop) * 0.36f).roundToInt(), measurer, titleSerif = false, fullLineHeight = true,
        )
        val titleBoxTop = safeBottom - brandHeight - attr.totalHeightPx
        val dividerY = quoteBottomLimit(titleBoxTop)
        return fitQuoteBlock(
            spec = spec, measurer = measurer, allowFormatSuggestion = allowFormatSuggestion,
            safeLeft = safeLeft, safeTop = safeTop, safeRight = safeRight, safeBottom = safeBottom,
            contentWidth = contentWidth, quoteAreaTop = safeTop,
            availableQuoteHeight = (dividerY - safeTop).roundToInt(),
            minTextSize = MIN_QUOTE_TEXT_SIZE_PX, maxTextSize = maxTextSize, lineSpacing = lineSpacing,
            topAlignQuote = true, centerInLineHeight = centerInLineHeight, dividerY = dividerY,
            attribution = attr, titleTop = titleBoxTop + 1.6f * scale,
            authorTop = if (attr.authorBlock != null) titleBoxTop + attr.titleBlock.heightPx + 1.6f * scale else null,
            brandBaselineY = brandBaseline, attributionLeftPx = attrLeft, attributionWidthPx = attrWidth,
        )
    }

    private fun measureAttribution(
        spec: QuoteCardSpec,
        contentWidthPx: Int,
        steps: List<Pair<Int, Int>>,
        titleToAuthorGap: Float,
        lineSpacing: Float,
        maxAttributionHeight: Int,
        measurer: QuoteTextMeasurer,
        titleSerif: Boolean,
        fullLineHeight: Boolean = false,
    ): MeasuredAttribution {
        var chosen: MeasuredAttribution? = null
        for ((titleSize, authorSize) in steps) {
            val rawTitle = if (spec.bookTitle.isNotEmpty()) {
                measurer.measure(spec.bookTitle, titleSize.toFloat(), contentWidthPx, lineSpacing, bold = true, serif = titleSerif)
            } else {
                MeasuredTextBlock(0, 0, 0f, true)
            }
            val titleMeasured = if (fullLineHeight && rawTitle.lines > 0) {
                rawTitle.copy(heightPx = (rawTitle.lines * titleSize * lineSpacing).roundToInt())
            } else {
                rawTitle
            }
            val rawAuthor = spec.bookAuthor?.let { author ->
                measurer.measure(author, authorSize.toFloat(), contentWidthPx, lineSpacing, bold = false, serif = false)
            }
            val authorMeasured = if (fullLineHeight && rawAuthor != null && rawAuthor.lines > 0) {
                rawAuthor.copy(heightPx = (rawAuthor.lines * authorSize * lineSpacing).roundToInt())
            } else {
                rawAuthor
            }
            val combinedHeight = titleMeasured.heightPx +
                (if (authorMeasured != null && titleMeasured.heightPx > 0) titleToAuthorGap.roundToInt() else 0) +
                (authorMeasured?.heightPx ?: 0)
            val fitsBounds = titleMeasured.fullyVisible &&
                (authorMeasured?.fullyVisible != false) &&
                titleMeasured.maxLineWidthPx <= contentWidthPx + 0.5f &&
                (authorMeasured == null || authorMeasured.maxLineWidthPx <= contentWidthPx + 0.5f)
            val candidate = MeasuredAttribution(titleSize, authorSize, titleMeasured, authorMeasured, combinedHeight)
            chosen = candidate
            if (fitsBounds && combinedHeight <= maxAttributionHeight) break
        }
        return chosen!!
    }

    private fun fitQuoteBlock(
        spec: QuoteCardSpec,
        measurer: QuoteTextMeasurer,
        allowFormatSuggestion: Boolean,
        safeLeft: Float,
        safeTop: Float,
        safeRight: Float,
        safeBottom: Float,
        contentWidth: Int,
        quoteAreaTop: Float,
        availableQuoteHeight: Int,
        minTextSize: Int,
        maxTextSize: Int,
        lineSpacing: Float,
        topAlignQuote: Boolean,
        dividerY: Float,
        attribution: MeasuredAttribution,
        titleTop: Float,
        authorTop: Float?,
        brandBaselineY: Float?,
        bookCoverWidthPx: Float = 0f,
        bookCoverBottomPx: Float = 0f,
        attributionLeftPx: Float = safeLeft,
        attributionWidthPx: Int = contentWidth,
        centerInLineHeight: Boolean = false,
    ): QuoteCardLayoutResult {
        val minQuoteMeasure = measurer.measure(spec.excerpt, minTextSize.toFloat(), contentWidth, lineSpacing, bold = false, serif = true)
        if (availableQuoteHeight < (minTextSize * lineSpacing).roundToInt()) {
            val suggestion = if (allowFormatSuggestion) findSuggestedTallerFormat(spec, measurer) else null
            return QuoteCardLayoutResult.Overflow(
                reason = QuoteCardOverflowReason.ATTRIBUTION_TOO_LONG,
                suggestedFormat = suggestion,
                requiredQuoteHeightPx = minQuoteMeasure.heightPx,
                availableQuoteHeightPx = availableQuoteHeight.coerceAtLeast(0),
            )
        }
        val fitsAtFloor = minQuoteMeasure.fullyVisible &&
            minQuoteMeasure.heightPx <= availableQuoteHeight &&
            minQuoteMeasure.maxLineWidthPx <= contentWidth + 0.5f
        if (!fitsAtFloor) {
            val suggestion = if (allowFormatSuggestion) findSuggestedTallerFormat(spec, measurer) else null
            return QuoteCardLayoutResult.Overflow(
                reason = QuoteCardOverflowReason.QUOTE_TOO_LONG,
                suggestedFormat = suggestion,
                requiredQuoteHeightPx = minQuoteMeasure.heightPx,
                availableQuoteHeightPx = availableQuoteHeight,
            )
        }

        var low = minTextSize
        var high = maxTextSize.coerceAtLeast(minTextSize)
        var bestSize = minTextSize
        var bestBlock = minQuoteMeasure
        while (low <= high) {
            val mid = (low + high) ushr 1
            val block = if (mid == minTextSize) {
                minQuoteMeasure
            } else {
                measurer.measure(spec.excerpt, mid.toFloat(), contentWidth, lineSpacing, bold = false, serif = true)
            }
            val fits = block.fullyVisible &&
                block.heightPx <= availableQuoteHeight &&
                block.maxLineWidthPx <= contentWidth + 0.5f
            if (fits) {
                bestSize = mid
                bestBlock = block
                low = mid + 1
            } else {
                high = mid - 1
            }
        }

        val slackPx = (availableQuoteHeight - bestBlock.heightPx).coerceAtLeast(0)
        // CSS centers glyphs in line-height; Android StaticLayout starts at full ascent (~1.485 * textSize).
        val cssCenterLift = if (centerInLineHeight) (1.485f * bestSize - bestSize * lineSpacing) / 2f else 0f
        val quoteTop = if (topAlignQuote) quoteAreaTop - cssCenterLift else quoteAreaTop + (slackPx * 0.42f)

        return QuoteCardLayoutResult.Fitted(
            QuoteCardMeasuredLayout(
                spec = spec,
                safeLeftPx = safeLeft,
                safeTopPx = safeTop,
                safeRightPx = safeRight,
                safeBottomPx = safeBottom,
                contentWidthPx = contentWidth,
                ornamentTopPx = safeTop,
                quoteTextSizePx = bestSize,
                quoteTopPx = quoteTop,
                quoteHeightPx = bestBlock.heightPx,
                quoteLines = bestBlock.lines,
                dividerY = dividerY,
                titleTextSizePx = attribution.titleSizePx,
                titleTopPx = titleTop,
                titleHeightPx = attribution.titleBlock.heightPx,
                titleLines = attribution.titleBlock.lines,
                authorTextSizePx = attribution.authorSizePx,
                authorTopPx = authorTop,
                authorHeightPx = attribution.authorBlock?.heightPx ?: 0,
                authorLines = attribution.authorBlock?.lines ?: 0,
                brandBaselineY = brandBaselineY,
                quoteLineSpacing = lineSpacing,
                bookCoverWidthPx = bookCoverWidthPx,
                bookCoverBottomPx = bookCoverBottomPx,
                attributionLeftPx = attributionLeftPx,
                attributionWidthPx = attributionWidthPx,
            ),
        )
    }

    private fun findSuggestedTallerFormat(
        spec: QuoteCardSpec,
        measurer: QuoteTextMeasurer,
    ): QuoteCardFormat? = spec.format.tallerFormats().firstOrNull { candidate ->
        measure(spec.copy(format = candidate), measurer, allowFormatSuggestion = false) is QuoteCardLayoutResult.Fitted
    }

    private data class MeasuredAttribution(
        val titleSizePx: Int,
        val authorSizePx: Int,
        val titleBlock: MeasuredTextBlock,
        val authorBlock: MeasuredTextBlock?,
        val totalHeightPx: Int,
    )
}
