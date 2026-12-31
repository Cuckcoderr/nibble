package dev.readonmob.reader.profile

import dev.readonmob.reader.data.GoalPeriodEntity
import dev.readonmob.reader.data.GoalPeriodStates
import dev.readonmob.reader.data.GoalRevisionEntity
import dev.readonmob.reader.data.GoalTypeIds
import dev.readonmob.reader.data.ProgressDao
import dev.readonmob.reader.data.ReadingActivityDayEntity
import dev.readonmob.reader.library.BookPageModel
import dev.readonmob.reader.text.TextChapter
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** The stored records that Activity is made from. [speed] is null until the app has learned one. */
internal data class ActivityRecords(
    val today: Long,
    val zone: ZoneId,
    val days: List<ReadingActivityDayEntity>,
    val finishes: List<ClassifiedFinish>,
    val goals: List<GoalRevisionEntity>,
    val booksWithTime: Int,
    val speed: Double?,
    val periods: List<GoalPeriodEntity> = emptyList(),
)

internal data class DayTime(val day: Long, val millis: Long)

/** [of] is how many of the last 7 days had a goal, and [met] how many of those reached it. */
internal data class GoalDays(val minutes: Int, val met: Int, val of: Int, val changed: Boolean)

/** Today and the six days before it. [before] is the time in the seven days before those. */
internal data class LastWeek(val days: List<DayTime>, val millis: Long, val before: Long, val goal: GoalDays?)

/** Twelve months. [now] is this month and is null in an earlier year. [before] is the time by [beforeDay], the same day of last month. */
internal data class MonthTimes(val millis: List<Long>, val highest: Int, val now: Int?, val soFar: Long, val before: Long, val beforeDay: Long?)

/** Average time from Monday to Sunday. [most] and [least] are null on a tie. */
internal data class WeekdayTimes(val averages: List<Long>, val most: Int?, val least: Int?)

/** The whole time of the readings of one book that finished in the year. [startedEarlier] is the first day when one began before it. */
internal data class BookTime(val bookId: String, val title: String, val author: String?, val words: Int, val millis: Long, val startedEarlier: Long?)

internal data class Records(
    val runNow: Int,
    val longestRun: Int?,
    val longestDay: DayTime?,
    val authors: Int,
    val wordsRead: Long?,
    val speed: Int?,
)

/** One year up to today. A null part has too little behind it and stays hidden. */
internal data class YearActivity(
    val year: Int,
    val isThisYear: Boolean,
    val millis: Long,
    val average: Long?,
    val firstDay: Long?,
    val lastDay: Long,
    val days: List<DayTime>,
    val lastWeek: LastWeek?,
    val months: MonthTimes?,
    val weekdays: WeekdayTimes?,
    val books: List<BookTime>,
    val records: Records?,
)

/** A reading that is not finished. It holds the saved place and never the credited words. */
data class OpenReading(
    val bookId: String,
    val title: String,
    val author: String?,
    val words: Int,
    val startedAtMillis: Long,
    val activeMillis: Long,
    val place: Int?,
)

internal data class FinishDate(val reading: OpenReading, val minutesLeft: Int, val day: Long)

/** Every rule for the numbers on Activity. A number says what the app recorded and nothing it had to guess. */
internal object ActivityFacts {
    const val MINUTE = 60_000L
    private const val DAYS_FOR_AVERAGE = 7
    private const val DAYS_FOR_WEEKDAYS = 28
    private const val DAYS_FOR_DATE = 2
    private const val MINUTES_FOR_DATE = 5
    private const val MOST_DATES = 2
    private const val FARTHEST_DATE = 36_500L

    fun years(days: List<ReadingActivityDayEntity>, today: Long): List<Int> =
        (days.filter { it.dayEpoch in ProgressDao.MIN_EPOCH_DAY..today && it.activeMillis > 0 }.map { yearOf(it.dayEpoch) } + yearOf(today)).distinct().sorted()

