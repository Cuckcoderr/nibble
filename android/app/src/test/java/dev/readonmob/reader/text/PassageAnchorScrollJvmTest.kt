package dev.readonmob.reader.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PassageAnchorScrollJvmTest {

    @Test
    fun locatesExactSourceWordAcrossMultipleParagraphs() {
        val slide = provenanceSlide(
            listOf(
                0 to "First paragraph holds five words.",
                5 to "Second paragraph has target lantern glow.",
            ),
        )

        // Anchor at slide start resolves to paragraph 0, char 0.
        assertEquals(
            AnchoredParagraphLocation(paragraphIndex = 0, localCharOffset = 0),
            PassageAnchorResolver.locateAnchor(slide, anchorWord = 0),
        )
        // Anchor before slide start clamps to paragraph 0, char 0.
        assertEquals(
            AnchoredParagraphLocation(paragraphIndex = 0, localCharOffset = 0),
            PassageAnchorResolver.locateAnchor(slide, anchorWord = -5),
        )
        // Word 8 is "target" in paragraph 1 ("Second"=5, "paragraph"=6, "has"=7, "target"=8).
        val targetOffset = slide.paragraphs[1].text.indexOf("target")
        assertEquals(
            AnchoredParagraphLocation(paragraphIndex = 1, localCharOffset = targetOffset),
            PassageAnchorResolver.locateAnchor(slide, anchorWord = 8),
        )
        // Anchor past slide end clamps to the final word in the slide.
        val glowOffset = slide.paragraphs[1].text.indexOf("glow")
        assertEquals(
            AnchoredParagraphLocation(paragraphIndex = 1, localCharOffset = glowOffset),
            PassageAnchorResolver.locateAnchor(slide, anchorWord = 999),
        )
        assertNull(PassageAnchorResolver.locateAnchor(TextSlide.BLANK, anchorWord = 0))
    }

    @Test
    fun locatesFallbackWordOffsetWhenSourceProvenanceIsAbsent() {
        val text = "alpha beta gamma delta epsilon zeta"
        val slide = TextSlide(
            paragraphs = listOf(TextParagraph(text)),
            startWord = 10,
            endWordExclusive = 16,
        )
        assertEquals(
            AnchoredParagraphLocation(paragraphIndex = 0, localCharOffset = text.indexOf("delta")),
            PassageAnchorResolver.locateAnchor(slide, anchorWord = 13),
        )
    }

    @Test
    fun computesTargetScrollToBringAnchoredLineIntoView() {
        assertEquals(
            0,
            PassageAnchorResolver.computeTargetScrollPx(
                lineTopPx = 600f,
                lineBottomPx = 640f,
                viewportHeightPx = 500,
                maxScrollPx = 0,
                currentScrollPx = 0,
                contextPaddingPx = 48,
                forceAlignTop = true,
            ),
        )
        // Near-top anchor stays at 0 so the top cue remains visible.
        assertEquals(
            0,
            PassageAnchorResolver.computeTargetScrollPx(
                lineTopPx = 30f,
                lineBottomPx = 70f,
                viewportHeightPx = 500,
                maxScrollPx = 1200,
                currentScrollPx = 0,
                contextPaddingPx = 48,
                forceAlignTop = true,
            ),
        )
        // Mid-passage anchor scrolls line cleanly into view with top breathing room.
        assertEquals(
            852,
            PassageAnchorResolver.computeTargetScrollPx(
                lineTopPx = 900f,
                lineBottomPx = 948f,
                viewportHeightPx = 500,
                maxScrollPx = 1200,
                currentScrollPx = 0,
                contextPaddingPx = 48,
                forceAlignTop = true,
            ),
        )
        // Near-end anchor clamps to maxScrollPx.
        assertEquals(
            1200,
            PassageAnchorResolver.computeTargetScrollPx(
                lineTopPx = 1600f,
                lineBottomPx = 1648f,
                viewportHeightPx = 500,
                maxScrollPx = 1200,
                currentScrollPx = 0,
                contextPaddingPx = 48,
                forceAlignTop = true,
            ),
        )
        // When forceAlignTop is false and line is already visible, preserve current scroll.
        assertEquals(
            400,
            PassageAnchorResolver.computeTargetScrollPx(
                lineTopPx = 520f,
                lineBottomPx = 568f,
                viewportHeightPx = 500,
                maxScrollPx = 1200,
                currentScrollPx = 400,
                contextPaddingPx = 48,
                forceAlignTop = false,
            ),
        )
    }

    @Test
    fun extractsVisibleWordRangesAndFirstVisibleWordFromVisibleCharSpans() {
        val slide = provenanceSlide(
            listOf(
                100 to "One two three four five.",
                105 to "Six seven eight nine ten.",
            ),
        )
        val p0 = slide.paragraphs[0].text
        val p1 = slide.paragraphs[1].text
        val spans = listOf(
            ParagraphVisibleCharSpan(
                paragraphIndex = 0,
                charStart = p0.indexOf("four"),
                charEndExclusive = p0.length,
            ),
            ParagraphVisibleCharSpan(
                paragraphIndex = 1,
                charStart = 0,
                charEndExclusive = p1.indexOf("eight"),
            ),
        )

        val visible = PassageAnchorResolver.visibleWordRanges(slide, spans)
        // Words: four(103), five(104), Six(105), seven(106) -> merged [103, 107).
        assertEquals(listOf(WordRange(103, 107)), visible)
        assertEquals(103, PassageAnchorResolver.firstVisibleWord(slide, spans))
    }

    @Test
    fun exposureTrackerNeverCreditsUnseenWordsAboveMidSlideAnchor() {
        val tracker = PassageExposureTracker(totalSlideWords = 200)

        // Resuming mid-slide at word 80 shows only words [80, 110) = 30/200 = 0.15f (not 110/200).
        val initial = tracker.recordInitialVisible(
            visibleWords = listOf(WordRange(80, 110)),
            visibleFractionRange = 0.40f..0.55f,
            isScrollable = true,
        )
        assertEquals(0.15f, requireNotNull(initial), 0.0001f)

        // Scrolling down to [105, 145) adds only [110, 145) -> 65/200 = 0.325f; [0, 80) stays uncredited.
        val scrolledDown = tracker.recordUserScrollVisible(
            visibleWords = listOf(WordRange(105, 145)),
            visibleFractionRange = 0.525f..0.725f,
        )
        assertEquals(0.325f, requireNotNull(scrolledDown), 0.0001f)

        // Re-visiting already-viewed range produces no new exposure.
        assertNull(
            tracker.recordUserScrollVisible(
                visibleWords = listOf(WordRange(90, 120)),
                visibleFractionRange = 0.45f..0.60f,
            ),
        )

        // Scrolling up into previously unseen [40, 80) adds those 40 words -> 105/200 = 0.525f.
        val scrolledUp = tracker.recordUserScrollVisible(
            visibleWords = listOf(WordRange(40, 80)),
            visibleFractionRange = 0.20f..0.40f,
        )
        assertEquals(0.525f, requireNotNull(scrolledUp), 0.0001f)
    }

    @Test
    fun exposureTrackerNeverConvertsReflowIntoNewExposure() {
        val tracker = PassageExposureTracker(totalSlideWords = 100)

        val initial = tracker.recordInitialVisible(
            visibleWords = listOf(WordRange(0, 35)),
            visibleFractionRange = 0f..0.35f,
            isScrollable = true,
        )
        assertEquals(0.35f, requireNotNull(initial), 0.0001f)

        // Font shrink / margin widening / rotation makes words [0, 90) appear on screen via reflow.
        // Reflow MUST NOT convert into new reading exposure.
        assertNull(
            tracker.recordReflowVisible(
                visibleWords = listOf(WordRange(0, 90)),
                visibleFractionRange = 0f..0.90f,
            ),
        )
        assertEquals(0.35f, tracker.maxReportedFraction, 0.0001f)

        // Subsequent user scroll past [0, 35) to [35, 60) counts only genuine user scroll exposure.
        val afterUserScroll = tracker.recordUserScrollVisible(
            visibleWords = listOf(WordRange(35, 60)),
            visibleFractionRange = 0.35f..0.60f,
        )
        assertEquals(0.60f, requireNotNull(afterUserScroll), 0.0001f)
    }

    @Test
    fun exposureTrackerFallbackUsesDisjointViewportSpansWithoutCreditingAboveAnchorOrReflow() {
        val tracker = PassageExposureTracker(totalSlideWords = 0)

        // Anchored at 60%..80% -> only 20% viewed, NOT 80%.
        val initial = tracker.recordInitialVisible(
            visibleWords = emptyList(),
            visibleFractionRange = 0.60f..0.80f,
            isScrollable = true,
        )
        assertEquals(0.20f, requireNotNull(initial), 0.005f)

        // Reflow showing 0%..100% must not increase exposure.
        assertNull(
            tracker.recordReflowVisible(
                visibleWords = emptyList(),
                visibleFractionRange = 0f..1f,
            ),
        )
        assertEquals(0.20f, tracker.maxReportedFraction, 0.005f)

        // User scrolls to 75%..100% -> union [60%..100%] = 40%.
        val afterScroll = tracker.recordUserScrollVisible(
            visibleWords = emptyList(),
            visibleFractionRange = 0.75f..1.0f,
        )
        assertEquals(0.40f, requireNotNull(afterScroll), 0.005f)
    }

    @Test
    fun navigationTipVisibilityRules() {
        assertTrue(shouldShowNavigationTip(persistedDismissed = false, localDismissed = false, isPreview = false))
        assertFalse(shouldShowNavigationTip(persistedDismissed = true, localDismissed = false, isPreview = false))
        assertFalse(shouldShowNavigationTip(persistedDismissed = false, localDismissed = true, isPreview = false))
        assertFalse(shouldShowNavigationTip(persistedDismissed = false, localDismissed = false, isPreview = true))
    }

    private fun provenanceSlide(entries: List<Pair<Int, String>>): TextSlide {
        var firstWord: Int? = null
        var lastWordExclusive: Int? = null
        val paragraphs = entries.mapIndexed { blockIndex, (wordStart, text) ->
            val words = mutableListOf<SourceWordSpan>()
            var nextWord = wordStart
            var i = 0
            while (i < text.length) {
                while (i < text.length && !text[i].isLetterOrDigit()) i++
                val start = i
                while (i < text.length && text[i].isLetterOrDigit()) i++
                if (i > start) {
                    words.add(SourceWordSpan(wordIndex = nextWord, charStart = start, charEndExclusive = i))
                    if (firstWord == null) firstWord = nextWord
                    nextWord++
                    lastWordExclusive = nextWord
                }
            }
            TextParagraph(
                text = text,
                source = TextParagraphSource(
                    chapterIndex = 0,
                    blockIndex = blockIndex,
                    charStart = 0,
                    charEndExclusive = text.length,
                    words = words,
                ),
            )
        }
        return TextSlide(paragraphs = paragraphs, startWord = firstWord, endWordExclusive = lastWordExclusive)
    }
}
