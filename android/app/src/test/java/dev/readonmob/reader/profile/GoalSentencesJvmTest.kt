package dev.readonmob.reader.profile

import dev.readonmob.reader.data.FinishedRunRow
import dev.readonmob.reader.data.GoalPeriodEntity
import dev.readonmob.reader.data.GoalRevisionEntity
import dev.readonmob.reader.data.GoalTypeIds.ANNUAL_BOOKS
import dev.readonmob.reader.data.GoalTypeIds.DAILY_TIME
import dev.readonmob.reader.data.GoalTypeIds.WEEKLY_DAYS
import dev.readonmob.reader.data.ReadingActivityDayEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoalSentencesJvmTest {
    private val today = LocalDate.parse("2026-12-22").toEpochDay()
    private val monday = today - 1

    private fun goal(type: String, target: Int, start: Long, end: Long? = null, rereads: Boolean = false) =
        GoalRevisionEntity("$type-$start", type, type, target, start, end, "UTC", rereads, 0)

    private fun data(vararg goals: GoalRevisionEntity, periods: List<GoalPeriodEntity> = emptyList(), finishes: List<FinishedRunRow> = emptyList()) = Progress(
        today, ZoneOffset.UTC,
        listOf(ReadingActivityDayEntity(today, 22 * 60_000L + 59_000, 900), ReadingActivityDayEntity(monday, 60_000, 40), ReadingActivityDayEntity(monday - 1, 60_000, 40)),
        ReadingRecords.classifyFinishes(finishes), goals.toList(), periods, today * 86_400_000,
    )

    @Test fun stepsStopAtTheirEnds() {
        assertEquals(20, GoalSentences.lower(DAILY_TIME, 25))
        assertEquals("A goal the picker cannot make goes to the step below", 15, GoalSentences.lower(DAILY_TIME, 17))
        assertEquals(20, GoalSentences.raise(DAILY_TIME, 17))
        assertNull(GoalSentences.lower(DAILY_TIME, 5))
        assertNull(GoalSentences.lower(DAILY_TIME, 3))
        assertNull(GoalSentences.lower(DAILY_TIME, null))
        assertEquals(5, GoalSentences.raise(DAILY_TIME, null))
        assertEquals(240, GoalSentences.raise(DAILY_TIME, 240))
        assertEquals(240, GoalSentences.raise(DAILY_TIME, 238))
        assertNull(GoalSentences.lower(WEEKLY_DAYS, 1))
        assertEquals(7, GoalSentences.raise(WEEKLY_DAYS, 7))
        assertEquals(365, GoalSentences.raise(ANNUAL_BOOKS, 365))
        assertEquals(1, GoalSentences.raise(ANNUAL_BOOKS, null))
    }

    @Test fun theSentenceShowsTheGoalInForce() {
        val view = GoalSentences.view(data(goal(DAILY_TIME, 20, today - 9)), DAILY_TIME, null)
        assertEquals(20, view.target)
        assertEquals("Only whole minutes count", 22L, view.amount)
        assertFalse(view.changed)
        assertNull(view.waiting)
        val week = GoalSentences.view(data(goal(WEEKLY_DAYS, 5, monday - 7)), WEEKLY_DAYS, null)
        assertEquals(2L, week.amount)
        assertEquals(monday, week.start)
        val none = GoalSentences.view(data(), DAILY_TIME, null)
        assertNull(none.target)
        assertEquals(22L, none.amount)
        assertFalse(none.stops)
    }

    @Test fun aWaitingChangeStandsBesideTheGoalInForce() {
        val saved = data(goal(DAILY_TIME, 20, today - 9, today + 1), goal(DAILY_TIME, 25, today + 1))
        val view = GoalSentences.view(saved, DAILY_TIME, null)
        assertEquals(20, view.target)
        assertEquals(WaitingGoal(25, today + 1), view.waiting)
        assertEquals("The buttons go on from the number that waits", GoalDraft(30, false), GoalSentences.raised(view))
        assertEquals("The goal in force can be chosen again", listOf(GoalChange(DAILY_TIME, 20, false)), GoalSentences.changes(saved, mapOf(DAILY_TIME to GoalDraft(20, false))))
        assertTrue(GoalSentences.changes(saved, mapOf(DAILY_TIME to GoalDraft(25, false))).isEmpty())
    }

    @Test fun onlyChangedGoalsAreSaved() {
        val saved = data(goal(DAILY_TIME, 20, today - 9), goal(WEEKLY_DAYS, 5, monday))
        val drafts = mapOf(DAILY_TIME to GoalDraft(20, false), WEEKLY_DAYS to GoalDraft(null, false), ANNUAL_BOOKS to GoalDraft(12, true))
        assertEquals(listOf(GoalChange(WEEKLY_DAYS, null, false), GoalChange(ANNUAL_BOOKS, 12, true)), GoalSentences.changes(saved, drafts))
        val stopping = GoalSentences.view(saved, WEEKLY_DAYS, drafts[WEEKLY_DAYS])
        assertTrue(stopping.stops)
        assertTrue(stopping.changed)
        assertNull(stopping.target)
        assertEquals("Plus brings the goal back", GoalDraft(5, false), GoalSentences.raised(stopping))
        assertTrue("Nothing was set and nothing is", GoalSentences.changes(data(), mapOf(DAILY_TIME to GoalDraft(null, false))).isEmpty())
    }

    @Test fun theRereadChoiceIsAChangeOnlyForAGoal() {
        val saved = data(goal(ANNUAL_BOOKS, 10, today - 355))
        assertEquals(listOf(GoalChange(ANNUAL_BOOKS, 10, true)), GoalSentences.changes(saved, mapOf(ANNUAL_BOOKS to GoalDraft(10, true))))
        assertTrue(GoalSentences.changes(data(), mapOf(ANNUAL_BOOKS to GoalDraft(null, true))).isEmpty())
    }

    @Test fun theYearShowsTheBooksItCounts() {
        fun run(id: String, book: String, day: Long) = FinishedRunRow(id, book, 0, day * 86_400_000, 0, book, null, 1)
        val saved = data(goal(ANNUAL_BOOKS, 10, today - 355), finishes = listOf(run("1", "a", today - 400), run("2", "a", today - 5), run("3", "b", today - 50), run("4", "c", today - 60)))
        val view = GoalSentences.view(saved, ANNUAL_BOOKS, null)
        assertEquals(2L, view.amount)
        assertEquals(listOf("c", "b"), GoalSentences.yearBooks(saved, view).map { it.run.bookId })
    }

    @Test fun countingRereadsFromNextYearLeavesThisYearsNumber() {
        fun run(id: String, book: String, day: Long) = FinishedRunRow(id, book, 0, day * 86_400_000, 0, book, null, 1)
        val runs = listOf(run("1", "a", today - 400), run("2", "a", today - 5), run("3", "b", today - 50), run("4", "c", today - 60))
        val start = today - 355
        val nextYear = GoalRules.next(ANNUAL_BOOKS, start)
        val running = data(goal(ANNUAL_BOOKS, 12, start), finishes = runs)
        val waiting = data(goal(ANNUAL_BOOKS, 12, start, nextYear), goal(ANNUAL_BOOKS, 12, nextYear, rereads = true), finishes = runs)
        for ((saved, draft) in listOf(running to null, running to GoalDraft(12, true), waiting to null)) {
            val view = GoalSentences.view(saved, ANNUAL_BOOKS, draft)
            assertEquals(2L, view.amount)
            assertEquals(listOf("c", "b"), GoalSentences.yearBooks(saved, view).map { it.run.bookId })
            assertEquals(saved === waiting || draft != null, view.rereads)
        }
        val none = data(finishes = runs)
        val starting = GoalSentences.view(none, ANNUAL_BOOKS, GoalDraft(12, true))
        assertEquals(3L, starting.amount)
        assertEquals(listOf("c", "b", "a"), GoalSentences.yearBooks(none, starting).map { it.run.bookId })
        // The goal of this year was stopped, so a new one starts next year.
        val result = GoalPeriodEntity(ANNUAL_BOOKS, GoalRules.key(ANNUAL_BOOKS, start), "old", ANNUAL_BOOKS, start, nextYear, 12, 2, "untracked", null, 0)
        val stopped = data(periods = listOf(result), finishes = runs)
        val next = data(goal(ANNUAL_BOOKS, 12, nextYear, rereads = true), periods = listOf(result), finishes = runs)
        for ((saved, draft) in listOf(stopped to GoalDraft(12, true), next to null)) {
            val view = GoalSentences.view(saved, ANNUAL_BOOKS, draft)
            assertEquals(2L, view.amount)
            assertEquals(listOf("c", "b"), GoalSentences.yearBooks(saved, view).map { it.run.bookId })
            assertTrue(view.rereads)
            assertFalse(view.startsNow)
        }
    }

    @Test fun aGoalOfTodayIsNotAPastGoal() {
        fun day(at: Long) = GoalPeriodEntity("f", at.toString(), "r", DAILY_TIME, at, at + 1, 20, 0, "met", null, 0)
        val saved = data(periods = listOf(day(8), day(9), day(10))).copy(today = 10)
        assertEquals(listOf(9L, 8L), GoalSentences.past(saved).map { it.startEpochDay })
    }

    @Test fun theYearGoalIsPastOnlyWhenItsYearIsOverWhereItWasSet() {
        val start = LocalDate.parse("2026-01-01").toEpochDay()
        val next = GoalRules.next(ANNUAL_BOOKS, start)
        val west = "America/Los_Angeles"
        val east = "Asia/Kolkata"
        fun yearGoal(id: String, zone: String, from: Long, end: Long? = null) =
            GoalRevisionEntity(id, ANNUAL_BOOKS, ANNUAL_BOOKS, 12, from, end, zone, false, 0)
        val met = GoalPeriodEntity(ANNUAL_BOOKS, GoalRules.key(ANNUAL_BOOKS, start), "old", ANNUAL_BOOKS, start, next, 12, 12, "met", 0, 0)
        fun on(phone: String, time: String, vararg goals: GoalRevisionEntity): Progress {
            val now = Instant.parse(time).toEpochMilli()
            val zone = ZoneId.of(phone)
            return data(*goals, periods = listOf(met)).copy(today = ReadingRecords.dayEpoch(now, zone), zone = zone, now = now)
        }
        fun running(saved: Progress) {
            assertEquals(start, GoalSentences.view(saved, ANNUAL_BOOKS, null).start)
            assertTrue(GoalSentences.past(saved).isEmpty())
        }
        // It is 1 January in India and still 31 December in Los Angeles.
        running(on(east, "2027-01-01T00:00:00Z", yearGoal("old", west, start)))
        assertEquals(listOf(met), GoalSentences.past(on(east, "2027-01-01T09:00:00Z", yearGoal("old", west, start))))
        running(on(west, "2026-12-31T18:00:00Z", yearGoal("old", east, start)))
        assertEquals(listOf(met), GoalSentences.past(on(west, "2026-12-31T20:00:00Z", yearGoal("old", east, start))))
        // The goal of this year was stopped, and the one for next year was set in another zone.
        running(on(east, "2027-01-01T00:00:00Z", yearGoal("old", east, start, start), yearGoal("new", west, next)))
    }
}
