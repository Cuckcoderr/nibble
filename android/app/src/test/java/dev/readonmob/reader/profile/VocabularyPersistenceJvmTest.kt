package dev.readonmob.reader.profile

import android.app.Application
import android.database.sqlite.SQLiteFullException
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.VocabularyEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
class VocabularyPersistenceJvmTest {
    private lateinit var app: Application
    private lateinit var db: ReaderDatabase
    private lateinit var dao: ReaderDao

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(app, ReaderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.readerDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun serializesRapidDuplicateTapsWhilePreservingDistinctSensesAndSourcesInRealRoomDb() = runBlocking {
        seedBook("book-1")
        seedBook("book-2")
        val vm = ProfileViewModel.createForTest(app, db)

        val defFinancial = "noun · An institution where one can place and borrow money."
        val defRiver = "noun · An edge of a river or lake."

        // 8 concurrent duplicate taps on the exact same sense + same passage must serialize to 1 row.
        val results = coroutineScope {
            List(8) {
                async {
                    vm.saveVocabularyConfirmed("bank", "en", "/ˈbæŋk/", defFinancial, "book-1", 42)
                }
            }.awaitAll()
        }
        assertEquals(1, results.count { it is VocabularySaveResult.Saved })
        assertEquals(7, results.count { it is VocabularySaveResult.AlreadySaved })
        assertEquals(1, dao.allVocabulary().size)

        // Distinct sense at the same passage is preserved as a separate entry.
        val secondSense = vm.saveVocabularyConfirmed("bank", "en", "/ˈbæŋk/", defRiver, "book-1", 42)
        assertTrue(secondSense is VocabularySaveResult.Saved)

        // Same sense at another passage or another book or from Search (null source) is preserved.
        assertTrue(vm.saveVocabularyConfirmed("bank", "en", "/ˈbæŋk/", defFinancial, "book-1", 99) is VocabularySaveResult.Saved)
        assertTrue(vm.saveVocabularyConfirmed("bank", "en", "/ˈbæŋk/", defFinancial, "book-2", 42) is VocabularySaveResult.Saved)
        assertTrue(vm.saveVocabularyConfirmed("bank", "en", "/ˈbæŋk/", defFinancial, null, null) is VocabularySaveResult.Saved)
        // Duplicate Search save (same sense, null source) is deduplicated.
        assertTrue(vm.saveVocabularyConfirmed("bank", "en", "/ˈbæŋk/", defFinancial, null, null) is VocabularySaveResult.AlreadySaved)

        assertEquals(5, dao.allVocabulary().size)
    }

    @Test
    fun returnsRetryableFailureOnWriteErrorAndPersistsOnSubsequentRetry() = runBlocking {
        seedBook("book-1")
        var failNextWrite = true
        val gate = CompletableDeferred<Unit>()
        var observedAttempts = 0
        val vm = ProfileViewModel.createForTest(
            application = app,
            database = db,
            persistVocabulary = { entity: VocabularyEntity ->
                observedAttempts++
                if (observedAttempts == 1) gate.await()
                if (failNextWrite) {
                    throw SQLiteFullException("Simulated disk full")
                }
                dao.addVocabulary(entity)
            },
        )

        val def = "noun · A portable lamp."
        gate.complete(Unit)
        val first = vm.saveVocabularyConfirmed("lantern", "en", "/ˈlæntən/", def, "book-1", 10)
        assertTrue("Expected Failed result, got $first", first is VocabularySaveResult.Failed)
        assertTrue((first as VocabularySaveResult.Failed).message.contains("disk full", ignoreCase = true))
        assertEquals(0, dao.allVocabulary().size)

        // Retry after space is available succeeds and persists to real Room DB.
        failNextWrite = false
        val retry = vm.saveVocabularyConfirmed("lantern", "en", "/ˈlæntən/", def, "book-1", 10)
        assertTrue("Expected Saved on retry, got $retry", retry is VocabularySaveResult.Saved)
        assertEquals(1, dao.allVocabulary().size)
        assertEquals(def, dao.allVocabulary().single().definition)
    }

    private suspend fun seedBook(bookId: String) {
        dao.insertBookIgnore(
            BookEntity(
                id = bookId,
                title = "Book $bookId",
                author = "Author",
                wordCount = 1000,
                importedAtMillis = 1_000L,
            ),
        )
    }
}
