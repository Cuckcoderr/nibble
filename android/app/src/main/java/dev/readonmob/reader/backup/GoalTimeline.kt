package dev.readonmob.reader.backup

import dev.readonmob.reader.data.GoalPeriodEntity
import dev.readonmob.reader.data.GoalPeriodStates
import dev.readonmob.reader.data.GoalRevisionEntity
import dev.readonmob.reader.data.GoalTypeIds
import dev.readonmob.reader.data.ProgressDao
import dev.readonmob.reader.profile.GoalRules
import dev.readonmob.reader.profile.covers
import dev.readonmob.reader.profile.stays
import dev.readonmob.reader.profile.withPartId

/** The schedule and the history of one goal type. A period points at the revision that it was counted for. */
internal data class GoalTimeline(val revisions: List<GoalRevisionEntity>, val periods: List<GoalPeriodEntity>)

/** The same goal in two copies. Its first or last day may differ, because a later goal can end it or take days from it. */
private fun GoalRevisionEntity.isSameGoalAs(other: GoalRevisionEntity) =
    copy(startEpochDay = 0, endEpochDayExclusive = null) == other.copy(startEpochDay = 0, endEpochDayExclusive = null)

/** True if a day counts in the same way for both goals. The time zone matters only for books in a year. */
private fun GoalRevisionEntity.countsLike(other: GoalRevisionEntity) = target == other.target &&
    includeRereads == other.includeRereads && (goalType != GoalTypeIds.ANNUAL_BOOKS || zoneId == other.zoneId)

/** The goals of the copy that the phone does not have and that ask for days which the phone already uses. */
private fun clashes(phone: List<GoalRevisionEntity>, copy: List<GoalRevisionEntity>) = copy.flatMap { goal ->
    val twin = phone.find { it.id == goal.id }
    when {
        twin == null -> phone.filter { ProgressDao.revisionsOverlap(it, goal) }.map { it to goal }
        twin.isSameGoalAs(goal) && twin.startEpochDay == goal.startEpochDay -> emptyList()
        // An earlier restore can give the first days of the goal to another one.
        else -> {
            val firstDays = goal.copy(endEpochDayExclusive = minOf(goal.end, twin.startEpochDay))
            phone.filter { it.id == goal.id || ProgressDao.revisionsOverlap(it, firstDays) }.map { it to goal }
        }
    }
}

/** True if the copy cannot simply be added to the goals of this phone. */
internal fun goalsNeedJoining(phone: GoalTimeline, copy: GoalTimeline) = clashes(phone.revisions, copy.revisions).isNotEmpty() ||
    copy.periods.any { day -> (phone.revisions + copy.revisions).any { it.id == day.revisionId && day.startEpochDay !in it.startEpochDay..it.end } || phone.missesMet(day) } ||
    copy.revisions.any { goal -> phone.revisions.none { it.id == goal.id } && phone.periods.any { goal.covers(it.startEpochDay) } }

/** True if [day] of a copy is met, and this phone counts that day for another goal and has not met it. */
private fun GoalTimeline.missesMet(day: GoalPeriodEntity) = day.state == GoalPeriodStates.MET &&
    revisions.any { it.covers(day.startEpochDay) && it.id != day.revisionId } &&
    periods.none { it.startEpochDay == day.startEpochDay && it.state == GoalPeriodStates.MET }

/** True if the reader has to choose, because the two goals for the same days are different. */
internal fun goalsConflict(phone: List<GoalRevisionEntity>, copy: List<GoalRevisionEntity>) =
    clashes(phone, copy).any { (mine, theirs) -> !mine.countsLike(theirs) } || runsAfterTheStop(phone, copy)

/** The day on which the reader stopped the goal of this phone, or null if a goal runs or there never was one. */
private fun stopDay(phone: List<GoalRevisionEntity>): Long? {
    if (phone.isEmpty() || phone.any { it.endEpochDayExclusive == null }) return null
    // A day that a restore adds later has a goal without a length, so it does not move the stop.
    return phone.filter { it.startEpochDay < it.end }.maxOfOrNull { it.end } ?: phone.minOf { it.end }
}

