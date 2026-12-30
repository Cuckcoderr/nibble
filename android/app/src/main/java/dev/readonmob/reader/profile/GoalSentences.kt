package dev.readonmob.reader.profile

import dev.readonmob.reader.data.GoalPeriodEntity
import dev.readonmob.reader.data.GoalRevisionEntity
import dev.readonmob.reader.data.GoalTypeIds.ANNUAL_BOOKS
import dev.readonmob.reader.data.GoalTypeIds.DAILY_TIME
import dev.readonmob.reader.data.GoalTypeIds.WEEKLY_DAYS

/** What the reader has set on the page and not saved. A null [target] means no goal. */
internal data class GoalDraft(val target: Int?, val rereads: Boolean)

internal data class WaitingGoal(val target: Int, val day: Long)

/**
 * One goal as the page shows it. [target] is the number in the sentence, and [chosen] the one the buttons go on from. They
 * differ only while a saved change waits. [amount] is in minutes, days or books. [stops] is true when Save ends the goal,
 * and [startsNow] when Save starts one in the running day, week or year. [rereads] is where the switch stands, and
 * [countsRereads] says whether [amount] has books read again: the running goal decides it, and the switch only without one.
 */
internal data class GoalView(
    val type: String,
    val target: Int?,
    val chosen: Int?,
    val saved: Int?,
    val amount: Long,
    val start: Long,
    val rereads: Boolean,
    val countsRereads: Boolean,
    val waiting: WaitingGoal?,
    val changed: Boolean,
    val stops: Boolean,
    val startsNow: Boolean,
)

internal data class GoalChange(val type: String, val target: Int?, val rereads: Boolean)

internal object GoalSentences {
    val types = listOf(DAILY_TIME, WEEKLY_DAYS, ANNUAL_BOOKS)
    const val MOST_COVERS = 30

    /**
     * Results of days, weeks and years that are over, newest first. A goal met today still counts as today's. A year is over
     * in the zone of its own goal, and also in that of the running year goal, so it never stands beside itself in [view].
     */
    fun past(data: Progress): List<GoalPeriodEntity> {
        val running = data.goals.lastOrNull { it.goalType == ANNUAL_BOOKS && it.endEpochDayExclusive == null }?.zoneId ?: data.zone.id
        return data.periods.filter { period ->
            fun over(zone: String) = period.endEpochDayExclusive <= GoalRules.today(period.goalType, zone, data.today, data.now)
            over(data.goals.firstOrNull { it.id == period.revisionId }?.zoneId ?: data.zone.id) && over(running)
        }.asReversed()
    }

    private fun step(type: String) = if (type == DAILY_TIME) 5 else 1

    fun most(type: String): Int = when (type) {
        DAILY_TIME -> 240
        WEEKLY_DAYS -> 7
        else -> 365
    }

    /** Null is below the first step and means no goal. */
    fun lower(type: String, value: Int?): Int? {
        val step = step(type)
        if (value == null) return null
        return (if (value % step == 0) value - step else value - value % step).takeIf { it >= step }
    }

    fun raise(type: String, value: Int?): Int = step(type).let { step -> (((value ?: 0) / step + 1) * step).coerceAtMost(most(type)) }

    fun lowered(view: GoalView) = GoalDraft(lower(view.type, view.chosen), view.rereads)

    /** A goal that was lowered away comes back as it was saved. */
    fun raised(view: GoalView) = GoalDraft(if (view.chosen == null && view.saved != null) view.saved else raise(view.type, view.chosen), view.rereads)

    fun view(data: Progress, type: String, draft: GoalDraft?): GoalView {
        val goals = data.goals.filter { it.goalType == type }
        val zone = goals.lastOrNull { it.endEpochDayExclusive == null }?.zoneId ?: data.zone.id
        val start = GoalRules.start(type, GoalRules.today(type, zone, data.today, data.now))
        val current = goals.firstOrNull { start >= it.startEpochDay && start < (it.endEpochDayExclusive ?: Long.MAX_VALUE) }
        val waiting = goals.firstOrNull { it.startEpochDay > start && it.startEpochDay != it.endEpochDayExclusive }
        val base = waiting ?: current
        val saved = GoalDraft(base?.target, base?.includeRereads ?: false)
        val chosen = draft ?: saved
        val changed = chosen.target != saved.target || (chosen.target != null && chosen.rereads != saved.rereads)
        // A year that is already over for its goals has a saved result. A new goal then starts next year.
        val over = data.periods.any { it.goalType == type && it.startEpochDay == start }
        val countsRereads = current?.includeRereads ?: (chosen.rereads && !over)
        val counted = GoalRevisionEntity("", type, type, chosen.target ?: 1, start, zoneId = zone, includeRereads = countsRereads, createdAtMillis = 0)
        val actual = data.totals.actual(counted, start)
        return GoalView(
            type = type,
            target = if (changed) chosen.target else current?.target,
            chosen = chosen.target,
            saved = saved.target,
            amount = if (type == DAILY_TIME) actual / ActivityFacts.MINUTE else actual,
            start = start,
            rereads = chosen.rereads,
            countsRereads = countsRereads,
            waiting = waiting?.takeIf { !changed }?.let { WaitingGoal(it.target, it.startEpochDay) },
            changed = changed,
            stops = changed && chosen.target == null,
            startsNow = changed && chosen.target != null && current == null && !over,
        )
    }

    fun changes(data: Progress, drafts: Map<String, GoalDraft>): List<GoalChange> = types.mapNotNull { type ->
        val draft = drafts[type] ?: return@mapNotNull null
        GoalChange(type, draft.target, draft.rereads).takeIf { view(data, type, draft).changed }
    }

    /** The books the year goal counts, in the order they were finished. */
    fun yearBooks(data: Progress, view: GoalView): List<ClassifiedFinish> {
        val zone = data.goals.lastOrNull { it.goalType == ANNUAL_BOOKS && it.endEpochDayExclusive == null }?.zoneId?.let(GoalRules::zoneOf) ?: data.zone
        val year = view.start until GoalRules.next(ANNUAL_BOOKS, view.start)
        return data.finishes.filter { (it.isFirstFinish || view.countsRereads) && ReadingRecords.dayEpoch(it.run.finishedAtMillis, zone) in year }
    }
}
