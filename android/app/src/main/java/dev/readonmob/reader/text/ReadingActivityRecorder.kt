package dev.readonmob.reader.text

import android.content.SharedPreferences
import android.util.Log
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReadingVisitCommit
import dev.readonmob.reader.data.WordRangeInput
import dev.readonmob.reader.profile.ReadingRecords
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal sealed interface VisitPersistenceResult {
    data object NoOp : VisitPersistenceResult
    data class Committed(val commit: ReadingVisitCommit) : VisitPersistenceResult
    data class Failed(val error: Exception) : VisitPersistenceResult
}

internal class ReadingActivityRecorder(
    private val dao: ReaderDao,
    private val preferences: SharedPreferences,
    private val observedWpmKey: String,
    private val clock: () -> Long,
    private val zoneId: () -> ZoneId,
) {
    fun currentDayEpoch(): Long = ReadingRecords.dayEpoch(clock(), zoneId())

    suspend fun settleAndPersist(
        creditTracker: ReadingCreditTracker,
        runId: String,
        isFinished: Boolean,
        transition: SlideTransition,
        onCommitted: (ReadingVisitCommit) -> Unit,
    ): Boolean {
        val (previousWpm, settled, dayEpoch) = synchronized(creditTracker) {
            Triple(creditTracker.observedWpm, creditTracker.settle(transition), currentDayEpoch())
        }
        return applySettled(creditTracker, runId, isFinished, settled, dayEpoch, previousWpm, onCommitted) &&
            settled.qualifiedCurrentSlide
    }

    suspend fun prepareResizeAndPersist(
        creditTracker: ReadingCreditTracker,
        runId: String,
        isFinished: Boolean,
        onCommitted: (ReadingVisitCommit) -> Unit,
    ): ResizeCarry {
        val (previousWpm, carry, dayEpoch) = synchronized(creditTracker) {
            Triple(creditTracker.observedWpm, creditTracker.prepareForResize(), currentDayEpoch())
        }
        carry.settled?.let { applySettled(creditTracker, runId, isFinished, it, dayEpoch, previousWpm, onCommitted) }
        return carry
    }

    suspend fun applySettled(
        creditTracker: ReadingCreditTracker?,
        runId: String,
        isFinished: Boolean,
        settled: SettledVisit,
        dayEpoch: Long,
        rollbackWpm: Double? = null,
        onCommitted: (ReadingVisitCommit) -> Unit = {},
    ): Boolean {
        if (isFinished) return true
        return when (val result = persist(runId, settled, dayEpoch)) {
            VisitPersistenceResult.NoOp -> true
            is VisitPersistenceResult.Committed -> {
                onCommitted(result.commit)
                true
            }
            is VisitPersistenceResult.Failed -> {
                if (creditTracker != null && rollbackWpm != null) {
                    synchronized(creditTracker) { creditTracker.reset(rollbackWpm) }
                }
                false
            }
        }
    }

    suspend fun persist(
        runId: String,
        settled: SettledVisit,
        dayEpoch: Long,
    ): VisitPersistenceResult {
        if (settled.creditedRanges.isEmpty() && settled.activeDeltaMillis <= 0L) {
            return VisitPersistenceResult.NoOp
        }
        val ranges = settled.creditedRanges.map { WordRangeInput(it.startWord, it.endWordExclusive) }
        val commit = try {
            dao.recordReadingVisit(
                runId = runId,
                creditedRanges = ranges,
                activeDeltaMillis = settled.activeDeltaMillis,
                dayEpoch = dayEpoch,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e("ReadOnMob", "Could not persist reading activity", error)
            return VisitPersistenceResult.Failed(error)
        }
        if (settled.paceUpdated) {
            withContext(Dispatchers.IO) {
                preferences.edit().putFloat(observedWpmKey, settled.observedWpm.toFloat()).apply()
            }
        }
        return VisitPersistenceResult.Committed(commit)
    }
}