/** True if the copy has a goal for a day on which the reader had stopped the goal of this phone. */
private fun runsAfterTheStop(phone: List<GoalRevisionEntity>, copy: List<GoalRevisionEntity>): Boolean {
    val stop = stopDay(phone) ?: return false
    return copy.any { it.end > stop && it.startEpochDay < it.end }
}

/**
 * The goals of this phone after a restore of [copy]. The goals of the copy win only if the reader was asked. [period] is
 * the first day of the current period of this goal type on this phone.
 */
internal fun restoreGoals(phone: GoalTimeline, copy: GoalTimeline, useCopy: Boolean, period: Long) =
    restoreSettled(phone.settled(), copy.settled(), useCopy, period)

private fun GoalTimeline.settled() = GoalRules.settle(revisions, periods).let { (goals, days) -> GoalTimeline(goals, days) }

/**
 * The reader chose a copy whose goal is stopped, so no goal of this phone may run from [cut] on. Every saved day stays,
 * and a goal that begins later is kept only for its saved days.
 */
private fun GoalTimeline.stoppedAt(cut: Long): GoalTimeline {
    val used = periods.map { it.revisionId }.toSet()
    return copy(revisions = revisions.mapNotNull { goal ->
        when {
            goal.end <= cut -> goal
            goal.startEpochDay < cut -> goal.copy(endEpochDayExclusive = cut)
            goal.id in used -> goal.copy(endEpochDayExclusive = goal.startEpochDay)
            else -> null
        }
    })
}

private fun restoreSettled(phone: GoalTimeline, copy: GoalTimeline, useCopy: Boolean, period: Long): GoalTimeline {
    val copyWins = useCopy && goalsConflict(phone.revisions, copy.revisions)
    val stop = if (copyWins) null else stopDay(phone.revisions)
    val copyStop = if (copyWins) stopDay(copy.revisions) else null
    // What this phone brings to the join. It has stopped too if the chosen copy has.
    val mine = if (copyStop == null) phone else phone.stoppedAt(maxOf(copyStop, period))
    // The day on which the copy stopped a goal must not stop another goal of this phone, or a goal that the phone keeps.
    val staying = if (copyWins) mine.revisions.filter { goal -> copy.revisions.none { it.id == goal.id } } else phone.revisions
    val periods = copy.periods.filterNot { day -> day.state == GoalPeriodStates.UNTRACKED && staying.any { it.covers(day.startEpochDay) } }
        // After the reader stopped the goal of this phone, a day of the copy counts only if it is met or has reading.
        .filter { day -> stop == null || day.startEpochDay < stop || day.stays || phone.revisions.any { it.covers(day.startEpochDay) } }
    val known = phone.revisions.map { it.id }.toSet()
    val goals = if (stop == null) copy.revisions else copy.revisions.map {
        if (it.id in known) it else it.copy(endEpochDayExclusive = minOf(it.end, maxOf(it.startEpochDay, stop)))
    }
    // A goal without a day and without history says nothing.
    val given = GoalTimeline(goals.filter { goal -> goal.startEpochDay != goal.end || periods.any { it.revisionId == goal.id } }, periods)
    return when {
        copyWins -> joinGoals(given, mine)
        goalsNeedJoining(phone, given) -> joinGoals(phone, given)
        else -> addGoals(phone, given)
    }
}

private fun addGoals(phone: GoalTimeline, copy: GoalTimeline): GoalTimeline {
    val known = phone.revisions.map { it.id }.toSet()
    val saved = phone.periods.associateBy { it.periodKey }
    fun GoalPeriodEntity.standsUnderItsGoal() = phone.revisions.any { it.id == revisionId && it.covers(startEpochDay) }
    // A goal of this phone counts its own days again.
    val added = copy.periods.filterNot { day -> phone.revisions.any { it.covers(day.startEpochDay) && it.id != day.revisionId } }.filter {
        val local = saved[it.periodKey]
        local == null || (local.state != GoalPeriodStates.MET && it.state == GoalPeriodStates.MET) ||
            (local.state == it.state && if (local.revisionId == it.revisionId) it.actual > local.actual else it.standsUnderItsGoal())
    }.associateBy { it.periodKey }
    return GoalTimeline(phone.revisions + copy.revisions.filter { it.id !in known }, phone.periods.filter { it.periodKey !in added } + added.values)
}

