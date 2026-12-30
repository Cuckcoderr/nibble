package dev.readonmob.reader.text

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.ReaderMotion
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.toTextSourceRange
import dev.readonmob.reader.rememberReducedMotion
import kotlinx.coroutines.flow.map

internal data class ParagraphHighlightSlice(
    val highlight: HighlightEntity,
    val marker: HighlightMarker,
    val range: TextCharRange,
)

internal data class PassageHighlightItem(
    val highlight: HighlightEntity,
    val marker: HighlightMarker,
    val excerpt: String,
)

internal object ReaderHighlightGeometry {
    fun slicesForParagraph(
        paragraph: TextParagraph,
        highlights: List<HighlightEntity>,
    ): List<ParagraphHighlightSlice> {
        if (highlights.isEmpty() || paragraph.source == null) return emptyList()
        return highlights.mapNotNull { highlight ->
            val marker = HighlightMarker.fromId(highlight.markerId) ?: return@mapNotNull null
            val sourceRange = runCatching { highlight.toTextSourceRange() }.getOrNull() ?: return@mapNotNull null
            val slice = TextSourceMapper.intersect(sourceRange, paragraph) ?: return@mapNotNull null
            ParagraphHighlightSlice(highlight, marker, slice)
        }
    }

    fun highlightsForPassage(
        slide: TextSlide,
        highlights: List<HighlightEntity>,
    ): List<PassageHighlightItem> {
        if (highlights.isEmpty() || slide.paragraphs.isEmpty()) return emptyList()
        return highlights
            .sortedWith(
                compareBy<HighlightEntity>(
                    { it.startChapterIndex },
                    { it.startBlockIndex },
                    { it.startCharOffset },
                    { it.id },
                ),
            )
            .mapNotNull { highlight ->
                val marker = HighlightMarker.fromId(highlight.markerId) ?: return@mapNotNull null
                val sourceRange = runCatching { highlight.toTextSourceRange() }.getOrNull() ?: return@mapNotNull null
                val excerpt = TextSourceMapper.extractExcerpt(sourceRange, slide.paragraphs) ?: return@mapNotNull null
                PassageHighlightItem(highlight, marker, excerpt)
            }
    }

    fun lineGlyphRects(layout: TextLayoutResult, range: TextCharRange): List<Rect> {
        val textLength = layout.layoutInput.text.length
        if (textLength <= 0 || layout.lineCount <= 0) return emptyList()
        val clampedStart = range.start.coerceIn(0, textLength - 1)
        val clampedEndInclusive = (range.endExclusive - 1).coerceIn(clampedStart, textLength - 1)
        val startLine = layout.getLineForOffset(clampedStart)
        val endLine = layout.getLineForOffset(clampedEndInclusive)
        if (startLine > endLine) return emptyList()

        return buildList(endLine - startLine + 1) {
            for (line in startLine..endLine) {
                val segStart = if (line == startLine) clampedStart else layout.getLineStart(line)
                val lineEndExclusive = layout.getLineEnd(line, visibleEnd = true)
                val segEndExclusive = if (line == endLine) clampedEndInclusive + 1 else lineEndExclusive
                if (segEndExclusive <= segStart) continue
                val firstIdx = segStart.coerceIn(0, textLength - 1)
                val lastIdx = (segEndExclusive - 1).coerceIn(firstIdx, textLength - 1)
                val firstBox = layout.getBoundingBox(firstIdx)
                val lastBox = layout.getBoundingBox(lastIdx)
                val left = minOf(firstBox.left, lastBox.left)
                val right = maxOf(firstBox.right, lastBox.right)
                if (right <= left) continue
                add(
                    Rect(
                        left = left,
                        top = layout.getLineTop(line),
                        right = right,
                        bottom = layout.getLineBottom(line),
                    ),
                )
            }
        }
    }

    fun findTappedHighlightId(
        tapInRoot: Offset,
        paragraphs: List<TextParagraph>,
        highlights: List<HighlightEntity>,
        layouts: Map<Int, TextLayoutResult>,
        coords: Map<Int, LayoutCoordinates>,
    ): String? {
        if (highlights.isEmpty() || paragraphs.isEmpty()) return null
        for (index in paragraphs.indices) {
            val layout = layouts[index] ?: continue
            val nodeCoords = coords[index]?.takeIf { it.isAttached } ?: continue
            val localTap = tapInRoot - nodeCoords.positionInRoot()
            if (localTap.x < 0f || localTap.y < 0f || localTap.x > layout.size.width || localTap.y > layout.size.height) {
                continue
            }
            val slices = slicesForParagraph(paragraphs[index], highlights)
            for (slice in slices) {
                val rects = lineGlyphRects(layout, slice.range)
                if (rects.any { rect -> rect.contains(localTap) }) {
                    return slice.highlight.id
                }
            }
        }
        return null
    }

    fun computeSelectionBoundsInRoot(
        paragraphs: List<TextParagraph>,
        selection: ExactTextSelection,
        layouts: Map<Int, TextLayoutResult>,
        coords: Map<Int, LayoutCoordinates>,
    ): Rect? {
        var left = Float.POSITIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        var found = false

        for (index in paragraphs.indices) {
            val slice = TextSourceMapper.intersect(selection.range, paragraphs[index]) ?: continue
            val layout = layouts[index] ?: continue
            val nodeCoords = coords[index]?.takeIf { it.isAttached } ?: continue
            val origin = nodeCoords.positionInRoot()
            for (rect in lineGlyphRects(layout, slice)) {
                left = minOf(left, origin.x + rect.left)
                top = minOf(top, origin.y + rect.top)
                right = maxOf(right, origin.x + rect.right)
                bottom = maxOf(bottom, origin.y + rect.bottom)
                found = true
            }
        }
        return if (found && right > left && bottom > top) Rect(left, top, right, bottom) else null
    }
}

@Composable
internal fun rememberHighlightInkProgress(inkAnimationToken: Long): () -> Float {
    val reducedMotion = rememberReducedMotion()
    val motionScaleOverride = LocalReaderMotionScale.current
    val inkProgress = remember { Animatable(1f) }
    LaunchedEffect(inkAnimationToken) {
        if (inkAnimationToken <= 0L) return@LaunchedEffect
        if (reducedMotion) {
            inkProgress.snapTo(1f)
        } else {
            inkProgress.snapTo(0f)
            inkProgress.animateTo(
                targetValue = 1f,
                animationSpec = ReaderMotion.tweenSpec(
                    baseMs = ReaderTokens.Highlights.inkFillDurationMs,
                    easing = ReaderMotion.enterEasing,
                    reducedMotion = false,
                    durationScaleOverride = motionScaleOverride,
                ),
            )
        }
    }
    return { inkProgress.value }
}

/** The colors and letter positions of the marks on a paragraph. */
internal fun List<ParagraphHighlightSlice>.toMarks(darkTheme: Boolean): List<MarkedWords> = map { slice ->
    val visual = ReaderHighlightPalette.visualFor(slice.marker, darkTheme)
    MarkedWords(slice.range.start, slice.range.endExclusive, visual.fill, visual.underline)
}
