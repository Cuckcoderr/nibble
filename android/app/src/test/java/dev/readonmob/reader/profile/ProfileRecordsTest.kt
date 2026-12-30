package dev.readonmob.reader.profile

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.ReadingActivityDayEntity
import dev.readonmob.reader.data.ReadingRunEntity
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class ProfileRecordsTest {
    private val dbName = "profile-${UUID.randomUUID()}.db"
    private lateinit var application: Application
    private lateinit var database: ReaderDatabase
    private lateinit var dao: ReaderDao
    private lateinit var vm: ProfileViewModel

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        application = context.applicationContext as Application
        database = ReaderDatabase.open(context, dbName)
        dao = database.readerDao()
    }

    @After
    fun tearDown() {
        // Profile keeps observing Room for five seconds after the last subscriber leaves.
        if (::vm.isInitialized) runBlocking { vm.viewModelScope.coroutineContext.job.cancelAndJoin() }
        database.close()
        application.deleteDatabase(dbName)
    }

    @Test
    fun calculatesStreaksAndKeepsSavedWords() = runBlocking {
        val today = LocalDate.of(2026, 6, 10)
        val todayEpoch = today.toEpochDay()
        val nowMillis = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        val days = listOf(
            ReadingActivityDayEntity(todayEpoch - 10, 60_000, 100),
            ReadingActivityDayEntity(todayEpoch - 9, 60_000, 120),
            ReadingActivityDayEntity(todayEpoch - 8, 60_000, 110),
            ReadingActivityDayEntity(todayEpoch - 7, 60_000, 130),
            ReadingActivityDayEntity(todayEpoch - 2, 60_000, 90),
            ReadingActivityDayEntity(todayEpoch - 1, 60_000, 95),
            ReadingActivityDayEntity(todayEpoch, 10_000, 0), // 0 credited words does not count.
        )
        assertEquals(StreakStats(currentDays = 2, longestDays = 4), ReadingRecords.calculateStreaks(days, todayEpoch))

        val book = BookEntity("a".repeat(64), "Novel", "Writer", wordCount = 100, importedAtMillis = 10)
        dao.addBook(book)
        dao.addRun(ReadingRunEntity(UUID.randomUUID().toString(), book.id, 100, finishedAtMillis = 200))
        dao.addRun(ReadingRunEntity(UUID.randomUUID().toString(), book.id, 300, finishedAtMillis = 400))
        dao.recordReadingActivity(todayEpoch - 2, 60_000, 100)
        dao.recordReadingActivity(todayEpoch - 1, 60_000, 100)
        dao.recordReadingActivity(todayEpoch, 60_000, 100)

        vm = ProfileViewModel.createForTest(application, database, clock = { nowMillis }, zoneId = ZoneOffset.UTC)
        val state = withTimeout(5_000) {
            vm.profileState.first { it.streaks.currentDays == 3 }
        }
        assertEquals(StreakStats(currentDays = 3, longestDays = 3), state.streaks)

        vm.saveVocabulary("lantern", "en", "/ˈlæntərn/", "n. A lamp.", book.id, 4)
        val withVocab = withTimeout(5_000) { vm.profileState.first { it.vocabulary.size == 1 } }
        assertEquals("Novel", withVocab.vocabulary.single().bookTitle)
    }
}
