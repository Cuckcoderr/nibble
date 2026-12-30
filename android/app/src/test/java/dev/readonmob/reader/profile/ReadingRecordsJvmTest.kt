package dev.readonmob.reader.profile

import dev.readonmob.reader.data.ReadingActivityDayEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingRecordsJvmTest {
    @Test
    fun calculatesCurrentAndLongestStreaksWithYesterdayGrace() {
        val days = listOf(
            ReadingActivityDayEntity(dayEpoch = 10, activeMillis = 10_000, creditedWords = 200),
            ReadingActivityDayEntity(dayEpoch = 11, activeMillis = 10_000, creditedWords = 200),
            ReadingActivityDayEntity(dayEpoch = 12, activeMillis = 10_000, creditedWords = 200),
            ReadingActivityDayEntity(dayEpoch = 13, activeMillis = 10_000, creditedWords = 0), // Non-qualifying
            ReadingActivityDayEntity(dayEpoch = 15, activeMillis = 10_000, creditedWords = 150),
            ReadingActivityDayEntity(dayEpoch = 16, activeMillis = 10_000, creditedWords = 150),
        )
        assertEquals(StreakStats(currentDays = 2, longestDays = 3), ReadingRecords.calculateStreaks(days, todayEpoch = 17))
        assertEquals(StreakStats(currentDays = 0, longestDays = 3), ReadingRecords.calculateStreaks(days, todayEpoch = 18))
    }
}
