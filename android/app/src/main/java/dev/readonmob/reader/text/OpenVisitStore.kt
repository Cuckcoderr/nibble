package dev.readonmob.reader.text

import android.content.SharedPreferences
import dev.readonmob.reader.data.ReaderDao
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Set once this process has looked for the note of an earlier one. */
internal val noteReadInThisProcess = AtomicBoolean()

/** Serializes the one-time check for a lost visit so opening a book, finishing, or backup waits for it. */
internal val lostVisitLock = Mutex()

internal suspend fun flushLostVisit(
    dao: ReaderDao,
    preferences: SharedPreferences,
    noteRead: AtomicBoolean = noteReadInThisProcess,
    lock: Mutex = lostVisitLock,
) {
    val recorder = ReadingActivityRecorder(dao, preferences, ReadingPace.KEY, System::currentTimeMillis, ZoneId::systemDefault)
    OpenVisitStore(preferences, noteRead, lock).addLostVisit(recorder) { dao.readingRun(it)?.activeMillis }
}

/**
 * A note of the open visit, for when Android closes the app behind the reader's back. It is not part of the database.
 * Every end of a visit must [forget] the note before it writes. The note also holds the reading time that the run had
 * without this visit. A run with another time has already counted it, so a note that could not be removed adds nothing.
 */
internal class OpenVisitStore(
    private val preferences: SharedPreferences,
    private val noteRead: AtomicBoolean,
    private val lock: Mutex = lostVisitLock,
) {
    internal class Note(val runId: String, val runMillis: Long, val dayEpoch: Long, val visit: SettledVisit)

    private var held = false

    /** Writes with commit(), because the process may die as soon as the app has left the screen. */
    fun keep(runId: String, runMillis: Long, dayEpoch: Long, visit: SettledVisit) {
        val ranges = JSONArray()
        visit.creditedRanges.forEach { ranges.put(JSONArray().put(it.startWord).put(it.endWordExclusive)) }
        val note = JSONObject().put(RUN, runId).put(RUN_MILLIS, runMillis).put(DAY, dayEpoch)
            .put(MILLIS, visit.activeDeltaMillis).put(RANGES, ranges)
        held = true
        preferences.edit().putString(KEY, note.toString()).commit()
    }

    /** Does nothing without a note, so that turning a passage costs no write. */
    fun forget() {
        if (!held) return
        held = false
        preferences.edit().remove(KEY).commit()
    }

    /** Reads and removes the note. Null when there is none, or when it cannot be read or removed. */
    fun take(): Note? {
        if (!preferences.contains(KEY)) return null
        val text = runCatching { preferences.getString(KEY, null) }.getOrNull()
        // A note that stays behind could be counted a second time.
        if (!preferences.edit().remove(KEY).commit()) return null
        return runCatching {
            val note = JSONObject(requireNotNull(text))
            val array = note.getJSONArray(RANGES)
            val ranges = List(array.length()) { WordRange(array.getJSONArray(it).getInt(0), array.getJSONArray(it).getInt(1)) }
            val visit = SettledVisit(
                outcome = if (ranges.isEmpty()) VisitOutcome.UNCERTAIN else VisitOutcome.READ,
                creditedRanges = ranges,
                activeDeltaMillis = note.getLong(MILLIS),
                observedWpm = ReadingCreditTracker.DEFAULT_WPM,
                // An old visit does not change the reader's pace.
                qualifiedCurrentSlide = false,
            )
            Note(note.getString(RUN), note.getLong(RUN_MILLIS), note.getLong(DAY), visit)
        }.getOrNull()
    }

    /** Adds the visit of an app that Android closed. Only the first check of the process looks for one. */
    suspend fun addLostVisit(recorder: ReadingActivityRecorder, savedRunMillis: suspend (runId: String) -> Long?) {
        lock.withLock {
            if (!noteRead.compareAndSet(false, true)) return
            withContext(NonCancellable) {
                take()?.takeIf { savedRunMillis(it.runId) == it.runMillis }?.let { recorder.persist(it.runId, it.visit, it.dayEpoch) }
            }
        }
    }

    /** The screen is gone for good, and its visit with it. The next book that opens may add the note. */
    fun leaveNote() {
        if (held) noteRead.set(false)
    }

    internal companion object {
        const val KEY = "open_visit"
        private const val RUN = "run"
        private const val RUN_MILLIS = "runMillis"
        private const val DAY = "day"
        private const val MILLIS = "millis"
        private const val RANGES = "ranges"
    }
}
