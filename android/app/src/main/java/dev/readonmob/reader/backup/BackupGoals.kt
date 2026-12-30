package dev.readonmob.reader.backup

import dev.readonmob.reader.data.*
import dev.readonmob.reader.profile.GoalRules
import dev.readonmob.reader.profile.ReadingRecords
import java.time.ZoneId
import org.json.JSONObject

private fun JSONObject.number(key: String): Long {
    val value = get(key)
    require(value is Long || value is Int)
    return getLong(key)
}

private fun JSONObject.target() = number("target").also { require(it in 1..365) }.toInt()

internal fun decodeGoals(root: JSONObject): Pair<List<GoalRevisionEntity>, List<GoalPeriodEntity>> {
    try {
        fun rows(key: String): List<JSONObject> {
            if (!root.has(key)) return emptyList()
            val array = root.getJSONArray(key)
            return List(array.length()) { array.getJSONObject(it) }
        }
        val goals = rows("goalRevisions").map { g ->
            ProgressDao.validateRevision(GoalRevisionEntity(
                g.getString("id"), g.getString("familyId"), g.getString("goalType"), g.target(),
                g.number("startEpochDay"), if (g.isNull("endEpochDayExclusive")) null else g.number("endEpochDayExclusive"),
                g.getString("zoneId"), g.get("includeRereads") as Boolean, g.number("createdAtMillis"),
            ))
        }
        val byId = goals.associateBy { it.id }
        require(byId.size == goals.size)
        goals.filter { it.startEpochDay != it.endEpochDayExclusive }.groupBy { it.goalType }.values.forEach {
            it.sortedBy { g -> g.startEpochDay }.zipWithNext { a, b -> require(!ProgressDao.revisionsOverlap(a, b)) }
        }
        val periods = rows("goalPeriods").map { p ->
            val goal = byId.getValue(p.getString("revisionId"))
            val period = ProgressDao.validatePeriod(GoalPeriodEntity(
                p.getString("familyId"), p.getString("periodKey"), goal.id, p.getString("goalType"),
                p.number("startEpochDay"), p.number("endEpochDayExclusive"), p.target(), p.number("actual"),
                p.getString("state"), if (p.isNull("completedAtMillis")) null else p.number("completedAtMillis"),
                p.number("updatedAtMillis"),
            ))
            require(goal.familyId == period.familyId && goal.target == period.target)
            // An older app could save days after the end of their goal. The restore tidies them.
            require(period.startEpochDay >= goal.startEpochDay)
            require(GoalRules.start(goal.goalType, period.startEpochDay) == period.startEpochDay)
            period
        }
        require(periods.distinctBy { it.familyId to it.periodKey }.size == periods.size)
        return goals to periods
    } catch (error: Exception) {
        throw BackupFormatException("Invalid goal schedule or history.", error)
    }
}

/** The goal types whose days ask for two different goals. The reader chooses one, and no met day is lost. */
internal suspend fun ProgressDao.goalConflicts(payload: BackupPayload): List<BackupConflict> {
    val local = goalRevisions().groupBy { it.goalType }
    return payload.goals.groupBy { it.goalType }.filter { (type, goals) -> goalsConflict(local[type].orEmpty(), goals) }
        .map { (type, _) -> BackupConflict("Goal", type, "Goal differs from backup.", BackupConflictKind.GOAL_EDIT) }
}

/** Adds the goals of the copy. Where both sides have a goal for the same days, [choice] decides which one stays. */
internal suspend fun ProgressDao.mergeGoals(
    payload: BackupPayload,
    choice: RestoreConflictChoice,
    now: Long = System.currentTimeMillis(),
    phoneZone: ZoneId = ZoneId.systemDefault(),
) {
    val day = ReadingRecords.dayEpoch(now, phoneZone)
    val localGoals = goalRevisions().groupBy { it.goalType }
    val localPeriods = goalPeriods().groupBy { it.goalType }
    val copyPeriods = payload.periods.groupBy { it.goalType }
    for ((type, goals) in payload.goals.groupBy { it.goalType }) {
        val phone = GoalTimeline(localGoals[type].orEmpty(), localPeriods[type].orEmpty())
        val copy = GoalTimeline(goals, copyPeriods[type].orEmpty())
        val latest = phone.revisions.lastOrNull { it.endEpochDayExclusive == null } ?: phone.revisions.lastOrNull()
        val period = GoalRules.start(type, GoalRules.today(type, latest?.zoneId ?: phoneZone.id, day, now))
        val restored = restoreGoals(phone, copy, useCopy = choice == RestoreConflictChoice.USE_BACKUP, period = period)
        if (restored != phone) replaceGoals(type, restored.revisions, restored.periods)
    }
}
