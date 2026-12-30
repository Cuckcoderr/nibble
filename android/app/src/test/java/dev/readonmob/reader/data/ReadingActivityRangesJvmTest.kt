package dev.readonmob.reader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingActivityRangesJvmTest {
    @Test
    fun normalizesUnsortedAdjacentAndOverlappingRangesIntoDisjointIntervals() {
        assertEquals(emptyList<WordRangeInput>(), ReadingActivityRanges.normalizeAndValidate(emptyList(), 100))
        assertEquals(
            listOf(WordRangeInput(0, 80)),
            ReadingActivityRanges.normalizeAndValidate(
                listOf(WordRangeInput(40, 80), WordRangeInput(0, 40)),
                bookWordCount = 100,
            ),
        )
        assertEquals(
            listOf(WordRangeInput(0, 100)),
            ReadingActivityRanges.normalizeAndValidate(
                listOf(WordRangeInput(0, 100), WordRangeInput(0, 40), WordRangeInput(30, 80)),
                bookWordCount = 100,
            ),
        )
        assertEquals(
            listOf(WordRangeInput(0, 20), WordRangeInput(40, 60)),
            ReadingActivityRanges.normalizeAndValidate(
                listOf(WordRangeInput(40, 60), WordRangeInput(0, 20)),
                bookWordCount = 100,
            ),
        )
    }

    @Test
    fun rejectsOutOfBoundsAndEmptyRanges() {
        val invalidInputs = listOf(
            listOf(WordRangeInput(-1, 10)),
            listOf(WordRangeInput(10, 10)),
            listOf(WordRangeInput(20, 10)),
            listOf(WordRangeInput(0, 101)),
            listOf(WordRangeInput(0, 20), WordRangeInput(50, 101)),
        )
        for (ranges in invalidInputs) {
            assertTrue(
                runCatching { ReadingActivityRanges.normalizeAndValidate(ranges, bookWordCount = 100) }
                    .exceptionOrNull() is IllegalArgumentException,
            )
        }
    }

    @Test
    fun coalescesTouchingIntervalsAndComputesAccurateNewWordDeltas() {
        val fresh = ReadingActivityRanges.coalesceWithTouching(0, 40, emptyList())
        assertEquals(CoalescedRangeDelta(0, 40, newlyCredited = 40), fresh)

        val duplicate = ReadingActivityRanges.coalesceWithTouching(
            0,
            40,
            listOf(ReadWordRangeEntity("r", 0, 40)),
        )
        assertEquals(CoalescedRangeDelta(0, 40, newlyCredited = 0), duplicate)

        val bridge = ReadingActivityRanges.coalesceWithTouching(
            20,
            60,
            listOf(ReadWordRangeEntity("r", 0, 30), ReadWordRangeEntity("r", 50, 80)),
        )
        assertEquals(CoalescedRangeDelta(0, 80, newlyCredited = 20), bridge)
    }

    @Test
    fun computesDayActivityAdditionMergeAndCommitMetadata() {
        val added = ReadingActivityRanges.addDayActivity(
            existing = ReadingActivityDayEntity(dayEpoch = 10, activeMillis = 20_000L, creditedWords = 40),
            dayEpoch = 10,
            activeMillis = 15_000L,
            creditedWords = 40,
        )
        assertEquals(ReadingActivityDayEntity(10, 35_000L, 80), added)

        val merged = ReadingActivityRanges.mergeDayActivity(
            existing = ReadingActivityDayEntity(10, 35_000L, 40),
            incoming = ReadingActivityDayEntity(10, 20_000L, 80),
        )
        assertEquals(ReadingActivityDayEntity(10, 35_000L, 80), merged)

        val uncertainCommit = ReadingActivityRanges.buildCommit(
            newlyCredited = 0,
            activeDeltaMillis = 4_500L,
            qualifiedWords = 0,
            dayEpoch = 10,
        )
        assertTrue(uncertainCommit.hasChanges)
        assertEquals(0L, uncertainCommit.dailyActiveDeltaMillis)
        assertEquals(0, uncertainCommit.dailyWordActivityDelta)
        assertNull(uncertainCommit.dayEpoch)

        assertFalse(ReadingVisitCommit.EMPTY.hasChanges)
    }
}
