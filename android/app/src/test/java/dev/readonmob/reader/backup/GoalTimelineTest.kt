package dev.readonmob.reader.backup

import dev.readonmob.reader.StressTest
import dev.readonmob.reader.data.FinishedRunRow
import dev.readonmob.reader.data.GoalPeriodEntity
import dev.readonmob.reader.data.GoalPeriodStates.MET
import dev.readonmob.reader.data.GoalRevisionEntity
import dev.readonmob.reader.data.GoalScheduleWrite
import dev.readonmob.reader.data.GoalTypeIds.ANNUAL_BOOKS
import dev.readonmob.reader.data.GoalTypeIds.DAILY_TIME
import dev.readonmob.reader.data.GoalTypeIds.WEEKLY_DAYS
import dev.readonmob.reader.data.ProgressDao
import dev.readonmob.reader.data.ReadingActivityDayEntity
import dev.readonmob.reader.profile.GoalRules
import dev.readonmob.reader.profile.ReadingRecords
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.stream.IntStream
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category

class GoalTimelineTest {
    private fun goal(target: Int, start: Long, end: Long? = null, id: String = UUID.randomUUID().toString()) =
        GoalRevisionEntity(id, DAILY_TIME, DAILY_TIME, target, start, end, "UTC", createdAtMillis = 0)
    private fun day(goal: GoalRevisionEntity, day: Long, minutes: Long): GoalPeriodEntity {
        val met = minutes >= goal.target
        return GoalPeriodEntity(DAILY_TIME, GoalRules.key(DAILY_TIME, day), goal.id, DAILY_TIME, day, day + 1, goal.target, minutes * 60_000,
            if (met) MET else "below", if (met) 5L else null, 5L)
    }

    @Test
    fun theChosenGoalKeepsItsDaysAndTheOtherFillsTheDaysBefore() {
        val phone = goal(10, 200); val copy = goal(20, 100)
        val lowDay = day(copy, 150, 25); val metDay = day(copy, 210, 30); val below = day(copy, 220, 5)
        val mine = GoalTimeline(listOf(phone), listOf(day(phone, 220, 6)))
        val theirs = GoalTimeline(listOf(copy), listOf(lowDay, metDay, below))
        assertTrue(goalsConflict(mine.revisions, theirs.revisions))

        val kept = joinGoals(mine, theirs)
        assertEquals(listOf(Triple(20, 100L, 200L), Triple(10, 200L, 210L), Triple(20, 210L, 211L), Triple(10, 211L, null)),
            kept.revisions.map { Triple(it.target, it.startEpochDay, it.endEpochDayExclusive) })
        assertEquals(listOf(150L to MET, 210L to MET, 220L to "below"), kept.periods.map { it.startEpochDay to it.state })
        assertEquals(6 * 60_000L, kept.periods.last().actual)

        val replaced = joinGoals(theirs, mine)
        assertEquals(listOf(copy), replaced.revisions)
        assertEquals(theirs.periods, replaced.periods)
    }

    @Test
    fun aGoalThatTheReaderDecidedAgainstIsAskedAboutInTheNextRestore() {
        val phone = goal(10, 200); val copy = goal(20, 100)
        val mine = GoalTimeline(listOf(phone), listOf(day(phone, 205, 12)))
        val theirs = GoalTimeline(listOf(copy), listOf(day(copy, 150, 25), day(copy, 210, 30)))

        val kept = joinGoals(mine, theirs)
        assertTrue(goalsConflict(kept.revisions, theirs.revisions))
        assertEquals(kept, joinGoals(kept, theirs))

        val switched = joinGoals(theirs, kept)
        assertEquals(listOf(Triple(20, 100L, 205L), Triple(10, 205L, 206L), Triple(20, 206L, null)),
            switched.revisions.map { Triple(it.target, it.startEpochDay, it.endEpochDayExclusive) })
        assertEquals(listOf(150L to MET, 205L to MET, 210L to MET), switched.periods.map { it.startEpochDay to it.state })
        assertFalse(goalsConflict(switched.revisions, theirs.revisions))
        assertEquals(switched, joinGoals(theirs, switched))
    }

