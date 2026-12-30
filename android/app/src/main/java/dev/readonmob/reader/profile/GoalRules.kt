package dev.readonmob.reader.profile

import dev.readonmob.reader.data.*
import dev.readonmob.reader.data.GoalTypeIds.ANNUAL_BOOKS
import dev.readonmob.reader.data.GoalTypeIds.DAILY_TIME
import dev.readonmob.reader.data.GoalTypeIds.WEEKLY_DAYS
import java.time.DateTimeException
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

internal fun GoalRevisionEntity.covers(day: Long) = day >= startEpochDay && day < (endEpochDayExclusive ?: Long.MAX_VALUE)

/** The same input gives the same ID, so a second restore finds the part of a goal again. */
internal fun GoalRevisionEntity.withPartId(part: String) = copy(id = UUID.nameUUIDFromBytes("$id|$part".toByteArray()).toString())

/** A met day, or a finished day on which the reader read. A later goal never judges it again. */
internal val GoalPeriodEntity.stays get() = state == GoalPeriodStates.MET || (state == GoalPeriodStates.BELOW && actual > 0)

internal object GoalRules {
    fun start(type: String, day: Long): Long {
        val date = LocalDate.ofEpochDay(day)
        return when (type) {
            DAILY_TIME -> day
            WEEKLY_DAYS -> day - date.dayOfWeek.value + 1
            ANNUAL_BOOKS -> date.withDayOfYear(1).toEpochDay()
            else -> error("Unknown goal")
        }
    }

    fun next(type: String, start: Long) = when (type) {
        DAILY_TIME -> start + 1
        WEEKLY_DAYS -> start + 7
        else -> LocalDate.ofEpochDay(start).plusYears(1).toEpochDay()
    }

    fun key(type: String, start: Long) = when (type) {
        DAILY_TIME -> "day:"
        WEEKLY_DAYS -> "week:"
        else -> "year:"
    } + LocalDate.ofEpochDay(start)

    fun threshold(type: String, target: Int) = if (type == DAILY_TIME) target * 60000L else target.toLong()

    /** The zone of a goal. This phone's own zone stands in for a name that it does not know. */
    fun zoneOf(name: String): ZoneId = try {
        ZoneId.of(name)
    } catch (_: DateTimeException) {
        ZoneId.systemDefault()
    }

    fun today(type: String, zone: String, day: Long, now: Long) =
        if (type == ANNUAL_BOOKS) ReadingRecords.dayEpoch(now, zoneOf(zone)) else day

    class Totals(days: List<ReadingActivityDayEntity>, private val finishes: List<ClassifiedFinish>) {
        private val byDay = days.associateBy { it.dayEpoch }
        fun actual(goal: GoalRevisionEntity, start: Long): Long = when (goal.goalType) {
            DAILY_TIME -> byDay[start]?.activeMillis ?: 0L
            WEEKLY_DAYS -> (start until start + 7).count { (byDay[it]?.creditedWords ?: 0) > 0 }.toLong()
            else -> {
                val zone = zoneOf(goal.zoneId)
                val range = start until next(ANNUAL_BOOKS, start)
                finishes.count {
                    (it.isFirstFinish || goal.includeRereads) && ReadingRecords.dayEpoch(it.run.finishedAtMillis, zone) in range
                }.toLong()
            }
        }
    }

    fun reconcile(
        revisions: List<GoalRevisionEntity>, saved: List<GoalPeriodEntity>, days: List<ReadingActivityDayEntity>,
        finishes: List<ClassifiedFinish>, day: Long, now: Long, restoring: Boolean = false,
    ): List<GoalPeriodEntity> = buildList {
        val previous = saved.associateBy { it.familyId to it.periodKey }
        val totals = Totals(days, finishes)
        for (goal in revisions) {
            val type = goal.goalType
            val today = today(type, goal.zoneId, day, now)
            var date = goal.startEpochDay
            while (date <= today && date < (goal.endEpochDayExclusive ?: Long.MAX_VALUE)) {
                val end = next(type, date)
                val key = key(type, date)
                val old = previous[goal.familyId to key]
                val actual = maxOf(old?.actual ?: 0, totals.actual(goal, date))
                val met = actual >= threshold(type, goal.target)
                // A met day of another goal can stand here after a restore or a flight. It stays met.
                if (old?.state != "untracked" && (met || (end <= today && old?.state != "met")) && old?.actual != actual) {
                    add(GoalPeriodEntity(goal.familyId, key, goal.id, type, date, end, goal.target, actual,
                        if (met) "met" else "below", if (met) old?.completedAtMillis ?: now else null, now,
                        seen = restoring || !met || (old?.state == "met" && old.seen)))
                }
                date = end
            }
        }
    }

