package dev.readonmob.reader.backup

import android.content.Context
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.BookCategoryStore
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.CategoryChange
import dev.readonmob.reader.data.CategoryRules
import dev.readonmob.reader.data.NoteCategoryEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.highlight
import dev.readonmob.reader.data.rows
import dev.readonmob.reader.data.uuid
import dev.readonmob.reader.data.removedTables
import dev.readonmob.reader.data.version9Tables
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
class CategoryBackupJvmTest {
    private lateinit var context: Context
    private lateinit var folder: File
    private lateinit var phone: ReaderDatabase
    private lateinit var clean: ReaderDatabase
    private val bookA = "a".repeat(64)
    private val bookB = "b".repeat(64)
    private val quotes = NoteCategoryEntity(uuid(1), "Quotes", 0xFFC28E2C, 1)
    private val doubts = NoteCategoryEntity(uuid(2), "Doubts", 0xFFB85D3B, 2)
    private val tables = version9Tables - removedTables + listOf("book_categories", "usual_categories")

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        folder = File(context.cacheDir, "categories-${UUID.randomUUID()}").apply { check(mkdirs()) }
        phone = open(); clean = open()
    }

    @After
    fun tearDown() {
        phone.close(); clean.close(); folder.deleteRecursively()
    }

    private fun open() = Room.inMemoryDatabaseBuilder(context, ReaderDatabase::class.java).allowMainThreadQueries().build()
    private fun manager(db: ReaderDatabase) = LocalBackupManager(
        context, db, context.getSharedPreferences("categories-${System.identityHashCode(db)}", 0), libraryDirectory = File(folder, "${System.identityHashCode(db)}"),
    )
    private suspend fun export(db: ReaderDatabase, name: String = "new.zip") =
        File(folder, name).also { manager(db).exportBackupToFile(it, includeEpubs = false) }
    private suspend fun restore(db: ReaderDatabase, archive: File, choice: RestoreConflictChoice = RestoreConflictChoice.KEEP_EXISTING): BackupPreview {
        val preview = manager(db).previewBackupFromFile(archive)
        manager(db).applyRestore(preview, choice)
        return preview
    }
    private fun manifest(archive: File) = ZipFile(archive).use { JSONObject(it.getInputStream(it.getEntry("manifest.json")).bufferedReader().readText()) }
    private fun archive(name: String, manifest: JSONObject) = File(folder, name).also { file ->
        ZipOutputStream(file.outputStream()).use { it.putNextEntry(ZipEntry("manifest.json")); it.write(manifest.toString().toByteArray()); it.closeEntry() }
    }

    /** The Books build writes the same manifest without the two lists and without a category on highlights. */
    private fun asBooksBuild(archive: File) = archive("books-build.zip", manifest(archive).apply {
        remove("bookCategories"); remove("usualCategories")
        val marks = getJSONArray("highlights")
        for (i in 0 until marks.length()) marks.getJSONObject(i).remove("categoryId")
    })

    private suspend fun fill(db: ReaderDatabase) {
        val dao = db.readerDao()
        for (id in listOf(bookA, bookB)) dao.addBook(BookEntity(id, "Book", null, 200, 1L))
        for (category in listOf(quotes, doubts)) dao.insertNoteCategoryIgnore(category)
        dao.addNote(NoteEntity(uuid(10), bookA, 0, 1, null, "One", 10, 10, quotes.id, paperTone = "mint"))
        dao.addNote(NoteEntity(uuid(11), bookA, 2, 3, null, "Two", 11, 11, doubts.id))
        dao.addNote(NoteEntity(uuid(12), bookB, 2, 3, null, "Three", 12, 12, quotes.id))
        dao.addNote(NoteEntity(uuid(13), bookB, 4, 5, null, "Missing", 13, 13, uuid(999)))
        db.highlightDao().upsertAll(listOf(highlight(20, bookA, "sage", uuid(10)), highlight(21, bookB, "honey"), highlight(22, bookB, "neon")))
    }

    /** What the migration leaves on a phone that had these records in version 9. */
    private suspend fun migrated(db: ReaderDatabase) {
        fill(db)
        val usual = CategoryRules.usualFrom(listOf(quotes, doubts))
        db.bookCategoryDao().insertUsualIgnore(usual)
        db.bookCategoryDao().insertIgnore(CategoryRules.rowsFor(bookA, listOf(quotes, doubts), usual) + CategoryRules.rowsFor(bookB, listOf(quotes), usual))
    }

    private fun snapshot(db: ReaderDatabase) = tables.associateWith(db::rows)

    @Test
    fun aBooksBuildArchiveGivesTheSameRowsAsTheMigrationAndTheSecondRestoreChangesNothing() = runBlocking {
        migrated(phone)
        val old = asBooksBuild(export(phone))
        assertTrue(restore(clean, old).conflicts.isEmpty())
        assertEquals(snapshot(phone), snapshot(clean))
        val once = snapshot(clean)
        for (choice in RestoreConflictChoice.entries) {
            assertTrue(restore(clean, old, choice).conflicts.isEmpty())
            assertEquals(once, snapshot(clean))
        }
    }

    @Test
    fun aMinimalVersionOneArchiveKeepsEachNoteInItsCategory() = runBlocking {
        val book = JSONObject().put("id", bookA).put("title", "Book").put("author", JSONObject.NULL).put("wordCount", 200).put("importedAtMillis", 1)
        fun note(number: Int, category: String?) = JSONObject().put("id", uuid(number)).put("bookId", bookA).put("startWord", 1).put("endWordExclusive", 2)
            .put("excerpt", JSONObject.NULL).put("body", "Old").put("createdAtMillis", 1).put("updatedAtMillis", 1).put("categoryId", category)
        val root = JSONObject().put("format", "readonmob.local-backup").put("version", 1).put("books", JSONArray(listOf(book)))
            .put("readingRuns", JSONArray()).put("readWordRanges", JSONArray()).put("includedEpubs", JSONArray())
            .put("notes", JSONArray(listOf(note(10, doubts.id), note(11, null))))
            .put("noteCategories", JSONArray(listOf(JSONObject().put("id", doubts.id).put("name", "Doubts").put("colorArgb", doubts.colorArgb).put("createdAtMillis", 2))))
        val file = archive("minimal.zip", root)
        restore(clean, file)
        assertEquals("Doubts", BookCategoryStore(clean).forBook(bookA).single { it.id == doubts.id }.name)
        assertEquals(doubts.id, clean.readerDao().note(uuid(10))?.categoryId)
        val once = snapshot(clean)
        restore(clean, file, RestoreConflictChoice.USE_BACKUP)
        assertEquals(once, snapshot(clean))

        val plain = open()
        restore(plain, archive("plain.zip", root.apply { remove("noteCategories"); put("notes", JSONArray(listOf(note(11, null)))) }))
        assertTrue(plain.bookCategoryDao().all().isEmpty() && plain.bookCategoryDao().usual().isEmpty())
        plain.close()
    }

    @Test
    fun aNewArchiveRestoresCategoriesOrderUsualNamesAndMarksOnACleanAppTwice() = runBlocking {
        migrated(phone)
        val store = BookCategoryStore(phone, now = { 90L }, newId = { uuid(50) })
        store.add(bookA, "Harbors")
        store.rename(bookB, quotes.id, "Lines")
        store.renameUsual(CategoryRules.starting[1].id, "Routines")
        store.move(bookB, null, listOf(uuid(21)), store.forBook(bookB).first { it.name == "People" }.id)
        val archive = export(phone)
        assertTrue(restore(clean, archive).conflicts.isEmpty())
        assertEquals(snapshot(phone), snapshot(clean))
        for (choice in RestoreConflictChoice.entries) {
            assertEquals(0, restore(clean, archive, choice).summary.totalConflictCount)
            assertEquals(snapshot(phone), snapshot(clean))
        }
    }

    @Test
    fun anOldArchiveOverAMigratedPhoneHasNoConflictsAndKeepsTheCategoriesOfHighlights() = runBlocking {
        migrated(phone)
        val old = asBooksBuild(export(phone))
        phone.highlightDao().upsert(requireNotNull(phone.highlightDao().byId(uuid(21))).copy(categoryId = quotes.id))
        val before = snapshot(phone)
        for (choice in RestoreConflictChoice.entries) {
            assertTrue(restore(phone, old, choice).conflicts.isEmpty())
            assertEquals(before, snapshot(phone))
        }
    }

    @Test
    fun aRenamedCategoryIsOneConflictAndTheReaderDecides() = runBlocking {
        migrated(phone); migrated(clean)
        assertTrue(BookCategoryStore(phone, now = { 90L }).rename(bookA, doubts.id, "Archive name") is CategoryChange.Done)
        val new = export(phone)
        val old = asBooksBuild(new)
        assertTrue(BookCategoryStore(clean, now = { 91L }).rename(bookA, doubts.id, "Phone name") is CategoryChange.Done)
        suspend fun name() = BookCategoryStore(clean).forBook(bookA).single { it.id == doubts.id }.name

        val preview = restore(clean, new)
        assertEquals(1, preview.summary.categoryConflictCount)
        assertEquals(1, preview.summary.totalConflictCount)
        assertEquals("Phone name", name())
        restore(clean, new, RestoreConflictChoice.USE_BACKUP)
        assertEquals("Archive name", name())
        assertEquals(0, restore(clean, new).summary.totalConflictCount)
        // The old archive only knows the first name.
        assertEquals(1, restore(clean, old, RestoreConflictChoice.USE_BACKUP).summary.categoryConflictCount)
        assertEquals("Doubts", name())
    }

    @Test
    fun aBookOnThePhoneKeepsItsOwnListAndGainsWhatTheArchiveUsed() = runBlocking {
        migrated(phone)
        clean.readerDao().addBook(BookEntity(bookA, "Book", null, 200, 1L))
        val own = BookCategoryStore(clean, now = { 5L }, newId = { uuid(60) })
        own.add(bookA, "Mine")
        restore(clean, export(phone))
        val names = own.forBook(bookA).map { it.name }
        assertEquals(listOf("Ideas", "Habits", "People", "Style", "Funny", "Mine"), names.take(6))
        assertTrue(names.containsAll(listOf("Quotes", "Doubts")))
        assertEquals(names.size, clean.bookCategoryDao().forBook(bookA).map { it.position }.toSet().size)
        assertEquals("Quotes", own.forBook(bookB).first().name)
    }

    @Test
    fun brokenListsAreRefusedBeforeAnythingChanges() = runBlocking {
        migrated(phone)
        val good = export(phone)
        fun broken(change: (JSONObject) -> Unit) = archive("broken-${UUID.randomUUID()}.zip", manifest(good).also(change))
        val bad = listOf(
            broken { it.getJSONArray("bookCategories").getJSONObject(0).put("bookId", "e".repeat(64)) },
            broken { it.getJSONArray("bookCategories").getJSONObject(0).put("id", "not-an-id") },
            broken { it.getJSONArray("bookCategories").getJSONObject(0).put("name", " ") },
            broken { it.getJSONArray("bookCategories").getJSONObject(0).put("position", -1) },
            broken { it.getJSONArray("bookCategories").put(it.getJSONArray("bookCategories").getJSONObject(0)) },
            broken { it.getJSONArray("usualCategories").put(it.getJSONArray("usualCategories").getJSONObject(0)) },
            broken { it.getJSONArray("highlights").getJSONObject(0).put("categoryId", "x") },
        )
        for (file in bad) assertTrue(runCatching { manager(clean).previewBackupFromFile(file) }.exceptionOrNull() is BackupFormatException)
        assertNull(clean.readerDao().book(bookA))
        // A color from a later version is kept.
        val later = broken { it.getJSONArray("bookCategories").getJSONObject(0).put("colorId", "ultraviolet") }
        restore(clean, later)
        assertTrue(clean.bookCategoryDao().all().any { it.colorId == "ultraviolet" })
    }
}
