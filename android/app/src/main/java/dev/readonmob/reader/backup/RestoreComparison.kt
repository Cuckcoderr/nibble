package dev.readonmob.reader.backup

import dev.readonmob.reader.data.ReaderDatabase
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Read-only comparison details shown on the Restore screen ("Bring back a copy") before anything changes.
 */
internal data class RestoreComparison(
    val backupDateMillis: Long?,
    val marksAndNotesCount: Int,
    val localNoteConflictDatesMillis: List<Long>,
) {
    fun isNotesOnlyConflict(summary: BackupPreviewSummary): Boolean =
        summary.noteConflictCount > 0 && summary.totalConflictCount == summary.noteConflictCount
}

internal object RestoreComparisonBuilder {
    private const val MOST_NAMED_DAYS = 3

    /**
     * Builds a read-only comparison between the staged [preview] and the local [database].
     * Writes nothing to Room, SharedPreferences, or the library folder.
     */
    suspend fun build(
        preview: BackupPreview,
        database: ReaderDatabase,
    ): RestoreComparison = withContext(Dispatchers.IO) {
        val dao = database.readerDao()
        val noteDates = preview.conflicts
            .filter { it.type == BackupConflictKind.NOTE_EDIT }
            .mapNotNull { conflict -> dao.note(conflict.recordId)?.updatedAtMillis }
            .filter { it > 0L }
            .sorted()
        fromPayload(
            payload = preview.payload,
            localNoteConflictDatesMillis = noteDates,
            madeAtMillis = preview.madeAtMillis,
        )
    }

    /** Pure JVM-testable builder using pre-fetched local dates. */
    fun fromPayload(
        payload: BackupPayload,
        localNoteConflictDatesMillis: List<Long> = emptyList(),
        madeAtMillis: Long? = null,
    ): RestoreComparison {
        val marksCount = payload.notes.size + payload.highlights.count { it.noteId == null }
        return RestoreComparison(
            backupDateMillis = madeAtMillis,
            marksAndNotesCount = marksCount,
            localNoteConflictDatesMillis = localNoteConflictDatesMillis.filter { it > 0L }.sorted(),
        )
    }

    /** Formats a single timestamp as "14 December" (or "14 December 2025" if from another year). */
    fun formatDayMonth(
        millis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.ENGLISH,
        currentYear: Int = LocalDate.now(zone).year,
    ): String {
        val date = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        val pattern = if (date.year == currentYear) "d MMMM" else "d MMMM yyyy"
        return date.format(DateTimeFormatter.ofPattern(pattern, locale))
    }

    /** The newest day and the number of earlier days, or null if there are at most three days and all of them can be named. */
    fun newestAndEarlierDays(millisList: List<Long>, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Int>? {
        val days = millisList.filter { it > 0L }.map { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }.distinct().size
        return if (days <= MOST_NAMED_DAYS) null else millisList.max() to days - 1
    }

    /**
     * Formats local conflict edit dates into natural phrasing like "18 and 20 December",
     * deduplicating multiple edits on the same calendar day. A longer list has no room in its row, so [RestoreScreen]
     * shows [newestAndEarlierDays] for it.
     */
    fun formatDistinctDateList(
        millisList: List<Long>,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.ENGLISH,
        currentYear: Int = LocalDate.now(zone).year,
    ): String? {
        val dates = millisList
            .filter { it > 0L }
            .map { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
            .distinct()
            .sorted()
        if (dates.isEmpty()) return null
        fun year(date: LocalDate) = if (date.year == currentYear) "" else " yyyy"
        fun LocalDate.words(pattern: String) = format(DateTimeFormatter.ofPattern(pattern, locale))
        fun List<String>.inOneLine() = if (size == 1) single() else dropLast(1).joinToString(", ") + " and " + last()
        val first = dates.first()
        return if (dates.all { it.month == first.month && it.year == first.year }) {
            dates.map { it.dayOfMonth.toString() }.inOneLine() + " " + first.words("MMMM" + year(first))
        } else {
            dates.map { it.words("d MMMM" + year(it)) }.inOneLine()
        }
    }
}