    fun edit(
        revisions: List<GoalRevisionEntity>, periods: List<GoalPeriodEntity>, totals: Totals,
        type: String, target: Int?, later: Boolean, rereads: Boolean, now: Long, zone: ZoneId,
    ): GoalScheduleWrite {
        val matching = revisions.filter { it.goalType == type }
        val zoneId = matching.lastOrNull { it.endEpochDayExclusive == null }?.zoneId ?: zone.id
        val start = start(type, today(type, zoneId, ReadingRecords.dayEpoch(now, zone), now))
        val next = next(type, start)
        val current = matching.singleOrNull { start >= it.startEpochDay && start < (it.endEpochDayExclusive ?: Long.MAX_VALUE) }
        val future = matching.filter { it.startEpochDay > start }
        val finalized = periods.any { it.goalType == type && it.startEpochDay == start }
        val effective = if (later || current != null || finalized) next else start
        val includeRereads = type == ANNUAL_BOOKS && rereads
        // The running goal is chosen again, so it goes on and only the waiting change goes away.
        val goesOn = current != null && current.target == target && current.includeRereads == includeRereads
        val stopped = if (target == null && current != null && !finalized) {
            listOf(GoalPeriodEntity(current.familyId, key(type, start), current.id, type, start, next,
                current.target, totals.actual(current, start), "untracked", null, now))
        } else emptyList()
        return GoalScheduleWrite(
            deleteFutureRevisionIds = future.map { it.id },
            endRevisions = current?.let { mapOf(it.id to if (goesOn) null else if (target == null) start else next) }.orEmpty(),
            insertRevision = target?.takeUnless { goesOn }?.let {
                GoalRevisionEntity(UUID.randomUUID().toString(), type, type, it, effective,
                    zoneId = zoneId, includeRereads = includeRereads, createdAtMillis = now)
            },
            upsertPeriods = stopped,
        )
    }

    /** The goals and saved days after [write]. */
    fun apply(write: GoalScheduleWrite, goals: List<GoalRevisionEntity>, days: List<GoalPeriodEntity>): Pair<List<GoalRevisionEntity>, List<GoalPeriodEntity>> {
        // After a flight west or a corrected clock, a goal that has not begun yet can have saved days. Those with reading time stay.
        val removed = write.deleteFutureRevisionIds.toSet()
        val stay = days.filter { it.revisionId !in removed || it.stays }
        val withDays = stay.map { it.revisionId }.toSet()
        val replaced = write.upsertPeriods.map { it.familyId to it.periodKey }.toSet()
        return settle(
            goals.filter { it.id !in removed || it.id in withDays }.map {
                when (it.id) {
                    in removed -> it.copy(endEpochDayExclusive = it.startEpochDay)
                    in write.endRevisions -> it.copy(endEpochDayExclusive = write.endRevisions[it.id])
                    else -> it
                }
            } + listOfNotNull(write.insertRevision),
            stay.filter { it.familyId to it.periodKey !in replaced } + write.upsertPeriods,
        )
    }

    /**
     * Tidies saved days that come after the end of their goal, which a flight west or a corrected clock leaves behind. A day
     * with reading time gets a goal of its own that runs for no other day. The rest did not happen under that goal.
     */
    fun settle(goals: List<GoalRevisionEntity>, days: List<GoalPeriodEntity>): Pair<List<GoalRevisionEntity>, List<GoalPeriodEntity>> {
        val all = goals.associateByTo(LinkedHashMap()) { it.id }
        val settled = days.mapNotNull { day ->
            val goal = all.getValue(day.revisionId)
            val end = goal.endEpochDayExclusive ?: Long.MAX_VALUE
            when {
                day.startEpochDay < end || (day.startEpochDay == end && day.stays) -> day
                day.stays -> {
                    var own = goal.copy(startEpochDay = day.startEpochDay, endEpochDayExclusive = day.startEpochDay).withPartId("${day.startEpochDay}")
                    while (all.getOrPut(own.id) { own } != own) own = own.withPartId("${day.startEpochDay}")
                    day.copy(revisionId = own.id)
                }
                // The day on which the reader stopped a goal.
                else -> day.takeIf { it.startEpochDay == end && goals.none { other -> other.goalType == it.goalType && other.covers(end) } }
            }
        }
        return all.values.toList() to settled
    }
}
