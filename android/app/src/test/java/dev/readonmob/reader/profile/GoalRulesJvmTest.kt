package dev.readonmob.reader.profile

import dev.readonmob.reader.data.*
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class GoalRulesJvmTest {
    private val day = LocalDate.parse("2024-02-29").toEpochDay()
    private val goal = GoalRevisionEntity("id", "daily_time", "daily_time", 10, day, zoneId = "UTC", createdAtMillis = 0)

    @Test fun thresholdsAndClosedDays() {
        for (value in listOf(599999L, 600000L, 600001L)) {
            val days = listOf(ReadingActivityDayEntity(day, value, 40))
            val history = GoalRules.reconcile(listOf(goal), emptyList(), days, emptyList(), day + 3, 42)
            assertEquals(3, history.size)
            assertEquals(if (value < 600000) "below" else "met", history.first().state)
            assertTrue(GoalRules.reconcile(listOf(goal), history, days, emptyList(), day + 3, 43).isEmpty())
        }
    }

    /** A reader who flies west can raise the goal of a day that is met already. */
    @Test fun aMetDayStaysMetWhenAHigherGoalCoversIt() {
        val met = GoalRules.reconcile(listOf(goal), emptyList(), listOf(ReadingActivityDayEntity(day, 660_000, 40)), emptyList(), day, 42)
        val raised = listOf(goal.copy(endEpochDayExclusive = day), goal.copy(id = "raised", target = 25))
        val more = listOf(ReadingActivityDayEntity(day, 720_000, 40))
        assertTrue(GoalRules.reconcile(raised, met, more, emptyList(), day + 1, 43).isEmpty())
        val enough = GoalRules.reconcile(raised, met, listOf(ReadingActivityDayEntity(day, 1_500_000, 40)), emptyList(), day + 1, 43).single()
        assertEquals("met" to 42L, enough.state to enough.completedAtMillis)
    }

    @Test fun onlyTheFormOfATimeZoneNameIsChecked() {
        val names = listOf("America/Argentina/Ushuaia", "Etc/GMT+5", "UTC", "Z", "+5", "+05:30", "-0800", "UTC+01:00", "Mars/Olympus")
        for (name in names) ProgressDao.validateRevision(goal.copy(id = UUID.randomUUID().toString(), zoneId = name))
        for (name in listOf("not a zone!", "", "+", "a".repeat(65))) {
            val refused = runCatching { ProgressDao.validateRevision(goal.copy(id = UUID.randomUUID().toString(), zoneId = name)) }
            assertTrue(name, refused.exceptionOrNull() is IllegalArgumentException)
        }
        assertEquals(ZoneId.of("Asia/Kolkata"), GoalRules.zoneOf("Asia/Kolkata"))
        assertEquals(ZoneId.systemDefault(), GoalRules.zoneOf("Mars/Olympus"))
    }

    @Test fun aGoalChangedBackTheSameDayGoesOn() {
        var goals = listOf(goal.copy(target = 20, startEpochDay = day - 7))
        var periods = emptyList<GoalPeriodEntity>()
        val now = day * 86_400_000
        for (target in listOf(25, 20)) {
            val write = GoalRules.edit(goals, periods, GoalRules.Totals(emptyList(), emptyList()), "daily_time", target,
                later = false, rereads = false, now, ZoneOffset.UTC)
            val after = GoalRules.apply(write, goals, periods)
            goals = after.first
            periods = after.second
        }
        assertEquals(listOf(20 to null), goals.map { it.target to it.endEpochDayExclusive })
        val data = Progress(day, ZoneOffset.UTC, emptyList(), emptyList(), goals, periods, now)
        assertNull(GoalSentences.view(data, "daily_time", null).waiting)
    }

    @Test fun weeksStartMonday() {
        val monday = day + 4
        assertEquals(monday - 7, GoalRules.start("weekly_days", monday - 1))
        assertEquals(monday, GoalRules.start("weekly_days", monday))
    }

    @Test fun weeklyAndAnnualThresholdsIncludeOnlyQualifyingDatesAndFirstFinishes() {
        val monday = day - 3
        val week = goal.copy(goalType = "weekly_days", familyId = "weekly_days", startEpochDay = monday, target = 3)
        val start = LocalDate.of(2024, 1, 1).toEpochDay()
        val year = goal.copy(goalType = "annual_books", familyId = "annual_books", startEpochDay = start, target = 3)
        for (count in 2..4) {
            val days = List(count) { ReadingActivityDayEntity(monday + it, 20000, 40) }
            val runs = List(count) { FinishedRunRow("id$it", "book$it", 0, day * 86400000, 100, "Book", "A", 100) }
            val finishes = ReadingRecords.classifyFinishes(runs)
            val periods = GoalRules.reconcile(listOf(week, year), emptyList(), days, finishes, day, day * 86400000)
            assertEquals(if (count >= 3) 2 else 0, periods.size)
            assertTrue(periods.all { it.actual == count.toLong() })
        }
    }

    @Test fun firstFinishBeforeNewYearRemainsFirstInSavedZoneAfterTravel() {
        val instant = java.time.Instant.parse("2024-01-01T02:00:00Z").toEpochMilli()
        val run = FinishedRunRow("a", "book", 0, instant, 300, "Book", "A", 100)
        val finishes = ReadingRecords.classifyFinishes(listOf(run.copy(runId = "b", finishedAtMillis = instant + 86400000), run))
        val totals = GoalRules.Totals(emptyList(), finishes)
        val annual = goal.copy(goalType = "annual_books", zoneId = "America/New_York")
        val start = LocalDate.of(2024, 1, 1).toEpochDay()
        assertEquals(0L, totals.actual(annual, start))
        assertEquals(1L, totals.actual(annual.copy(includeRereads = true), start))
        assertEquals(1L, totals.actual(annual.copy(zoneId = "Asia/Kolkata"), start))
        assertEquals(start - 1, GoalRules.today("annual_books", annual.zoneId, start, instant))
    }

    @Test fun revisitsAndRollbackKeepStoredDates() {
        val days = listOf(ReadingActivityDayEntity(day - 1, 20000, 40), ReadingActivityDayEntity(day, 15000, 40))
        val facts = ActivityFacts.year(2024, ActivityRecords(day, ZoneOffset.UTC, days, emptyList(), emptyList(), booksWithTime = 2, speed = null))
        assertEquals(35000L, facts.millis)
        assertEquals(2, facts.days.size)
        assertEquals(80L, facts.records?.wordsRead)
        assertEquals(1, ReadingRecords.calculateStreaks(days, day - 1).currentDays)
        assertEquals(2, ReadingRecords.calculateStreaks(days, day - 1).longestDays)
    }
}
