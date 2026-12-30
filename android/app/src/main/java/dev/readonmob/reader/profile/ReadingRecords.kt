package dev.readonmob.reader.profile

import dev.readonmob.reader.data.FinishedRunRow
import dev.readonmob.reader.data.ReadingActivityDayEntity
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

internal data class StreakStats(val currentDays: Int, val longestDays: Int)

/** One finished run classified per book: the earliest finish is the first finish, the rest are rereads. */
internal data class ClassifiedFinish(val run: FinishedRunRow, val isFirstFinish: Boolean)

/** Streaks and finished readings, worked out from the reading days and runs. */
internal object ReadingRecords {
    fun dayEpoch(millis: Long, zoneId: ZoneId = ZoneId.systemDefault()) = Instant.ofEpochMilli(millis).atZone(zoneId).toLocalDate().toEpochDay()

    fun calculateStreaks(days: List<ReadingActivityDayEntity>, todayEpoch: Long): StreakStats =
        calculateStreaksFromDays(days.filter { it.creditedWords > 0 }.map { it.dayEpoch }, todayEpoch)

    /** Current counts consecutive reading days ending today or yesterday; longest spans the full history. */
    fun calculateStreaksFromDays(qualifyingDays: Collection<Long>, todayEpoch: Long): StreakStats {
        val qualifying = qualifyingDays.distinct().sorted()
        if (qualifying.isEmpty()) return StreakStats(0, 0)
        var longest = 1
        var run = 1
        for (i in 1 until qualifying.size) {
            run = if (qualifying[i] == qualifying[i - 1] + 1L) run + 1 else 1
            if (run > longest) longest = run
        }
        val recorded = qualifying.toHashSet()
        var cursor = if (todayEpoch in recorded) todayEpoch else todayEpoch - 1
        var current = 0
        while (cursor in recorded) {
            current++
            cursor--
        }
        return StreakStats(current, longest)
    }

    /** Sorts every finished run per book by finish time then stable ID before any date filtering. */
    fun classifyFinishes(runs: List<FinishedRunRow>): List<ClassifiedFinish> {
        val firstRunIds = runs.groupBy { it.bookId }.values.mapTo(HashSet()) { perBook ->
            perBook.minWith(compareBy<FinishedRunRow>({ it.finishedAtMillis }, { it.runId })).runId
        }
        return runs.sortedWith(compareBy({ it.finishedAtMillis }, { it.runId }))
            .map { ClassifiedFinish(it, it.runId in firstRunIds) }
    }

    fun foldAuthor(author: String?): String? =
        author?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.ROOT)?.lowercase(Locale.ROOT)
}