    /** Days after today come from a clock that has moved back. They wait until their day comes again. */
    fun year(year: Int, records: ActivityRecords): YearActivity {
        val today = records.today
        val known = records.days.filter { it.dayEpoch in ProgressDao.MIN_EPOCH_DAY..today }
        val firstRecord = known.filter { it.activeMillis > 0 || it.creditedWords > 0 }.minOfOrNull { it.dayEpoch }
        val isThisYear = year == yearOf(today)
        val start = LocalDate.of(year, 1, 1).toEpochDay()
        val end = if (isThisYear) today else LocalDate.of(year, 12, 31).toEpochDay()
        val days = known.filter { it.dayEpoch in start..end && it.activeMillis > 0 }.map { DayTime(it.dayEpoch, it.activeMillis) }.sortedBy { it.day }
        val millis = days.sumOf { it.millis }
        val from = firstRecord?.coerceAtLeast(start)
        val span = from?.let { (end - it + 1).toInt() } ?: 0
        return YearActivity(
            year = year,
            isThisYear = isThisYear,
            millis = millis,
            average = if (span >= DAYS_FOR_AVERAGE && millis > 0) (millis / span.toDouble()).roundToLong() else null,
            firstDay = firstRecord,
            lastDay = end,
            days = days,
            lastWeek = if (isThisYear) lastWeek(known, records.goals, records.periods, today) else null,
            months = months(days, known, today, isThisYear),
            weekdays = from?.takeIf { span >= DAYS_FOR_WEEKDAYS && millis > 0 }?.let { weekdays(days, it, end) },
            books = books(records, year),
            records = if (isThisYear) records(records, known) else null,
        )
    }

    fun level(millis: Long): Int = when {
        millis <= 0 -> 0
        millis < 15 * MINUTE -> 1
        millis < 30 * MINUTE -> 2
        millis < 45 * MINUTE -> 3
        else -> 4
    }

    fun lastWeek(
        known: List<ReadingActivityDayEntity>, goals: List<GoalRevisionEntity>, periods: List<GoalPeriodEntity>, today: Long,
    ): LastWeek? {
        val times = known.associate { it.dayEpoch to it.activeMillis }
        val days = (today - 6..today).map { DayTime(it, times[it] ?: 0) }
        val before = (today - 13..today - 7).sumOf { times[it] ?: 0L }
        val millis = days.sumOf { it.millis }
        if (millis == 0L && before == 0L) return null
        val daily = goals.filter { it.goalType == GoalTypeIds.DAILY_TIME }
        val metDays = periods.filter { it.goalType == GoalTypeIds.DAILY_TIME && it.state == GoalPeriodStates.MET }.associateBy { it.startEpochDay }
        // The target of a day and whether it was met. A goal stopped on the day it was met covers no day, but its result is saved.
        fun goalOn(day: DayTime): Pair<Int, Boolean>? =
            daily.firstOrNull { it.covers(day.day) }?.let { it.target to (day.millis >= it.target * MINUTE) }
                ?: metDays[day.day]?.let { it.target to true }
        val goal = goalOn(days.last())?.let { (target, _) ->
            val set = days.mapNotNull(::goalOn)
            GoalDays(target, set.count { it.second }, set.size, set.any { it.first != target })
        }
        return LastWeek(days, millis, before, goal)
    }

    private fun months(days: List<DayTime>, known: List<ReadingActivityDayEntity>, today: Long, isThisYear: Boolean): MonthTimes? {
        val millis = LongArray(12)
        days.forEach { millis[LocalDate.ofEpochDay(it.day).monthValue - 1] += it.millis }
        if (millis.count { it > 0 } < 2) return null
        val highest = millis.indices.maxBy { millis[it] }
        if (!isThisYear) return MonthTimes(millis.toList(), highest, null, 0, 0, null)
        val date = LocalDate.ofEpochDay(today)
        // The last day of a short month stands in for a day it does not have.
        val beforeDay = date.minusMonths(1).toEpochDay()
        val beforeStart = date.minusMonths(1).withDayOfMonth(1).toEpochDay()
        val before = known.filter { it.dayEpoch in beforeStart..beforeDay }.sumOf { it.activeMillis }
        return MonthTimes(millis.toList(), highest, date.monthValue - 1, millis[date.monthValue - 1], before, beforeDay)
    }