/**
 * Joins two timelines of one goal type. [chosen] keeps all its days. [other] fills the days that [chosen] leaves free.
 * A day that either side has met stays met, so a met day of [other] keeps its own goal for that day.
 * Joining the result with the same copy again changes nothing.
 */
internal fun joinGoals(chosen: GoalTimeline, other: GoalTimeline): GoalTimeline {
    val renamed = other.revisions.associate { goal ->
        val twin = chosen.revisions.find { it.id == goal.id }
        goal.id to if (twin == null || twin.isSameGoalAs(goal)) goal else goal.withPartId("${goal.target}|${goal.zoneId}|${goal.includeRereads}|${goal.createdAtMillis}")
    }
    val sources = chosen.revisions.associateBy { it.id }
    // A goal that both sides have is one source here. The chosen side says how long it runs.
    val otherSource = renamed.mapValues { (_, goal) -> sources[goal.id] ?: goal }
    val parts = ArrayList<Part>()
    chosen.revisions.mapTo(parts) { Part(it, it.startEpochDay, it.end) }
    // The day on which the reader stopped a goal is not free either.
    val stoppedDays = chosen.periods.filter { day -> parts.none { day.startEpochDay >= it.start && day.startEpochDay < it.end } }
        .map { Part(sources.getValue(it.revisionId), it.startEpochDay, it.endEpochDayExclusive) }
    val taken = (parts.filter { it.start < it.end } + stoppedDays).sortedBy { it.start }
    for (goal in otherSource.values.filter { it.id !in sources }) {
        if (goal.startEpochDay == goal.end) parts += Part(goal, goal.startEpochDay, goal.end) else parts += goal.freeParts(taken)
    }

    val rows = ArrayList<Pair<GoalPeriodEntity, GoalRevisionEntity>>()
    val chosenRows = chosen.periods.associateBy { it.startEpochDay }
    val otherRows = other.periods.associateBy { it.startEpochDay }
    val otherGoals = other.revisions.associateBy { it.id }
    val stopped = chosen.revisions.none { it.endEpochDayExclusive == null }
    for (day in (chosenRows.keys + otherRows.keys).sorted()) {
        val mine = chosenRows[day]?.let { it to sources.getValue(it.revisionId) }
        val theirs = otherRows[day]?.let { it to otherSource.getValue(it.revisionId) }
        val cover = parts.find { day >= it.start && day < it.end }
        // If both sides met the day, the goal that runs on it goes first.
        val row = if (cover != null && theirs?.first?.state == GoalPeriodStates.MET && mine?.second?.countsLike(cover.goal) == false &&
            theirs.second.countsLike(cover.goal)) theirs else better(mine, theirs)
        val (period, goal) = row
        val own = if (row === mine) goal else otherGoals.getValue(period.revisionId)
        when {
            // The chosen goal goes on where the other side stopped, so it counts this day itself.
            cover != null && row !== mine && period.state == GoalPeriodStates.UNTRACKED -> Unit
            cover != null && cover.goal.countsLike(goal) -> rows += period to cover.goal
            // A stopped day only needs its goal to end there.
            cover == null && (row === mine || period.state == GoalPeriodStates.UNTRACKED) -> {
                if (parts.none { it.goal.id == goal.id && it.end == day }) parts += Part(goal, day, day)
                rows += row
            }
            // Its goal had ended before it was met, so the day already stands beside the goal that ran then.
            cover != null && period.state == GoalPeriodStates.MET && !own.covers(day) -> {
                if (parts.none { it.goal.id == goal.id && day in it.start..it.end }) parts += Part(goal, day, day)
                rows += row
            }
            cover != null && period.state == GoalPeriodStates.MET -> {
                parts -= cover
                if (cover.start < day) parts += cover.copy(end = day)
                if (period.endEpochDayExclusive < cover.end) parts += cover.copy(start = period.endEpochDayExclusive)
                parts += Part(goal, day, period.endEpochDayExclusive)
                rows += row
            }
            cover == null -> {
                // After the stop no goal runs again, so the goal of this day has no length.
                parts += Part(goal, day, if (stopped || !own.covers(day)) day else period.endEpochDayExclusive)
                rows += row
            }
            // The chosen goal covers this day and counts it again.
        }
    }

    // A chosen goal that lost its first days keeps its ID and its start without a day. Otherwise the next restore sees another
    // start, and the same copy asks another question.
    chosen.revisions.filter { goal -> parts.none { it.goal.id == goal.id && it.start == goal.startEpochDay } }
        .mapTo(parts) { Part(it, it.startEpochDay, it.startEpochDay) }

    // What stays of a goal that the reader decided against gets a new ID. Under its own ID it would look like a goal that
    // this phone changed later, and the next restore of the same copy would not ask again.
    val decidedAgainst = otherSource.values.filter { goal ->
        goal.id !in sources && chosen.revisions.any { ProgressDao.revisionsOverlap(it, goal) && !it.countsLike(goal) }
    }.map { it.id }.toSet()
    // An earlier restore can have used the ID that a new part would get.
    val used = HashMap<String, GoalRevisionEntity>()
    val named = parts.groupBy { it.goal.id }.values.map { of ->
        of.sortedWith(compareBy({ it.start }, { it.end })).fold(ArrayList<Part>()) { joined, part ->
            val last = joined.lastOrNull()
            if (last != null && last.end == part.start) joined[joined.lastIndex] = last.copy(end = part.end) else joined += part
            joined
        }.mapIndexed { index, part ->
            val whole = part.start == part.goal.startEpochDay && part.end == part.goal.end
            part to (index == 0 && (whole || part.goal.id !in decidedAgainst))
        }
    }.flatten().sortedByDescending { (_, keepsId) -> keepsId }.map { (part, keepsId) ->
        val goal = part.goal.copy(startEpochDay = part.start, endEpochDayExclusive = part.end.takeIf { it != Long.MAX_VALUE })
        var named = if (keepsId) goal else goal.withPartId("${part.start}")
        while (used.getOrPut(named.id) { named } != named) named = named.withPartId("${part.start}|${part.end}")
        part to named
    }
    return GoalTimeline(
        // In a second restore the phone already has the part that holds a stopped day.
        revisions = named.map { it.second }.distinct().sortedWith(compareBy({ it.startEpochDay }, { it.id })),
        periods = rows.map { (period, goal) ->
            val day = period.startEpochDay
            val of = named.filter { (part, _) -> part.goal.id == goal.id && day >= part.start && day <= part.end }
            period.copy(revisionId = (of.find { day < it.first.end } ?: of.first()).second.id)
        },
    )
}

private data class Part(val goal: GoalRevisionEntity, val start: Long, val end: Long)

private val GoalRevisionEntity.end get() = endEpochDayExclusive ?: Long.MAX_VALUE

private fun GoalRevisionEntity.freeParts(taken: List<Part>): List<Part> = buildList {
    var from = startEpochDay
    for (part in taken) {
        if (part.start >= end) break
        if (part.start > from) add(Part(this@freeParts, from, part.start))
        from = maxOf(from, part.end)
    }
    if (from < end) add(Part(this@freeParts, from, end))
}

private fun better(
    mine: Pair<GoalPeriodEntity, GoalRevisionEntity>?,
    theirs: Pair<GoalPeriodEntity, GoalRevisionEntity>?,
): Pair<GoalPeriodEntity, GoalRevisionEntity> {
    if (mine == null || theirs == null) return checkNotNull(mine ?: theirs)
    val (a, b) = mine.first to theirs.first
    return when {
        a.state != b.state && b.state == GoalPeriodStates.MET -> theirs
        a.state == b.state && b.actual > a.actual && mine.second.countsLike(theirs.second) -> theirs
        else -> mine
    }
}
