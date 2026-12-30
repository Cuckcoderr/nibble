package dev.readonmob.reader.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PassageExactExposureJvmTest {

    @Test
    fun readingCreditTrackerCreditsExactLateAnchorWordsWithoutPhantomPrefix() {
        var now = 1_000L
        val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })
        val slide = TextSlide(
            paragraphs = listOf(TextParagraph("Long passage body")),
            startWord = 0,
            endWordExclusive = 120,
        )

        tracker.startSlide(slide, isStructuralChapter = false)
        // Resumed near word 92: only words [88, 114) (26 words) are visible on screen.
        tracker.updateExposedWordRanges(listOf(WordRange(88, 114)))
        // Legacy fraction callback arriving alongside exact ranges must not replace exact words with a prefix.
        tracker.updateExposedFraction(26f / 120f)

        // 26 words at 240 WPM -> expected 6500ms, threshold 3575ms. Spend 4500ms and settle.
        now += 4_500L
        val settled = tracker.settle(SlideTransition.FORWARD)

        assertEquals(VisitOutcome.READ, settled.outcome)
        assertTrue(settled.qualifiedCurrentSlide)
        assertEquals(listOf(WordRange(88, 114)), settled.creditedRanges)
    }

    @Test
    fun readingCreditTrackerMergesDisjointExposedRangesAndSubtractsAlreadyCredited() {
        var now = 1_000L
        val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })
        val slide = TextSlide(
            paragraphs = listOf(TextParagraph("Long passage body")),
            startWord = 0,
            endWordExclusive = 120,
        )

        tracker.startSlide(
            slide = slide,
            isStructuralChapter = false,
            alreadyCredited = listOf(WordRange(88, 100)),
        )
        // Expose [88, 114) and a disjoint block [10, 26) -> uncredited = [10, 26) (16w) + [100, 114) (14w) = 30w.
        tracker.updateExposedWordRanges(listOf(WordRange(88, 114)))
        tracker.updateExposedWordRanges(listOf(WordRange(10, 26)))

        // 30 uncredited words at 240 WPM -> expected 7500ms, threshold 4125ms. Spend 4500ms.
        now += 4_500L
        val settled = tracker.settle(SlideTransition.FORWARD)

        assertEquals(VisitOutcome.READ, settled.outcome)
        assertEquals(listOf(WordRange(10, 26), WordRange(100, 114)), settled.creditedRanges)
    }

    @Test
    fun readingCreditTrackerPreservesExactRangesThroughGraceResizeAndRevisit() {
        var now = 1_000L
        val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })
        val longSlide = TextSlide(listOf(TextParagraph("Long")), startWord = 0, endWordExclusive = 120)
        val nextSlide = TextSlide(listOf(TextParagraph("Next")), startWord = 120, endWordExclusive = 170)

        // Uncertain visit on exact [90, 110) (20w -> expected 5000ms, threshold 2750ms, 70% grace = 1925ms).
        tracker.startSlide(longSlide, isStructuralChapter = false)
        tracker.updateExposedWordRanges(listOf(WordRange(90, 110)))
        now += 2_200L
        val uncertain = tracker.settle(SlideTransition.FORWARD)
        assertEquals(VisitOutcome.UNCERTAIN, uncertain.outcome)
        assertTrue(uncertain.creditedRanges.isEmpty())

        // Qualifying forward slide confirms the grace visit with ONLY [90, 110), never [0, 20).
        tracker.startSlide(nextSlide, isStructuralChapter = false)
        now += 10_000L
        val confirmed = tracker.settle(SlideTransition.FORWARD)
        assertEquals(VisitOutcome.READ, confirmed.outcome)
        assertEquals(listOf(WordRange(120, 170), WordRange(90, 110)), confirmed.creditedRanges)

        // Revisit when exposed words are already 100% credited still evaluates those exact words cleanly.
        tracker.startSlide(
            slide = longSlide,
            isStructuralChapter = false,
            alreadyCredited = listOf(WordRange(90, 110)),
        )
        tracker.updateExposedWordRanges(listOf(WordRange(90, 110)))
        now += 4_000L
        val resizeSettled = tracker.prepareForResize()
        assertEquals(VisitOutcome.READ, resizeSettled.settled?.outcome)
        assertEquals(listOf(WordRange(90, 110)), resizeSettled.settled?.creditedRanges)
    }

    @Test
    fun timerCoordinatorCarriesExactWordRangesAcrossPendingSettlementAndFontReflowAddsNoCredit() {
        var now = 5_000L
        val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })
        val coordinator = ReaderPassageTimerCoordinator(tracker, requireHost = true)
        val hostToken = coordinator.attachHost()
        coordinator.setUiVisible(hostToken, visible = true)

        val slide = TextSlide(listOf(TextParagraph("Long anchored slide")), startWord = 0, endWordExclusive = 120)
        val passageId = coordinator.beginPassage(slide, isStructuralChapter = false, alreadyCredited = emptyList())

        // Initial layout reports exact visible words [88, 112) while passage is still settling.
        val exposureTracker = PassageExposureTracker(totalSlideWords = 120)
        val initialFrac = exposureTracker.recordInitialVisible(
            visibleWords = listOf(WordRange(88, 112)),
            visibleFractionRange = 0.73f..0.93f,
            isScrollable = true,
        )
        assertTrue(initialFrac != null)
        coordinator.updateExposedWordRanges(passageId, exposureTracker.viewedWordRanges)
        // Stale passage id must be ignored.
        coordinator.updateExposedWordRanges(passageId + 99L, listOf(WordRange(0, 120)))

        // Font change reflow exposes more text visually, but MUST NOT report new exposure or credit.
        assertNull(
            exposureTracker.recordReflowVisible(
                visibleWords = listOf(WordRange(0, 120)),
                visibleFractionRange = 0f..1f,
            ),
        )
        assertEquals(listOf(WordRange(88, 112)), exposureTracker.viewedWordRanges)

        // Settle passage -> timer starts with exact [88, 112) preserved from pending state.
        coordinator.onPassageSettled(hostToken, passageId)
        now += 5_000L
        val settled = tracker.settle(SlideTransition.FORWARD)

        assertEquals(VisitOutcome.READ, settled.outcome)
        assertEquals(listOf(WordRange(88, 112)), settled.creditedRanges)
    }

    @Test
    fun scrollAnchorActionClassifierIgnoresProgrammaticEchoAndClampingButAllowsUserScrollAfterReflow() {
        val state = PassageScrollAnchorState(initialAnchorWord = 92)
        val g32 = PassageScrollGeometry(
            fontSize = 32,
            fontId = "system_serif",
            lineHeightId = "standard",
            marginId = "standard",
            alignmentName = "LEFT",
            viewportSize = 400,
            maxValue = 1200,
            layoutRevision = 1,
        )

        // 1. Initial layout aligns to anchor.
        assertEquals(
            ScrollAnchorAction.INITIALIZE,
            state.classify(g32, scrollValue = 0, stateAnchorWord = 92),
        )
        state.markSettled(g32, settledScrollPx = 900, appliedAnchorWord = 92)

        // 2. Echo snapshot after programmatic scrollTo(900) is ignored.
        assertEquals(
            ScrollAnchorAction.NONE,
            state.classify(g32, scrollValue = 900, stateAnchorWord = 92),
        )

        // 3. Font change reflow (32sp -> 18sp) with clamped scrollValue (900 -> 200) is REFLOW, never USER_SCROLL.
        val g18 = g32.copy(fontSize = 18, maxValue = 200, layoutRevision = 2)
        assertEquals(
            ScrollAnchorAction.REFLOW,
            state.classify(g18, scrollValue = 200, stateAnchorWord = 92),
        )
        state.markSettled(g18, settledScrollPx = 180, appliedAnchorWord = 92)

        // 4. Echo snapshot after reflow scrollTo(180) is ignored.
        assertEquals(
            ScrollAnchorAction.NONE,
            state.classify(g18, scrollValue = 180, stateAnchorWord = 92),
        )

        // 5. Real user scroll after reflow (180 -> 40) with unchanged geometry IS classified as USER_SCROLL.
        assertEquals(
            ScrollAnchorAction.USER_SCROLL,
            state.classify(g18, scrollValue = 40, stateAnchorWord = 92),
        )
        state.markUserScrolled(scrollPx = 40, visibleFirstWord = 35)
        assertEquals(35, state.activeAnchorWord)

        // 6. Another reflow after manual scroll preserves the manually scrolled word (35), not old 92.
        val g24 = g18.copy(fontSize = 24, maxValue = 700, layoutRevision = 3)
        assertEquals(
            ScrollAnchorAction.REFLOW,
            state.classify(g24, scrollValue = 40, stateAnchorWord = 92),
        )
        assertEquals(35, state.activeAnchorWord)
    }

    @Test
    fun tappingTheCurrentChapterGoesBackToItsStart() {
        val state = PassageScrollAnchorState(initialAnchorWord = 92)
        val geometry = PassageScrollGeometry(
            fontSize = 32,
            fontId = "system_serif",
            lineHeightId = "standard",
            marginId = "standard",
            alignmentName = "LEFT",
            viewportSize = 400,
            maxValue = 1200,
            layoutRevision = 1,
        )
        assertEquals(ScrollAnchorAction.INITIALIZE, state.classify(geometry, scrollValue = 0, stateAnchorWord = 92))
        state.markSettled(geometry, settledScrollPx = 400, appliedAnchorWord = 92)
        assertEquals(ScrollAnchorAction.USER_SCROLL, state.classify(geometry, scrollValue = 900, stateAnchorWord = 92))
        state.markUserScrolled(scrollPx = 900, visibleFirstWord = 110)

        assertEquals(ScrollAnchorAction.NONE, state.classify(geometry, scrollValue = 900, stateAnchorWord = 92, reopened = false))
        assertEquals(110, state.activeAnchorWord)
        assertEquals(ScrollAnchorAction.ANCHOR_CHANGED, state.classify(geometry, scrollValue = 900, stateAnchorWord = 92, reopened = true))
        assertEquals(92, state.activeAnchorWord)
    }
}