    @Test
    fun goalsThatOneSideHasEndedOrChangedLaterAreNoConflict() {
        val first = goal(10, 100); val second = goal(20, 150)
        assertFalse(goalsConflict(listOf(first.copy(endEpochDayExclusive = 150), second), listOf(first)))
        assertFalse(goalsConflict(listOf(first), listOf(first.copy(endEpochDayExclusive = 150))))
        assertTrue(goalsConflict(listOf(first), listOf(first.copy(endEpochDayExclusive = 150), second)))
        // Two goals of the same length are not a question for the reader.
        assertFalse(goalsConflict(listOf(first), listOf(goal(10, 90))))
    }

    /** Two phones that share their first goals, live on for some weeks and are then joined. */
    @Category(StressTest::class)
    @Test
    fun noMetDayIsEverLostAndASecondRestoreChangesNothing() = joinMany(DAILY_TIME, listOf(5, 10, 20), step = 1)

    @Category(StressTest::class)
    @Test
    fun noMetWeekIsEverLostAndASecondRestoreChangesNothing() = joinMany(WEEKLY_DAYS, listOf(1, 3, 5), step = 5)

    private fun joinMany(type: String, targets: List<Int>, step: Int) {
        var joined = 0
        for (seed in 1..2_000) {
            val random = Random(seed)
            fun live(random: Random, from: Life, days: Int) = live(random, from, days * step, type, targets)
            val shared = live(random, Life(), days = random.nextInt(0, 12))
            val phone = live(random, shared, days = random.nextInt(1, 25))
            val copy = live(random, if (random.nextBoolean()) shared else Life(random.nextInt(0, 15)), days = random.nextInt(1, 25))
            if (copy.goals.revisions.isEmpty() || !goalsNeedJoining(phone.goals, copy.goals)) continue
            joined++
            val today = maxOf(phone.today, copy.today) + random.nextInt(3)
            for (useCopy in listOf(false, true)) {
                val (chosen, other) = if (useCopy) copy to phone else phone to copy
                val activity = (phone.read.keys + copy.read.keys).associateWith { maxOf(phone.read[it] ?: 0, copy.read[it] ?: 0) }
                fun restoreInto(goals: GoalTimeline) =
                    refresh(if (useCopy) joinGoals(copy.goals, goals) else joinGoals(goals, copy.goals), activity, today)
                val once = restoreInto(phone.goals)
                val what = "seed $seed, use the copy: $useCopy"
                assertValid(what, once)
                for (met in (phone.goals.periods + copy.goals.periods).filter { it.state == MET }) {
                    assertEquals("$what, day ${met.startEpochDay}", MET, once.periods.single { it.startEpochDay == met.startEpochDay }.state)
                }
                for (own in chosen.goals.periods) assertTrue(what, once.periods.any { it.startEpochDay == own.startEpochDay })
                val tomorrow = GoalRules.next(type, GoalRules.start(type, today))
                fun GoalTimeline.next() = revisions.find { tomorrow >= it.startEpochDay && tomorrow < (it.endEpochDayExclusive ?: Long.MAX_VALUE) }?.target
                chosen.goals.next()?.let { assertEquals("$what, goal of tomorrow", it, once.next()) }
                assertEquals("$what, second restore\n phone ${show(phone.goals)}\n copy ${show(copy.goals)}\n", show(once), show(if (goalsNeedJoining(once, copy.goals)) restoreInto(once) else once))
                if (useCopy || !goalsConflict(phone.goals.revisions, copy.goals.revisions)) continue
                // The reader kept this phone's goal and now wants the one of the copy.
                val goalOfCopy = copy.goals.next() ?: continue
                if (once.next() != goalOfCopy) assertTrue("$what, asks again", goalsConflict(once.revisions, copy.goals.revisions))
                if (!goalsNeedJoining(once, copy.goals)) continue
                val switched = refresh(joinGoals(copy.goals, once), activity, today)
                assertValid("$what, then the copy", switched)
                assertEquals("$what, then the copy", goalOfCopy, switched.next())
                for (met in once.periods.filter { it.state == MET }) {
                    assertEquals("$what, then the copy, day ${met.startEpochDay}", MET, switched.periods.single { it.startEpochDay == met.startEpochDay }.state)
                }
                assertEquals("$what, the copy twice", switched,
                    if (goalsNeedJoining(switched, copy.goals)) refresh(joinGoals(copy.goals, switched), activity, today) else switched)
            }
        }
        assertTrue("Only $joined of 2000 needed joining", joined > 700)
    }

