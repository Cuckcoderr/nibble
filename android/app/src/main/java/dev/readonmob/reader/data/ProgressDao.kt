package dev.readonmob.reader.data

import dev.readonmob.reader.profile.GoalRules
import dev.readonmob.reader.profile.OpenReading
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** One validated set of goal schedule edits applied atomically. */
data class GoalScheduleWrite(
    val deleteFutureRevisionIds: List<String> = emptyList(),
    /** The new end of each revision. Null lets it go on without an end. */
    val endRevisions: Map<String, Long?> = emptyMap(),
    val insertRevision: GoalRevisionEntity? = null,
    val upsertPeriods: List<GoalPeriodEntity> = emptyList(),
)

data class BookTitleRow(val id: String, val title: String, val unfinished: Boolean)
data class BookName(val bookId: String, val title: String, val author: String?, val words: Int)
data class CreditRow(val bookId: String, val startWord: Int, val endWordExclusive: Int)

/** Typed aggregates and goal storage for Profile. */
@Dao
abstract class ProgressDao {
    @Query("SELECT * FROM goal_revisions ORDER BY goalType, startEpochDay, createdAtMillis, id")
    abstract suspend fun goalRevisions(): List<GoalRevisionEntity>

    @Query("SELECT * FROM goal_periods ORDER BY startEpochDay, goalType, familyId")
    abstract suspend fun goalPeriods(): List<GoalPeriodEntity>

    @Query("UPDATE goal_periods SET seen = 1 WHERE familyId = :family AND periodKey = :key")
    abstract suspend fun markPeriodSeen(family: String, key: String)

    @Query("SELECT id, title, EXISTS(SELECT 1 FROM reading_runs WHERE bookId = books.id AND finishedAtMillis IS NULL) AS unfinished FROM books ORDER BY title")
    abstract fun bookTitles(): Flow<List<BookTitleRow>>

    @Query(
        """
        SELECT r.id AS runId, r.bookId AS bookId, r.startedAtMillis AS startedAtMillis,
            r.finishedAtMillis AS finishedAtMillis, r.activeMillis AS activeMillis,
            b.title AS title, b.author AS author, b.wordCount AS wordCount
        FROM reading_runs r JOIN books b ON b.id = r.bookId
        WHERE r.finishedAtMillis IS NOT NULL
        ORDER BY r.finishedAtMillis, r.id
        """,
    )
    abstract suspend fun finishedRuns(): List<FinishedRunRow>

    @Query(
        """
        SELECT b.id AS bookId, b.title AS title, b.author AS author, b.wordCount AS words,
            r.startedAtMillis AS startedAtMillis, r.activeMillis AS activeMillis, r.resumeWord AS place
        FROM reading_runs r JOIN books b ON b.id = r.bookId
        WHERE r.id = (
            SELECT r2.id FROM reading_runs r2
            WHERE r2.bookId = b.id AND r2.finishedAtMillis IS NULL
            ORDER BY r2.startedAtMillis DESC, r2.id DESC
            LIMIT 1
        )
        """,
    )
    abstract suspend fun openReadings(): List<OpenReading>

    @Query("SELECT COUNT(DISTINCT bookId) FROM reading_runs WHERE activeMillis > 0")
    abstract suspend fun booksWithTime(): Int

    @Query("SELECT id AS bookId, title, author, wordCount AS words FROM books")
    abstract suspend fun bookNames(): List<BookName>

    @Query(
        """
        SELECT r.bookId AS bookId, w.startWord AS startWord, w.endWordExclusive AS endWordExclusive
        FROM read_word_ranges w JOIN reading_runs r ON r.id = w.runId ORDER BY r.bookId, w.startWord
        """,
    )
    abstract suspend fun creditRanges(): List<CreditRow>

    @Query("SELECT * FROM reading_activity_days ORDER BY dayEpoch")
    abstract suspend fun activityDays(): List<ReadingActivityDayEntity>

    /** Applies a planned schedule change after validating type, target bounds and overlap. */
    @Transaction
    open suspend fun applyGoalSchedule(write: GoalScheduleWrite) {
        val goals = goalRevisions()
        for ((id, end) in write.endRevisions) {
            val revision = requireNotNull(goals.find { it.id == id }) { "Unknown goal revision." }
            require(end == null || end <= (revision.endEpochDayExclusive ?: Long.MAX_VALUE)) { "A closed revision cannot be extended." }
        }
        val (changed, days) = GoalRules.apply(write, goals, goalPeriods())
        val touched = write.deleteFutureRevisionIds + write.endRevisions.keys + listOfNotNull(write.insertRevision?.id) + write.upsertPeriods.map { it.revisionId }
        for (type in (goals + changed).filter { it.id in touched }.map { it.goalType }.distinct()) {
            replaceGoals(type, changed.filter { it.goalType == type }, days.filter { it.goalType == type })
        }
    }

    @Transaction
    open suspend fun upsertGoalPeriods(periods: List<GoalPeriodEntity>) {
        if (periods.isEmpty()) return
        val revisions = goalRevisions().associateBy { it.id }
        periods.forEach {
            val revision = revisions.getValue(it.revisionId)
            require(revision.familyId == it.familyId && revision.target == it.target)
            require(it.startEpochDay >= revision.startEpochDay)
            require(it.startEpochDay <= (revision.endEpochDayExclusive ?: Long.MAX_VALUE))
            require(GoalRules.start(it.goalType, it.startEpochDay) == it.startEpochDay)
            upsertGoalPeriod(validatePeriod(it))
        }
    }

