package dev.readonmob.reader.backup

import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.data.openedRun

/**
 * The reader's choice also decides about the place in a book when it stands in two different reading runs. No time is
 * stored for a place, so it moves into the run that the app opens. Runs, credit and times stay as they are.
 */
internal object ReadingPlaceMerge {
    /**
     * The run that the app opens after the merge, with the place it must take. Null if it keeps what it has. All three
     * lists hold the runs of one book: on the phone before the merge, in the copy, and on the phone after the merge.
     */
    fun runWithNewPlace(
        phoneRuns: List<ReadingRunEntity>,
        copyRuns: List<ReadingRunEntity>,
        mergedRuns: List<ReadingRunEntity>,
        choice: RestoreConflictChoice,
    ): ReadingRunEntity? {
        val opened = mergedRuns.openedRun()?.takeIf { it.finishedAtMillis == null } ?: return null
        // A run that the restore moves to another book takes its place with it.
        val stayed = phoneRuns.filter { run -> mergedRuns.any { it.id == run.id } }
        val phone = stayed.openedRun()?.place()
        val copy = copyPlace(stayed, copyRuns)
        val wanted = if (choice == RestoreConflictChoice.USE_BACKUP) copy ?: phone else phone ?: copy
        return if (wanted == null || wanted == opened.resumeWord) null else opened.copy(resumeWord = wanted)
    }

    internal data class MergedRuns(
        val skippedRunIds: Set<String>,
        /** Maps each skipped stale unfinished run ID to the book's latest finished run ID so its word credit is kept. */
        val staleRunTargetIds: Map<String, String>,
    )

    /** Merges incoming runs into [dao] and returns run IDs skipped because of conflict or a newer finish. */
    suspend fun mergeRuns(
        phoneRuns: List<ReadingRunEntity>,
        copyRuns: List<ReadingRunEntity>,
        conflictChoice: RestoreConflictChoice,
        dao: ReaderDao,
    ): MergedRuns {
        val phoneById = phoneRuns.associateBy { it.id }
        val copyById = copyRuns.associateBy { it.id }
        val effectivePhoneRuns = phoneRuns.filter { phone ->
            val incoming = copyById[phone.id]
            incoming == null || incoming.bookId == phone.bookId || conflictChoice == RestoreConflictChoice.KEEP_EXISTING
        }
        val effectiveCopyRuns = copyRuns.filter { copy ->
            val existing = phoneById[copy.id]
            existing == null || existing.bookId == copy.bookId || conflictChoice == RestoreConflictChoice.USE_BACKUP
        }
        val latestFinishedByBook = (effectivePhoneRuns + effectiveCopyRuns)
            .groupBy { it.bookId }
            .mapValues { (_, runs) -> latestFinishedRun(runs) }
        val skippedRunIds = HashSet<String>()
        val staleRunTargetIds = HashMap<String, String>()
        for (run in copyRuns) {
            val existing = dao.readingRun(run.id)
            val staleTarget = staleTarget(run, existing, latestFinishedByBook[run.bookId])
            when {
                staleTarget != null -> {
                    skippedRunIds.add(run.id)
                    staleRunTargetIds[run.id] = staleTarget.id
                }
                existing == null -> dao.replaceRun(run)
                existing.bookId != run.bookId -> {
                    if (conflictChoice == RestoreConflictChoice.USE_BACKUP) dao.replaceRun(run)
                    else skippedRunIds.add(run.id)
                }
                else -> {
                    val merged = existing.copy(
                        startedAtMillis = minOf(existing.startedAtMillis, run.startedAtMillis),
                        finishedAtMillis = listOfNotNull(existing.finishedAtMillis, run.finishedAtMillis).minOrNull(),
                        resumeWord = if (conflictChoice == RestoreConflictChoice.USE_BACKUP) {
                            run.resumeWord ?: existing.resumeWord
                        } else {
                            existing.resumeWord ?: run.resumeWord
                        },
                        activeMillis = maxOf(existing.activeMillis, run.activeMillis),
                    )
                    if (merged != existing) {
                        val preservedRanges = dao.wordCredit(run.id)
                        dao.replaceRun(merged)
                        preservedRanges.forEach { dao.addWordCredit(run.id, it.startWord, it.endWordExclusive) }
                    }
                }
            }
        }
        return MergedRuns(skippedRunIds, staleRunTargetIds)
    }

    /** Stores the places after the runs of the copy are merged. [phoneRuns] were read before that. */
    suspend fun apply(
        phoneRuns: List<ReadingRunEntity>,
        copyRuns: List<ReadingRunEntity>,
        choice: RestoreConflictChoice,
        dao: ReaderDao,
    ) {
        val onPhone = phoneRuns.groupBy { it.bookId }
        for ((bookId, runs) in copyRuns.groupBy { it.bookId }) {
            val moved = runWithNewPlace(onPhone[bookId].orEmpty(), runs, dao.readingRuns(bookId), choice) ?: continue
            dao.saveResume(moved.id, checkNotNull(moved.resumeWord))
        }
    }

    /** Two different runs with two different places. One run with two places is counted with the other runs. */
    suspend fun conflicts(copyRuns: List<ReadingRunEntity>, dao: ReaderDao): List<BackupConflict> {
        // A run ID that belongs to another book here is a conflict of its own.
        val existingById = copyRuns.associate { it.id to dao.readingRun(it.id) }
        val usable = copyRuns.filter { run -> existingById[run.id].let { it == null || it.bookId == run.bookId } }
        return usable.groupBy { it.bookId }.mapNotNull { (bookId, runs) ->
            val phoneRuns = dao.readingRuns(bookId)
            val latestFinished = latestFinishedRun(phoneRuns + runs)
            val nonStale = runs.filter { run -> staleTarget(run, existingById[run.id], latestFinished) == null }
            val phone = phoneRuns.openedRun()
            val copy = nonStale.openedRun()
            if (phone == null || copy == null || phone.id == copy.id) return@mapNotNull null
            val here = phone.place()
            val there = copyPlace(phoneRuns, nonStale)
            if (here == null || there == null || here == there) return@mapNotNull null
            BackupConflict("Reading position", copy.id, "Different saved reading positions.", BackupConflictKind.READING_POSITION)
        }
    }

    private fun latestFinishedRun(runs: Iterable<ReadingRunEntity>): ReadingRunEntity? =
        runs.filter { it.finishedAtMillis != null }
            .maxWithOrNull(compareBy<ReadingRunEntity> { it.finishedAtMillis }.thenBy { it.startedAtMillis }.thenBy { it.id })

    /** Returns the finished run that supersedes [run] if [run] is an unknown unfinished run from before it, else null. */
    private fun staleTarget(
        run: ReadingRunEntity,
        existingOnPhone: ReadingRunEntity?,
        latestFinished: ReadingRunEntity?,
    ): ReadingRunEntity? {
        if (existingOnPhone != null || run.finishedAtMillis != null || latestFinished == null) return null
        return latestFinished.takeIf { run.startedAtMillis <= checkNotNull(it.finishedAtMillis) }
    }

    private fun ReadingRunEntity.place() = if (finishedAtMillis == null) resumeWord else null

    private fun copyPlace(phoneRuns: List<ReadingRunEntity>, copyRuns: List<ReadingRunEntity>): Int? {
        val copy = copyRuns.openedRun() ?: return null
        // The phone has this reading but opens another one, so this place must not go into that one.
        val leftHere = copy.id != phoneRuns.openedRun()?.id && phoneRuns.any { it.id == copy.id }
        return if (leftHere) null else copy.place()
    }
}
