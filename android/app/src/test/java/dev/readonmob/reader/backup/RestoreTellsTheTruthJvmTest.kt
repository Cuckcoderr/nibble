package dev.readonmob.reader.backup

import android.content.Context
import android.content.SharedPreferences
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.changeJournalLook
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.BookmarkEntity
import dev.readonmob.reader.data.GoalPeriodEntity
import dev.readonmob.reader.data.GoalRevisionEntity
import dev.readonmob.reader.data.GoalScheduleWrite
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.profile.GoalRules
import dev.readonmob.reader.profile.GoalSentences
import dev.readonmob.reader.profile.refreshProgress
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the comparison page says before a restore must be what the restore then does. */
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RestoreTellsTheTruthJvmTest {
    private lateinit var context: Context
    private lateinit var dir: File
    private lateinit var old: ReaderDatabase
    private lateinit var phone: ReaderDatabase
    private lateinit var oldPrefs: SharedPreferences
    private lateinit var phonePrefs: SharedPreferences
    private lateinit var oldApp: LocalBackupManager
    private lateinit var phoneApp: LocalBackupManager
    private val book = "a".repeat(64)

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        dir = File(context.cacheDir, "truth-${UUID.randomUUID()}").apply { check(mkdirs()) }
        fun open() = Room.inMemoryDatabaseBuilder(context, ReaderDatabase::class.java).allowMainThreadQueries().build()
        old = open(); phone = open()
        oldPrefs = context.getSharedPreferences("old-${dir.name}", 0); phonePrefs = context.getSharedPreferences("phone-${dir.name}", 0)
        oldApp = LocalBackupManager(context, old, oldPrefs, libraryDirectory = File(dir, "old"))
        phoneApp = LocalBackupManager(context, phone, phonePrefs, libraryDirectory = File(dir, "phone"))
        runBlocking { for (db in listOf(old, phone)) db.readerDao().addBook(BookEntity(book, "Invented Book", "Nobody", 5000, 1000L)) }
    }

    @After
    fun tearDown() {
        old.close(); phone.close(); dir.deleteRecursively()
    }

    private fun id() = UUID.randomUUID().toString()
    private suspend fun copy() = File(dir, "copy.zip").also { oldApp.exportBackupToFile(it, includeEpubs = false) }
    private suspend fun restore(choice: RestoreConflictChoice) = phoneApp.applyRestore(phoneApp.previewBackupFromFile(File(dir, "copy.zip")), choice)
    private fun mark(start: Int, end: Int, id: String = id(), marker: HighlightMarker = HighlightMarker.SAGE, note: String? = null) =
        HighlightEntity(id, id, book, start, end, 0, 0, start * 5, 0, 0, end * 5, marker.id, note, 400L, 400L)

    private fun dump(db: ReaderDatabase): Map<String, List<String>> {
        val sql = db.openHelper.writableDatabase
        val tables = sql.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('android_metadata', 'room_master_table')")
            .use { rows -> buildList { while (rows.moveToNext()) add(rows.getString(0)) } }
        return tables.associateWith { table ->
            sql.query("SELECT * FROM `$table`").use { rows ->
                buildList {
                    while (rows.moveToNext()) add((0 until rows.columnCount).joinToString("|") { "${rows.getColumnName(it)}=${rows.getString(it)}" })
                }.sorted()
            }
        }
    }

    private fun files(folder: File) = folder.walkTopDown().filter { it.isFile }.map { "${it.relativeTo(folder)}:${it.length()}" }.sorted().toList()

    private suspend fun fill(db: ReaderDatabase, tag: String, start: Int, words: Int) {
        val dao = db.readerDao()
        val run = id(); dao.addRun(ReadingRunEntity(run, book, 100L + start, finishedAtMillis = 9_000L + start, resumeWord = start, activeMillis = 5000L))
        dao.addWordCredit(run, start, start + words)
        val note = id(); dao.addNote(NoteEntity(note, book, start, start + 5, "words $tag", "thought $tag", 200L, 300L))
        db.highlightDao().upsert(mark(start, start + 5, note = note)); db.highlightDao().upsert(mark(start + 20, start + 25))
        dao.insertBookmarkIgnore(BookmarkEntity(id(), book, start + 7, "mark $tag", 500L))
        dao.setBookShelves(book, setOf(dao.createShelf("Shelf $tag", createdAtMillis = 600L).id))
        val section = dao.createJournalSection("Section $tag", 700L); dao.addJournalEntry(section.id, "page $tag", note, book, start, "words $tag", 800L)
        dao.addVocabulary(VocabularyEntity(id(), "word$tag", "en", null, "meaning", book, start, 900L))
        dao.recordReadingActivity(20_000L + start, 12_000L, 20)
        db.changeJournalLook(section.id, 950L) { it.copy(cloth = "forest", coverTitle = "Title $tag") }
    }

    @Test
    fun comparingWritesNothingAndRestoringKeepsEveryRowAndTheSecondTimeChangesNothing() = runBlocking {
        fill(old, "Old", 1000, 40); fill(phone, "New", 100, 30)
        copy()
        val before = dump(phone); val filesBefore = files(File(dir, "phone")); val settingsBefore = phonePrefs.all.toString()
        val preview = phoneApp.previewBackupFromFile(File(dir, "copy.zip"))
        RestoreComparisonBuilder.build(preview, phone); BackupSummaryLoader.load(phone, File(dir, "phone/books"))
        preview.discard()
        assertEquals(before, dump(phone)); assertEquals(filesBefore, files(File(dir, "phone"))); assertEquals(settingsBefore, phonePrefs.all.toString())

        restore(RestoreConflictChoice.KEEP_EXISTING)
        val once = dump(phone)
        for ((table, rows) in before) assertEquals("Lost from $table", emptyList<String>(), rows - once.getValue(table).toSet())
        restore(RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(once, dump(phone))
        assertEquals(70, phone.readerDao().allWordCredit().sumOf { it.endWordExclusive - it.startWord })
    }

    @Test
    fun theOverlapNumbersAreWhatEachChoiceDoes() = runBlocking {
        val shared = mark(300, 310)
        val edited = mark(500, 510)
        old.highlightDao().upsert(mark(100, 160)); old.highlightDao().upsert(mark(200, 210)); old.highlightDao().upsert(mark(400, 410))
        old.highlightDao().upsert(shared); old.highlightDao().upsert(edited.copy(markerId = HighlightMarker.ROSE.id))
        val mine = (0..2).map { mark(100 + it * 20, 110 + it * 20) } + mark(205, 215)
        for (highlight in mine + shared + edited) phone.highlightDao().upsert(highlight)
        copy()

        val preview = phoneApp.previewBackupFromFile(File(dir, "copy.zip"))
        assertEquals(HighlightOverlap(leftOutOfCopy = 2, replacedOnPhone = 4), preview.summary.overlap)
        preview.discard()

        restore(RestoreConflictChoice.KEEP_EXISTING)
        val kept = phone.highlightDao().all()
        assertTrue(kept.containsAll(mine + shared + edited))
        // Five in the copy: two are left out, two are here already and one is new.
        assertEquals(mine.size + 2 + 1, kept.size)

        restore(RestoreConflictChoice.USE_BACKUP)
        assertEquals(old.highlightDao().all().map { it.id }.toSet(), phone.highlightDao().all().map { it.id }.toSet())
    }

    @Test
    fun withoutOverlapNothingIsLeftOutOrReplaced() = runBlocking {
        val shared = mark(300, 310)
        old.highlightDao().upsert(shared); old.highlightDao().upsert(mark(1, 5)); phone.highlightDao().upsert(shared); phone.highlightDao().upsert(mark(5, 9))
        copy()
        val preview = phoneApp.previewBackupFromFile(File(dir, "copy.zip"))
        assertEquals(HighlightOverlap(), preview.summary.overlap)
        assertEquals(0, preview.summary.totalConflictCount)
        preview.discard()
    }

    private val today = LocalDate.now(ZoneId.systemDefault()).toEpochDay()
    private fun goal(target: Int, start: Long) = GoalRevisionEntity(id(), "daily_time", "daily_time", target, start, zoneId = "UTC", createdAtMillis = 0)
    private suspend fun metDays() = phone.progressDao().goalPeriods().filter { it.state == "met" }.map { it.startEpochDay }

    /** Ten minutes a day on this phone since five days, and twenty minutes a day in the copy since twenty days. */
    private suspend fun twoGoals(): Pair<GoalRevisionEntity, GoalRevisionEntity> {
        val theirs = goal(20, today - 20); val mine = goal(10, today - 5)
        old.progressDao().applyGoalSchedule(GoalScheduleWrite(insertRevision = theirs))
        phone.progressDao().applyGoalSchedule(GoalScheduleWrite(insertRevision = mine))
        old.readerDao().recordReadingActivity(today - 10, 21 * 60_000L, 20)
        phone.readerDao().recordReadingActivity(today - 3, 11 * 60_000L, 20)
        phone.refreshProgress()
        val preview = phoneApp.previewBackupFromFile(copy())
        assertEquals(1, preview.summary.goalConflictCount)
        assertEquals(1, preview.summary.totalConflictCount)
        preview.discard()
        return mine to theirs
    }

    @Test
    fun twoDifferentGoalsAreAskedAboutAndThisPhonesGoalCanStay() = runBlocking {
        val (mine, theirs) = twoGoals()
        restore(RestoreConflictChoice.KEEP_EXISTING)
        val (part, kept) = phone.progressDao().goalRevisions()
        assertEquals(theirs.copy(id = part.id, endEpochDayExclusive = today - 5), part)
        assertEquals(mine, kept)
        assertEquals(listOf(today - 10, today - 3), metDays())
        val once = dump(phone); restore(RestoreConflictChoice.KEEP_EXISTING); assertEquals(once, dump(phone))
    }

    @Test
    fun aSecondRestoreOffersTheChoiceAgainAndCanSwitchToTheGoalOfTheCopy() = runBlocking {
        val (mine, theirs) = twoGoals()
        restore(RestoreConflictChoice.KEEP_EXISTING)
        val preview = phoneApp.previewBackupFromFile(File(dir, "copy.zip"))
        assertEquals(1, preview.summary.goalConflictCount)
        preview.discard()

        restore(RestoreConflictChoice.USE_BACKUP)
        val goals = phone.progressDao().goalRevisions()
        assertEquals(theirs.target, goals.single { it.endEpochDayExclusive == null }.target)
        assertEquals(listOf(today - 3), goals.filter { it.target == mine.target }.map { it.startEpochDay })
        assertEquals(listOf(today - 10, today - 3), metDays())
        val once = dump(phone); restore(RestoreConflictChoice.USE_BACKUP); assertEquals(once, dump(phone))
    }

    @Test
    fun aCopyWithAnUnknownTimeZoneArrives() = runBlocking {
        val daily = goal(10, today - 3)
        val yearly = GoalRevisionEntity(id(), "annual_books", "annual_books", 1, GoalRules.start("annual_books", today), zoneId = "UTC", createdAtMillis = 0)
        old.progressDao().applyGoalSchedule(GoalScheduleWrite(insertRevision = daily))
        old.progressDao().applyGoalSchedule(GoalScheduleWrite(insertRevision = yearly))
        old.readerDao().recordReadingActivity(today - 2, 11 * 60_000L, 20)
        val now = System.currentTimeMillis()
        old.readerDao().addRun(ReadingRunEntity(id(), book, now - 1_000, finishedAtMillis = now, resumeWord = 0, activeMillis = 1_000))
        old.refreshProgress()
        // As a newer phone would write it. This one cannot make such a goal itself.
        val file = copy()
        val entries = ZipFile(file).use { zip -> zip.entries().toList().associate { it.name to zip.getInputStream(it).readBytes() } }
        val manifest = entries.getValue("manifest.json").decodeToString()
        val newer = manifest.replace("\"zoneId\":\"UTC\"", "\"zoneId\":\"Mars/Olympus\"")
        assertNotEquals(manifest, newer)
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name)); zip.write(if (name == "manifest.json") newer.toByteArray() else bytes); zip.closeEntry()
            }
        }

        restore(RestoreConflictChoice.KEEP_EXISTING)
        val goals = phone.progressDao().goalRevisions()
        assertEquals(setOf(daily.id, yearly.id), goals.map { it.id }.toSet())
        assertEquals(listOf("Mars/Olympus", "Mars/Olympus"), goals.map { it.zoneId })
        assertEquals(listOf(today - 2), phone.progressDao().goalPeriods().filter { it.goalType == "daily_time" && it.state == "met" }.map { it.startEpochDay })
        val year = phone.progressDao().goalPeriods().single { it.goalType == "annual_books" }
        assertEquals("met" to 1L, year.state to year.actual)
        val once = dump(phone)
        val again = phoneApp.previewBackupFromFile(file)
        assertEquals(0, again.summary.totalConflictCount)
        phoneApp.applyRestore(again, RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(once, dump(phone))
    }

    private fun stopped(goal: GoalRevisionEntity, day: Long) =
        GoalPeriodEntity("daily_time", GoalRules.key("daily_time", day), goal.id, "daily_time", day, day + 1, goal.target, 0L, "untracked", null, 5L)
    private suspend fun ReaderDatabase.live(vararg goals: GoalRevisionEntity, periods: List<GoalPeriodEntity> = emptyList(), minutes: Map<Long, Int> = emptyMap()) {
        progressDao().replaceGoals("daily_time", goals.toList(), periods)
        minutes.forEach { (day, read) -> readerDao().recordReadingActivity(day, read * 60_000L, 20) }
        refreshProgress()
    }
    private suspend fun conflicts() = phoneApp.previewBackupFromFile(File(dir, "copy.zip")).let { it.discard(); it.summary.goalConflictCount }

    @Test
    fun aCopyWithAStoppedGoalArrivesAfterAnotherCopySplitThatGoal() = runBlocking {
        val mine = goal(25, today - 12)
        phone.live(mine)
        old.live(goal(5, today - 12), minutes = mapOf(today - 10 to 8))
        copy(); restore(RestoreConflictChoice.KEEP_EXISTING)
        old.live(mine.copy(endEpochDayExclusive = today - 8), periods = listOf(stopped(mine, today - 8)))
        old.readerDao().addVocabulary(VocabularyEntity(id(), "harbor", "en", null, "meaning", book, 5, 900L))
        copy()
        for (choice in listOf(RestoreConflictChoice.USE_BACKUP, RestoreConflictChoice.KEEP_EXISTING)) {
            restore(choice)
            assertEquals("harbor", phone.readerDao().allVocabulary().single().word)
            assertEquals(listOf(today - 10), metDays())
            val once = dump(phone); restore(choice); assertEquals(once, dump(phone))
        }
    }

    @Test
    fun aGoalThatTheCopyStoppedTodayDoesNotBlockTodaysGoalOnThisPhone() = runBlocking {
        val theirs = goal(5, today - 10)
        old.live(theirs.copy(endEpochDayExclusive = today), periods = listOf(stopped(theirs, today)))
        phone.live(goal(10, today))
        copy(); restore(RestoreConflictChoice.KEEP_EXISTING)
        phone.readerDao().recordReadingActivity(today, 30 * 60_000L, 20)
        phone.refreshProgress()
        assertEquals(listOf(today), metDays())
    }

    @Test
    fun aDayThatTheOtherPhoneMetStaysMetWhenThisPhoneRaisedTheGoalForIt() = runBlocking {
        val shared = goal(10, today - 5); val raised = goal(25, today - 1)
        old.live(shared, minutes = mapOf(today - 1 to 15))
        phone.live(shared.copy(endEpochDayExclusive = today - 1), raised, minutes = mapOf(today - 1 to 20))
        copy()
        for (choice in RestoreConflictChoice.entries) {
            restore(choice)
            assertEquals(listOf(today - 1), metDays())
            assertEquals("The goal of today was not asked about.", 25, phone.progressDao().goalRevisions().last { it.endEpochDayExclusive == null }.target)
        }
    }

    @Test
    fun aGoalWhoseFirstDaysHaveAnotherGoalOnThisPhoneIsAskedAbout() = runBlocking {
        val shared = goal(10, today - 5); val first = goal(25, today - 20)
        old.live(shared.copy(startEpochDay = today - 20))
        phone.live(first.copy(endEpochDayExclusive = today - 5), shared.copy(endEpochDayExclusive = today - 2), goal(15, today - 2))
        copy()
        assertEquals(1, conflicts())
        // Without the first goal the days are free, and this phone changed its goal later. That is no question.
        phone.live(shared.copy(endEpochDayExclusive = today - 2), goal(15, today - 2))
        assertEquals(0, conflicts())
        restore(RestoreConflictChoice.USE_BACKUP)
        assertEquals(15, phone.progressDao().goalRevisions().single { it.endEpochDayExclusive == null }.target)
    }

    private fun noon(day: Long, zone: String = "UTC") = LocalDate.ofEpochDay(day).atTime(12, 0).atZone(ZoneId.of(zone))
    /** The same steps as Save on the goals page. */
    private suspend fun ReaderDatabase.choose(target: Int?, at: ZonedDateTime) {
        val now = at.toInstant().toEpochMilli()
        val data = refreshProgress(now, at.zone)
        progressDao().applyGoalSchedule(GoalRules.edit(data.goals, data.periods, data.totals, "daily_time", target, later = false, false, now, at.zone))
        refreshProgress(now, at.zone)
    }
    private suspend fun ReaderDatabase.read(minutes: Int, at: ZonedDateTime) {
        readerDao().recordReadingActivity(at.toLocalDate().toEpochDay(), minutes * 60_000L, 20)
        refreshProgress(at.toInstant().toEpochMilli(), at.zone)
    }
    private suspend fun ReaderDatabase.goalOn(day: Long) =
        progressDao().goalRevisions().singleOrNull { day >= it.startEpochDay && day < (it.endEpochDayExclusive ?: Long.MAX_VALUE) }?.target

    @Test
    fun aGoalStoppedAfterAFlightWestLeavesACopyThatArrives() = runBlocking {
        old.choose(10, noon(today - 9, "Asia/Tokyo")); old.read(12, noon(today - 3, "Asia/Tokyo"))
        old.choose(null, noon(today - 4, "America/Los_Angeles"))
        assertNull(old.goalOn(today - 4))
        copy(); restore(RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(listOf(today - 3), metDays())
        val once = dump(phone); restore(RestoreConflictChoice.KEEP_EXISTING); assertEquals(once, dump(phone))
    }

    @Test
    fun aGoalChangedAfterTheClockWasAheadLeavesACopyThatArrives() = runBlocking {
        for (target in listOf(20, null)) {
            old.live(); phone.live()
            old.choose(10, noon(today - 9)); old.refreshProgress(noon(today + 10).toInstant().toEpochMilli(), ZoneId.of("UTC"))
            old.choose(target, noon(today))
            assertTrue("Days that have not come are not history.", old.progressDao().goalPeriods().none { it.startEpochDay > today })
            copy(); restore(RestoreConflictChoice.KEEP_EXISTING)
            assertEquals(target, phone.goalOn(today + 1))
        }
    }

    /** What an app before this one saved: the goal ends before its own days. */
    private suspend fun ReaderDatabase.endsBeforeItsDays(goal: GoalRevisionEntity) {
        live(goal, minutes = mapOf(today - 3 to goal.target))
        openHelper.writableDatabase.execSQL("UPDATE goal_revisions SET endEpochDayExclusive = ? WHERE id = ?", arrayOf<Any>(today - 5, goal.id))
    }

    @Test
    fun aCopyWhoseGoalEndsBeforeItsOwnDaysArrives() = runBlocking {
        old.endsBeforeItsDays(goal(10, today - 9))
        copy()
        for (choice in RestoreConflictChoice.entries) {
            restore(choice)
            assertEquals(listOf(today - 3), metDays())
            val once = dump(phone); restore(choice); assertEquals(once, dump(phone))
        }
    }

    @Test
    fun aGoodCopyArrivesOnAPhoneWhoseGoalEndsBeforeItsOwnDays() = runBlocking {
        phone.endsBeforeItsDays(goal(10, today - 9))
        old.live(goal(5, today - 40).copy(endEpochDayExclusive = today - 30), minutes = mapOf(today - 38 to 6))
        old.readerDao().addVocabulary(VocabularyEntity(id(), "harbor", "en", null, "meaning", book, 5, 900L))
        copy(); restore(RestoreConflictChoice.KEEP_EXISTING)
        assertEquals("harbor", phone.readerDao().allVocabulary().single().word)
        assertEquals(listOf(today - 38, today - 3), metDays())
        copyOfPhone(); val once = dump(phone); restore(RestoreConflictChoice.KEEP_EXISTING); assertEquals(once, dump(phone))
    }
    private suspend fun copyOfPhone() = phoneApp.exportBackupToFile(File(dir, "copy.zip"), includeEpubs = false)

    @Test
    fun aStoppedGoalStaysStoppedUnlessTheReaderChoosesTheCopy() = runBlocking {
        for (choice in RestoreConflictChoice.entries) {
            // A goal of its own, the goal that this phone stopped, and one with the same number of minutes.
            for (theirs in listOf(goal(20, today - 20), null, goal(10, today - 15))) {
                old.live(); phone.live()
                val mine = goal(10, today - 20)
                phone.live(mine); phone.choose(null, noon(today - 10))
                old.live(theirs ?: mine)
                copy()
                assertEquals(1, conflicts())
                restore(choice)
                assertEquals(if (choice == RestoreConflictChoice.USE_BACKUP) (theirs ?: mine).target else null, phone.goalOn(today))
                val once = dump(phone); restore(choice); assertEquals(once, dump(phone))
                if (choice == RestoreConflictChoice.KEEP_EXISTING) {
                    assertEquals("The reader can still change the answer.", 1, conflicts())
                    restore(RestoreConflictChoice.USE_BACKUP)
                    assertEquals((theirs ?: mine).target, phone.goalOn(today))
                }
            }
        }
    }

    @Test
    fun aMetDayAfterTheStopArrivesWithoutItsGoal() = runBlocking {
        val mine = goal(10, today - 20)
        phone.live(mine); phone.choose(null, noon(today - 10))
        old.live(goal(20, today - 20), minutes = mapOf(today - 5 to 21, today - 4 to 22, today to 23))
        copy(); restore(RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(listOf(today - 5, today - 4, today), metDays())
        assertNull(phone.goalOn(today))
        val once = dump(phone); restore(RestoreConflictChoice.KEEP_EXISTING); assertEquals(once, dump(phone))
    }

    @Test
    fun aMissedDayWithReadingAfterTheStopArrives() = runBlocking {
        val mine = goal(20, today - 20)
        phone.live(mine); phone.choose(null, noon(today - 5))
        old.live(mine, minutes = mapOf(today - 4 to 12, today - 2 to 21))
        copy(); restore(RestoreConflictChoice.KEEP_EXISTING)
        val after = phone.progressDao().goalPeriods().filter { it.startEpochDay > today - 5 }.sortedBy { it.startEpochDay }
        assertEquals(listOf(Triple(today - 4, "below", 12 * 60_000L), Triple(today - 2, "met", 21 * 60_000L)),
            after.map { Triple(it.startEpochDay, it.state, it.actual) })
        assertNull(phone.goalOn(today - 4))
        assertNull(phone.goalOn(today))
        assertEquals(today - 5, phone.progressDao().goalRevisions().single { it.id == mine.id }.endEpochDayExclusive)
        val once = dump(phone); restore(RestoreConflictChoice.KEEP_EXISTING); assertEquals(once, dump(phone))
    }

    @Test
    fun theGoalOfThisPhoneStopsWhenTheReaderChoosesACopyWithAStoppedGoal() = runBlocking {
        phone.live(goal(10, today - 20), minutes = mapOf(today - 3 to 11))
        old.live(goal(20, today - 20)); old.choose(null, noon(today - 8))
        copy()
        assertEquals(1, conflicts())
        restore(RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(10, phone.goalOn(today))
        restore(RestoreConflictChoice.USE_BACKUP)
        assertNull(phone.goalOn(today))
        assertNull(phone.goalOn(today + 1))
        assertEquals(listOf(today - 3), metDays())
        assertEquals(10, phone.goalOn(today - 3))
        val once = dump(phone); restore(RestoreConflictChoice.USE_BACKUP); assertEquals(once, dump(phone))
        assertEquals(0, conflicts())
    }

    @Test
    fun aPhoneThatNeverHadAGoalGetsTheGoalOfTheCopyWithoutAQuestion() = runBlocking {
        old.live(goal(20, today - 20))
        copy()
        assertEquals(0, conflicts())
        restore(RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(20, phone.goalOn(today))
    }

    @Test
    fun aGoalCanChangeAgainAfterAFlightWestAndItsMetDayStays() = runBlocking {
        phone.choose(10, noon(today - 9, "Asia/Tokyo")); phone.choose(15, noon(today - 4, "Asia/Tokyo"))
        phone.read(16, noon(today - 3, "Asia/Tokyo"))
        for (target in listOf(25, null)) {
            phone.choose(target, noon(today - 4, "America/Los_Angeles"))
            assertEquals(listOf(today - 3), metDays())
            assertEquals(target, phone.goalOn(today - 3))
            val shown = GoalSentences.view(phone.refreshProgress(noon(today - 4).toInstant().toEpochMilli(), ZoneId.of("UTC")), "daily_time", null)
            assertEquals(target, shown.saved)
        }
    }

    @Test
    fun aGoalSavedWhileTheClockIsBehindDoesNotJudgeOldDaysAgain() = runBlocking {
        for (target in listOf(10, null)) {
            phone.live()
            phone.choose(20, noon(today - 20))
            for (day in today - 20 until today) phone.read(if (day % 2 == 0L) 12 else 25, noon(day))
            phone.refreshProgress(noon(today).toInstant().toEpochMilli(), ZoneId.of("UTC"))
            suspend fun read() = phone.progressDao().goalPeriods().filter { it.startEpochDay < today }.associate { it.startEpochDay to (it.state to it.target) }
            val before = read()
            phone.choose(target, noon(today - 10))
            phone.refreshProgress(noon(today + 1).toInstant().toEpochMilli(), ZoneId.of("UTC"))
            assertEquals(before, read())
        }
    }

    @Test
    fun theGoalOfTheCopyCanReplaceThisPhonesGoalWithoutLosingAMetDay() = runBlocking {
        val (_, theirs) = twoGoals()
        restore(RestoreConflictChoice.USE_BACKUP)
        assertEquals("The day that this phone met stays met.", listOf(today - 10, today - 3), metDays())
        assertEquals(theirs.target, phone.progressDao().goalRevisions().single { it.endEpochDayExclusive == null }.target)
        val once = dump(phone); restore(RestoreConflictChoice.USE_BACKUP); assertEquals(once, dump(phone))
        // The joined goals must fit in the next copy too.
        phoneApp.exportBackupToFile(File(dir, "next.zip"), includeEpubs = false)
        phoneApp.previewBackupFromFile(File(dir, "next.zip")).discard()
    }

    @Test
    fun theDateIsTheDayTheCopyWasMadeAndIsMissingWithoutOne() = runBlocking {
        val before = System.currentTimeMillis()
        val file = copy()
        file.setLastModified(1_000_000_000_000L)
        val preview = phoneApp.previewBackupFromFile(file)
        val shown = checkNotNull(RestoreComparisonBuilder.build(preview, phone).backupDateMillis)
        preview.discard()
        assertTrue("$shown", shown in before - 2_000..System.currentTimeMillis() + 2_000)

        val undated = File(dir, "undated.zip")
        ZipOutputStream(undated.outputStream()).use { it.putNextEntry(ZipEntry("manifest.json").apply { time = 0L }); it.write(OLDEST.toByteArray()); it.closeEntry() }
        val old = phoneApp.previewBackupFromFile(undated)
        assertNull(RestoreComparisonBuilder.build(old, phone).backupDateMillis)
        old.discard()
    }

    @Test
    fun theOldestArchiveStillRestoresTwice() = runBlocking {
        fill(phone, "New", 100, 30)
        val file = File(dir, "copy.zip")
        ZipOutputStream(file.outputStream()).use { it.putNextEntry(ZipEntry("manifest.json")); it.write(OLDEST.toByteArray()); it.closeEntry() }
        val before = dump(phone)
        restore(RestoreConflictChoice.KEEP_EXISTING)
        val once = dump(phone)
        for ((table, rows) in before) assertEquals("Lost from $table", emptyList<String>(), rows - once.getValue(table).toSet())
        restore(RestoreConflictChoice.USE_BACKUP)
        assertEquals(once, dump(phone))
        assertEquals("y", phone.readerDao().note("11111111-1111-1111-1111-111111111111")?.body)
    }

    @Test
    fun aCutOffArchiveIsRefusedAndLeavesNoFiles() = runBlocking {
        fill(old, "Old", 1000, 40); fill(phone, "New", 100, 30)
        val bytes = copy().readBytes(); val before = dump(phone)
        for (length in listOf(0, 10, bytes.size / 3, bytes.size / 2)) {
            val cut = File(dir, "cut.zip").apply { writeBytes(bytes.copyOf(length)) }
            val error = runCatching { phoneApp.previewBackupFromFile(cut) }.exceptionOrNull()
            assertTrue("$length: $error", error is BackupFormatException)
        }
        assertEquals(before, dump(phone))
        assertEquals(emptyList<String>(), files(File(dir, "phone")))
    }

    private companion object {
        val OLDEST = """{"format":"readonmob.local-backup","version":1,"books":[{"id":"${"b".repeat(64)}","title":"Old Book","author":null,"wordCount":300,
            "importedAtMillis":5}],"readingRuns":[],"readWordRanges":[],"notes":[{"id":"11111111-1111-1111-1111-111111111111","bookId":"${"b".repeat(64)}",
            "startWord":1,"endWordExclusive":3,"excerpt":"x","body":"y","createdAtMillis":1,"updatedAtMillis":2}],"includedEpubs":[]}"""
    }
}
