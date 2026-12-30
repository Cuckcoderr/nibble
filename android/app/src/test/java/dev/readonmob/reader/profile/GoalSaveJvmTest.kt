package dev.readonmob.reader.profile

import android.app.Application
import android.os.Looper
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.GoalRevisionEntity
import dev.readonmob.reader.data.GoalScheduleWrite
import dev.readonmob.reader.data.GoalTypeIds
import dev.readonmob.reader.data.ReaderDatabase
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
class GoalSaveJvmTest {
    private lateinit var app: Application
    private lateinit var db: ReaderDatabase

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(app, ReaderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun aFailedSaveOfGoalsIsReportedAndKeepsTheOldGoals() {
        val viewModel = ProfileViewModel.createForTest(app, db)
        val change = listOf(GoalChange(GoalTypeIds.DAILY_TIME, 25, rereads = false))
        val before = goals()
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER full_storage BEFORE INSERT ON goal_revisions BEGIN SELECT RAISE(ABORT, 'full'); END",
        )

        assertFalse(answer(viewModel.saveGoals(change)))
        assertEquals(before, goals())

        db.openHelper.writableDatabase.execSQL("DROP TRIGGER full_storage")

        assertTrue(answer(viewModel.saveGoals(change)))
        assertEquals(listOf(25), goals().filter { it.goalType == GoalTypeIds.DAILY_TIME }.map { it.target })
    }

    @Test
    fun aGoalChangedBackTheSameDayIsSavedWithoutAnEnd() = runBlocking {
        val dao = db.progressDao()
        val day = LocalDate.parse("2026-12-22").toEpochDay()
        val running = GoalRevisionEntity(UUID.randomUUID().toString(), GoalTypeIds.DAILY_TIME, GoalTypeIds.DAILY_TIME, 20, day - 7,
            zoneId = "UTC", createdAtMillis = 0)
        dao.applyGoalSchedule(GoalScheduleWrite(insertRevision = running))
        for (target in listOf(25, 20)) {
            dao.applyGoalSchedule(GoalRules.edit(dao.goalRevisions(), dao.goalPeriods(), GoalRules.Totals(emptyList(), emptyList()),
                GoalTypeIds.DAILY_TIME, target, later = false, rereads = false, day * 86_400_000, ZoneOffset.UTC))
        }
        assertEquals(listOf(running), dao.goalRevisions())
    }

    private fun goals() = runBlocking { db.progressDao().goalRevisions() }

    /** The save resumes on the main thread, which is this one, so it has to be let through. */
    private fun answer(save: Deferred<Boolean>): Boolean {
        val end = System.currentTimeMillis() + 10_000L
        while (!save.isCompleted) {
            check(System.currentTimeMillis() < end) { "The save did not end." }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        return runBlocking { save.await() }
    }
}
