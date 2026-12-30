package dev.readonmob.reader.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.profile.ReadingRecords
import dev.readonmob.reader.profile.StreakStats
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class ReadingActivityTransactionTest {
    private val databaseName = "reader.db"
    private lateinit var context: Context
    private lateinit var database: ReaderDatabase
    private lateinit var dao: ReaderDao

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        database = ReaderDatabase.open(context, databaseName)
        dao = database.readerDao()
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(databaseName)
    }

    @Test
    fun commitsReferenceRevisitExampleAtomicallyAndRollsBackOnMidTransactionFailure() = runBlocking {
        val book = BookEntity("d".repeat(64), "Reference Book", "Author", wordCount = 120, importedAtMillis = 100L)
        val runId = UUID.randomUUID().toString()
        val monday = LocalDate.of(2026, 6, 15).toEpochDay()
        val tuesday = monday + 1L
        dao.addBook(book)
        dao.addRun(ReadingRunEntity(id = runId, bookId = book.id, startedAtMillis = 100L))

        val day1 = dao.recordReadingVisit(runId, listOf(WordRangeInput(0, 40)), 20_000L, monday)
        assertEquals(ReadingVisitCommit(40, 20_000L, 20_000L, 40, monday), day1)

        val day2 = dao.recordReadingVisit(runId, listOf(WordRangeInput(0, 40)), 15_000L, tuesday)
        assertEquals(ReadingVisitCommit(0, 15_000L, 15_000L, 40, tuesday), day2)

        assertEquals(listOf(ReadWordRangeEntity(runId, 0, 40)), dao.wordCredit(runId))
        assertEquals(35_000L, dao.readingRun(runId)?.activeMillis)
        val days = dao.allReadingActivityDays()
        assertEquals(
            listOf(
                ReadingActivityDayEntity(monday, 20_000L, 40),
                ReadingActivityDayEntity(tuesday, 15_000L, 40),
            ),
            days,
        )
        assertEquals(StreakStats(2, 2), ReadingRecords.calculateStreaks(days, todayEpoch = tuesday))

        // Uncertain visit adds run active time only and leaves daily rows untouched.
        val uncertain = dao.recordReadingVisit(runId, emptyList(), 4_500L, tuesday)
        assertEquals(0, uncertain.newlyCreditedWords)
        assertEquals(4_500L, uncertain.runActiveDeltaMillis)
        assertEquals(0L, uncertain.dailyActiveDeltaMillis)
        assertEquals(0, uncertain.dailyWordActivityDelta)
        assertNull(uncertain.dayEpoch)
        assertEquals(39_500L, dao.readingRun(runId)?.activeMillis)
        assertEquals(days, dao.allReadingActivityDays())

        // Simulated SQLite failure on reading_activity_days rolls back range union and run active time too.
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_daily_tx
            BEFORE INSERT ON reading_activity_days
            BEGIN
                SELECT RAISE(ABORT, 'Simulated mid-transaction failure');
            END;
            """.trimIndent(),
        )
        val failure = runCatching {
            dao.recordReadingVisit(runId, listOf(WordRangeInput(40, 80)), 20_000L, tuesday + 1L)
        }.exceptionOrNull()
        database.openHelper.writableDatabase.execSQL("DROP TRIGGER IF EXISTS fail_daily_tx")
        assertNotNull(failure)
        assertTrue(dao.wordCredit(runId) == listOf(ReadWordRangeEntity(runId, 0, 40)))
        assertEquals(39_500L, dao.readingRun(runId)?.activeMillis)
        assertEquals(days, dao.allReadingActivityDays())
    }
}
