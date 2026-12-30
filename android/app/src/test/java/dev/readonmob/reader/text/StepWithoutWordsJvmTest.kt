package dev.readonmob.reader.text

import org.junit.Assert.assertEquals
import org.junit.Test

/** A picture is a step without words. It must not stand between a passage and the one after it. */
class StepWithoutWordsJvmTest {
    private var now = 1_000L
    private val tracker = ReadingCreditTracker(initialWpm = 240.0, clock = { now })
    private val coordinator = ReaderPassageTimerCoordinator(tracker)
    private val host = coordinator.attachHost().also { coordinator.setUiVisible(it, true) }

    @Test
    fun thePassageAfterAPictureStillSavesTheOneBeforeItAlsoAfterAQuickTapPast() {
        show(passage(0, 40))
        // A little under the 5.5 seconds that 40 words need, so it waits for the next passage.
        now += 4_500L
        val before = turn()

        coordinator.beginPassage(TextSlide.BLANK, isStructuralChapter = false, alreadyCredited = emptyList())
        now += 50L
        val picture = turn()

        show(passage(40, 80))
        now += 7_000L
        val after = turn()

        assertEquals(emptyList<WordRange>(), before.creditedRanges)
        assertEquals(VisitOutcome.NONE, picture.outcome)
        assertEquals(0L, picture.activeDeltaMillis)
        assertEquals(listOf(WordRange(40, 80), WordRange(0, 40)), after.creditedRanges)
    }

    private fun show(slide: TextSlide) {
        val id = coordinator.beginPassage(slide, isStructuralChapter = false, alreadyCredited = emptyList())
        coordinator.onPassageSettled(host, id)
    }

    private fun turn() = tracker.settle(coordinator.consumeTransitionForSettle(SlideTransition.FORWARD))

    private fun passage(start: Int, end: Int) = TextSlide(listOf(TextParagraph("Invented words.")), start, end)
}
