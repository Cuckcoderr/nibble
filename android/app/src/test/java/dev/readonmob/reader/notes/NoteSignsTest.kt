package dev.readonmob.reader.notes

import dev.readonmob.reader.AndroidHostTest
import org.junit.experimental.categories.Category
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.NoteEntity
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** A note and a highlight take the same signs, and deleting either has a way back. Invented data only. */
@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class NoteSignsTest {
    private val app = ApplicationProvider.getApplicationContext<ReaderApplication>()
    private val dao = app.database.readerDao()
    private val book = "f".repeat(64)
    private lateinit var model: NotesViewModel

    @Before
    fun aBookWithAWordlessNote() = runBlocking {
        dao.insertBookIgnore(BookEntity(book, "Harbor", null, wordCount = 100, importedAtMillis = 1L))
        dao.addNote(NoteEntity(UUID.randomUUID().toString(), book, 10, 14, "the quiet quay", "", 1L, 1L))
        InstrumentationRegistry.getInstrumentation().runOnMainSync { model = NotesViewModel(app) }
    }

    @After
    fun clean() = app.database.openHelper.writableDatabase.execSQL("DELETE FROM books WHERE id = '$book'")

    private fun slip(ready: (SlipItem?) -> Boolean): SlipItem? = runBlocking {
        withTimeout(10_000) { model.list.first { list -> list != null && ready(list.books.firstOrNull { it.book.id == book }?.slips?.singleOrNull()) } }
            ?.books?.firstOrNull { it.book.id == book }?.slips?.singleOrNull()
    }

    private fun main(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    @Test
    fun aHighlightTakesAStarAndAQuoteSignAndComesBackWithBoth() {
        val item = requireNotNull(slip { it != null })
        assertTrue(item.isHighlight)
        main { model.toggleStar(item) }
        val starred = requireNotNull(slip { it?.note?.starred == true })
        main { model.toggleQuote(starred) }
        val both = requireNotNull(slip { it?.note?.isQuote == true })
        assertTrue("Still a highlight", both.isHighlight)
        main { model.delete(both) }
        slip { it == null }
        main { model.undo() }
        val back = requireNotNull(slip { it != null })
        assertEquals(both.note, back.note)
    }
}