    @Category(StressTest::class)
    @Test
    fun manyRestoresOfManyCopiesKeepEveryMetDay() = restoreMany(DAILY_TIME, listOf(5, 15, 25))

    @Category(StressTest::class)
    @Test
    fun manyRestoresOfManyCopiesKeepEveryMetWeek() = restoreMany(WEEKLY_DAYS, listOf(1, 3, 5))

    @Category(StressTest::class)
    @Test
    fun manyRestoresOfManyCopiesKeepEveryMetYear() = restoreMany(ANNUAL_BOOKS, listOf(1, 3, 5))

    /** Two phones live on, change and stop their goals, and restore each other's old and new copies in any order. */
    private fun restoreMany(type: String, targets: List<Int>) {
        val problems = LinkedHashMap<String, MutableList<String>>()
        val restores = AtomicInteger()
        // Each seed is a story of its own, so they can run side by side.
        IntStream.rangeClosed(1, SEEDS).parallel().forEach { seed ->
            val random = Random(seed)
            var today = GoalRules.start(type, if (type == ANNUAL_BOOKS) 3_000L else 20_000L)
            val phones = MutableList(2) { Life(today = today) }
            val copies = ArrayList<Life>()
            for (round in 1..8) {
                val days = random.nextInt(1, 9)
                for (i in phones.indices) phones[i] = live(random, Life(today = today, goals = phones[i].goals, read = phones[i].read), days, type, targets, wild = seed % 3 > 0)
                repeat(days) { today = nextDay(type, today) }
                if (random.nextBoolean()) copies += phones.random(random)
                if (copies.isEmpty()) continue
                val index = random.nextInt(2); val phone = phones[index]; val copy = copies.random(random); val useCopy = random.nextBoolean()
                if (copy.goals.revisions.isEmpty()) continue
                val now = phone.today
                val read = (phone.read.keys + copy.read.keys).associateWith { maxOf(phone.read[it] ?: 0, copy.read[it] ?: 0) }
                val period = GoalRules.start(type, now)
                fun restore(goals: GoalTimeline, use: Boolean = useCopy) = refresh(restoreGoals(goals, copy.goals, use, period), read, now).sorted()
                fun story(after: GoalTimeline?) = "seed $seed round $round, use the copy: $useCopy, today $now\n phone ${show(phone.goals)}\n copy  ${show(copy.goals)}\n after ${after?.let(::show)}"
                fun problem(what: String, after: GoalTimeline?, twice: GoalTimeline? = null) { synchronized(problems) { problems.getOrPut(what) { ArrayList() } += story(after) + twice?.let { "\n twice ${show(it)}" }.orEmpty() } }
                restores.incrementAndGet()
                val once = runCatching { restore(phone.goals).also { assertValid("", it) } }.getOrElse { problem("invalid", runCatching { restore(phone.goals) }.getOrNull()); null } ?: return@forEach
                fun GoalTimeline.met() = periods.filter { it.state == MET }.map { it.startEpochDay }.toSet()
                if (!once.met().containsAll(phone.goals.met() + copy.goals.met())) problem("met day lost", once)
                val asked = goalsConflict(phone.goals.revisions, copy.goals.revisions)
                // A day that is met already, after a clock that was ahead, keeps its own goal.
                val met = phone.goals.met() + copy.goals.met()
                val next = generateSequence(GoalRules.next(type, GoalRules.start(type, now))) { GoalRules.next(type, it) }.first { it !in met }
                fun GoalTimeline.at(day: Long) = revisions.find { day >= it.startEpochDay && day < (it.endEpochDayExclusive ?: Long.MAX_VALUE) }?.target
                val before = phone.goals.at(next)
                if (before != null && !(asked && useCopy) && once.at(next) != before) problem("goal changed without a question", once)
                // A goal that was set and stopped while the clock was ahead stops on a day that has not come.
                val stopped = phone.goals.revisions.isNotEmpty() && phone.goals.revisions.none { it.startEpochDay > now } && phone.goals.revisions.none { it.endEpochDayExclusive == null }
                if (stopped && copy.goals.revisions.any { it.endEpochDayExclusive == null } && !asked) problem("a stopped goal, but no question", once)
                if (stopped && before == null && !(asked && useCopy) && once.at(next) != null) problem("a stopped goal runs again", once)
                if (asked && useCopy && copy.goals.at(next) != null && once.at(next) != copy.goals.at(next)) problem("goal of the copy not chosen", once)
                val stoppedCopy = copy.goals.revisions.all { goal -> goal.endEpochDayExclusive.let { it != null && it <= now } }
                if (asked && useCopy && stoppedCopy && once.at(next) != null) problem("goal goes on after the stop of the copy", once)
                val day = GoalRules.start(type, now)
                if (!(asked && useCopy) && phone.goals.at(day) != null && phone.goals.periods.none { it.startEpochDay == day } &&
                    once.periods.any { it.startEpochDay == day && it.state == "untracked" }) problem("today is blocked", once)
                val twice = restore(once)
                if (twice != once) problem("second restore changes data", once, twice)
                for (use in listOf(false, true)) if (restoreGoals(once, once, use, period) != once) problem("the phone's own copy changes data", once)
                fun backAndForth(from: GoalTimeline) = restore(restore(from, !useCopy))
                val settled = backAndForth(backAndForth(once))
                if (backAndForth(settled) != settled) problem("switching never settles", settled, backAndForth(settled))
                val other = runCatching { restore(once, !useCopy).also { assertValid("", it) } }.getOrNull()
                if (other == null) problem("invalid after the other choice", null) else if (!other.met().containsAll(once.met())) problem("met day lost after the other choice", other)
                phones[index] = Life(today = now, goals = once, read = read)
            }
        }
        assertTrue("Only $restores restores", restores.get() > SEEDS * 3)
        assertEquals("", problems.map { (what, all) -> "$what: ${all.size} of $restores, such as ${all.minBy { it.length }}" }.joinToString("\n"))
    }