    /** Replaces the schedule and history of one goal type, after a restore or a change of the goal. */
    @Transaction
    open suspend fun replaceGoals(type: String, revisions: List<GoalRevisionEntity>, periods: List<GoalPeriodEntity>) {
        require(revisions.all { it.goalType == type } && periods.all { it.goalType == type })
        val running = revisions.map(::validateRevision).filter { it.startEpochDay != it.endEpochDayExclusive }.sortedBy { it.startEpochDay }
        require(running.zipWithNext().none { (a, b) -> revisionsOverlap(a, b) }) { "Only one goal of each type can be active for a period." }
        deletePeriodsOf(type)
        deleteRevisionsOf(type)
        revisions.forEach { insertRevision(it) }
        upsertGoalPeriods(periods)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun upsertGoalPeriod(period: GoalPeriodEntity)

    @Insert
    protected abstract suspend fun insertRevision(revision: GoalRevisionEntity)

    @Query("DELETE FROM goal_revisions WHERE goalType = :type")
    protected abstract suspend fun deleteRevisionsOf(type: String)

    @Query("DELETE FROM goal_periods WHERE goalType = :type")
    protected abstract suspend fun deletePeriodsOf(type: String)

    companion object {
        private val uuidPattern = Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")
        private val familyPattern = Regex("[a-z0-9_.-]{1,64}")
        private val periodKeyPattern = Regex("(day|week|year):[0-9-]{4,10}")
        /** A region such as Europe/Paris, Z, or an offset such as +05:30, alone or after UTC, GMT or UT. */
        private val zoneNamePattern = Regex("""Z|[A-Za-z][A-Za-z0-9~/._+-]+|(UTC|GMT|UT)?[+-]\d{1,2}(:?\d\d){0,2}""")
        const val MAX_TARGET = 365
        /** A phone whose clock starts at 1970 is a day behind it west of Greenwich. */
        const val MIN_EPOCH_DAY = -1L
        val MAX_EPOCH_DAY = java.time.LocalDate.of(9999, 12, 31).toEpochDay()

        fun revisionsOverlap(a: GoalRevisionEntity, b: GoalRevisionEntity): Boolean {
            val aEnd = a.endEpochDayExclusive ?: Long.MAX_VALUE
            val bEnd = b.endEpochDayExclusive ?: Long.MAX_VALUE
            return a.startEpochDay < bEnd && b.startEpochDay < aEnd && a.startEpochDay < aEnd && b.startEpochDay < bEnd
        }

        fun validateRevision(revision: GoalRevisionEntity): GoalRevisionEntity {
            require(revision.id.matches(uuidPattern)) { "Goal revision ID must be a lowercase UUID." }
            require(revision.familyId.matches(familyPattern)) { "Invalid goal family." }
            require(revision.goalType in GoalTypeIds.all) { "Unknown goal type." }
            // Only the form is checked, because a copy from a newer phone can name a zone that this one does not know yet.
            require(revision.zoneId.matches(zoneNamePattern)) { "Invalid goal time zone." }
            require(revision.goalType == revision.familyId)
            require(!revision.includeRereads || revision.goalType == GoalTypeIds.ANNUAL_BOOKS)
            require(GoalRules.start(revision.goalType, revision.startEpochDay) == revision.startEpochDay)
            revision.endEpochDayExclusive?.let { require(GoalRules.start(revision.goalType, it) == it) }
            val limit = when (revision.goalType) {
                GoalTypeIds.DAILY_TIME -> 240
                GoalTypeIds.WEEKLY_DAYS -> 7
                else -> MAX_TARGET
            }
            require(revision.target in 1..limit) { "Goal target is out of range." }
            require(revision.startEpochDay in 0..MAX_EPOCH_DAY) { "Goal start is out of range." }
            val end = revision.endEpochDayExclusive
            require(end == null || end in revision.startEpochDay..MAX_EPOCH_DAY) { "Goal end is out of range." }
            require(revision.zoneId.isNotBlank() && revision.zoneId.length <= 64) { "Invalid goal time zone." }
            require(revision.createdAtMillis >= 0L) { "Invalid goal creation time." }
            return revision
        }

        fun validatePeriod(period: GoalPeriodEntity): GoalPeriodEntity {
            require(period.familyId.matches(familyPattern)) { "Invalid goal family." }
            require(period.periodKey.matches(periodKeyPattern)) { "Invalid goal period key." }
            require(period.revisionId.matches(uuidPattern)) { "Invalid goal revision reference." }
            require(period.goalType in GoalTypeIds.all) { "Unknown goal type." }
            require(period.state in GoalPeriodStates.all) { "Unknown goal period state." }
            require(period.target in 1..MAX_TARGET && period.actual >= 0L) { "Goal period values are out of range." }
            require(period.startEpochDay in 0 until period.endEpochDayExclusive && period.endEpochDayExclusive <= MAX_EPOCH_DAY + 1) {
                "Goal period boundaries are invalid."
            }
            require(period.completedAtMillis == null || period.completedAtMillis >= 0L) { "Invalid completion time." }
            require(period.updatedAtMillis >= 0 && period.familyId == period.goalType)
            require(period.periodKey == GoalRules.key(period.goalType, period.startEpochDay))
            require(period.endEpochDayExclusive == GoalRules.next(period.goalType, period.startEpochDay))
            require((period.state == "met") == (period.completedAtMillis != null))
            require((period.state == "met") == (period.actual >= GoalRules.threshold(period.goalType, period.target)))
            require(period.goalType != GoalTypeIds.WEEKLY_DAYS || period.actual <= 7)
            return period
        }
    }
}
