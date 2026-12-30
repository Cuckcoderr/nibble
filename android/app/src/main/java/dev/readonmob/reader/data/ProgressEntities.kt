package dev.readonmob.reader.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Stored goal type identifiers. Keep these strings stable; they appear in backups. */
object GoalTypeIds {
    const val DAILY_TIME = "daily_time"
    const val WEEKLY_DAYS = "weekly_days"
    const val ANNUAL_BOOKS = "annual_books"

    val all = setOf(DAILY_TIME, WEEKLY_DAYS, ANNUAL_BOOKS)
}

/** Stored states for finalized or completed goal periods. A current unmet period is never stored. */
object GoalPeriodStates {
    const val MET = "met"
    const val BELOW = "below"
    const val UNTRACKED = "untracked"

    val all = setOf(MET, BELOW, UNTRACKED)
}

/**
 * An immutable goal revision. Target changes end the current revision at a period boundary and
 * start a new one. [startEpochDay] and [endEpochDayExclusive] are local calendar days aligned to
 * the goal's period boundaries. [zoneId] is the reporting zone used for timestamp-based periods.
 */
@Entity(
    tableName = "goal_revisions",
    indices = [Index("familyId"), Index("goalType")],
)
data class GoalRevisionEntity(
    @PrimaryKey val id: String,
    val familyId: String,
    val goalType: String,
    val target: Int,
    val startEpochDay: Long,
    @ColumnInfo(defaultValue = "NULL") val endEpochDayExclusive: Long? = null,
    val zoneId: String,
    @ColumnInfo(defaultValue = "0") val includeRereads: Boolean = false,
    val createdAtMillis: Long,
)

/**
 * A met or finalized goal period. The `(familyId, periodKey)` primary key makes each completed
 * period award-once: replaying an event or restoring twice cannot create a second row.
 * [actual] uses milliseconds for daily time, days for weekly days and books for annual books.
 * [seen] is local-only and drives one quiet confirmation after the reading session.
 */
@Entity(
    tableName = "goal_periods",
    primaryKeys = ["familyId", "periodKey"],
    indices = [Index("revisionId"), Index("goalType")],
)
data class GoalPeriodEntity(
    val familyId: String,
    val periodKey: String,
    val revisionId: String,
    val goalType: String,
    val startEpochDay: Long,
    val endEpochDayExclusive: Long,
    val target: Int,
    val actual: Long,
    val state: String,
    @ColumnInfo(defaultValue = "NULL") val completedAtMillis: Long? = null,
    val updatedAtMillis: Long,
    @ColumnInfo(defaultValue = "1") val seen: Boolean = true,
)

/** One finished run with the book fields needed for classification and display. */
data class FinishedRunRow(
    val runId: String,
    val bookId: String,
    val startedAtMillis: Long,
    val finishedAtMillis: Long,
    val activeMillis: Long,
    val title: String,
    val author: String?,
    val wordCount: Int,
)