    private fun GoalTimeline.sorted() = GoalTimeline(revisions.sortedWith(compareBy({ it.startEpochDay }, { it.id })), periods.sortedBy { it.startEpochDay })
    private fun show(goals: GoalTimeline) = goals.revisions.joinToString(" ") { "${it.id.take(4)}:${it.target}[${it.startEpochDay},${it.endEpochDayExclusive ?: ""})" } + " | " +
        goals.periods.joinToString(" ") { "${it.startEpochDay}:${it.state}:${it.revisionId.take(4)}" }
    /** A yearly test lives through about three days of each year. */
    private fun nextDay(type: String, day: Long) = day + if (type == ANNUAL_BOOKS) 122 else 1

    private companion object { const val SEEDS = 6_000 }

    private class Life(offset: Int = 0, val today: Long = 20_000L + offset, val goals: GoalTimeline = GoalTimeline(emptyList(), emptyList()),
        val read: Map<Long, Int> = emptyMap())

    /** With [wild], the reader flies, the clock of the phone jumps, and some changes were saved by an older app. */
    private fun live(random: Random, from: Life, days: Int, type: String, targets: List<Int>, wild: Boolean = false): Life {
        var goals = from.goals; val read = HashMap(from.read); var today = from.today; var last = today
        val jumps = if (type == ANNUAL_BOOKS) listOf(-1, 1, -300, 300) else listOf(-1, 1, -8, 8)
        repeat(days) {
            val clock = if (wild && random.nextInt(5) == 0) today + jumps.random(random) else today
            // The app counts what was read before it saves a change.
            goals = refresh(goals, read, clock)
            if (random.nextInt(4) == 0) {
                val write = GoalRules.edit(goals.revisions, goals.periods, GoalRules.Totals(activity(read), finishes(type, read)), type,
                    if (random.nextInt(4) == 0) null else targets.random(random), random.nextBoolean(), type == ANNUAL_BOOKS && random.nextInt(4) == 0, clock * 86_400_000L, ZoneOffset.UTC)
                    .let { it.copy(insertRevision = it.insertRevision?.copy(id = UUID(random.nextLong(), random.nextLong()).toString())) }
                goals = if (wild && random.nextInt(3) == 0) olderApp(write, goals) else GoalRules.apply(write, goals.revisions, goals.periods).let { (after, saved) ->
                    assertTrue("a change lost a met day", saved.filter { it.state == MET }.map { it.periodKey }.containsAll(goals.periods.filter { it.state == MET }.map { it.periodKey }))
                    GoalTimeline(after, saved).also { assertValid("a change", it) }
                }
            }
            if (random.nextInt(3) > 0) read[clock] = maxOf(read[clock] ?: 0, random.nextInt(1, if (type == ANNUAL_BOOKS) 3 else 30))
            goals = refresh(goals, read, clock)
            // The reader takes back a finished book.
            if (wild && type == ANNUAL_BOOKS && read.isNotEmpty() && random.nextInt(6) == 0) read.remove(read.keys.sorted().random(random))
            last = today
            today = nextDay(type, today)
        }
        return Life(0, last, goals, read)
    }

