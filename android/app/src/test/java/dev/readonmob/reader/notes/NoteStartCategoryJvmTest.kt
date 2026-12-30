package dev.readonmob.reader.notes

import android.app.Application
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookCategoryStore
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.highlight
import dev.readonmob.reader.data.uuid
import dev.readonmob.reader.data.ReaderDatabase
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The category a new note starts in. */
@OptIn(ExperimentalCoroutinesApi::class)
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class NoteStartCategoryJvmTest {
    private val book = BookEntity("e".repeat(64), "Harbor Stories", "Author", wordCount = 300, importedAtMillis = 10L)
    private lateinit var database: ReaderDatabase
    private lateinit var categories: BookCategoryStore
    private lateinit var store: NoteStore

    @Before
    fun open() {
        Dispatchers.setMain(Dispatchers.Default)
        val application: Application = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(application, ReaderDatabase::class.java).build()
        runBlocking { database.readerDao().addBook(book) }
        categories = BookCategoryStore(database)
        store = NoteStore(AnnotationsViewModel.createForTest(application, database.readerDao(), AnnotationStore(database)), categories)
    }

    @After
    fun close() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun aQuoteStartsInTheCategoryOfItsMarkAndIsNotYetEdited() = runBlocking {
        val asked = categories.forBook(book.id)[2].id
        val session = load(asked)
        assertEquals(asked, session.categoryId)
        assertFalse("Closing at once keeps no draft", session.hasMeaningfulChanges)
    }

    @Test
    fun aCategoryThatIsGoneGivesTheUsualStart() = runBlocking {
        assertEquals(load(null).categoryId, load("gone").categoryId)
    }

    @Test
    fun aNewNoteOnASplitHighlightTakesEveryPartOfItsSlip() = runBlocking {
        val habits = splitHighlight()
        val request = ReaderNoteRequest(book.id, 1, 2, "The passage.", highlightId = uuid(1))
        save(request, store.load(request, UUID.randomUUID().toString()).withBody("Thought").withCategory(habits))

        val note = database.readerDao().notes(book.id).single().id
        assertEquals(listOf(note to habits, note to habits, null to null), parts())
    }

    @Test
    fun aNoteOnOnePartMovesEveryPartOfItsSlip() = runBlocking {
        val habits = splitHighlight()
        val note = NoteEntity(uuid(9), book.id, 1, 2, null, "Thought", 1L, 1L, categories.forBook(book.id)[0].id)
        database.readerDao().addNote(note)
        database.highlightDao().updateNoteLink(uuid(1), note.id, 1L)

        val request = ReaderNoteRequest(book.id, 1, 2, "", noteId = note.id)
        save(request, store.load(request, UUID.randomUUID().toString()).withCategory(habits))

        assertEquals(listOf(note.id to habits, note.id to habits, null to null), parts())
    }

    /** Two honey parts of one highlight and a third part that has another color. Returns the Habits category. */
    private suspend fun splitHighlight(): String {
        database.highlightDao().upsertAll(
            listOf(1 to "honey", 2 to "honey", 3 to "sky").map { (number, color) ->
                highlight(number, book.id, color).copy(originalMarkId = uuid(1))
            },
        )
        return categories.forBook(book.id)[1].id
    }

    private suspend fun parts() = database.highlightDao().forBook(book.id).sortedBy { it.id }.map { it.noteId to it.categoryId }

    private suspend fun save(request: ReaderNoteRequest, session: NoteEditorSessionState) =
        assertEquals(NoteSaving.Saved, store.save(request, session, confirmed = false))

    private suspend fun load(categoryId: String?) = store.load(
        ReaderNoteRequest(book.id, 10, 20, "The passage.", initialIsQuote = true, categoryId = categoryId),
        UUID.randomUUID().toString(),
    )
}
