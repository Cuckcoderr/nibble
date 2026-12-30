package dev.readonmob.reader.text

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.backup.LocalBackupManager
import dev.readonmob.reader.backup.RestoreConflictChoice
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.ReadWordRangeEntity
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.ReadingActivityDayEntity
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.data.ReadingVisitCommit
import dev.readonmob.reader.data.WordRangeInput
import dev.readonmob.reader.library.LibraryViewModel
import dev.readonmob.reader.profile.ReadingRecords
import dev.readonmob.reader.profile.StreakStats
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ReadingActivityTransactionJvmTest {
    private val prefsName = "activity-tx-${UUID.randomUUID()}"
    private lateinit var application: Application
    private lateinit var database: ReaderDatabase
    private lateinit var dao: ReaderDao
    private lateinit var preferences: SharedPreferences
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Default)
        application = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(application, ReaderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = database.readerDao()
        preferences = application.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        tempDir = Files.createTempDirectory("readonmob-activity-tx").toFile()
    }

    @After
    fun tearDown() {
        database.close()
        preferences.edit().clear().commit()
        tempDir.deleteRecursively()
        Dispatchers.resetMain()
    }

    @Test
    fun repeatedFortyWordPassageAcrossDaysKeepsUniqueRunCreditAndDailyActivity() = runBlocking {
        val zone = ZoneId.systemDefault()
        val monday = LocalDate.of(2026, 6, 15)
        val tuesday = monday.plusDays(1)
        var now = monday.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()

        val book = seedIndexedBook(sentenceCount = 6, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()

        val reader = newViewModel(clock = { now })
        reader.open(book.id)
        val slide0 = reader.awaitReady()
        assertEquals(0, slide0.current.startWord)
        assertEquals(40, slide0.current.endWordExclusive)

        // Monday: earn credit for 40 words in 20 seconds.
        now += 20_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 40 }
        val runId = dao.readingRuns(book.id).single().id

        // Tuesday: return to the same 40-word passage and qualify again in 15 seconds.
        now = tuesday.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        reader.previous()
        val revisited = reader.awaitReady { it.current.startWord == 0 }
        assertEquals(40, revisited.current.endWordExclusive)

        now += 15_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 40 }

        assertEquals(listOf(ReadWordRangeEntity(runId, 0, 40)), dao.wordCredit(runId))
        assertEquals(40, dao.creditedWordCount(runId))
        assertEquals(35_000L, dao.readingRun(runId)?.activeMillis)

        val days = dao.allReadingActivityDays()
        assertEquals(
            listOf(
                ReadingActivityDayEntity(monday.toEpochDay(), activeMillis = 20_000L, creditedWords = 40),
                ReadingActivityDayEntity(tuesday.toEpochDay(), activeMillis = 15_000L, creditedWords = 40),
            ),
            days,
        )
        assertEquals(35_000L, days.sumOf { it.activeMillis })
        assertEquals(2, days.count { it.creditedWords > 0 })
        assertEquals(80, days.sumOf { it.creditedWords })
        assertEquals(
            StreakStats(currentDays = 2, longestDays = 2),
            ReadingRecords.calculateStreaks(days, todayEpoch = tuesday.toEpochDay()),
        )

        // Re-applying historical backup merge operations twice keeps totals unchanged.
        repeat(2) {
            dao.addWordCredit(runId, 0, 40)
            days.forEach { dao.mergeReadingActivityDay(it) }
        }
        assertEquals(40, dao.creditedWordCount(runId))
        assertEquals(days, dao.allReadingActivityDays())
        reader.close()
    }

    @Test
    fun aCorrectedClockDoesNotChangeTheReadingTime() = runBlocking {
        var wall = LocalDate.of(2026, 6, 15).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        var sinceBoot = 5_000L
        val book = seedIndexedBook(sentenceCount = 6, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()

        val reader = newViewModel(clock = { wall }, elapsed = { sinceBoot })
        reader.open(book.id)
        reader.awaitReady()

        // The phone clock is set 2 hours ahead while the passage is open.
        sinceBoot += 30_000L
        wall += 30_000L + 7_200_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 40 }
        val runId = dao.readingRuns(book.id).single().id
        assertEquals(30_000L, dao.readingRun(runId)?.activeMillis)

        // And 2 hours back.
        sinceBoot += 30_000L
        wall += 30_000L - 7_200_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 80 }
        assertEquals(60_000L, dao.readingRun(runId)?.activeMillis)
        assertEquals(80, dao.creditedWordCount(runId))
        reader.close()
    }

    @Test
    fun partialOverlapsCreditOnlyUncreditedWordsAndCoalesceDisjointRanges() = runBlocking {
        val zone = ZoneId.systemDefault()
        val day = LocalDate.of(2026, 6, 16)
        var now = day.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

        val book = seedIndexedBook(sentenceCount = 8, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()

        val reader = newViewModel(clock = { now })
        reader.open(book.id)
        val slide0 = reader.awaitReady() // [0, 40)
        assertEquals(0, slide0.current.startWord)
        assertEquals(40, slide0.current.endWordExclusive)

        // Credit [0, 40) on slide 0.
        now += 12_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 40 }
        val runId = dao.readingRuns(book.id).single().id
        assertEquals(40, dao.creditedWordCount(runId))

        // Return to word 0 quickly, then widen wordLimit to 60 so slide covers [0, 60) with only [40, 60) unread.
        reader.previous()
        val backAtStart = reader.awaitReady { it.current.startWord == 0 }
        reader.applySettings(backAtStart.settings.copy(wordLimit = 60))
        val widened = reader.awaitReady { it.settings.wordLimit == 60 }
        assertEquals(0, widened.current.startWord)
        assertEquals(60, widened.current.endWordExclusive)

        // 4s qualifies for the 20 unread words [40, 60) (threshold ~2.75s) while well below a 60-word threshold.
        now += 4_000L
        reader.next()
        val afterOverlap = reader.awaitReady { it.current.startWord == 60 }
        assertEquals(listOf(ReadWordRangeEntity(runId, 0, 60)), dao.wordCredit(runId))
        assertEquals(60, dao.creditedWordCount(runId))
        assertEquals(16_000L, dao.readingRun(runId)?.activeMillis)
        assertEquals(
            listOf(ReadingActivityDayEntity(day.toEpochDay(), activeMillis = 16_000L, creditedWords = 60)),
            dao.allReadingActivityDays(),
        )

        // Pre-credit middle subrange [80, 100) inside [60, 120) so uncredited ranges split into [60, 80) and [100, 120).
        reader.jumpToWord(120)
        reader.awaitReady { it.current.startWord == 120 }
        dao.addWordCredit(runId, 80, 100)
        reader.jumpToWord(60)
        val splitSlide = reader.awaitReady { it.current.startWord == 60 && it.current.endWordExclusive == 120 }
        assertEquals(60, splitSlide.current.startWord)
        assertEquals(120, splitSlide.current.endWordExclusive)

        now += 10_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 120 }
        assertEquals(listOf(ReadWordRangeEntity(runId, 0, 120)), dao.wordCredit(runId))
        assertEquals(120, dao.creditedWordCount(runId))
        assertEquals(26_000L, dao.readingRun(runId)?.activeMillis)
        assertEquals(
            listOf(ReadingActivityDayEntity(day.toEpochDay(), activeMillis = 26_000L, creditedWords = 100)),
            dao.allReadingActivityDays(),
        )
        assertEquals(60, afterOverlap.current.startWord)
        reader.close()
    }

    @Test
    fun midnightCrossingAttributesVisitToSettlingLocalDayAndIgnoresIdleAcrossMidnight() = runBlocking {
        val zone = ZoneId.of("America/New_York")
        val day1 = LocalDate.of(2026, 6, 17)
        val day2 = day1.plusDays(1)
        val day3 = day2.plusDays(1)
        var now = day1.atTime(23, 59, 30).atZone(zone).toInstant().toEpochMilli()

        val book = seedIndexedBook(sentenceCount = 8, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()

        val reader = newViewModel(clock = { now }, zoneId = { zone })
        reader.open(book.id)
        reader.awaitReady()

        // Settle slide 0 at 23:59:50 on Day 1.
        now += 20_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 40 }

        // Start slide 1 at 23:59:50 Day 1, finish reading across midnight at 00:00:10 Day 2.
        now += 20_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 80 }
        val runId = dao.readingRuns(book.id).single().id

        // Long idle across midnight into Day 3 must not pollute Day 3, run active time, or credited ranges.
        now = day3.atTime(2, 0).atZone(zone).toInstant().toEpochMilli()
        reader.next()
        reader.awaitReady { it.current.startWord == 120 }

        assertEquals(listOf(ReadWordRangeEntity(runId, 0, 80)), dao.wordCredit(runId))
        assertEquals(40_000L, dao.readingRun(runId)?.activeMillis)
        val days = dao.allReadingActivityDays()
        assertEquals(
            listOf(
                ReadingActivityDayEntity(day1.toEpochDay(), activeMillis = 20_000L, creditedWords = 40),
                ReadingActivityDayEntity(day2.toEpochDay(), activeMillis = 20_000L, creditedWords = 40),
            ),
            days,
        )
        assertEquals(
            StreakStats(currentDays = 2, longestDays = 2),
            ReadingRecords.calculateStreaks(days, todayEpoch = day2.toEpochDay()),
        )
        reader.close()
    }

    @Test
    fun rereadStartsFreshUniqueCreditWhilePreservingFirstRunAndAccumulatingDailyActivity() = runBlocking {
        val zone = ZoneId.systemDefault()
        val day1 = LocalDate.of(2026, 6, 18)
        val day2 = day1.plusDays(1)
        var now = day1.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()

        val book = seedIndexedBook(sentenceCount = 5, wordsPerSentence = 20) // 100 words: [0,40), [40,80), [80,100)
        preferences.edit().putInt("word_limit", 40).commit()

        val reader = newViewModel(clock = { now })
        reader.open(book.id)
        reader.awaitReady()

        now += 20_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 40 }

        now += 20_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 80 }

        reader.markAsFinished()
        reader.awaitReady { it.isFinished }
        val firstRun = dao.readingRuns(book.id).single()
        assertNotNull(firstRun.finishedAtMillis)
        assertEquals(80, dao.creditedWordCount(firstRun.id))
        assertEquals(40_000L, firstRun.activeMillis)

        // Start a reread on Day 2: fresh unique credit, first run preserved, daily activity continues.
        now = day2.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        reader.startReread()
        reader.awaitReady { !it.isFinished && it.current.startWord == 0 }

        now += 20_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 40 }

        // Qualified revisit of [0, 40) within the reread run keeps unique run credit at 40 and adds daily activity.
        reader.previous()
        reader.awaitReady { it.current.startWord == 0 }
        now += 15_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 40 }

        val runs = dao.readingRuns(book.id)
        assertEquals(2, runs.size)
        assertEquals(80, dao.creditedWordCount(runs[0].id))
        assertEquals(40_000L, runs[0].activeMillis)
        assertNotNull(runs[0].finishedAtMillis)

        assertEquals(40, dao.creditedWordCount(runs[1].id))
        assertEquals(35_000L, runs[1].activeMillis)
        assertNull(runs[1].finishedAtMillis)

        assertEquals(
            listOf(
                ReadingActivityDayEntity(day1.toEpochDay(), activeMillis = 40_000L, creditedWords = 80),
                ReadingActivityDayEntity(day2.toEpochDay(), activeMillis = 35_000L, creditedWords = 80),
            ),
            dao.allReadingActivityDays(),
        )
        reader.close()
    }

    @Test
    fun twoSlideGraceCommitsConfirmedRangesWhileKeepingUncertainTimeSeparateFromDailyTotals() = runBlocking {
        val zone = ZoneId.systemDefault()
        val day = LocalDate.of(2026, 6, 19)
        var now = day.atTime(14, 0).atZone(zone).toInstant().toEpochMilli()

        val book = seedIndexedBook(sentenceCount = 6, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()

        val reader = newViewModel(clock = { now })
        reader.open(book.id)
        reader.awaitReady()

        // Slide 0 [0, 40): 4.5s is uncertain (>= 70% of 5.5s threshold), so run active time updates but daily stays empty.
        now += 4_500L
        reader.next()
        reader.awaitReady { it.current.startWord == 40 }
        val runId = dao.readingRuns(book.id).single().id
        assertEquals(0, dao.creditedWordCount(runId))
        assertEquals(4_500L, dao.readingRun(runId)?.activeMillis)
        assertTrue(dao.allReadingActivityDays().isEmpty())

        // Slide 1 [40, 80): 8.0s qualifies directly with surplus, confirming Slide 0 via two-slide grace.
        now += 8_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 80 }

        assertEquals(listOf(ReadWordRangeEntity(runId, 0, 80)), dao.wordCredit(runId))
        assertEquals(80, dao.creditedWordCount(runId))
        assertEquals(12_500L, dao.readingRun(runId)?.activeMillis)
        assertEquals(
            listOf(ReadingActivityDayEntity(day.toEpochDay(), activeMillis = 8_000L, creditedWords = 80)),
            dao.allReadingActivityDays(),
        )
        reader.close()
    }

    @Test
    fun resizeSettlesQualifiedSlideCarriesPartialTimeAndDiscardsIdleVisit() = runBlocking {
        val zone = ZoneId.systemDefault()
        val day = LocalDate.of(2026, 6, 20)
        var now = day.atTime(11, 0).atZone(zone).toInstant().toEpochMilli()

        val book = seedIndexedBook(sentenceCount = 8, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()

        val reader = newViewModel(clock = { now })
        reader.open(book.id)
        val slide0 = reader.awaitReady() // [0, 40)

        // Qualified slide [0, 40) at 10s settles atomically on resize.
        now += 10_000L
        reader.applySettings(slide0.settings.copy(wordLimit = 20))
        val afterQualifiedResize = reader.awaitReady { it.settings.wordLimit == 20 }
        val runId = dao.readingRuns(book.id).single().id
        assertEquals(listOf(ReadWordRangeEntity(runId, 0, 40)), dao.wordCredit(runId))
        assertEquals(10_000L, dao.readingRun(runId)?.activeMillis)
        assertEquals(
            listOf(ReadingActivityDayEntity(day.toEpochDay(), activeMillis = 10_000L, creditedWords = 40)),
            dao.allReadingActivityDays(),
        )

        // Move to [40, 80) at wordLimit = 40, spend 3.5s (below threshold), shrink to 20 -> carries elapsed time.
        reader.applySettings(afterQualifiedResize.settings.copy(wordLimit = 40))
        reader.awaitReady { it.settings.wordLimit == 40 }
        reader.next()
        val slide1 = reader.awaitReady { it.current.startWord == 40 && it.current.endWordExclusive == 80 }
        val wpmBeforeCarry = preferences.getFloat("observed_wpm", 240f)

        now += 3_500L
        reader.applySettings(slide1.settings.copy(wordLimit = 20))
        val shrunk = reader.awaitReady { it.settings.wordLimit == 20 }
        assertEquals(40, shrunk.current.startWord)
        assertEquals(60, shrunk.current.endWordExclusive)
        assertEquals(40, dao.creditedWordCount(runId))

        now += 1_000L // Carried 3.5s + 1.0s = 4.5s >= 20-word threshold (~2.75s).
        reader.next()
        val slide2 = reader.awaitReady { it.current.startWord == 60 }
        assertEquals(listOf(ReadWordRangeEntity(runId, 0, 60)), dao.wordCredit(runId))
        assertEquals(14_500L, dao.readingRun(runId)?.activeMillis)
        assertEquals(
            listOf(ReadingActivityDayEntity(day.toEpochDay(), activeMillis = 14_500L, creditedWords = 60)),
            dao.allReadingActivityDays(),
        )
        assertEquals(wpmBeforeCarry, preferences.getFloat("observed_wpm", 240f), 0.001f)

        // Long idle on [60, 80) followed by resize discards idle visit cleanly.
        now += 300_000L
        reader.applySettings(slide2.settings.copy(wordLimit = 40))
        reader.awaitReady { it.settings.wordLimit == 40 }
        assertEquals(listOf(ReadWordRangeEntity(runId, 0, 60)), dao.wordCredit(runId))
        assertEquals(14_500L, dao.readingRun(runId)?.activeMillis)
        assertEquals(
            listOf(ReadingActivityDayEntity(day.toEpochDay(), activeMillis = 14_500L, creditedWords = 60)),
            dao.allReadingActivityDays(),
        )
        reader.close()
    }

    @Test
    fun simulatedTransactionFailureRollsBackRangesRunTimeDailyTotalsAndInMemoryState() = runBlocking {
        val zone = ZoneId.systemDefault()
        val day = LocalDate.of(2026, 6, 21)
        var now = day.atTime(15, 0).atZone(zone).toInstant().toEpochMilli()

        val book = seedIndexedBook(sentenceCount = 5, wordsPerSentence = 20) // 100 words
        preferences.edit().putInt("word_limit", 40).commit()

        val reader = newViewModel(clock = { now })
        reader.open(book.id)
        reader.awaitReady()
        val runId = dao.readingRuns(book.id).single().id

        // Inject a SQLite failure right on the daily activity write (after range & run time writes in a non-atomic flow).
        installDailyActivityFailureTrigger()
        now += 20_000L
        reader.next()
        val afterFailedCommit = reader.awaitReady { it.current.startWord == 40 }
        assertEquals(40, afterFailedCommit.current.startWord)

        // Atomicity check: zero partial writes survive in DB, and observed_wpm preference was not updated.
        assertTrue(dao.wordCredit(runId).isEmpty())
        assertEquals(0, dao.creditedWordCount(runId))
        assertEquals(0L, dao.readingRun(runId)?.activeMillis)
        assertTrue(dao.allReadingActivityDays().isEmpty())
        assertEquals(240f, preferences.getFloat("observed_wpm", 240f), 0.001f)

        // Clear the injected failure: next qualifying visit commits cleanly with only its own delta.
        dropDailyActivityFailureTrigger()
        now += 20_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 80 }

        assertEquals(listOf(ReadWordRangeEntity(runId, 40, 80)), dao.wordCredit(runId))
        assertEquals(40, dao.creditedWordCount(runId))
        assertEquals(20_000L, dao.readingRun(runId)?.activeMillis)
        assertEquals(
            listOf(ReadingActivityDayEntity(day.toEpochDay(), activeMillis = 20_000L, creditedWords = 40)),
            dao.allReadingActivityDays(),
        )

        // In-memory creditedWords must reflect only the 40 persisted words, not the rolled-back 40 words.
        reader.markAsFinished()
        val notYet = reader.awaitReady { it.completionFeedback == CompletionFeedback.NotYet }
        assertFalse(notYet.isFinished)
        assertNull(dao.readingRun(runId)?.finishedAtMillis)
        reader.close()
    }

    @Test
    fun simulatedTransactionFailureDuringMarkAsFinishedDoesNotFalselyCompleteBook() = runBlocking {
        val zone = ZoneId.systemDefault()
        val day = LocalDate.of(2026, 6, 22)
        var now = day.atTime(16, 0).atZone(zone).toInstant().toEpochMilli()

        val book = seedIndexedBook(sentenceCount = 5, wordsPerSentence = 20) // 100 words
        preferences.edit().putInt("word_limit", 40).commit()

        val reader = newViewModel(clock = { now })
        reader.open(book.id)
        reader.awaitReady()
        val runId = dao.readingRuns(book.id).single().id

        // Earn 40 words on slide 0 [0, 40).
        now += 20_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 40 }
        assertEquals(40, dao.creditedWordCount(runId))

        // Slide 1 [40, 80) would cross 80%, but the activity commit fails mid-transaction.
        installDailyActivityFailureTrigger()
        now += 20_000L
        reader.markAsFinished()
        val notYet = reader.awaitReady { it.completionFeedback == CompletionFeedback.NotYet }
        assertFalse(notYet.isFinished)
        assertNull(dao.readingRun(runId)?.finishedAtMillis)
        assertEquals(40, dao.creditedWordCount(runId))
        assertEquals(20_000L, dao.readingRun(runId)?.activeMillis)
        assertEquals(
            listOf(ReadingActivityDayEntity(day.toEpochDay(), activeMillis = 20_000L, creditedWords = 40)),
            dao.allReadingActivityDays(),
        )
        dropDailyActivityFailureTrigger()
        reader.close()
    }

    @Test
    fun daoRecordReadingVisitNormalizesOverlapsReportsAccurateDeltasAndRollsBackOnAnyMidTransactionFailure() = runBlocking {
        val book = BookEntity(
            id = "b".repeat(64),
            title = "Direct DAO Book",
            author = "Author",
            wordCount = 200,
            importedAtMillis = 1_000L,
        )
        val runId = UUID.randomUUID().toString()
        val day1 = LocalDate.of(2026, 6, 23).toEpochDay()
        val day2 = day1 + 1L
        dao.addBook(book)
        dao.addRun(ReadingRunEntity(id = runId, bookId = book.id, startedAtMillis = 1_000L))

        // Overlapping inputs in one visit must not double-count daily words or unique coverage.
        val first = dao.recordReadingVisit(
            runId = runId,
            creditedRanges = listOf(WordRangeInput(0, 40), WordRangeInput(20, 50)),
            activeDeltaMillis = 20_000L,
            dayEpoch = day1,
        )
        assertEquals(
            ReadingVisitCommit(
                newlyCreditedWords = 50,
                runActiveDeltaMillis = 20_000L,
                dailyActiveDeltaMillis = 20_000L,
                dailyWordActivityDelta = 50,
                dayEpoch = day1,
            ),
            first,
        )

        // Partial overlap against existing [0, 50): only 20 words are new to the run while 40 words qualified in the visit.
        val partial = dao.recordReadingVisit(
            runId = runId,
            creditedRanges = listOf(WordRangeInput(30, 70)),
            activeDeltaMillis = 15_000L,
            dayEpoch = day2,
        )
        assertEquals(
            ReadingVisitCommit(
                newlyCreditedWords = 20,
                runActiveDeltaMillis = 15_000L,
                dailyActiveDeltaMillis = 15_000L,
                dailyWordActivityDelta = 40,
                dayEpoch = day2,
            ),
            partial,
        )
        assertEquals(listOf(ReadWordRangeEntity(runId, 0, 70)), dao.wordCredit(runId))
        assertEquals(35_000L, dao.readingRun(runId)?.activeMillis)

        // Simulated SQLite failure on reading_runs UPDATE must roll back read_word_ranges too.
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_run_active_update
            BEFORE UPDATE ON reading_runs
            BEGIN
                SELECT RAISE(ABORT, 'Simulated run update failure');
            END;
            """.trimIndent(),
        )
        val runUpdateError = runCatching {
            dao.recordReadingVisit(
                runId = runId,
                creditedRanges = listOf(WordRangeInput(70, 110)),
                activeDeltaMillis = 18_000L,
                dayEpoch = day2,
            )
        }.exceptionOrNull()
        database.openHelper.writableDatabase.execSQL("DROP TRIGGER IF EXISTS fail_run_active_update")
        assertNotNull(runUpdateError)
        assertEquals(listOf(ReadWordRangeEntity(runId, 0, 70)), dao.wordCredit(runId))
        assertEquals(35_000L, dao.readingRun(runId)?.activeMillis)
        assertEquals(
            listOf(
                ReadingActivityDayEntity(day1, 20_000L, 50),
                ReadingActivityDayEntity(day2, 15_000L, 40),
            ),
            dao.allReadingActivityDays(),
        )

        // Invalid range or negative active time must fail without mutating any table.
        assertTrue(
            runCatching {
                dao.recordReadingVisit(runId, listOf(WordRangeInput(70, 90), WordRangeInput(190, 201)), 5_000L, day2)
            }.exceptionOrNull() is IllegalArgumentException,
        )
        assertTrue(
            runCatching {
                dao.recordReadingVisit(runId, emptyList(), -1L, day2)
            }.exceptionOrNull() is IllegalArgumentException,
        )
        assertEquals(listOf(ReadWordRangeEntity(runId, 0, 70)), dao.wordCredit(runId))
        assertEquals(35_000L, dao.readingRun(runId)?.activeMillis)
    }

    @Test
    fun aTurnThatIsClosedAtOnceKeepsItsCreditAndPlace() = runBlocking {
        var now = 1_000L
        val book = seedIndexedBook(sentenceCount = 6, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()
        val reader = newViewModel(clock = { now })
        reader.open(book.id)
        reader.awaitReady()
        now += 20_000L

        turnAndCloseWhileTheDatabaseIsBusy(reader)

        assertEquals(TextReaderState.Closed, reader.state.value)
        val run = dao.readingRuns(book.id).single()
        assertEquals(listOf(ReadWordRangeEntity(run.id, 0, 40)), dao.wordCredit(run.id))
        assertEquals(40, run.resumeWord)
    }

    @Test
    fun closingDuringATurnDoesNotBringBackTheOlderPlace() = runBlocking {
        var now = 1_000L
        val book = seedIndexedBook(sentenceCount = 6, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()
        val reader = newViewModel(clock = { now })
        reader.open(book.id)
        val opened = reader.awaitReady()
        requireNotNull(opened.timerHost).placeInView(opened.passageId, 30)
        now += 20_000L

        turnAndCloseWhileTheDatabaseIsBusy(reader)

        assertEquals(40, dao.readingRuns(book.id).single().resumeWord)
    }

    @Test
    fun closingWithAFullStorageKeepsTheAppOpen() = runBlocking {
        val book = seedIndexedBook(sentenceCount = 6, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()
        val reader = newViewModel(clock = { 1_000L })
        reader.open(book.id)
        val opened = reader.awaitReady()
        requireNotNull(opened.timerHost).placeInView(opened.passageId, 20)
        val before = dao.readingRuns(book.id).single().resumeWord
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_resume_update
            BEFORE UPDATE OF resumeWord ON reading_runs
            BEGIN
                SELECT RAISE(ABORT, 'Simulated full storage');
            END;
            """.trimIndent(),
        )

        val uncaught = AtomicReference<Throwable>()
        val oldHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> uncaught.set(error) }
        try {
            reader.close()
            withTimeout(5_000) { reader.viewModelScope.coroutineContext.job.children.toList().joinAll() }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(oldHandler)
        }

        assertNull(uncaught.get())
        assertEquals(TextReaderState.Closed, reader.state.value)
        assertEquals(before, dao.readingRuns(book.id).single().resumeWord)

        database.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_resume_update")
        reader.open(book.id)
        reader.awaitReady()
        reader.close()
    }

    /** Taps Next and at once Back, while another write keeps the turn waiting. Returns when all the reader's work is done. */
    private suspend fun turnAndCloseWhileTheDatabaseIsBusy(reader: TextReaderViewModel) {
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writer = thread {
            database.runInTransaction {
                held.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        }
        try {
            assertTrue(held.await(5, TimeUnit.SECONDS))
            reader.next()
            Thread.sleep(500)
            reader.close()
        } finally {
            release.countDown()
            writer.join(5_000)
        }
        withTimeout(5_000) { reader.viewModelScope.coroutineContext.job.children.toList().joinAll() }
    }

    @Test
    fun readingTimeSurvivesWhenAndroidClosesTheApp() = runBlocking {
        var now = 1_000L
        val zone = ZoneId.systemDefault()
        val book = seedIndexedBook(sentenceCount = 6, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()
        val died = newViewModel(clock = { now }, zoneId = { zone })
        died.open(book.id)
        val opened = died.awaitReady()
        now += 20_000L
        leaveTheApp(died, opened, book)

        // No close(): the process is gone, and a new one opens the book.
        newViewModel(clock = { now }, zoneId = { zone }).also { it.open(book.id) }.awaitReady()

        assertReadOnce(book, 20_000L, now, zone)
    }

    @Test
    fun comingBackToTheAppCountsAVisitOnce() = runBlocking {
        var now = 1_000L
        val zone = ZoneId.systemDefault()
        val book = seedIndexedBook(sentenceCount = 6, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()
        val reader = newViewModel(clock = { now }, zoneId = { zone })
        reader.open(book.id)
        val opened = reader.awaitReady()
        now += 10_000L
        leaveTheApp(reader, opened, book)
        assertTrue(preferences.contains(OpenVisitStore.KEY))

        now += 10_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 40 }
        assertFalse(preferences.contains(OpenVisitStore.KEY))
        assertReadOnce(book, 20_000L, now, zone)

        newViewModel(clock = { now }, zoneId = { zone }).also { it.open(book.id) }.awaitReady()
        assertReadOnce(book, 20_000L, now, zone)
    }

    @Test
    fun aNoteThatCouldNotBeRemovedIsNotCountedAgain() = runBlocking {
        var now = 1_000L
        val zone = ZoneId.systemDefault()
        val book = seedIndexedBook(sentenceCount = 6, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()
        val reader = newViewModel(clock = { now }, zoneId = { zone })
        reader.open(book.id)
        val opened = reader.awaitReady()
        now += 20_000L
        leaveTheApp(reader, opened, book)
        val note = preferences.getString(OpenVisitStore.KEY, null)
        reader.next()
        reader.awaitReady { it.current.startWord == 40 }

        // The storage was full, so the old note is still on the disk when the next process starts.
        preferences.edit().putString(OpenVisitStore.KEY, note).commit()
        newViewModel(clock = { now }, zoneId = { zone }).also { it.open(book.id) }.awaitReady()

        assertReadOnce(book, 20_000L, now, zone)
        assertFalse(preferences.contains(OpenVisitStore.KEY))
    }

    @Test
    fun closingABookOrOpeningAnotherLeavesNoNote() = runBlocking {
        var now = 1_000L
        val book = seedIndexedBook(sentenceCount = 6, wordsPerSentence = 20)
        val other = seedIndexedBook(sentenceCount = 6, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()
        val reader = newViewModel(clock = { now })
        reader.open(book.id)
        var opened = reader.awaitReady()
        now += 20_000L
        leaveTheApp(reader, opened, book)
        reader.close()
        assertFalse(preferences.contains(OpenVisitStore.KEY))

        reader.open(other.id)
        opened = reader.awaitReady()
        now += 20_000L
        leaveTheApp(reader, opened, other)
        assertTrue(preferences.contains(OpenVisitStore.KEY))
        reader.open(book.id)
        assertFalse(preferences.contains(OpenVisitStore.KEY))
        reader.awaitReady { it.bookId == book.id }
        reader.close()
    }

    @Test
    fun aClearedScreenLeavesItsNoteToTheNextOne() = runBlocking {
        var now = 1_000L
        val zone = ZoneId.systemDefault()
        val book = seedIndexedBook(sentenceCount = 6, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()
        val process = AtomicBoolean()
        val cleared = newViewModel(clock = { now }, zoneId = { zone }, noteRead = process)
        val store = ViewModelStore()
        ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T = requireNotNull(modelClass.cast(cleared))
            },
        )[TextReaderViewModel::class.java]
        cleared.open(book.id)
        val opened = cleared.awaitReady()
        now += 20_000L
        leaveTheApp(cleared, opened, book)

        store.clear()
        newViewModel(clock = { now }, zoneId = { zone }, noteRead = process).also { it.open(book.id) }.awaitReady()

        assertReadOnce(book, 20_000L, now, zone)
    }

    @Test
    fun aNoteOfAnUnknownRunDoesNoHarm() = runBlocking {
        val book = seedIndexedBook(sentenceCount = 6, wordsPerSentence = 20)
        val unknown = """{"run":"gone","runMillis":0,"day":1,"millis":5000,"ranges":[[0,40]]}"""
        for (note in listOf(unknown, "{damaged")) {
            preferences.edit().putString(OpenVisitStore.KEY, note).commit()
            val reader = newViewModel(clock = { 1_000L })
            reader.open(book.id)
            reader.awaitReady()
            assertFalse(preferences.contains(OpenVisitStore.KEY))
            reader.close()
        }
        assertTrue(dao.allReadingActivityDays().isEmpty())
    }

    @Test
    fun openReadingsReturnsOneActiveRunPerBookMatchingOpenedRun() = runBlocking {
        val book = seedIndexedBook(sentenceCount = 5, wordsPerSentence = 20)
        val run1 = ReadingRunEntity(UUID.randomUUID().toString(), book.id, startedAtMillis = 1_000L, resumeWord = 10, activeMillis = 5_000L)
        val run2 = ReadingRunEntity(UUID.randomUUID().toString(), book.id, startedAtMillis = 2_000L, resumeWord = 80, activeMillis = 9_000L)
        dao.addRun(run1)
        dao.addRun(run2)

        val open = database.progressDao().openReadings()
        assertEquals(1, open.size)
        assertEquals(80, open.single().place)
        assertEquals(2_000L, open.single().startedAtMillis)
    }

    @Test
    fun restoringPreC85BackupWithStaleUnfinishedRunKeepsWordCreditAcrossRepeats() = runBlocking {
        // Source DB has a pre-C85 state: unfinished run1 [0, 10) and finished run2 [20, 85).
        val book = seedIndexedBook(sentenceCount = 5, wordsPerSentence = 20)
        val run1 = ReadingRunEntity(UUID.randomUUID().toString(), book.id, startedAtMillis = 1_000L, resumeWord = 10, activeMillis = 5_000L)
        val run2 = ReadingRunEntity(UUID.randomUUID().toString(), book.id, startedAtMillis = 2_000L, finishedAtMillis = 5_000L, resumeWord = 85, activeMillis = 15_000L)
        dao.addRun(run1)
        dao.addRun(run2)
        dao.addWordCredit(run1.id, 0, 10)
        dao.addWordCredit(run2.id, 20, 85)

        val sourceManager = LocalBackupManager(application, database, preferences, libraryDirectory = File(tempDir, "src-lib"), noteRead = AtomicBoolean())
        val archive = File(tempDir, "pre-c85.zip")
        sourceManager.exportBackupToFile(archive, includeEpubs = false)

        // Restore onto an empty database, then restore a second time.
        val emptyDb = Room.inMemoryDatabaseBuilder(application, ReaderDatabase::class.java).allowMainThreadQueries().build()
        val emptyPrefs = application.getSharedPreferences("empty-${UUID.randomUUID()}", Context.MODE_PRIVATE)
        try {
            val emptyDao = emptyDb.readerDao()
            val targetManager = LocalBackupManager(application, emptyDb, emptyPrefs, libraryDirectory = File(tempDir, "dst-lib"), noteRead = AtomicBoolean())
            repeat(2) {
                val preview = targetManager.previewBackupFromFile(archive)
                targetManager.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING)
            }
            val restoredRuns = emptyDao.readingRuns(book.id)
            assertEquals(1, restoredRuns.size)
            val finishedRun = restoredRuns.single()
            assertEquals(run2.id, finishedRun.id)
            assertEquals(15_000L, finishedRun.activeMillis)
            assertEquals(
                listOf(ReadWordRangeEntity(run2.id, 0, 10), ReadWordRangeEntity(run2.id, 20, 85)),
                emptyDao.wordCredit(run2.id),
            )
            assertEquals(75, emptyDao.creditedWordCount(run2.id))
        } finally {
            emptyDb.close()
            emptyPrefs.edit().clear().commit()
        }
    }

    @Test
    fun shortPassageDoesNotStoreDefaultPaceAsLearnedSpeed() = runBlocking {
        var now = 1_000L
        val book = seedIndexedBook(sentenceCount = 1, wordsPerSentence = 5)
        assertFalse(preferences.contains(ReadingPace.KEY))

        val reader = newViewModel(clock = { now })
        reader.open(book.id)
        reader.awaitReady()
        now += 2_000L
        reader.close()
        withTimeout(5_000) {
            while (dao.creditedWordCount(dao.readingRuns(book.id).single().id) != 5) delay(20)
        }
        assertFalse("Short (<10 word) passage must not store default 240 WPM as learned", preferences.contains(ReadingPace.KEY))

        val longerBook = seedIndexedBook(sentenceCount = 3, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()
        val reader2 = newViewModel(clock = { now })
        reader2.open(longerBook.id)
        reader2.awaitReady()
        now += 12_000L
        reader2.next()
        reader2.awaitReady { it.current.startWord == 40 }
        assertTrue("Non-structural >=10 word passage must store learned speed", preferences.contains(ReadingPace.KEY))
        reader2.close()
    }

    @Test
    fun previewPassageSurvivesProcessRecreationViaSavedState() = runBlocking {
        var now = 1_000L
        val book = seedIndexedBook(sentenceCount = 10, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()

        val savedState = SavedStateHandle()
        val first = newViewModel(clock = { now }, savedState = savedState)
        first.open(book.id)
        first.awaitReady()
        first.next()
        first.awaitReady { it.current.startWord == 40 }
        first.openAtWord(book.id, 160)
        val preview = first.awaitReady { it.isPreview && it.current.startWord == 160 }
        assertTrue(preview.isPreview)

        // Simulate process death & recreation with the persisted SavedStateHandle.
        val restoredState = SavedStateHandle(savedState.keys().associateWith { savedState.get<Any?>(it) })
        val recreated = newViewModel(clock = { now }, savedState = restoredState)
        val restored = recreated.awaitReady()
        assertTrue("Preview mode must survive process recreation", restored.isPreview)
        assertEquals(160, restored.current.startWord)
        assertEquals(40, dao.readingRuns(book.id).single().resumeWord)

        // Returning to saved place clears the preview word so a later recreation opens normally.
        recreated.returnToSavedPlace()
        recreated.awaitReady { !it.isPreview && it.current.startWord == 40 }
        val normalState = SavedStateHandle(restoredState.keys().associateWith { restoredState.get<Any?>(it) })
        val afterReturn = newViewModel(clock = { now }, savedState = normalState)
        val normal = afterReturn.awaitReady()
        assertFalse(normal.isPreview)
        assertEquals(40, normal.current.startWord)
        afterReturn.close()
    }

    @Test
    fun finishingWithTwoUnfinishedRunsMergesThemAndIgnoresRestoredOlderUnfinishedRun() = runBlocking {
        var now = 10_000L
        val book = seedIndexedBook(sentenceCount = 5, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()

        val run1 = ReadingRunEntity(
            id = UUID.randomUUID().toString(),
            bookId = book.id,
            startedAtMillis = 1_000L,
            resumeWord = 10,
            activeMillis = 5_000L,
        )
        val run2 = ReadingRunEntity(
            id = UUID.randomUUID().toString(),
            bookId = book.id,
            startedAtMillis = 2_000L,
            resumeWord = 90,
            activeMillis = 15_000L,
        )
        dao.addRun(run1)
        dao.addRun(run2)
        dao.addWordCredit(run1.id, 0, 10)
        dao.addWordCredit(run2.id, 5, 85)

        // Export an older backup while run1 is still unfinished.
        val manager = LocalBackupManager(application, database, preferences, libraryDirectory = File(tempDir, "lib-r1"), noteRead = AtomicBoolean())
        val olderBackup = File(tempDir, "older-r1.zip")
        manager.exportBackupToFile(olderBackup, includeEpubs = false)

        val reader = newViewModel(clock = { now })
        reader.open(book.id)
        reader.awaitReady()
        reader.markAsFinished()
        val finished = reader.awaitReady { it.completionFeedback != null }
        val celebrated = finished.completionFeedback as CompletionFeedback.Celebrated
        assertEquals(1, celebrated.runNumber)

        val libraryBook = dao.observeLibraryBooks().first().single()
        assertTrue("Book must be finished after merging sibling unfinished runs", libraryBook.isFinished)
        val savedRun = dao.readingRuns(book.id).single()
        assertEquals(run2.id, savedRun.id)
        assertEquals(1_000L, savedRun.startedAtMillis)
        assertEquals(20_000L, savedRun.activeMillis)
        assertEquals(listOf(ReadWordRangeEntity(run2.id, 0, 85)), dao.wordCredit(run2.id))

        // Restoring the older backup must not bring run1 back to reopen the finished book.
        val preview = manager.previewBackupFromFile(olderBackup)
        manager.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING)
        assertTrue("Restored pre-finish run must not reopen book in Reading", dao.observeLibraryBooks().first().single().isFinished)
        reader.close()
        val reopened = newViewModel(clock = { now })
        reopened.open(book.id)
        assertTrue("Opening book must stay on finished run", reopened.awaitReady().isFinished)

        // Starting a real reread with a rolled-back clock still opens as unfinished.
        now = 500L
        reopened.startReread()
        assertFalse(reopened.awaitReady { !it.isFinished }.isFinished)
        assertFalse(dao.observeLibraryBooks().first().single().isFinished)
        reopened.close()
    }

    @Test
    fun lostVisitIsCommittedBeforeCompletionAndBackupWithoutOpeningABook() = runBlocking {
        var now = 1_000L
        val zone = ZoneId.systemDefault()
        val book = seedIndexedBook(sentenceCount = 5, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()

        val reader = newViewModel(clock = { now }, zoneId = { zone })
        reader.open(book.id)
        reader.awaitReady()
        now += 20_000L
        reader.next()
        val slide1 = reader.awaitReady { it.current.startWord == 40 }
        now += 20_000L
        leaveTheApp(reader, slide1, book)
        assertTrue(preferences.contains(OpenVisitStore.KEY))

        // Cold process: finish from Book Details without opening TextReaderViewModel.
        val library = LibraryViewModel.createForTest(
            application = application,
            dao = dao,
            placements = database.shelfPlacementDao(),
            clock = { now },
            preferences = preferences,
            noteRead = AtomicBoolean(),
        )
        library.openDetails(book.id)
        library.requestCompletion(book.id)
        val feedback = withTimeout(5_000) {
            library.bookDetails.first { it?.completionFeedback != null }!!.completionFeedback
        }
        assertTrue("Expected Celebrated after flushing lost visit, got $feedback", feedback is CompletionFeedback.Celebrated)
        assertFalse(preferences.contains(OpenVisitStore.KEY))

        // Cold process: backup export also flushes a lost visit before reading the database.
        val book2 = seedIndexedBook(sentenceCount = 5, wordsPerSentence = 20)
        val reader2 = newViewModel(clock = { now }, zoneId = { zone })
        reader2.open(book2.id)
        val opened2 = reader2.awaitReady()
        now += 20_000L
        leaveTheApp(reader2, opened2, book2)
        assertTrue(preferences.contains(OpenVisitStore.KEY))

        val manager = LocalBackupManager(application, database, preferences, libraryDirectory = File(tempDir, "lib"), noteRead = AtomicBoolean())
        val archive = File(tempDir, "backup.zip")
        manager.exportBackupToFile(archive, includeEpubs = false)
        assertFalse(preferences.contains(OpenVisitStore.KEY))
        val run2 = dao.readingRuns(book2.id).single()
        assertEquals(40, dao.creditedWordCount(run2.id))
        assertEquals(20_000L, run2.activeMillis)
    }

    @Test
    fun closingAndLeavingOrReopeningKeepsLastPassageVisit() = runBlocking {
        val gate = AtomicReference<CountDownLatch?>(null)
        val entered = AtomicReference<CountDownLatch?>(null)
        val txExecutor = Executors.newSingleThreadExecutor()
        val walDb = Room.databaseBuilder(application, ReaderDatabase::class.java, File(tempDir, "wal.db").path)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .setTransactionExecutor { task ->
                txExecutor.execute {
                    entered.get()?.countDown()
                    gate.get()?.await(5, TimeUnit.SECONDS)
                    task.run()
                }
            }
            .allowMainThreadQueries()
            .build()
        val walDao = walDb.readerDao()
        try {
            var now = 1_000L
            val book = seedIndexedBook(sentenceCount = 5, wordsPerSentence = 20, targetDao = walDao)
            preferences.edit().putInt("word_limit", 40).commit()

            // Part 1: closing a book and leaving the app right away keeps the last passage's credit and time.
            val leaving = newViewModel(clock = { now }, daoOverride = walDao)
            val store = ViewModelStore()
            ViewModelProvider(
                store,
                object : ViewModelProvider.Factory {
                    override fun <T : ViewModel> create(modelClass: Class<T>): T = requireNotNull(modelClass.cast(leaving))
                },
            )[TextReaderViewModel::class.java]
            leaving.open(book.id)
            leaving.awaitReady()
            now += 20_000L

            val leaveGate = CountDownLatch(1)
            val leaveEntered = CountDownLatch(1)
            gate.set(leaveGate)
            entered.set(leaveEntered)
            // Occupy the transaction thread so applySettled suspends while acquiring the transaction.
            txExecutor.execute { leaveEntered.countDown(); leaveGate.await(5, TimeUnit.SECONDS) }
            assertTrue(leaveEntered.await(5, TimeUnit.SECONDS))
            leaving.close()
            Thread.sleep(100)
            store.clear()
            gate.set(null)
            entered.set(null)
            leaveGate.countDown()
            withTimeout(2_000) {
                while (walDao.creditedWordCount(walDao.readingRuns(book.id).single().id) != 40) delay(20)
            }
            val runAfterLeave = walDao.readingRuns(book.id).single()
            assertEquals(40, walDao.creditedWordCount(runAfterLeave.id))
            assertEquals(20_000L, runAfterLeave.activeMillis)

            // Part 2: closing a book and reopening it at once sees the closed visit's credit and active time.
            val reader = newViewModel(clock = { now }, daoOverride = walDao)
            reader.open(book.id)
            reader.awaitReady()
            reader.next()
            reader.awaitReady { it.current.startWord == 40 }
            now += 20_000L

            val reopenGate = CountDownLatch(1)
            val reopenEntered = CountDownLatch(1)
            gate.set(reopenGate)
            entered.set(reopenEntered)
            reader.close()
            assertTrue(reopenEntered.await(5, TimeUnit.SECONDS))
            reader.open(book.id)
            Thread.sleep(200)
            gate.set(null)
            entered.set(null)
            reopenGate.countDown()
            reader.awaitReady()
            reader.markAsFinished()
            val finished = reader.awaitReady { it.completionFeedback != null }
            assertTrue(
                "Expected Celebrated after reopening immediately, got ${finished.completionFeedback}",
                finished.completionFeedback is CompletionFeedback.Celebrated,
            )
            reader.close()
        } finally {
            walDb.close()
            txExecutor.shutdownNow()
        }
    }

    /** What ON_STOP does. The word in view is saved after the note, so its arrival shows that both are done. */
    private suspend fun leaveTheApp(reader: TextReaderViewModel, shown: TextReaderState.Ready, book: BookEntity) {
        requireNotNull(shown.timerHost).placeInView(shown.passageId, 10)
        reader.keepPlaceInView()
        withTimeout(5_000) {
            while (dao.readingRuns(book.id).single().resumeWord != 10) delay(10)
        }
    }

    private suspend fun assertReadOnce(book: BookEntity, millis: Long, now: Long, zone: ZoneId) {
        val run = dao.readingRuns(book.id).single()
        assertEquals(listOf(ReadWordRangeEntity(run.id, 0, 40)), dao.wordCredit(run.id))
        assertEquals(millis, run.activeMillis)
        assertEquals(
            listOf(ReadingActivityDayEntity(ReadingRecords.dayEpoch(now, zone), activeMillis = millis, creditedWords = 40)),
            dao.allReadingActivityDays(),
        )
    }

    @Test
    fun aBookBegunWithAClockThatWasAheadCanBeFinished() = runBlocking {
        val right = LocalDate.of(2026, 6, 20).atTime(8, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        var now = right + 30L * 24 * 60 * 60 * 1_000
        val book = seedIndexedBook(sentenceCount = 5, wordsPerSentence = 20)
        preferences.edit().putInt("word_limit", 40).commit()
        val reader = newViewModel(clock = { now })
        reader.open(book.id)
        reader.awaitReady()
        now += 20_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 40 }
        now += 20_000L
        reader.next()
        reader.awaitReady { it.current.startWord == 80 }

        now = right
        reader.markAsFinished()
        reader.awaitReady { it.isFinished }
        val first = dao.readingRuns(book.id).single()
        assertTrue(requireNotNull(first.finishedAtMillis) >= first.startedAtMillis)

        now += 1_000L
        reader.startReread()
        reader.awaitReady { !it.isFinished && it.current.startWord == 0 }
        reader.close()
        val again = newViewModel(clock = { now })
        again.open(book.id)
        assertFalse(again.awaitReady().isFinished)
        assertEquals(2, dao.readingRuns(book.id).size)
        again.close()
    }

    private fun installDailyActivityFailureTrigger() {
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_daily_activity_insert
            BEFORE INSERT ON reading_activity_days
            BEGIN
                SELECT RAISE(ABORT, 'Simulated daily activity write failure');
            END;
            """.trimIndent(),
        )
    }

    private fun dropDailyActivityFailureTrigger() {
        database.openHelper.writableDatabase.execSQL("DROP TRIGGER IF EXISTS fail_daily_activity_insert")
    }

    private suspend fun seedIndexedBook(sentenceCount: Int, wordsPerSentence: Int, targetDao: ReaderDao = dao): BookEntity {
        val bookId = UUID.randomUUID().toString().replace("-", "").repeat(2)
        val totalWords = sentenceCount * wordsPerSentence
        val bookDir = File(tempDir, bookId).apply { check(mkdirs()) }

        val textBuilder = StringBuilder()
        val wordOffsets = JSONArray()
        val sentenceEnds = JSONArray()
        for (sentenceIndex in 0 until sentenceCount) {
            if (sentenceIndex > 0) textBuilder.append(' ')
            for (wordIndex in 0 until wordsPerSentence) {
                if (wordIndex > 0) textBuilder.append(' ')
                val start = textBuilder.length
                val token = if (wordIndex == 0) "Sentence${sentenceIndex + 1}" else "word${wordIndex + 1}"
                textBuilder.append(token)
                val end = textBuilder.length
                wordOffsets.put(JSONArray().put(start).put(end))
            }
            textBuilder.append('.')
            sentenceEnds.put(textBuilder.length)
        }

        val block = JSONObject()
            .put("kind", "paragraph")
            .put("text", textBuilder.toString())
            .put("wordStart", 0)
            .put("wordOffsets", wordOffsets)
            .put("sentenceEnds", sentenceEnds)
        File(bookDir, "section-0.json").writeText(JSONArray().put(block).toString())

        val section = JSONObject()
            .put("title", "Chapter 1")
            .put("wordStart", 0)
            .put("wordCount", totalWords)
            .put("blocks", "section-0.json")
        val index = JSONObject()
            .put("version", 1)
            .put("sections", JSONArray().put(section))
        File(bookDir, "index.json").writeText(index.toString())

        val book = BookEntity(
            id = bookId,
            title = "Activity Fixture",
            author = "Fixture Author",
            wordCount = totalWords,
            importedAtMillis = 1_000L,
        )
        targetDao.addBook(book)
        return book
    }

    private fun newViewModel(
        clock: () -> Long,
        elapsed: () -> Long = clock,
        zoneId: () -> ZoneId = ZoneId::systemDefault,
        noteRead: AtomicBoolean = AtomicBoolean(),
        daoOverride: ReaderDao = dao,
        savedState: SavedStateHandle = SavedStateHandle(),
    ): TextReaderViewModel = TextReaderViewModel.createForTest(
        application = application,
        savedState = savedState,
        dao = daoOverride,
        indexDirectoryFor = { id -> File(tempDir, id) },
        preferences = preferences,
        clock = clock,
        elapsed = elapsed,
        zoneId = zoneId,
        noteRead = noteRead,
    )

    private suspend fun TextReaderViewModel.awaitReady(
        predicate: (TextReaderState.Ready) -> Boolean = { true },
    ): TextReaderState.Ready = withTimeout(5_000) {
        state.first { current -> current is TextReaderState.Ready && predicate(current) } as TextReaderState.Ready
    }
}
