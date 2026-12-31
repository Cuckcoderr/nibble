package dev.readonmob.reader.profile

import dev.readonmob.reader.data.FinishedRunRow
import dev.readonmob.reader.data.GoalPeriodEntity
import dev.readonmob.reader.data.GoalRevisionEntity
import dev.readonmob.reader.data.ReadingActivityDayEntity
import dev.readonmob.reader.text.TextChapter
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityFactsJvmTest {
    private val today = day("2026-12-22")

    private fun day(date: String) = LocalDate.parse(date).toEpochDay()
    private fun minutes(value: Int) = value * 60_000L
    private fun read(date: Long, minutes: Int, words: Int = 40) = ReadingActivityDayEntity(date, minutes(minutes), words)
    private fun goal(id: String, target: Int, start: Long, end: Long? = null) =
        GoalRevisionEntity(id, "daily_time", "daily_time", target, start, end, "UTC", createdAtMillis = 0)
    private fun finish(run: String, book: String, start: String, end: String, minutes: Int, author: String? = "Jane Austen") =
        FinishedRunRow(run, book, day(start) * 86_400_000, day(end) * 86_400_000, minutes(minutes), "Title $book", author, 80_000)

    private fun records(
        days: List<ReadingActivityDayEntity>, now: Long = today, finishes: List<FinishedRunRow> = emptyList(),
        goals: List<GoalRevisionEntity> = emptyList(), booksWithTime: Int = 2, speed: Double? = 230.0,
        periods: List<GoalPeriodEntity> = emptyList(),
    ) = ActivityRecords(now, ZoneOffset.UTC, days, ReadingRecords.classifyFinishes(finishes), goals, booksWithTime, speed, periods)

    private fun year(days: List<ReadingActivityDayEntity>, now: Long = today, year: Int = LocalDate.ofEpochDay(now).year) =
        ActivityFacts.year(year, records(days, now))

    @Test fun theYearsAreTheRecordedOnesAndThisOne() {
        assertEquals(listOf(2026), ActivityFacts.years(emptyList(), today))
        assertEquals(listOf(2024, 2026), ActivityFacts.years(listOf(read(day("2024-02-29"), 5), read(day("2025-01-01"), 0, 0)), today))
        assertEquals("A day after today comes from a clock that moved back", listOf(2026), ActivityFacts.years(listOf(read(day("2027-01-02"), 5)), today))
    }

    @Test fun aDayThatNoCalendarHasIsLeftOut() {
        val days = listOf(read(-999_999_999_999L, 5), read(today, 22))
        assertEquals(listOf(2026), ActivityFacts.years(days, today))
        assertEquals(today, year(days).firstDay)
    }

    @Test fun theAverageStartsWithTheFirstRecordAndWaitsForSevenDays() {
        assertNull(year(listOf(read(today - 5, 60))).average)
        assertEquals(minutes(10), year(listOf(read(today - 6, 70))).average)
        val whole = year(listOf(read(day("2025-06-01"), 9), read(day("2026-01-01"), 356 * 3)))
        assertEquals(minutes(3), whole.average)
        assertEquals(minutes(356 * 3), whole.millis)
        val leap = year(listOf(read(day("2023-12-31"), 1), read(day("2024-02-29"), 366)), year = 2024)
        assertEquals(minutes(1), leap.average)
        assertEquals(day("2024-12-31"), leap.lastDay)
    }

    @Test fun daysAfterTodayAreLeftOut() {
        val facts = year(listOf(read(today, 22), read(today + 1, 500)))
        assertEquals(minutes(22), facts.millis)
        assertEquals(listOf(DayTime(today, minutes(22))), facts.days)
        assertEquals(minutes(22), facts.records!!.longestDay!!.millis)
        val ahead = year(listOf(read(today - 1, 5), read(today, 5)) + (3L..9L).map { read(today + it, 5) }).records!!
        assertEquals("A run of days still to come is no run yet", 2, ahead.longestRun)
    }

    @Test fun theMapHasFiveSteps() {
        val steps = listOf(0L to 0, 1L to 1, minutes(15) - 1 to 1, minutes(15) to 2, minutes(30) - 1 to 2, minutes(30) to 3, minutes(45) - 1 to 3, minutes(45) to 4)
        steps.forEach { (millis, step) -> assertEquals("$millis", step, ActivityFacts.level(millis)) }
    }

    @Test fun lastSevenDaysEndTodayAndHideAfterFourteenEmptyDays() {
        val week = year(listOf(read(today - 13, 3), read(today - 7, 4), read(today - 6, 5), read(today, 6))).lastWeek!!
        assertEquals((today - 6..today).toList(), week.days.map { it.day })
        assertEquals(minutes(11), week.millis)
        assertEquals(minutes(7), week.before)
        assertNotNull(year(listOf(read(today - 13, 3))).lastWeek)
        assertNull(year(listOf(read(today - 14, 3))).lastWeek)
        assertNull("An earlier year has no last 7 days", year(listOf(read(today, 3), read(day("2025-05-05"), 3)), year = 2025).lastWeek)
    }

    @Test fun goalDaysUseTheGoalOfEachDay() {
        val days = listOf(read(today - 6, 20), read(today - 3, 24), read(today - 1, 25), read(today, 24))
        fun goalDays(vararg goals: GoalRevisionEntity) =
            ActivityFacts.year(2026, records(days, goals = goals.toList())).lastWeek!!.goal
        assertEquals(GoalDays(20, 4, 7, false), goalDays(goal("a", 20, today - 30)))
        assertEquals("The goal rose three days ago", GoalDays(25, 2, 7, true), goalDays(goal("a", 20, today - 30, today - 3), goal("b", 25, today - 3)))
        assertEquals("A goal of three days", GoalDays(25, 1, 3, false), goalDays(goal("a", 25, today - 2)))
        assertEquals("The same goal set again is no change", GoalDays(20, 4, 7, false), goalDays(goal("a", 20, today - 30, today - 3), goal("b", 20, today - 3)))
        assertNull("A stopped goal has no line", goalDays(goal("a", 20, today - 30, today)))
        assertNull("A goal that waits has no line", goalDays(goal("a", 20, today + 1)))
        assertEquals("None met is still known, and the page hides it", 0, goalDays(goal("a", 200, today - 9))!!.met)
    }

    @Test fun aDayMetBeforeItsGoalStoppedStillCounts() {
        val old = listOf(goal("a", 20, today - 2))
        fun line(read: Int, now: Long, vararg targets: Int?): GoalDays? {
            val days = listOf(read(today, read))
            var goals = old
            var periods = GoalRules.reconcile(goals, emptyList(), days, emptyList(), today, today * 86_400_000)
            for (target in targets) {
                val write = GoalRules.edit(goals, periods, GoalRules.Totals(days, emptyList()), "daily_time", target,
                    later = false, rereads = false, today * 86_400_000, ZoneOffset.UTC)
                val after = GoalRules.apply(write, goals, periods)
                goals = after.first
                periods = after.second
            }
            val until = if (now > today) days + read(now, 5) else days
            return ActivityFacts.year(2026, records(until, now, goals = goals, periods = periods)).lastWeek!!.goal
        }
        assertEquals("Met and stopped today", GoalDays(20, 1, 3, false), line(25, today, null))
        assertNull("The next day no goal runs", line(25, today + 1, null))
        assertEquals("Raised for tomorrow", GoalDays(30, 1, 4, true), line(25, today + 1, 30))
        assertEquals("Stopped and set anew", GoalDays(30, 1, 4, true), line(25, today + 1, null, 30))
        assertNull("Stopped without being met", line(5, today, null))
    }

    @Test fun monthsCompareTheSameNumberOfDays() {
        val facts = year(listOf(read(day("2026-11-22"), 10), read(day("2026-11-23"), 90), read(day("2026-12-01"), 30))).months!!
        assertEquals(minutes(100), facts.millis[10])
        assertEquals(10, facts.highest)
        assertEquals(11, facts.now)
        assertEquals(minutes(30), facts.soFar)
        assertEquals(minutes(10), facts.before)
        assertEquals(day("2026-11-22"), facts.beforeDay)
        assertNull("One month is no comparison", year(listOf(read(today, 9))).months)
        val march = year(listOf(read(day("2023-02-28"), 9), read(day("2023-03-01"), 9)), day("2023-03-31")).months!!
        assertEquals(day("2023-02-28"), march.beforeDay)
        val leap = year(listOf(read(day("2024-02-29"), 9), read(day("2024-03-01"), 9)), day("2024-03-29")).months!!
        assertEquals(day("2024-02-29"), leap.beforeDay)
        assertEquals(minutes(9), leap.before)
        val past = year(listOf(read(day("2025-02-01"), 9), read(day("2025-03-01"), 8)), year = 2025).months!!
        assertNull(past.now)
        assertNull(past.beforeDay)
        assertEquals(1, past.highest)
    }

    @Test fun theReadingWeekWaitsForTwentyEightDays() {
        val sunday = day("2026-12-20")
        assertNull(year(listOf(read(today - 26, 8), read(sunday, 9))).weekdays)
        val facts = year(listOf(read(today - 27, 8)) + (0L..3L).map { read(sunday - 7 * it, 30) } + read(today - 1, 2)).weekdays!!
        assertEquals(7, facts.averages.size)
        assertEquals(minutes(30), facts.averages[6])
        assertEquals(6, facts.most)
        assertNull("Several days without time tie for least", facts.least)
        val full = (0L..27L).map { read(today - it, 10 + LocalDate.ofEpochDay(today - it).dayOfWeek.value) }
        assertEquals(6, year(full).weekdays!!.most)
        assertEquals(0, year(full).weekdays!!.least)
        assertNull(year((0L..27L).map { read(today - it, 10) }).weekdays!!.most)
    }

    @Test fun timeWithEachBookKeepsWholeReadingsThatEndedInTheYear() {
        val finishes = listOf(
            finish("a", "one", "2025-11-03", "2026-01-02", 300),
            finish("b", "two", "2026-02-01", "2026-03-01", 500),
            finish("c", "one", "2026-04-01", "2026-05-01", 60),
            finish("d", "three", "2026-04-01", "2026-05-01", 0),
            finish("e", "four", "2025-04-01", "2025-12-31", 90),
        )
        val books = ActivityFacts.year(2026, records(listOf(read(today, 1)), finishes = finishes)).books
        assertEquals(listOf("two", "one"), books.map { it.bookId })
        assertEquals(minutes(360), books[1].millis)
        assertEquals(day("2025-11-03"), books[1].startedEarlier)
        assertNull(books[0].startedEarlier)
        assertEquals(listOf("four"), ActivityFacts.year(2025, records(listOf(read(today, 1)), finishes = finishes)).books.map { it.bookId })
    }

    @Test fun aBookBegunJustAfterMidnightBeganOnTheReadersDay() {
        val zone = ZoneId.of("Asia/Kolkata")
        fun at(date: String) = LocalDate.parse(date).atTime(3, 0).atZone(zone).toInstant().toEpochMilli()
        val run = ReadingRecords.classifyFinishes(listOf(FinishedRunRow("r", "b", at("2025-12-01"), at("2026-01-09"), 5_400_000, "Emma", "Jane Austen", 160_000)))
        val book = ActivityFacts.year(2026, ActivityRecords(day("2026-02-01"), zone, emptyList(), run, emptyList(), 1, null)).books.single()
        assertEquals("In UTC it is still 30 November", day("2025-12-01"), book.startedEarlier)
    }

    @Test fun recordsBelongToThisYearsPage() {
        val days = listOf(read(day("2025-01-18"), 76), read(today - 1, 5), read(today, 5))
        val finishes = listOf(finish("a", "one", "2025-01-01", "2025-02-01", 5), finish("b", "two", "2026-01-01", "2026-02-01", 5, " jane austen "), finish("c", "three", "2026-01-01", "2026-02-01", 5, null))
        val facts = ActivityFacts.year(2026, records(days, finishes = finishes)).records!!
        assertEquals(2, facts.runNow)
        assertEquals(2, facts.longestRun)
        assertEquals(DayTime(day("2025-01-18"), minutes(76)), facts.longestDay)
        assertEquals(1, facts.authors)
        assertEquals(120L, facts.wordsRead)
        assertEquals(230, facts.speed)
        assertNull(ActivityFacts.year(2025, records(days)).records)
        val few = ActivityFacts.year(2026, records(listOf(read(today, 5)), booksWithTime = 1, speed = null)).records!!
        assertNull("One day is no run", few.longestRun)
        assertNull("One book would give its private count away", few.wordsRead)
        assertNull(few.speed)
    }

    @Test fun numbersAreRoundedForReading() {
        assertEquals(1_400_000L, ActivityFacts.twoFigures(1_432_119))
        assertEquals(15_000L, ActivityFacts.twoFigures(14_500))
        assertEquals(97L, ActivityFacts.twoFigures(97))
        assertEquals(230, ActivityFacts.year(2026, records(listOf(read(today, 5)), speed = 234.9)).records!!.speed)
    }

    private val chapters = listOf(TextChapter(0, "Contents", 0, 500, "section-0.json"), TextChapter(1, "One", 500, 49_500, "section-1.json"))
    private fun open(book: String, place: Int?, started: Long = 0, minutes: Int = 60, words: Int = 50_000) =
        OpenReading(book, "Title $book", null, words, started, minutes(minutes), place)
    private val steady = LastWeek(listOf(DayTime(today - 1, minutes(100)), DayTime(today, minutes(96))), minutes(196), 0, null)

    @Test fun finishDatesUseTheSavedPlaceAndThisWeeksRate() {
        val dates = ActivityFacts.finishDates(listOf(open("old", 10_000, 1), open("new", 40_000, 9), open("last", 5_000, 3)), "last", 200.0, steady, today) { chapters }
        assertEquals(listOf("last", "new"), dates.map { it.reading.bookId })
        assertEquals(225, dates[0].minutesLeft)
        assertEquals("225 minutes at 28 a day", today + 8, dates[0].day)
        assertEquals(today + 2, dates[1].day)
    }

    @Test fun aFinishDateNeedsEnoughBehindIt() {
        fun shown(reading: OpenReading, week: LastWeek? = steady, text: List<TextChapter>? = chapters) =
            ActivityFacts.finishDates(listOf(reading), null, 200.0, week, today) { text }.isNotEmpty()
        assertTrue(shown(open("a", 5_000)))
        assertFalse("Under a tenth of the words", shown(open("a", 4_999)))
        assertFalse(shown(open("a", null)))
        assertTrue(shown(open("a", 5_000, minutes = 5)))
        assertFalse(shown(open("a", 5_000, minutes = 4)))
        assertFalse("The text is not on the phone", shown(open("a", 5_000), text = null))
        assertFalse(shown(open("a", 5_000), week = null))
        assertFalse("One day of time", shown(open("a", 5_000), week = steady.copy(days = steady.days.take(1))))
        assertTrue(ActivityFacts.finishDates(listOf(open("a", 5_000)), null, 0.01, steady, today) { chapters }.single().day > today + 365)
    }

    @Test fun finishDatesShowsEachBookAtMostOnce() {
        val dates = ActivityFacts.finishDates(
            listOf(open("a", 10_000, started = 1), open("a", 30_000, started = 5), open("b", 20_000, started = 3)),
            null,
            200.0,
            steady,
            today,
        ) { chapters }
        assertEquals(listOf("a", "b"), dates.map { it.reading.bookId })
        assertEquals(30_000, dates[0].reading.place)
    }

    /** The reader could divide any number that follows the credited words by the length of the book. */
    @Test fun nothingOnActivityFollowsTheCreditInAnOpenBook() {
        fun page(credited: Int): Pair<List<FinishDate>, YearActivity> {
            val days = (0L..40L).map { read(today - it, 20, credited) }
            val facts = ActivityFacts.year(2026, records(days, booksWithTime = 1))
            return ActivityFacts.finishDates(listOf(open("a", 20_000)), "a", 200.0, facts.lastWeek, today) { chapters } to facts
        }
        val little = page(1)
        assertEquals(1, little.first.size)
        assertEquals(little, page(1_200))
    }
}
