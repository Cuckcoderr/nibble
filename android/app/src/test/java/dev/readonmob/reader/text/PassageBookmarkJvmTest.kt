package dev.readonmob.reader.text

import android.app.Application
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.BookmarkEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.notes.AnnotationsViewModel
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A bookmark anywhere in a passage belongs to it, also after a new passage length. */
@OptIn(ExperimentalCoroutinesApi::class)
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class PassageBookmarkJvmTest {
    private val book = BookEntity("e".repeat(64), "Harbor Stories", "Author", wordCount = 300, importedAtMillis = 10L)
    private lateinit var database: ReaderDatabase
    private lateinit var annotations: AnnotationsViewModel

    @Before
    fun open() {
        Dispatchers.setMain(Dispatchers.Default)
        val application = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(application, ReaderDatabase::class.java).allowMainThreadQueries().build()
        runBlocking { database.readerDao().addBook(book) }
        annotations = AnnotationsViewModel.createForTest(application, database.readerDao(), AnnotationStore(database), { 100L })
    }

    @After
    fun close() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun aBookmarkInsideAPassageBelongsToIt() = runBlocking {
        mark(45)

        assertEquals(emptyList<Int>(), tap(40, 80))
    }

    @Test
    fun oneTapRemovesOneBookmark() = runBlocking {
        listOf(40, 60, 120).forEach { mark(it) }

        assertEquals(listOf(60, 120), tap(40, 120))
        assertEquals(listOf(120), tap(40, 120))
        assertEquals(listOf(40, 120), tap(40, 120))
    }

    private suspend fun mark(word: Int) =
        database.readerDao().addBookmark(BookmarkEntity(UUID.randomUUID().toString(), book.id, word, null, 1L))

    private suspend fun words() = database.readerDao().bookmarks(book.id).map { it.wordOffset }

    /** Taps the ribbon of a passage and returns the bookmarked words once they have changed. */
    private suspend fun tap(start: Int, end: Int): List<Int> {
        val before = words()
        annotations.toggleBookmark(book.id, start, end, null)
        return withTimeout(5_000) {
            var now = words()
            while (now == before) {
                delay(10)
                now = words()
            }
            now
        }
    }
}
