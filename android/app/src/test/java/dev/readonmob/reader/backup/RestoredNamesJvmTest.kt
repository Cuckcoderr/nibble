package dev.readonmob.reader.backup

import android.content.Context
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalLook
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.data.ShelfBookEntity
import dev.readonmob.reader.data.rows
import dev.readonmob.reader.data.uuid
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RestoredNamesJvmTest {
    private lateinit var context: Context
    private lateinit var folder: File
    private lateinit var phone: ReaderDatabase
    private val book = "a".repeat(64)
    private val shelf = uuid(1)
    private val diary = uuid(2)
    private val tables = listOf(
        "shelves", "shelf_books", "journal_sections", "journal_entries", "journal_books", "reading_runs", "read_word_ranges",
    )

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        folder = File(context.cacheDir, "names-${UUID.randomUUID()}").apply { check(mkdirs()) }
        phone = Room.inMemoryDatabaseBuilder(context, ReaderDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        phone.close(); folder.deleteRecursively()
    }

    private fun manager() = LocalBackupManager(
        context, phone, context.getSharedPreferences("names", 0), libraryDirectory = File(folder, "library"),
    )
    private suspend fun export() =
        File(folder, "${UUID.randomUUID()}.zip").also { manager().exportBackupToFile(it, includeEpubs = false) }
    private suspend fun restore(archive: File, choice: RestoreConflictChoice): Int {
        val preview = manager().previewBackupFromFile(archive)
        manager().applyRestore(preview, choice)
        return preview.summary.journalConflictCount
    }
    private fun snapshot() = tables.associateWith(phone::rows)
    private suspend fun shelfNames() = phone.readerDao().shelves().associate { it.id to it.name }
    private suspend fun titles() = phone.readerDao().journalSections().associate { it.id to it.title }

    /** A shelf with a book, a journal book with a page, and one read passage. */
    private suspend fun fill() {
        val dao = phone.readerDao()
        dao.addBook(BookEntity(book, "Book", null, 200, 1L))
        dao.replaceRun(ReadingRunEntity(uuid(5), book, 1L, finishedAtMillis = 2L, resumeWord = 7))
        dao.addWordCredit(uuid(5), 0, 20)
        dao.createShelf("Favorites", 3L, shelf)
        dao.insertShelfBookIgnore(ShelfBookEntity(shelf, book, 0))
        dao.createJournalSection("Days", 4L, diary)
        dao.insertJournalEntryIgnore(JournalEntryEntity(uuid(11), diary, null, null, null, null, "A page", 0, 5, 6))
        phone.journalBookDao().put(JournalLook(diary, "sand", updatedAtMillis = 70))
    }

    private suspend fun rename() {
        phone.readerDao().renameShelf(shelf, "Loved")
        phone.readerDao().renameJournalSection(diary, "Evenings")
    }

    @Test
    fun theCopysVersionsBringBackItsShelfAndJournalBookNames() = runBlocking {
        fill()
        val copy = export()
        rename()
        restore(copy, RestoreConflictChoice.USE_BACKUP)
        assertEquals(mapOf(shelf to "Favorites"), shelfNames())
        assertEquals(mapOf(diary to "Days"), titles())
    }

    @Test
    fun thisPhonesVersionsKeepItsShelfAndJournalBookNames() = runBlocking {
        fill()
        val copy = export()
        rename()
        val before = snapshot()
        restore(copy, RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(before, snapshot())
    }

    @Test
    fun restoringTheSameCopyTwiceChangesNothingMore() = runBlocking {
        fill()
        val copy = export()
        rename()
        restore(copy, RestoreConflictChoice.USE_BACKUP)
        val once = snapshot()
        restore(copy, RestoreConflictChoice.USE_BACKUP)
        assertEquals(once, snapshot())
    }

    @Test
    fun shelvesAndJournalBooksOfOnlyOneSideAreAllThereAfterwards() = runBlocking {
        fill()
        val dao = phone.readerDao()
        dao.createShelf("Only in the copy", 8L, uuid(3))
        dao.createJournalSection("Copy diary", 8L, uuid(4))
        val copy = export()
        dao.deleteShelf(uuid(3))
        dao.deleteJournalSection(uuid(4))
        dao.createShelf("Only here", 9L, uuid(6))
        dao.createJournalSection("Phone diary", 9L, uuid(7))
        restore(copy, RestoreConflictChoice.USE_BACKUP)
        assertEquals(mapOf(shelf to "Favorites", uuid(3) to "Only in the copy", uuid(6) to "Only here"), shelfNames())
        assertEquals(mapOf(diary to "Days", uuid(4) to "Copy diary", uuid(7) to "Phone diary"), titles())
    }

    @Test
    fun aJournalBookWithAnotherNameAndLookIsOneConflict() = runBlocking {
        fill()
        val copy = export()
        rename()
        // Only the name differs.
        assertEquals(1, restore(copy, RestoreConflictChoice.KEEP_EXISTING))
        phone.journalBookDao().put(JournalLook(diary, "navy", updatedAtMillis = 90))
        assertEquals(1, restore(copy, RestoreConflictChoice.USE_BACKUP))
        assertEquals(0, restore(copy, RestoreConflictChoice.KEEP_EXISTING))
    }

    /** Every row but the shelf's name, which the choice decides. Books, notes and places on a shelf must stay with either. */
    @Test
    fun aShelfWithOnlyAnotherNameAsksWhichToKeepAndLosesNothing() = runBlocking {
        fill()
        val dao = phone.readerDao()
        dao.addBook(BookEntity("b".repeat(64), "Second", null, 200, 1L))
        dao.insertShelfBookIgnore(ShelfBookEntity(shelf, "b".repeat(64), 1))
        dao.addNote(NoteEntity(uuid(21), book, 3, 5, "words", "A thought", 30, 30))
        val copy = export()
        assertEquals("Nothing differs yet", 0, conflicts(copy))
        dao.renameShelf(shelf, "Loved")
        val others = { snapshot() - "shelves" + ("notes" to phone.rows("notes")) + ("books" to phone.rows("books")) }
        val before = others()

        assertEquals(1, conflicts(copy))
        restore(copy, RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(mapOf(shelf to "Loved"), shelfNames())
        assertEquals(before, others())
        repeat(2) {
            restore(copy, RestoreConflictChoice.USE_BACKUP)
            assertEquals(mapOf(shelf to "Favorites"), shelfNames())
            assertEquals(before, others())
            assertEquals("The names are the same now", 0, conflicts(copy))
        }
    }

    private suspend fun conflicts(archive: File) = manager().previewBackupFromFile(archive).also { it.discard() }.summary.totalConflictCount
}