    /** It refused to remove a goal with saved days, and let a goal end before its days. */
    private fun olderApp(write: GoalScheduleWrite, goals: GoalTimeline): GoalTimeline {
        if (goals.periods.any { it.revisionId in write.deleteFutureRevisionIds }) return goals
        val ended = goals.revisions.filter { it.id !in write.deleteFutureRevisionIds }.map { if (it.id in write.endRevisions) it.copy(endEpochDayExclusive = write.endRevisions[it.id]) else it }
        return GoalTimeline(ended + listOfNotNull(write.insertRevision), goals.periods.filter { old -> write.upsertPeriods.none { it.periodKey == old.periodKey } } + write.upsertPeriods)
    }

    private fun activity(read: Map<Long, Int>) = read.map { (day, minutes) -> ReadingActivityDayEntity(day, minutes * 60_000L, 10) }

    /** One finished book for each number, so two phones with the same day share its books. */
    private fun finishes(type: String, read: Map<Long, Int>) = if (type != ANNUAL_BOOKS) emptyList() else ReadingRecords.classifyFinishes(
        read.flatMap { (day, books) -> List(books) { FinishedRunRow("$day-$it", "book-$day-$it", 0, day * 86_400_000L, 100, "Invented", null, 100) } })

    private fun refresh(goals: GoalTimeline, read: Map<Long, Int>, today: Long): GoalTimeline {
        val updates = GoalRules.reconcile(goals.revisions, goals.periods, activity(read), finishes(goals.revisions.firstOrNull()?.goalType.orEmpty(), read), today, if (goals.revisions.any { it.goalType == ANNUAL_BOOKS }) today * 86_400_000L else 5L, restoring = true)
        val changed = updates.map { it.periodKey }.toSet()
        return GoalTimeline(goals.revisions, (goals.periods.filter { it.periodKey !in changed } + updates).sortedBy { it.startEpochDay })
    }

    private fun assertValid(what: String, goals: GoalTimeline) {
        val byId = goals.revisions.map(ProgressDao::validateRevision).associateBy { it.id }
        assertEquals(what, goals.revisions.size, byId.size)
        goals.revisions.forEachIndexed { i, a -> goals.revisions.drop(i + 1).forEach { b -> assertFalse("$what: $a $b", ProgressDao.revisionsOverlap(a, b)) } }
        for (period in goals.periods.map(ProgressDao::validatePeriod)) {
            val of = byId.getValue(period.revisionId)
            assertEquals(what, of.target, period.target)
            assertTrue(what, period.startEpochDay in of.startEpochDay..(of.endEpochDayExclusive ?: Long.MAX_VALUE))
        }
    }
}
