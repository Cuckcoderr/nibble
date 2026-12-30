package dev.readonmob.reader.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class ReaderPersistenceTest {
    private val databaseName = "reader.db"
    private val book = BookEntity(
        id = "a".repeat(64),
        title = "Test Edition",
        author = "Test Author",
        wordCount = 200,
        importedAtMillis = 100,
    )
    private lateinit var context: Context
    private lateinit var database: ReaderDatabase

    @Before
    fun openDatabase() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        database = ReaderDatabase.open(context, databaseName)
    }

    @After
    fun closeDatabase() {
        database.close()
        context.deleteDatabase(databaseName)
    }

    @Test
    fun persistsBookAnchorsAndReadingCreditAfterReopening() = runBlocking {
        val runId = UUID.randomUUID().toString()
        val note = NoteEntity(
            id = UUID.randomUUID().toString(),
            bookId = book.id,
            startWord = 12,
            endWordExclusive = 15,
            excerpt = "An example passage",
            body = "My reading note",
            createdAtMillis = 130,
            updatedAtMillis = 130,
        )
        val dao = database.readerDao()
        dao.addBook(book)
        dao.addRun(ReadingRunEntity(id = runId, bookId = book.id, startedAtMillis = 120))
        dao.saveResume(runId, resumeWord = 30)
        dao.addNote(note)
        assertEquals(40, dao.addWordCredit(runId, startWord = 0, endWordExclusive = 40))

        database.close()
        database = ReaderDatabase.open(context, databaseName)
        val reopened = database.readerDao()

        assertEquals(book, reopened.book(book.id))
        assertEquals(30, reopened.readingRuns(book.id).single().resumeWord)
        assertEquals(note, reopened.notes(book.id).single())
        assertEquals(ReadWordRangeEntity(runId, 0, 40), reopened.wordCredit(runId).single())
    }

    @Test
    fun countsOverlappingConcurrentCreditOncePerRun() = runBlocking {
        val firstRunId = UUID.randomUUID().toString()
        val rereadId = UUID.randomUUID().toString()
        val dao = database.readerDao()
        dao.addBook(book)
        dao.addRun(ReadingRunEntity(id = firstRunId, bookId = book.id, startedAtMillis = 120))
        dao.addRun(ReadingRunEntity(id = rereadId, bookId = book.id, startedAtMillis = 140))

        val newWords = listOf(
            async { dao.addWordCredit(firstRunId, startWord = 40, endWordExclusive = 100) },
            async { dao.addWordCredit(firstRunId, startWord = 70, endWordExclusive = 140) },
        ).awaitAll()
        assertEquals(100, newWords.sum())
        assertEquals(0, dao.addWordCredit(firstRunId, startWord = 60, endWordExclusive = 80))
        assertEquals(20, dao.addWordCredit(firstRunId, startWord = 140, endWordExclusive = 160))
        assertEquals(ReadWordRangeEntity(firstRunId, 40, 160), dao.wordCredit(firstRunId).single())

        assertEquals(60, dao.addWordCredit(rereadId, startWord = 40, endWordExclusive = 100))
        assertEquals(ReadWordRangeEntity(rereadId, 40, 100), dao.wordCredit(rereadId).single())
    }

    private fun createVersion(version: Int, fill: (SQLiteDatabase) -> Unit) {
        database.close()
        context.deleteDatabase(databaseName)
        val schema = java.io.File("schemas/dev.readonmob.reader.data.ReaderDatabase/$version.json").readText()
        val tables = org.json.JSONObject(schema).getJSONObject("database").getJSONArray("entities")
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(databaseName), null).use { db ->
            for (i in 0 until tables.length()) {
                val table = tables.getJSONObject(i)
                fun create(row: org.json.JSONObject) {
                    db.execSQL(row.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")))
                }
                create(table)
                val indices = table.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) create(indices.getJSONObject(j))
            }
            fill(db)
            db.version = version
        }
        database = ReaderDatabase.open(context, databaseName)
    }

    @Test
    fun migratesTenToElevenAndGivesTheFirstJournalBookTheOldCover() = runBlocking {
        val ids = List(7) { UUID.randomUUID().toString() }
        createVersion(10) { db ->
            db.execSQL("INSERT INTO journal_sections VALUES ('${ids[0]}','Trips',1,10), ('${ids[1]}','Days',0,11)")
            db.execSQL("INSERT INTO journal_entries VALUES ('${ids[2]}','${ids[1]}',NULL,NULL,NULL,'A passage','A page',0,20,21)")
            db.execSQL("INSERT INTO journal_appearance VALUES (1,'forest','Field notes','ruled','system_serif','desk.trim')")
            for (layer in 0..2) db.execSQL("INSERT INTO journal_stickers VALUES ('${ids[3 + layer]}',1,'aviary.sticker.1',0.3,0.2,0.15,-12.5,$layer)")
        }
        val dao = database.readerDao()
        assertEquals("A page", dao.allJournalEntries().single().reflection)
        val (days, trips) = database.journalBookDao().looks()
        assertEquals(listOf(ids[1], ids[0]), listOf(days.sectionId, trips.sectionId))
        assertEquals(listOf("forest", "Field notes"), listOf(days.cloth, days.coverTitle))
        assertTrue(trips.cloth != days.cloth)
        dao.deleteJournalSection(ids[1])
        assertEquals(listOf(trips), database.journalBookDao().looks())
    }

    @Test
    fun migratesElevenToTwelveAndKeepsEveryJournalInItsUsualPlace() = runBlocking {
        val id = UUID.randomUUID().toString()
        createVersion(11) { db ->
            db.execSQL("INSERT INTO journal_sections VALUES ('$id','Days',0,11)")
            db.execSQL("INSERT INTO journal_books VALUES ('$id','forest','none','plain','ruled','literata','Days',70)")
        }
        val look = database.journalBookDao().looks().single()
        assertEquals(JournalLook(id, "forest", "Days", 70L), look)
        val place = JournalPlace(.2f, .6f, .4f, 1)
        database.placeJournals(mapOf(id to place))
        assertEquals(listOf(look.copy(place = place)), database.journalBookDao().looks())
    }

    @Test
    fun migratesTwelveToThirteenAndDropsOnlyBadgesAndStickers() = runBlocking {
        val id = UUID.randomUUID().toString()
        createVersion(12) { db ->
            db.execSQL("INSERT INTO journal_sections VALUES ('$id','Days',0,11)")
            db.execSQL("INSERT INTO journal_entries VALUES ('${UUID.randomUUID()}','$id',NULL,NULL,NULL,NULL,'A page',0,20,21)")
            db.execSQL("INSERT INTO journal_books VALUES ('$id','forest','desk.sticker.3','desk.trim','ruled','literata','Days',70,0.25,1.5,0.5,2)")
            db.execSQL("INSERT INTO journal_book_stickers VALUES ('$id','${UUID.randomUUID()}','desk.sticker.1',0.3,0.2,0.2,5,0)")
            db.execSQL("INSERT INTO earned_badges VALUES ('first_read',15,'live',0)")
        }
        assertEquals(JournalLook(id, "forest", "Days", 70L, JournalPlace(.25f, 1.5f, .5f, 2)), database.journalBookDao().looks().single())
        assertEquals("A page", database.readerDao().allJournalEntries().single().reflection)
        database.openHelper.readableDatabase.query("SELECT name FROM sqlite_master WHERE name LIKE '%sticker%' OR name = 'earned_badges' OR name = 'journal_appearance'")
            .use { assertFalse(it.moveToFirst()) }
    }

    @Test
    fun migratesSevenWithDailyActivity() = runBlocking {
        createVersion(7) { db ->
            db.execSQL("INSERT INTO earned_badges VALUES ('first_read',123)")
            db.execSQL("INSERT INTO reading_activity_days VALUES (42,20000,40)")
        }
        val progress = database.progressDao()
        assertEquals(ReadingActivityDayEntity(42, 20000, 40), progress.activityDays().single())
        assertTrue(progress.goalRevisions().isEmpty())
        assertTrue(progress.goalPeriods().isEmpty())
    }
}
