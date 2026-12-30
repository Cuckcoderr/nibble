package dev.readonmob.reader.profile

import androidx.room.withTransaction
import dev.readonmob.reader.data.*
import java.time.ZoneId

internal data class Progress(
    val today: Long,
    val zone: ZoneId,
    val days: List<ReadingActivityDayEntity>,
    val finishes: List<ClassifiedFinish>,
    val goals: List<GoalRevisionEntity>,
    val periods: List<GoalPeriodEntity>,
    val now: Long,
) {
    val totals = GoalRules.Totals(days, finishes)
    fun start(goal: GoalRevisionEntity) = GoalRules.start(goal.goalType, GoalRules.today(goal.goalType, goal.zoneId, today, now))
    val active = goals.filter { (it.endEpochDayExclusive ?: Long.MAX_VALUE) > start(it) }
}

internal suspend fun ReaderDatabase.refreshProgress(
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
    restoring: Boolean = false,
): Progress = withTransaction {
    val dao = progressDao()
    val today = ReadingRecords.dayEpoch(now, zone)
    val days = dao.activityDays()
    val finishes = ReadingRecords.classifyFinishes(dao.finishedRuns())
    val goals = dao.goalRevisions()
    val saved = dao.goalPeriods()
    val updates = GoalRules.reconcile(goals, saved, days, finishes, today, now, restoring)
    if (updates.isNotEmpty()) dao.upsertGoalPeriods(updates)
    val periods = if (updates.isEmpty()) saved else dao.goalPeriods()
    Progress(today, zone, days, finishes, goals, periods, now)
}
