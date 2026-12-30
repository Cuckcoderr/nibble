package dev.readonmob.reader.text

import dev.readonmob.reader.data.ReadingRunEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class CompletionFeedbackModelJvmTest {
    private val bookId = "a".repeat(64)

    @Test
    fun evaluatesCompletionEligibilityAndPreventsDuplicateFinish() {
        // Brand-new book with no runs yet -> premature.
        assertEquals(
            CompletionEvaluation.Premature,
            evaluateCompletionRequest(runs = emptyList(), creditedWords = 0, totalBookWords = 100),
        )

        val activeFirst = ReadingRunEntity(id = "r1", bookId = bookId, startedAtMillis = 10L, activeMillis = 0L)
        // Below 80% threshold -> premature.
        assertEquals(
            CompletionEvaluation.Premature,
            evaluateCompletionRequest(runs = listOf(activeFirst), creditedWords = 79, totalBookWords = 100),
        )

        // At 80% with zero active time -> eligible, activeMillis is null (preserves Celebrated(1) equality).
        assertEquals(
            CompletionEvaluation.Eligible(runId = "r1", runNumber = 1, activeMillis = null),
            evaluateCompletionRequest(runs = listOf(activeFirst), creditedWords = 80, totalBookWords = 100),
        )

        // At 80% with recorded active time -> eligible with activeMillis preserved.
        val activeWithTime = activeFirst.copy(activeMillis = 1_200_000L)
        assertEquals(
            CompletionEvaluation.Eligible(runId = "r1", runNumber = 1, activeMillis = 1_200_000L),
            evaluateCompletionRequest(runs = listOf(activeWithTime), creditedWords = 80, totalBookWords = 100),
        )

        // Already finished -> AlreadyFinished (never downgrades to Premature or finishes twice).
        val finishedFirst = activeWithTime.copy(finishedAtMillis = 5_000L)
        assertEquals(
            CompletionEvaluation.AlreadyFinished,
            evaluateCompletionRequest(runs = listOf(finishedFirst), creditedWords = 0, totalBookWords = 100),
        )

        // Active reread at 80% with override active time -> runNumber = 2 with updated activeMillis.
        val activeReread = ReadingRunEntity(id = "r2", bookId = bookId, startedAtMillis = 6_000L, activeMillis = 60_000L)
        assertEquals(
            CompletionEvaluation.Eligible(runId = "r2", runNumber = 2, activeMillis = 4_200_000L),
            evaluateCompletionRequest(
                runs = listOf(finishedFirst, activeReread),
                creditedWords = 85,
                totalBookWords = 100,
                activeMillisOverride = 4_200_000L,
            ),
        )
    }

    @Test
    fun selectRunForSessionPreventsDuplicateActiveRunsOnReread() {
        val activeFirst = ReadingRunEntity(id = "r1", bookId = bookId, startedAtMillis = 10L)
        val finishedFirst = activeFirst.copy(finishedAtMillis = 500L)
        val activeReread = ReadingRunEntity(id = "r2", bookId = bookId, startedAtMillis = 600L)

        // First open with no runs -> create run 1.
        assertEquals(RunSelection.CreateNew(runNumber = 1), selectRunForSession(emptyList(), startNewRun = false))

        // Normal open on finished book -> reuse finished run 1 without starting a reread.
        assertEquals(
            RunSelection.Reuse(finishedFirst, runNumber = 1),
            selectRunForSession(listOf(finishedFirst), startNewRun = false),
        )

        // Deliberate reread on finished book -> create run 2.
        assertEquals(
            RunSelection.CreateNew(runNumber = 2),
            selectRunForSession(listOf(finishedFirst), startNewRun = true),
        )

        // Repeated reread tap when an active reread already exists -> reuse run 2 (no duplicate run).
        assertEquals(
            RunSelection.Reuse(activeReread, runNumber = 2),
            selectRunForSession(listOf(finishedFirst, activeReread), startNewRun = true),
        )

        // Accidental reread on unfinished first run -> reuse run 1 (no duplicate run).
        assertEquals(
            RunSelection.Reuse(activeFirst, runNumber = 1),
            selectRunForSession(listOf(activeFirst), startNewRun = true),
        )
    }

    @Test
    fun aRereadOpensAlthoughTheFirstReadingSeemsNewer() {
        val reread = ReadingRunEntity(id = "r2", bookId = bookId, startedAtMillis = 1_000L)
        val first = ReadingRunEntity(id = "r1", bookId = bookId, startedAtMillis = 5_000L, finishedAtMillis = 6_000L)
        // The order of ReaderDao.readingRuns.
        val runs = listOf(reread, first)

        assertEquals(RunSelection.Reuse(reread, runNumber = 2), selectRunForSession(runs, startNewRun = false))
        assertEquals(RunSelection.Reuse(reread, runNumber = 2), selectRunForSession(runs, startNewRun = true))
        assertEquals(
            CompletionEvaluation.Eligible(runId = "r2", runNumber = 2, activeMillis = null),
            evaluateCompletionRequest(runs = runs, creditedWords = 80, totalBookWords = 100),
        )
    }

    @Test
    fun celebratedDefaultActiveMillisMatchesLegacyEquality() {
        assertEquals(
            CompletionFeedback.Celebrated(1),
            CompletionFeedback.Celebrated(runNumber = 1, activeMillis = null),
        )
    }
}