    private fun weekdays(days: List<DayTime>, from: Long, end: Long): WeekdayTimes {
        val sums = LongArray(7)
        val passed = IntArray(7)
        days.forEach { sums[weekday(it.day)] += it.millis }
        (from..end).forEach { passed[weekday(it)]++ }
        val averages = sums.indices.map { sums[it] / passed[it] }
        fun only(value: Long) = averages.indices.singleOrNull { averages[it] == value }
        return WeekdayTimes(averages, only(averages.max()), only(averages.min()))
    }

    private fun books(records: ActivityRecords, year: Int): List<BookTime> {
        val yearStart = LocalDate.of(year, 1, 1).toEpochDay()
        return records.finishes.map { it.run }
            .filter { it.activeMillis > 0 && yearOf(ReadingRecords.dayEpoch(it.finishedAtMillis, records.zone)) == year }
            .groupBy { it.bookId }.values
            .map { runs ->
                val first = ReadingRecords.dayEpoch(runs.minOf { it.startedAtMillis }, records.zone)
                BookTime(runs[0].bookId, runs[0].title, runs[0].author, runs[0].wordCount, runs.sumOf { it.activeMillis }, first.takeIf { it < yearStart })
            }
            .sortedWith(compareByDescending<BookTime> { it.millis }.thenBy { it.bookId })
    }

    private fun records(records: ActivityRecords, known: List<ReadingActivityDayEntity>): Records {
        val runs = ReadingRecords.calculateStreaks(known, records.today)
        return Records(
            runNow = runs.currentDays,
            longestRun = runs.longestDays.takeIf { it >= 2 },
            longestDay = known.filter { it.activeMillis > 0 }.maxByOrNull { it.activeMillis }?.let { DayTime(it.dayEpoch, it.activeMillis) },
            authors = records.finishes.mapNotNullTo(HashSet()) { ReadingRecords.foldAuthor(it.run.author) }.size,
            // With one book this total is close to that book's private count.
            wordsRead = known.sumOf { it.creditedWords.toLong() }.takeIf { it > 0 && records.booksWithTime >= 2 }?.let(::twoFigures),
            speed = records.speed?.let { (it / 10).roundToInt() * 10 },
        )
    }

    /**
     * The day each book could be finished at this week's rate. The book opened last comes first, then the newest reading.
     * It uses the saved place and never the credited words, so the dates cannot give the private count away.
     */
    fun finishDates(
        open: List<OpenReading>, lastOpened: String?, wordsPerMinute: Double, week: LastWeek?, today: Long,
        chapters: (String) -> List<TextChapter>?,
    ): List<FinishDate> {
        if (week == null || week.days.count { it.millis > 0 } < DAYS_FOR_DATE) return emptyList()
        val minutesADay = week.millis / MINUTE.toDouble() / week.days.size.coerceAtLeast(7)
        return open.asSequence()
            .filter { it.place != null && it.place * 10L >= it.words && it.activeMillis >= MINUTES_FOR_DATE * MINUTE }
            .sortedWith(compareByDescending<OpenReading> { it.bookId == lastOpened }.thenByDescending { it.startedAtMillis }.thenBy { it.bookId })
            .distinctBy { it.bookId }
            .mapNotNull { reading ->
                val left = chapters(reading.bookId)?.let { BookPageModel.place(it, reading.place ?: 0, wordsPerMinute) }?.minutesLeft
                left?.let { FinishDate(reading, it, today + (it / minutesADay).roundToLong().coerceAtMost(FARTHEST_DATE)) }
            }
            .take(MOST_DATES)
            .toList()
    }

    fun twoFigures(value: Long): Long {
        var unit = 1L
        while (value / unit >= 100) unit *= 10
        return (value + unit / 2) / unit * unit
    }

    private fun yearOf(day: Long) = LocalDate.ofEpochDay(day).year
    private fun weekday(day: Long) = LocalDate.ofEpochDay(day).dayOfWeek.value - 1
}
