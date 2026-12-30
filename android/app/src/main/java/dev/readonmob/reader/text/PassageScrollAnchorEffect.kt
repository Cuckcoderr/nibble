package dev.readonmob.reader.text

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.flow.distinctUntilChanged

private data class ScrollAnchorSnapshot(
    val geometry: PassageScrollGeometry,
    val scrollValue: Int,
    val stateAnchorWord: Int?,
    val passageId: Long,
)

private class AnchorLayoutRefs {
    var contentRootCoords: LayoutCoordinates? = null
    val paragraphCoords = HashMap<Int, LayoutCoordinates>()
    val paragraphTops = HashMap<Int, Float>()
    val paragraphLayouts = HashMap<Int, TextLayoutResult>()

    fun updateContentRoot(coords: LayoutCoordinates): Boolean {
        contentRootCoords = coords
        return refreshAllParagraphTops()
    }

    fun updateParagraphCoords(index: Int, coords: LayoutCoordinates): Boolean {
        paragraphCoords[index] = coords
        return refreshParagraphTop(index)
    }

    fun updateParagraphLayout(index: Int, layout: TextLayoutResult): Boolean {
        if (paragraphLayouts[index] == layout) return false
        paragraphLayouts[index] = layout
        return true
    }

    fun isReady(paragraphCount: Int): Boolean {
        if (paragraphCount <= 0) return false
        if (contentRootCoords?.isAttached != true) return false
        for (i in 0 until paragraphCount) {
            if (i !in paragraphLayouts || i !in paragraphTops) return false
        }
        return true
    }

    fun paragraphTopPx(index: Int): Float = paragraphTops[index] ?: 0f

    private fun refreshAllParagraphTops(): Boolean {
        var changed = false
        for (index in paragraphCoords.keys) {
            if (refreshParagraphTop(index)) changed = true
        }
        return changed
    }

    private fun refreshParagraphTop(index: Int): Boolean {
        val root = contentRootCoords?.takeIf { it.isAttached } ?: return false
        val child = paragraphCoords[index]?.takeIf { it.isAttached } ?: return false
        val topPx = root.localPositionOf(child, Offset.Zero).y
        val previous = paragraphTops[index]
        if (previous != null && abs(previous - topPx) < 0.5f) return false
        paragraphTops[index] = topPx
        return true
    }
}

internal class PassageScrollAnchorCallbacks(
    val onContentRootPositioned: (LayoutCoordinates) -> Unit,
    val onParagraphLayout: (Int, TextLayoutResult) -> Unit,
    val onParagraphPositioned: (Int, LayoutCoordinates) -> Unit,
)

