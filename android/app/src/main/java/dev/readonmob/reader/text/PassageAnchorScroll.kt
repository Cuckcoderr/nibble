package dev.readonmob.reader.text

import kotlin.math.roundToInt

/** Paragraph-local UTF-16 anchor offset inside a rendered [TextSlide]. */
internal data class AnchoredParagraphLocation(
    val paragraphIndex: Int,
    val localCharOffset: Int,
)

/** Visible UTF-16 character span `[charStart, charEndExclusive)` for one rendered paragraph. */
internal data class ParagraphVisibleCharSpan(
    val paragraphIndex: Int,
    val charStart: Int,
    val charEndExclusive: Int,
)

internal object PassageAnchorResolver {
    fun locateAnchor(slide: TextSlide, anchorWord: Int?): AnchoredParagraphLocation? {
        if (slide.paragraphs.isEmpty()) return null
        val targetWord = anchorWord ?: slide.startWord ?: return AnchoredParagraphLocation(0, 0)
        val slideStart = slide.startWord
        if (slideStart != null && targetWord <= slideStart) {
            return AnchoredParagraphLocation(0, 0)
        }

        var hasProvenanceWords = false
        var firstAfterTarget: AnchoredParagraphLocation? = null
        var lastKnownWord: AnchoredParagraphLocation? = null

        slide.paragraphs.forEachIndexed { paragraphIndex, paragraph ->
            val source = paragraph.source ?: return@forEachIndexed
            if (source.words.isEmpty()) return@forEachIndexed
            hasProvenanceWords = true
            for (word in source.words) {
                val localOffset = (word.charStart - source.charStart).coerceIn(0, paragraph.text.length)
                val candidate = AnchoredParagraphLocation(paragraphIndex, localOffset)
                if (word.wordIndex == targetWord) return candidate
                if (firstAfterTarget == null && word.wordIndex > targetWord) {
                    firstAfterTarget = candidate
                }
                lastKnownWord = candidate
            }
        }

        if (hasProvenanceWords) {
            return firstAfterTarget ?: lastKnownWord ?: AnchoredParagraphLocation(0, 0)
        }

        // Provenance-less fallback (synthetic test slides without TextParagraphSource).
        if (slideStart == null) return AnchoredParagraphLocation(0, 0)
        val relativeWordIndex = (targetWord - slideStart).coerceAtLeast(0)
        var seenWords = 0
        var lastFallback: AnchoredParagraphLocation? = null
        slide.paragraphs.forEachIndexed { paragraphIndex, paragraph ->
            val text = paragraph.text
            var i = 0
            while (i < text.length) {
                while (i < text.length && !text[i].isLetterOrDigit()) i++
                val start = i
                while (i < text.length && text[i].isLetterOrDigit()) i++
                if (i > start) {
                    val loc = AnchoredParagraphLocation(paragraphIndex, start)
                    if (seenWords == relativeWordIndex) return loc
                    lastFallback = loc
                    seenWords++
                }
            }
        }
        return lastFallback ?: AnchoredParagraphLocation(0, 0)
    }

    fun computeTargetScrollPx(
        lineTopPx: Float,
        lineBottomPx: Float,
        viewportHeightPx: Int,
        maxScrollPx: Int,
        currentScrollPx: Int,
        contextPaddingPx: Int,
        forceAlignTop: Boolean,
    ): Int {
        if (maxScrollPx <= 0 || viewportHeightPx <= 0) return 0
        val alreadyVisible = lineTopPx >= currentScrollPx && lineBottomPx <= currentScrollPx + viewportHeightPx
        if (!forceAlignTop && alreadyVisible) {
            return currentScrollPx.coerceIn(0, maxScrollPx)
        }
        val desired = (lineTopPx - contextPaddingPx.coerceAtLeast(0)).roundToInt()
        return desired.coerceIn(0, maxScrollPx)
    }

    fun visibleWordRanges(
        slide: TextSlide,
        spans: List<ParagraphVisibleCharSpan>,
    ): List<WordRange> {
        if (slide.paragraphs.isEmpty() || spans.isEmpty()) return emptyList()
        val raw = mutableListOf<WordRange>()
        for (span in spans) {
            if (span.paragraphIndex !in slide.paragraphs.indices) continue
            if (span.charEndExclusive <= span.charStart) continue
            val paragraph = slide.paragraphs[span.paragraphIndex]
            val source = paragraph.source ?: continue
            val blockStart = source.charStart + span.charStart.coerceIn(0, paragraph.text.length)
            val blockEnd = source.charStart + span.charEndExclusive.coerceIn(0, paragraph.text.length)
            if (blockEnd <= blockStart) continue
            var minWord = Int.MAX_VALUE
            var maxWord = Int.MIN_VALUE
            for (word in source.words) {
                if (word.charEndExclusive > blockStart && word.charStart < blockEnd) {
                    if (word.wordIndex < minWord) minWord = word.wordIndex
                    if (word.wordIndex > maxWord) maxWord = word.wordIndex
                }
            }
            if (minWord <= maxWord) {
                raw.add(WordRange(minWord, maxWord + 1))
            }
        }
        return ReadingCreditTracker.mergeRanges(raw)
    }

    fun firstVisibleWord(
        slide: TextSlide,
        spans: List<ParagraphVisibleCharSpan>,
    ): Int? = visibleWordRanges(slide, spans).firstOrNull()?.startWord
}

/**
 * Tracks actually viewed portions of a scrollable passage without crediting unseen text above a
 * mid-slide anchor and without converting layout reflows (font/margin/orientation changes) into
 * new reading exposure.
 */
