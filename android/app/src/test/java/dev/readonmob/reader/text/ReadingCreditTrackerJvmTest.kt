package dev.readonmob.reader.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingCreditTrackerJvmTest {
    @Test
    fun classifiesReadSkipUncertainAndStructuralFloors() {
        var now = 1_000L
        val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })

        tracker.startSlide(slide(0, 40), isStructuralChapter = false)
        now += 1_500L
        val skipped = tracker.settle(SlideTransition.FORWARD)
        assertEquals(VisitOutcome.SKIPPED, skipped.outcome)
        assertTrue(skipped.creditedRanges.isEmpty())
        assertEquals(0L, skipped.activeDeltaMillis)

        tracker.startSlide(slide(40, 80), isStructuralChapter = false)
        now += 5_500L
        val read = tracker.settle(SlideTransition.FORWARD)
        assertEquals(VisitOutcome.READ, read.outcome)
        assertEquals(listOf(WordRange(40, 80)), read.creditedRanges)
        assertEquals(5_500L, read.activeDeltaMillis)

        tracker.reset(wpm = 240.0)
        tracker.startSlide(slide(0, 4), isStructuralChapter = false)
        now += 900L
        assertEquals(VisitOutcome.UNCERTAIN, tracker.settle(SlideTransition.STAY).outcome)

        tracker.startSlide(slide(0, 4), isStructuralChapter = false)
        now += 1_000L
        assertEquals(VisitOutcome.READ, tracker.settle(SlideTransition.STAY).outcome)

        tracker.startSlide(headingSlide(0, 2), isStructuralChapter = false)
        now += 300L
        assertEquals(VisitOutcome.READ, tracker.settle(SlideTransition.STAY).outcome)
    }

    @Test
    fun subtractsAlreadyCreditedRangesAccurately() {
        assertEquals(
            listOf(WordRange(10, 50)),
            ReadingCreditTracker.subtractRanges(WordRange(10, 50), emptyList()),
        )
        assertEquals(
            listOf(WordRange(20, 50)),
            ReadingCreditTracker.subtractRanges(WordRange(10, 50), listOf(WordRange(0, 20))),
        )
        assertEquals(
            listOf(WordRange(10, 20), WordRange(30, 50)),
            ReadingCreditTracker.subtractRanges(WordRange(10, 50), listOf(WordRange(20, 30))),
        )
        assertTrue(
            ReadingCreditTracker.subtractRanges(WordRange(10, 50), listOf(WordRange(0, 60))).isEmpty(),
        )
        assertEquals(
            listOf(WordRange(35, 50)),
            ReadingCreditTracker.subtractRanges(WordRange(10, 50), listOf(WordRange(20, 35), WordRange(10, 25))),
        )
    }

    @Test
    fun evaluatesOnlyUncreditedWordsOnOverlappingSlidesAndCarriesTimeAcrossResize() {
        var now = 1_000L
        val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })

        // 0..80 already credited; only 80..100 (20 words) remain unread -> 3.5s qualifies.
        tracker.startSlide(
            slide = slide(0, 100),
            isStructuralChapter = false,
            alreadyCredited = listOf(WordRange(0, 80)),
        )
        now += 3_500L
        val overlap = tracker.settle(SlideTransition.FORWARD)
        assertEquals(VisitOutcome.READ, overlap.outcome)
        assertEquals(listOf(WordRange(80, 100)), overlap.creditedRanges)

        // Mid-slide resize carries partial reading time without skewing observedWpm.
        tracker.reset(wpm = 240.0)
        tracker.startSlide(slide(100, 180), isStructuralChapter = false)
        now += 5_000L
        val carry = tracker.prepareForResize()
        assertNull(carry.settled)
        assertEquals(5_000L, carry.carriedMillis)
        assertEquals(WordRange(100, 180), carry.previousRange)

        tracker.startSlide(
            slide = slide(100, 140),
            isStructuralChapter = false,
            initialElapsedMillis = carry.carriedMillis,
            carriedFromResize = true,
        )
        now += 1_000L
        val resized = tracker.settle(SlideTransition.FORWARD)
        assertEquals(VisitOutcome.READ, resized.outcome)
        assertEquals(listOf(WordRange(100, 140)), resized.creditedRanges)
        assertEquals(6_000L, resized.activeDeltaMillis)
        assertEquals(240.0, tracker.observedWpm, 0.001)
    }

    @Test
    fun settlesAlreadyQualifiedSlideAndDiscardsIdleVisitOnResize() {
        var now = 1_000L
        val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })

        tracker.startSlide(slide(0, 40), isStructuralChapter = false)
        now += 8_000L
        val qualifiedCarry = tracker.prepareForResize()
        assertEquals(VisitOutcome.READ, qualifiedCarry.settled?.outcome)
        assertEquals(listOf(WordRange(0, 40)), qualifiedCarry.settled?.creditedRanges)
        assertEquals(0L, qualifiedCarry.carriedMillis)

        tracker.startSlide(slide(40, 80), isStructuralChapter = false)
        now += 300_000L
        val idleCarry = tracker.prepareForResize()
        assertNull(idleCarry.settled)
        assertEquals(0L, idleCarry.carriedMillis)
    }

    @Test
    fun lookingAtAVisitDoesNotChangeIt() {
        var now = 1_000L
        val looked = ReadingCreditTracker(initialWpm = 240.0, clock = { now })
        val untouched = ReadingCreditTracker(initialWpm = 240.0, clock = { now })
        assertNull(looked.peek())

        looked.startSlide(slide(0, 40), isStructuralChapter = false)
        untouched.startSlide(slide(0, 40), isStructuralChapter = false)
        now += 8_000L
        val seen = looked.peek()
        assertEquals(listOf(WordRange(0, 40)), seen?.creditedRanges)
        assertEquals(8_000L, seen?.activeDeltaMillis)
        assertEquals(240.0, requireNotNull(seen).observedWpm, 0.0)
        assertEquals(untouched.settle(SlideTransition.STAY), looked.settle(SlideTransition.STAY))

        looked.reset(wpm = 240.0)
        looked.startSlide(slide(0, 40), isStructuralChapter = false)
        now += 1_000L
        assertNull(looked.peek())
        now += 2_000L
        assertEquals(emptyList<WordRange>(), looked.peek()?.creditedRanges)
        assertEquals(3_000L, looked.peek()?.activeDeltaMillis)
        now += 300_000L
        assertNull(looked.peek())
    }

    @Test
    fun aStopSnapshotIncludesConfirmedGraceWithoutConsumingIt() {
        var now = 0L
        val tracker = ReadingCreditTracker(initialWpm = 305.0, clock = { now })
        val previous = WordRange(2001, 2062)
        tracker.startSlide(slide(2001, 2062), false, alreadyCredited = listOf(previous))
        now += 5_100L
        assertEquals(VisitOutcome.UNCERTAIN, tracker.settle(SlideTransition.FORWARD).outcome)
        tracker.startSlide(slide(2062, 2109), false)
        now += 9_000L
        val expected = listOf(WordRange(2062, 2109), previous)
        repeat(2) {
            val snapshot = requireNotNull(tracker.peek())
            assertEquals(expected, snapshot.creditedRanges)
            assertEquals(9_000L, snapshot.activeDeltaMillis)
        }
        assertEquals(expected, tracker.settle(SlideTransition.STAY).creditedRanges)
    }

    @Test
    fun twoSlideGraceConfirmsOnePriorVisitAndCancelsOnSkipOrJump() {
        var now = 1_000L
        val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })

        // Slide 1: 40 words -> threshold 5_500ms; 70% = 3_850ms. Spend 4_500ms (uncertain, grace-eligible).
        tracker.startSlide(slide(0, 40), isStructuralChapter = false)
        now += 4_500L
        val first = tracker.settle(SlideTransition.FORWARD)
        assertEquals(VisitOutcome.UNCERTAIN, first.outcome)
        assertTrue(first.creditedRanges.isEmpty())

        // Slide 2: also uncertain (4_000ms) -> still within 2-slide window.
        tracker.startSlide(slide(40, 80), isStructuralChapter = false)
        now += 4_000L
        val second = tracker.settle(SlideTransition.FORWARD)
        assertEquals(VisitOutcome.UNCERTAIN, second.outcome)
        assertTrue(second.creditedRanges.isEmpty())

        // Slide 3: directly qualified with enough surplus (8_000ms) -> confirms ONE prior visit (Slide 1).
        tracker.startSlide(slide(80, 120), isStructuralChapter = false)
        now += 8_000L
        val third = tracker.settle(SlideTransition.FORWARD)
        assertEquals(VisitOutcome.READ, third.outcome)
        assertEquals(listOf(WordRange(80, 120), WordRange(0, 40)), third.creditedRanges)

        // A quick skip clears any remaining pending grace (Slide 2).
        tracker.startSlide(slide(120, 160), isStructuralChapter = false)
        now += 200L
        assertEquals(VisitOutcome.SKIPPED, tracker.settle(SlideTransition.FORWARD).outcome)

        tracker.startSlide(slide(160, 200), isStructuralChapter = false)
        now += 9_000L
        val afterSkip = tracker.settle(SlideTransition.FORWARD)
        assertEquals(listOf(WordRange(160, 200)), afterSkip.creditedRanges)

        // A jump also ends the grace window.
        tracker.reset(wpm = 240.0)
        tracker.startSlide(slide(0, 40), isStructuralChapter = false)
        now += 4_500L
        assertEquals(VisitOutcome.UNCERTAIN, tracker.settle(SlideTransition.FORWARD).outcome)

        tracker.startSlide(slide(40, 80), isStructuralChapter = false)
        now += 3_000L
        assertEquals(VisitOutcome.UNCERTAIN, tracker.settle(SlideTransition.JUMP).outcome)

        tracker.startSlide(slide(80, 120), isStructuralChapter = false)
        now += 9_000L
        assertEquals(listOf(WordRange(80, 120)), tracker.settle(SlideTransition.FORWARD).creditedRanges)
    }

    @Test
    fun pausesTimeHandlesLongIdleScrollExposureAndPaceTuning() {
        var now = 10_000L
        val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })

        // Pause excludes background/dialog time.
        tracker.startSlide(slide(0, 40), isStructuralChapter = false)
        now += 2_000L
        tracker.pause()
        now += 120_000L
        tracker.resume()
        now += 4_000L
        val resumed = tracker.settle(SlideTransition.FORWARD)
        assertEquals(VisitOutcome.READ, resumed.outcome)
        assertEquals(6_000L, resumed.activeDeltaMillis)
        assertTrue(tracker.observedWpm > 240.0) // 40 words in 6s = 400 WPM nudges pace upward.

        // Long idle visit stays uncertain and does not corrupt pace or active time.
        val paceBeforeIdle = tracker.observedWpm
        tracker.startSlide(slide(40, 80), isStructuralChapter = false)
        now += 300_000L
        val idle = tracker.settle(SlideTransition.FORWARD)
        assertEquals(VisitOutcome.UNCERTAIN, idle.outcome)
        assertTrue(idle.creditedRanges.isEmpty())
        assertEquals(0L, idle.activeDeltaMillis)
        assertEquals(paceBeforeIdle, tracker.observedWpm, 0.001)

        // Scrollable long slide credits only the exposed prefix until scrolled further.
        tracker.reset(wpm = 240.0)
        tracker.startSlide(slide(0, 100), isStructuralChapter = false)
        tracker.updateExposedFraction(0.5f)
        now += 8_000L // 50 exposed words -> expected 12_500ms, read threshold 6_875ms.
        val partial = tracker.settle(SlideTransition.FORWARD)
        assertEquals(VisitOutcome.READ, partial.outcome)
        assertEquals(listOf(WordRange(0, 50)), partial.creditedRanges)
    }

    @Test
    fun enforcesCompletionThreshold() {
        assertFalse(ReadingCreditTracker.meetsCompletionThreshold(79, 100))
        assertTrue(ReadingCreditTracker.meetsCompletionThreshold(80, 100))
        assertFalse(ReadingCreditTracker.meetsCompletionThreshold(799, 1000))
        assertTrue(ReadingCreditTracker.meetsCompletionThreshold(800, 1000))
    }

    @Test
    fun learnedSpeedMovesByFivePercentPerPassage() {
        var now = 1_000L
        val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })
        tracker.startSlide(slide(0, 50), isStructuralChapter = false)
        // 50 words in 30 s = 100 WPM -> 240 * 0.95 + 100 * 0.05 = 233.0
        now += 30_000L
        val settled = tracker.settle(SlideTransition.FORWARD)
        assertEquals(VisitOutcome.READ, settled.outcome)
        assertEquals(233.0, tracker.observedWpm, 0.0001)
        assertEquals(233.0, settled.observedWpm, 0.0001)
    }

    private fun slide(start: Int, end: Int) = TextSlide(
        paragraphs = listOf(TextParagraph("Passage words.")),
        startWord = start,
        endWordExclusive = end,
    )

    private fun headingSlide(start: Int, end: Int) = TextSlide(
        paragraphs = listOf(TextParagraph("Chapter One", headingLevel = 1)),
        startWord = start,
        endWordExclusive = end,
    )
}