@Composable
internal fun rememberPassageScrollAnchor(
    state: TextReaderState.Ready,
    scrollState: ScrollState,
    onScrollExposure: (Float) -> Unit,
    onExposedWordRanges: (List<WordRange>) -> Unit = {},
): PassageScrollAnchorCallbacks {
    val latestState = rememberUpdatedState(state)
    val latestOnScrollExposure = rememberUpdatedState(onScrollExposure)
    val latestOnExposedWordRanges = rememberUpdatedState(onExposedWordRanges)
    val density = LocalDensity.current
    val contextPaddingPx = remember(density) { with(density) { 24.dp.roundToPx() } }

    val totalSlideWords = remember(state.current) {
        val start = state.current.startWord
        val end = state.current.endWordExclusive
        if (start != null && end != null) (end - start).coerceAtLeast(0) else 0
    }
    val exposureTracker = remember(state.current) { PassageExposureTracker(totalSlideWords) }
    val layoutRefs = remember(state.current) { AnchorLayoutRefs() }
    val layoutRevision = remember(state.current) { mutableIntStateOf(0) }

    LaunchedEffect(state.current, scrollState, contextPaddingPx) {
        val slide = state.current
        if (slide.paragraphs.isEmpty()) return@LaunchedEffect
        val anchorState = PassageScrollAnchorState(
            initialAnchorWord = latestState.value.run { timerHost?.placeInView(passageId) ?: anchorWord } ?: slide.startWord,
        )

        fun visibleSpans(scrollY: Int, viewportHeight: Int): List<ParagraphVisibleCharSpan> {
            if (viewportHeight <= 0) return emptyList()
            val viewportBottom = scrollY + viewportHeight
            return buildList {
                for (index in slide.paragraphs.indices) {
                    val layout = layoutRefs.paragraphLayouts[index] ?: continue
                    if (layout.lineCount <= 0) continue
                    val topPx = layoutRefs.paragraphTopPx(index)
                    val bottomPx = topPx + layout.size.height
                    if (bottomPx <= scrollY || topPx >= viewportBottom) continue
                    val relTop = (scrollY - topPx).coerceAtLeast(0f)
                    val relBottom = (viewportBottom - topPx).coerceAtMost(layout.size.height.toFloat())
                    val firstCandidate = layout.getLineForVerticalPosition(relTop)
                    val lastCandidate = layout.getLineForVerticalPosition((relBottom - 1f).coerceAtLeast(0f))
                    val startLine = if (layout.getLineBottom(firstCandidate) <= relTop && firstCandidate + 1 < layout.lineCount) {
                        firstCandidate + 1
                    } else {
                        firstCandidate
                    }
                    val endLine = if (layout.getLineTop(lastCandidate) >= relBottom && lastCandidate > 0) {
                        lastCandidate - 1
                    } else {
                        lastCandidate
                    }
                    if (startLine <= endLine) {
                        val charStart = layout.getLineStart(startLine)
                        val charEnd = layout.getLineEnd(endLine, visibleEnd = true)
                        if (charEnd > charStart) {
                            add(ParagraphVisibleCharSpan(index, charStart, charEnd))
                        }
                    }
                }
            }
        }

        fun visibleFractionRange(scrollY: Int, viewportHeight: Int, maxScroll: Int): ClosedFloatingPointRange<Float>? {
            if (viewportHeight <= 0) return null
            val total = (viewportHeight + maxScroll).toFloat()
            if (total <= 0f) return null
            val start = (scrollY / total).coerceIn(0f, 1f)
            val end = ((scrollY + viewportHeight) / total).coerceIn(start, 1f)
            return start..end
        }

        fun targetScrollForAnchor(anchorWord: Int?, viewportHeight: Int, maxScroll: Int, currentScroll: Int): Int {
            if (maxScroll <= 0 || viewportHeight <= 0) return 0
            val location = PassageAnchorResolver.locateAnchor(slide, anchorWord) ?: return 0
            val layout = layoutRefs.paragraphLayouts[location.paragraphIndex] ?: return 0
            if (layout.lineCount <= 0) return 0
            val maxChar = (layout.layoutInput.text.length - 1).coerceAtLeast(0)
            val line = layout.getLineForOffset(location.localCharOffset.coerceIn(0, maxChar))
            val topPx = layoutRefs.paragraphTopPx(location.paragraphIndex)
            return PassageAnchorResolver.computeTargetScrollPx(
                lineTopPx = topPx + layout.getLineTop(line),
                lineBottomPx = topPx + layout.getLineBottom(line),
                viewportHeightPx = viewportHeight,
                maxScrollPx = maxScroll,
                currentScrollPx = currentScroll,
                contextPaddingPx = contextPaddingPx,
                forceAlignTop = true,
            )
        }

        fun keepPlace(word: Int?) {
            val ready = latestState.value
            if (word != null) ready.timerHost?.placeInView(ready.passageId, word)
        }

        fun publishExposure(fraction: Float) {
            val ranges = exposureTracker.viewedWordRanges
            if (ranges.isNotEmpty()) {
                val ready = latestState.value
                ready.timerHost?.updateExposedWordRanges(ready.passageId, ranges)
                latestOnExposedWordRanges.value(ranges)
            }
            latestOnScrollExposure.value(fraction)
        }

        // The same text can get a new passage id, and a new visit counts every word as seen until it hears otherwise.
        var reportedPassage = latestState.value.passageId

        snapshotFlow {
            val s = latestState.value
            ScrollAnchorSnapshot(
                geometry = PassageScrollGeometry(
                    fontSize = s.settings.fontSize,
                    fontId = s.settings.font.id,
                    lineHeightId = s.settings.lineHeight.id,
                    marginId = s.settings.margin.id,
                    alignmentName = s.settings.alignment.name,
                    viewportSize = scrollState.viewportSize,
                    maxValue = scrollState.maxValue,
                    layoutRevision = layoutRevision.intValue,
                ),
                scrollValue = scrollState.value,
                stateAnchorWord = s.anchorWord ?: slide.startWord,
                passageId = s.passageId,
            )
        }
            .distinctUntilChanged()
            .collect { snap ->
                val viewportSize = snap.geometry.viewportSize
                val maxScroll = snap.geometry.maxValue
                if (viewportSize <= 0 || !layoutRefs.isReady(slide.paragraphs.size)) return@collect

                // A new passage id without a word to keep in view asks for this place again, as a tap in Chapters does.
                val reopened = snap.passageId != reportedPassage && latestState.value.timerHost?.placeInView(snap.passageId) == null

                when (anchorState.classify(snap.geometry, snap.scrollValue, snap.stateAnchorWord, reopened)) {
                    ScrollAnchorAction.NONE -> Unit
                    ScrollAnchorAction.INITIALIZE -> {
                        val target = targetScrollForAnchor(anchorState.activeAnchorWord, viewportSize, maxScroll, snap.scrollValue)
                        if (target != scrollState.value) {
                            scrollState.scrollTo(target)
                        }
                        val settledScroll = scrollState.value
                        if (settledScroll > 0) keepPlace(anchorState.activeAnchorWord)
                        anchorState.markSettled(snap.geometry, settledScroll, snap.stateAnchorWord)
                        val start = slide.startWord
                        val end = slide.endWordExclusive
                        if (maxScroll <= 0 && start != null && end != null && end > start) {
                            // All of it was seen. The timer must hear that, or a later, smaller page replaces it.
                            exposureTracker.recordUserScrollVisible(listOf(WordRange(start, end)), 0f..1f)?.let(::publishExposure)
                        } else {
                            val spans = visibleSpans(settledScroll, viewportSize)
                            val visibleWords = PassageAnchorResolver.visibleWordRanges(slide, spans)
                            val fracRange = visibleFractionRange(settledScroll, viewportSize, maxScroll)
                            exposureTracker.recordInitialVisible(
                                visibleWords = visibleWords,
                                visibleFractionRange = fracRange,
                                isScrollable = maxScroll > 0,
                            )?.let(::publishExposure)
                        }
                    }
                    ScrollAnchorAction.ANCHOR_CHANGED,
                    ScrollAnchorAction.REFLOW,
                    -> {
                        val target = targetScrollForAnchor(anchorState.activeAnchorWord, viewportSize, maxScroll, snap.scrollValue)
                        if (target != scrollState.value) {
                            scrollState.scrollTo(target)
                        }
                        val settledScroll = scrollState.value
                        anchorState.markSettled(snap.geometry, settledScroll, snap.stateAnchorWord)
                        val spans = visibleSpans(settledScroll, viewportSize)
                        val visibleWords = PassageAnchorResolver.visibleWordRanges(slide, spans)
                        val fracRange = visibleFractionRange(settledScroll, viewportSize, maxScroll)
                        exposureTracker.recordReflowVisible(visibleWords, fracRange)
                        // Also at the top, or leaving the app would keep the place from before the tap.
                        if (reopened) keepPlace(anchorState.activeAnchorWord)
                    }
                    ScrollAnchorAction.USER_SCROLL -> {
                        if (maxScroll <= 0) {
                            anchorState.markUserScrolled(snap.scrollValue, visibleFirstWord = null)
                            return@collect
                        }
                        val spans = visibleSpans(snap.scrollValue, viewportSize)
                        val visibleWords = PassageAnchorResolver.visibleWordRanges(slide, spans)
                        val firstVisible = PassageAnchorResolver.firstVisibleWord(slide, spans)
                        anchorState.markUserScrolled(snap.scrollValue, firstVisible)
                        keepPlace(firstVisible)
                        val fracRange = visibleFractionRange(snap.scrollValue, viewportSize, maxScroll)
                        exposureTracker.recordUserScrollVisible(
                            visibleWords = visibleWords,
                            visibleFractionRange = fracRange,
                        )?.let(::publishExposure)
                    }
                }
                if (snap.passageId != reportedPassage) {
                    reportedPassage = snap.passageId
                    if (maxScroll > 0) {
                        val spans = visibleSpans(scrollState.value, viewportSize)
                        exposureTracker.recordUserScrollVisible(
                            visibleWords = PassageAnchorResolver.visibleWordRanges(slide, spans),
                            visibleFractionRange = visibleFractionRange(scrollState.value, viewportSize, maxScroll),
                        )
                    }
                    // A passage that was seen whole says so again. One that only fits now keeps full credit by saying nothing.
                    if (maxScroll > 0 || exposureTracker.maxReportedFraction >= 1f) {
                        publishExposure(exposureTracker.maxReportedFraction)
                    }
                }
            }
    }

    return remember(layoutRefs, layoutRevision) {
        PassageScrollAnchorCallbacks(
            onContentRootPositioned = { coords ->
                if (layoutRefs.updateContentRoot(coords)) {
                    layoutRevision.intValue++
                }
            },
            onParagraphLayout = { index, layout ->
                if (layoutRefs.updateParagraphLayout(index, layout)) {
                    layoutRevision.intValue++
                }
            },
            onParagraphPositioned = { index, coords ->
                if (layoutRefs.updateParagraphCoords(index, coords)) {
                    layoutRevision.intValue++
                }
            },
        )
    }
}