internal class PassageExposureTracker(
    private val totalSlideWords: Int,
) {
    private val viewedWords = mutableListOf<WordRange>()
    private val viewedPermille = mutableListOf<WordRange>()
    private var initialized = false

    var maxReportedFraction: Float = 0f
        private set

    val viewedWordRanges: List<WordRange>
        get() = viewedWords.toList()

    fun recordInitialVisible(
        visibleWords: List<WordRange>,
        visibleFractionRange: ClosedFloatingPointRange<Float>?,
        isScrollable: Boolean,
    ): Float? {
        if (initialized || !isScrollable) return null
        initialized = true
        return mergeAndComputeUpdate(visibleWords, visibleFractionRange)
    }

    fun recordReflowVisible(
        @Suppress("UNUSED_PARAMETER") visibleWords: List<WordRange>,
        @Suppress("UNUSED_PARAMETER") visibleFractionRange: ClosedFloatingPointRange<Float>?,
    ): Float? = null

    fun recordUserScrollVisible(
        visibleWords: List<WordRange>,
        visibleFractionRange: ClosedFloatingPointRange<Float>?,
    ): Float? {
        if (!initialized) {
            initialized = true
        }
        return mergeAndComputeUpdate(visibleWords, visibleFractionRange)
    }

    private fun mergeAndComputeUpdate(
        visibleWords: List<WordRange>,
        visibleFractionRange: ClosedFloatingPointRange<Float>?,
    ): Float? {
        val candidate = if (totalSlideWords > 0 && visibleWords.isNotEmpty()) {
            viewedWords.addAll(visibleWords)
            val merged = ReadingCreditTracker.mergeRanges(viewedWords)
            viewedWords.clear()
            viewedWords.addAll(merged)
            val count = viewedWords.sumOf { it.wordCount }
            (count.toFloat() / totalSlideWords.toFloat()).coerceIn(0f, 1f)
        } else if (visibleFractionRange != null) {
            val start = (visibleFractionRange.start.coerceIn(0f, 1f) * PERMILLE_SCALE).roundToInt()
            val end = (visibleFractionRange.endInclusive.coerceIn(0f, 1f) * PERMILLE_SCALE).roundToInt()
            if (end > start) {
                viewedPermille.add(WordRange(start, end))
                val merged = ReadingCreditTracker.mergeRanges(viewedPermille)
                viewedPermille.clear()
                viewedPermille.addAll(merged)
            }
            val covered = viewedPermille.sumOf { it.wordCount }
            (covered.toFloat() / PERMILLE_SCALE.toFloat()).coerceIn(0f, 1f)
        } else {
            return null
        }

        if (candidate > maxReportedFraction + EPSILON) {
            maxReportedFraction = candidate
            return candidate
        }
        return null
    }

    private companion object {
        const val PERMILLE_SCALE = 1_000
        const val EPSILON = 0.0005f
    }
}

internal data class PassageScrollGeometry(
    val fontSize: Int,
    val fontId: String,
    val lineHeightId: String,
    val marginId: String,
    val alignmentName: String,
    val viewportSize: Int,
    val maxValue: Int,
    val layoutRevision: Int,
)

internal enum class ScrollAnchorAction {
    NONE,
    INITIALIZE,
    ANCHOR_CHANGED,
    REFLOW,
    USER_SCROLL,
}

/**
 * Pure-Kotlin classifier separating initial anchor positioning, external anchor changes,
 * layout/reflow/clamping updates, programmatic scrollTo echoes, and genuine user scrolls.
 */
internal class PassageScrollAnchorState(
    initialAnchorWord: Int?,
) {
    var activeAnchorWord: Int? = initialAnchorWord
        private set

    private var initialized = false
    private var appliedStateAnchorWord: Int? = initialAnchorWord
    private var lastGeometry: PassageScrollGeometry? = null
    private var lastSettledScrollPx: Int = 0

    /** [reopened] is true when the reader asked for this passage again, so the anchor counts as new. */
    fun classify(
        geometry: PassageScrollGeometry,
        scrollValue: Int,
        stateAnchorWord: Int?,
        reopened: Boolean = false,
    ): ScrollAnchorAction {
        if (!initialized) {
            activeAnchorWord = activeAnchorWord ?: stateAnchorWord
            return ScrollAnchorAction.INITIALIZE
        }
        if (reopened || stateAnchorWord != appliedStateAnchorWord) {
            activeAnchorWord = stateAnchorWord ?: activeAnchorWord
            return ScrollAnchorAction.ANCHOR_CHANGED
        }
        if (geometry != lastGeometry) {
            return ScrollAnchorAction.REFLOW
        }
        if (scrollValue == lastSettledScrollPx) {
            return ScrollAnchorAction.NONE
        }
        return ScrollAnchorAction.USER_SCROLL
    }

    fun markSettled(
        geometry: PassageScrollGeometry,
        settledScrollPx: Int,
        appliedAnchorWord: Int?,
    ) {
        initialized = true
        lastGeometry = geometry
        lastSettledScrollPx = settledScrollPx
        appliedStateAnchorWord = appliedAnchorWord
    }

    fun markUserScrolled(scrollPx: Int, visibleFirstWord: Int?) {
        lastSettledScrollPx = scrollPx
        if (visibleFirstWord != null) {
            activeAnchorWord = visibleFirstWord
        }
    }
}

internal fun shouldShowNavigationTip(
    persistedDismissed: Boolean,
    localDismissed: Boolean,
    isPreview: Boolean,
): Boolean = !persistedDismissed && !localDismissed && !isPreview
