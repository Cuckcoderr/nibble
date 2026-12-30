package dev.readonmob.reader.text

import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.data.openedRun

internal sealed interface CompletionFeedback {
    data class Celebrated(val runNumber: Int, val activeMillis: Long? = null) : CompletionFeedback
    data object NotYet : CompletionFeedback
}

internal sealed interface CompletionEvaluation {
    data object AlreadyFinished : CompletionEvaluation
    data object Premature : CompletionEvaluation
    data class Eligible(
        val runId: String,
        val runNumber: Int,
        val activeMillis: Long?,
    ) : CompletionEvaluation
}

internal sealed interface RunSelection {
    data class Reuse(val run: ReadingRunEntity, val runNumber: Int) : RunSelection
    data class CreateNew(val runNumber: Int) : RunSelection
}

internal fun evaluateCompletionRequest(
    runs: List<ReadingRunEntity>,
    creditedWords: Int,
    totalBookWords: Int,
    activeMillisOverride: Long? = null,
): CompletionEvaluation {
    val activeRun = runs.openedRun() ?: return CompletionEvaluation.Premature
    if (activeRun.finishedAtMillis != null) return CompletionEvaluation.AlreadyFinished
    if (!ReadingCreditTracker.meetsCompletionThreshold(creditedWords, totalBookWords)) {
        return CompletionEvaluation.Premature
    }
    val rawActiveMillis = activeMillisOverride ?: activeRun.activeMillis
    return CompletionEvaluation.Eligible(
        runId = activeRun.id,
        runNumber = runs.count { it.finishedAtMillis != null } + 1,
        activeMillis = rawActiveMillis.takeIf { it > 0L },
    )
}

internal fun selectRunForSession(
    existingRuns: List<ReadingRunEntity>,
    startNewRun: Boolean,
): RunSelection {
    val opened = existingRuns.openedRun() ?: return RunSelection.CreateNew(runNumber = 1)
    val finishedCount = existingRuns.count { it.finishedAtMillis != null }
    if (startNewRun) {
        return if (opened.finishedAtMillis == null) {
            RunSelection.Reuse(opened, runNumber = finishedCount + 1)
        } else {
            RunSelection.CreateNew(runNumber = finishedCount + 1)
        }
    }
    return RunSelection.Reuse(opened, runNumber = if (opened.finishedAtMillis == null) finishedCount + 1 else finishedCount)
}
