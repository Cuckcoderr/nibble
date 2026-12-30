package dev.readonmob.reader.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class ReaderDatabaseTest {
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
    fun migratesEightToNineWithEntryAndPreservesDetachedDraft() = runBlocking {
        database.close()
        context.deleteDatabase(databaseName)
        val config = androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(databaseName)
            .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(8) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    version6Schema.forEach { db.execSQL(it) }
                    ReaderDatabase.MIGRATION_6_7.migrate(db)
                    db.execSQL("INSERT INTO earned_badges VALUES ('first_read', 15)")
                    ReaderDatabase.MIGRATION_7_8.migrate(db)
                }
                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        val section = UUID.randomUUID().toString()
        val entry = UUID.randomUUID().toString()
        val draft = UUID.randomUUID().toString()
        val payload = WritingDraftPayload.JournalDraft(section, null, null, null, null, "My second draft", selectionStart = 4, selectionEnd = 5)
        androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(config).use { helper ->
            val db = helper.writableDatabase
            db.execSQL("INSERT INTO journal_sections VALUES ('$section','Ideas',0,10)")
            db.execSQL("INSERT INTO journal_entries VALUES ('$entry','$section',NULL,NULL,NULL,NULL,'Earlier',0,20,21)")
            db.execSQL("INSERT INTO writing_drafts (id,kind,targetId,sectionId,payloadJson,updatedAtMillis,baseRevisionMillis) " +
                "VALUES (?, 'journal_entry', ?, ?, ?, 23, 21)", arrayOf(draft, entry, section, WritingDraftCodec.encode(payload)))
        }
        database = ReaderDatabase.open(context, databaseName)
        val dao = database.readerDao()
        assertEquals("Earlier", dao.allJournalEntries().single().reflection)
        val store = AnnotationStore(database)
        assertEquals(payload, store.getDraft(draft)?.payload)
        dao.deleteJournalSection(section)
        val record = requireNotNull(store.getDraft(draft))
        val journal = JournalStore(database)
        assertNull(journal.commit(record, "Journal"))
        assertTrue(dao.journalSections().isEmpty())
        val saved = journal.commit(record.copy(targetId = null, baseRevisionMillis = null,
            payload = payload.copy(sectionId = "")), "Journal")
        assertEquals("My second draft", saved?.reflection)
        assertEquals(1, dao.journalSections().size)
        assertNull(store.getDraft(draft))
    }

    @Test
    fun migratesVersionOneKeepingTextDataAndDroppingComicData() = runBlocking {
        database.close()
        context.deleteDatabase(databaseName)
        val comicId = "b".repeat(64)
        val textRun = UUID.randomUUID().toString()
        val comicRun = UUID.randomUUID().toString()
        val textNote = UUID.randomUUID().toString()
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(databaseName), null).use { v1 ->
            version1Schema.forEach(v1::execSQL)
            v1.execSQL("INSERT INTO books VALUES ('${book.id}', 'Test Edition', 'Test Author', 200, 2, 100)")
            v1.execSQL("INSERT INTO books VALUES ('$comicId', 'Comic', NULL, 0, 5, 101)")
            v1.execSQL("INSERT INTO reading_runs VALUES ('$textRun', '${book.id}', 120, NULL, 30, NULL)")
            v1.execSQL("INSERT INTO reading_runs VALUES ('$comicRun', '$comicId', 121, NULL, NULL, 3)")
            v1.execSQL("INSERT INTO read_word_ranges VALUES ('$textRun', 0, 40)")
            v1.execSQL("INSERT INTO read_comic_pages VALUES ('$comicRun', 3)")
            v1.execSQL("INSERT INTO notes VALUES ('$textNote', '${book.id}', 12, 15, NULL, 'Quote', 'Mine', 130, 131)")
            v1.execSQL("INSERT INTO notes VALUES ('${UUID.randomUUID()}', '${book.id}', NULL, NULL, 1, NULL, 'Page', 132, 132)")
            v1.version = 1
        }

        database = ReaderDatabase.open(context, databaseName)
        val dao = database.readerDao()

        assertEquals(book, dao.book(book.id))
        assertNull(dao.book(comicId))
        assertEquals(listOf(ReadingRunEntity(textRun, book.id, 120, null, 30)), dao.readingRuns(book.id))
        assertEquals(listOf(ReadWordRangeEntity(textRun, 0, 40)), dao.wordCredit(textRun))
        assertEquals(
            listOf(NoteEntity(textNote, book.id, 12, 15, "Quote", "Mine", 130, 131)),
            dao.notes(book.id),
        )
        database.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
        assertEquals(60, dao.addWordCredit(textRun, startWord = 20, endWordExclusive = 100))
    }

    @Test
    fun migratesVersionTwoToThreeAndTracksActiveTimeCompletionAndRereads() = runBlocking {
        database.close()
        context.deleteDatabase(databaseName)
        val firstRun = UUID.randomUUID().toString()
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(databaseName), null).use { v2 ->
            version2Schema.forEach(v2::execSQL)
            v2.execSQL("INSERT INTO books VALUES ('${book.id}', 'Test Edition', 'Test Author', 200, 100)")
            v2.execSQL("INSERT INTO reading_runs VALUES ('$firstRun', '${book.id}', 120, NULL, 30)")
            v2.execSQL("INSERT INTO read_word_ranges VALUES ('$firstRun', 0, 160)")
            v2.version = 2
        }

        database = ReaderDatabase.open(context, databaseName)
        val dao = database.readerDao()

        assertEquals(0L, dao.readingRun(firstRun)?.activeMillis)
        assertEquals(160, dao.creditedWordCount(firstRun))
        dao.recordReadingVisit(firstRun, emptyList(), 300_000L, dayEpoch = 0L)
        assertEquals(300_000L, dao.readingRun(firstRun)?.activeMillis)

        val beforeFinish = dao.observeLibraryBooks().first().single()
        assertFalse(beforeFinish.isFinished)
        assertEquals(0, beforeFinish.finishedRunCount)

        dao.markRunFinished(firstRun, finishedAtMillis = 500_000L)
        val afterFinish = dao.observeLibraryBooks().first().single()
        assertTrue(afterFinish.isFinished)
        assertEquals(1, afterFinish.finishedRunCount)
        assertEquals(500_000L, afterFinish.firstFinishedAtMillis)

        // Starting a reread moves the shelf state back to Reading while keeping the first finish date.
        val reread = UUID.randomUUID().toString()
        dao.addRun(ReadingRunEntity(id = reread, bookId = book.id, startedAtMillis = 600_000L))
        val duringReread = dao.observeLibraryBooks().first().single()
        assertFalse(duringReread.isFinished)
        assertTrue(duringReread.hasActiveRun)
        assertEquals(1, duringReread.finishedRunCount)
        assertEquals(500_000L, duringReread.firstFinishedAtMillis)
        assertEquals(0, dao.creditedWordCount(reread))
    }

    @Test
    fun migratesVersionThreeToFourAndManagesNamedShelvesAndManualOrder() = runBlocking {
        database.close()
        context.deleteDatabase(databaseName)
        val secondBook = BookEntity("b".repeat(64), "Second Book", null, wordCount = 150, importedAtMillis = 101)
        val unfinishedBook = BookEntity("c".repeat(64), "In Progress", null, wordCount = 120, importedAtMillis = 102)
        val run1 = UUID.randomUUID().toString()
        val run2 = UUID.randomUUID().toString()
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(databaseName), null).use { v3 ->
            version3Schema.forEach(v3::execSQL)
            v3.execSQL("INSERT INTO books VALUES ('${book.id}', 'Test Edition', 'Test Author', 200, 100)")
            v3.execSQL("INSERT INTO books VALUES ('${secondBook.id}', 'Second Book', NULL, 150, 101)")
            v3.execSQL("INSERT INTO books VALUES ('${unfinishedBook.id}', 'In Progress', NULL, 120, 102)")
            v3.execSQL("INSERT INTO reading_runs VALUES ('$run1', '${book.id}', 120, 500, 180, 42000)")
            v3.execSQL("INSERT INTO reading_runs VALUES ('$run2', '${secondBook.id}', 130, 600, 140, 31000)")
            v3.version = 3
        }

        database = ReaderDatabase.open(context, databaseName)
        val dao = database.readerDao()

        assertEquals(42_000L, dao.readingRun(run1)?.activeMillis)
        // Version 14 gives finished books on no shelf a place. Older books have none, and nothing else of them changed.
        assertEquals(listOf(unfinishedBook, secondBook, book), dao.allBooks())
        val places = database.shelfPlacementDao().orderFinished(listOf(book.id, secondBook.id))
        assertEquals(listOf(null, 1, 0), dao.allBooks().map { it.finishedPlace })
        database.shelfPlacementDao().placeFinished(places)
        assertEquals(listOf(null, null, null), dao.allBooks().map { it.finishedPlace })
        val favorites = dao.createShelf("Favorites", createdAtMillis = 1_000L)
        val classics = dao.createShelf("Classics", createdAtMillis = 1_001L)
        assertEquals(listOf("Favorites", "Classics"), dao.shelves().map { it.name })

        dao.moveShelf(classics.id, direction = -1)
        assertEquals(listOf("Classics", "Favorites"), dao.shelves().map { it.name })

        dao.renameShelf(classics.id, "Old Classics")
        assertEquals("Old Classics", dao.shelves().first().name)

        // Unfinished books cannot be assigned to named shelves.
        val rejected = runCatching { dao.setBookShelves(unfinishedBook.id, setOf(favorites.id)) }.exceptionOrNull()
        assertTrue(rejected is IllegalArgumentException)

        // Finished books can belong to shelves and be manually reordered within each shelf.
        dao.setBookShelves(book.id, setOf(favorites.id, classics.id))
        dao.setBookShelves(secondBook.id, setOf(favorites.id))
        assertEquals(listOf(book.id, secondBook.id), dao.shelfBooks(favorites.id).map { it.bookId })

        dao.moveBookOnShelf(favorites.id, secondBook.id, direction = -1)
        assertEquals(listOf(secondBook.id, book.id), dao.shelfBooks(favorites.id).map { it.bookId })

        // Deleting a shelf removes its memberships while keeping the books intact.
        dao.deleteShelf(classics.id)
        assertEquals(listOf(favorites.id), dao.shelves().map { it.id })
        assertEquals(listOf(favorites.id), dao.shelfIdsForBook(book.id))
        assertEquals(book, dao.book(book.id))
        database.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
    }

    @Test
    fun migratesVersionFourToFiveAndPersistsCategoriesBookmarksAndJournalLinks() = runBlocking {
        database.close()
        context.deleteDatabase(databaseName)
        val existingNoteId = UUID.randomUUID().toString()
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(databaseName), null).use { v4 ->
            version4Schema.forEach(v4::execSQL)
            v4.execSQL("INSERT INTO books VALUES ('${book.id}', 'Test Edition', 'Test Author', 200, 100)")
            v4.execSQL("INSERT INTO notes VALUES ('$existingNoteId', '${book.id}', 10, 18, 'Old quote', 'Old note', 110, 110)")
            v4.version = 4
        }

        database = ReaderDatabase.open(context, databaseName)
        val dao = database.readerDao()

        val migratedNote = dao.note(existingNoteId)!!
        assertNull(migratedNote.categoryId)
        assertFalse(migratedNote.starred)
        assertFalse(migratedNote.isQuote)

        val category = dao.createNoteCategory("Characters", colorArgb = 0xFFB85D3B, createdAtMillis = 200)
        dao.updateNote(migratedNote.copy(categoryId = category.id, isQuote = true, updatedAtMillis = 250))
        dao.toggleNoteStar(existingNoteId, updatedAtMillis = 260)
        val updated = dao.note(existingNoteId)!!
        assertEquals(category.id, updated.categoryId)
        assertTrue(updated.starred)
        assertTrue(updated.isQuote)

        val bookmarkId = UUID.randomUUID().toString()
        dao.addBookmark(BookmarkEntity(bookmarkId, book.id, wordOffset = 42, label = "River crossing", createdAtMillis = 300))
        assertEquals(listOf(42), dao.bookmarks(book.id).map { it.wordOffset })

        val sectionA = dao.createJournalSection("Themes", createdAtMillis = 400)
        val sectionB = dao.createJournalSection("Quotes", createdAtMillis = 401)
        dao.moveJournalSection(sectionB.id, direction = -1)
        assertEquals(listOf("Quotes", "Themes"), dao.journalSections().map { it.title })

        val linked = dao.addJournalEntry(
            sectionId = sectionB.id,
            reflection = "Why this line matters",
            noteId = existingNoteId,
            bookId = book.id,
            startWord = 10,
            excerpt = "Old quote",
            createdAtMillis = 500,
        )

        // Deleting the original note preserves the journal entry's reflection, excerpt, and book source link.
        dao.deleteNote(existingNoteId)
        val preserved = dao.journalEntries(sectionB.id).single()
        assertEquals(linked.id, preserved.id)
        assertNull(preserved.noteId)
        assertEquals("Old quote", preserved.excerpt)
        assertEquals("Why this line matters", preserved.reflection)
        assertEquals(book.id, preserved.bookId)
        assertEquals(10, preserved.startWord)
        database.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
    }

    @Test
    fun migratesVersionFiveToSixAndPersistsVocabularyAndActivity() = runBlocking {
        database.close()
        context.deleteDatabase(databaseName)
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(databaseName), null).use { v5 ->
            version5Schema.forEach(v5::execSQL)
            v5.execSQL("INSERT INTO books VALUES ('${book.id}', 'Test Edition', 'Test Author', 200, 100)")
            v5.version = 5
        }

        database = ReaderDatabase.open(context, databaseName)
        val dao = database.readerDao()

        val migratedBook = dao.book(book.id)!!
        assertNull(migratedBook.bookplateId)
        assertNull(migratedBook.bookmarkDesignId)

        val vocabId = UUID.randomUUID().toString()
        dao.addVocabulary(
            VocabularyEntity(vocabId, "lantern", "en", "/ˈlæntərn/", "n. A lamp.", book.id, 12, 500L),
        )
        assertEquals(listOf("lantern"), dao.allVocabulary().map { it.word })

        dao.recordReadingActivity(dayEpoch = 20_000L, activeMillis = 60_000L, creditedWords = 200)
        dao.recordReadingActivity(dayEpoch = 20_000L, activeMillis = 30_000L, creditedWords = 100)
        assertEquals(ReadingActivityDayEntity(20_000L, 90_000L, 300), dao.allReadingActivityDays().single())

        database.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
    }

    @Test
    fun migratesVersionSixToSevenAndPreservesNotesWhileEnablingHighlightsPaperToneAndDrafts() = runBlocking {
        database.close()
        context.deleteDatabase(databaseName)
        val noteId = UUID.randomUUID().toString()
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(databaseName), null).use { v6 ->
            version6Schema.forEach(v6::execSQL)
            v6.execSQL("INSERT INTO books VALUES ('${book.id}', 'Test Edition', 'Test Author', 200, 100, NULL, NULL)")
            v6.execSQL("INSERT INTO notes VALUES ('$noteId', '${book.id}', 10, 18, 'Quote', 'Body', 200, 210, NULL, 1, 0)")
            v6.version = 6
        }

        database = ReaderDatabase.open(context, databaseName)
        val dao = database.readerDao()
        val migratedNote = dao.note(noteId)!!
        assertNull(migratedNote.paperTone)
        assertEquals("Body", migratedNote.body)

        val highlightId = UUID.randomUUID().toString()
        database.highlightDao().upsert(
            HighlightEntity(
                id = highlightId,
                originalMarkId = highlightId,
                bookId = book.id,
                startWord = 10,
                endWordExclusive = 18,
                startChapterIndex = 0,
                startBlockIndex = 0,
                startCharOffset = 5,
                endChapterIndex = 0,
                endBlockIndex = 0,
                endCharOffset = 25,
                markerId = HighlightMarker.SAGE.id,
                noteId = noteId,
                createdAtMillis = 300L,
                updatedAtMillis = 300L,
            ),
        )
        assertEquals(noteId, database.highlightDao().byId(highlightId)?.noteId)

        dao.deleteNote(noteId)
        assertNull(database.highlightDao().byId(highlightId)?.noteId)
        database.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
    }

    // Copied from schemas/dev.readonmob.reader.data.ReaderDatabase/6.json.
    private val version6Schema = listOf(
        "CREATE TABLE IF NOT EXISTS `books` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `author` TEXT, `wordCount` INTEGER NOT NULL, `importedAtMillis` INTEGER NOT NULL, `bookplateId` TEXT DEFAULT NULL, `bookmarkDesignId` TEXT DEFAULT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `reading_runs` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `startedAtMillis` INTEGER NOT NULL, `finishedAtMillis` INTEGER, `resumeWord` INTEGER, `activeMillis` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_reading_runs_bookId` ON `reading_runs` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `notes` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `startWord` INTEGER NOT NULL, `endWordExclusive` INTEGER NOT NULL, `excerpt` TEXT, `body` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, `categoryId` TEXT DEFAULT NULL, `starred` INTEGER NOT NULL DEFAULT 0, `isQuote` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_notes_bookId` ON `notes` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `read_word_ranges` (`runId` TEXT NOT NULL, `startWord` INTEGER NOT NULL, `endWordExclusive` INTEGER NOT NULL, PRIMARY KEY(`runId`, `startWord`), FOREIGN KEY(`runId`) REFERENCES `reading_runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE TABLE IF NOT EXISTS `shelves` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `position` INTEGER NOT NULL, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `shelf_books` (`shelfId` TEXT NOT NULL, `bookId` TEXT NOT NULL, `position` INTEGER NOT NULL, PRIMARY KEY(`shelfId`, `bookId`), FOREIGN KEY(`shelfId`) REFERENCES `shelves`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_shelf_books_shelfId` ON `shelf_books` (`shelfId`)",
        "CREATE INDEX IF NOT EXISTS `index_shelf_books_bookId` ON `shelf_books` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `note_categories` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `colorArgb` INTEGER NOT NULL, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `wordOffset` INTEGER NOT NULL, `label` TEXT, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_bookmarks_bookId` ON `bookmarks` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `journal_sections` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `position` INTEGER NOT NULL, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `journal_entries` (`id` TEXT NOT NULL, `sectionId` TEXT NOT NULL, `noteId` TEXT, `bookId` TEXT, `startWord` INTEGER, `excerpt` TEXT, `reflection` TEXT NOT NULL, `position` INTEGER NOT NULL, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`sectionId`) REFERENCES `journal_sections`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL, FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
        "CREATE INDEX IF NOT EXISTS `index_journal_entries_sectionId` ON `journal_entries` (`sectionId`)",
        "CREATE INDEX IF NOT EXISTS `index_journal_entries_noteId` ON `journal_entries` (`noteId`)",
        "CREATE INDEX IF NOT EXISTS `index_journal_entries_bookId` ON `journal_entries` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `vocabulary` (`id` TEXT NOT NULL, `word` TEXT NOT NULL, `language` TEXT NOT NULL, `pronunciation` TEXT, `definition` TEXT NOT NULL, `bookId` TEXT, `startWord` INTEGER, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
        "CREATE INDEX IF NOT EXISTS `index_vocabulary_bookId` ON `vocabulary` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `reading_activity_days` (`dayEpoch` INTEGER NOT NULL, `activeMillis` INTEGER NOT NULL, `creditedWords` INTEGER NOT NULL, PRIMARY KEY(`dayEpoch`))",
        "CREATE TABLE IF NOT EXISTS `earned_badges` (`badgeId` TEXT NOT NULL, `earnedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`badgeId`))",
        "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
        "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '991cb2a80ce38fa437f415f8d5f0a7eb')",
    )

    // Copied from schemas/dev.readonmob.reader.data.ReaderDatabase/5.json.
    private val version5Schema = listOf(
        "CREATE TABLE IF NOT EXISTS `books` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `author` TEXT, `wordCount` INTEGER NOT NULL, `importedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `reading_runs` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `startedAtMillis` INTEGER NOT NULL, `finishedAtMillis` INTEGER, `resumeWord` INTEGER, `activeMillis` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_reading_runs_bookId` ON `reading_runs` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `notes` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `startWord` INTEGER NOT NULL, `endWordExclusive` INTEGER NOT NULL, `excerpt` TEXT, `body` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, `categoryId` TEXT DEFAULT NULL, `starred` INTEGER NOT NULL DEFAULT 0, `isQuote` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_notes_bookId` ON `notes` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `read_word_ranges` (`runId` TEXT NOT NULL, `startWord` INTEGER NOT NULL, `endWordExclusive` INTEGER NOT NULL, PRIMARY KEY(`runId`, `startWord`), FOREIGN KEY(`runId`) REFERENCES `reading_runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE TABLE IF NOT EXISTS `shelves` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `position` INTEGER NOT NULL, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `shelf_books` (`shelfId` TEXT NOT NULL, `bookId` TEXT NOT NULL, `position` INTEGER NOT NULL, PRIMARY KEY(`shelfId`, `bookId`), FOREIGN KEY(`shelfId`) REFERENCES `shelves`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_shelf_books_shelfId` ON `shelf_books` (`shelfId`)",
        "CREATE INDEX IF NOT EXISTS `index_shelf_books_bookId` ON `shelf_books` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `note_categories` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `colorArgb` INTEGER NOT NULL, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `wordOffset` INTEGER NOT NULL, `label` TEXT, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_bookmarks_bookId` ON `bookmarks` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `journal_sections` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `position` INTEGER NOT NULL, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `journal_entries` (`id` TEXT NOT NULL, `sectionId` TEXT NOT NULL, `noteId` TEXT, `bookId` TEXT, `startWord` INTEGER, `excerpt` TEXT, `reflection` TEXT NOT NULL, `position` INTEGER NOT NULL, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`sectionId`) REFERENCES `journal_sections`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL, FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
        "CREATE INDEX IF NOT EXISTS `index_journal_entries_sectionId` ON `journal_entries` (`sectionId`)",
        "CREATE INDEX IF NOT EXISTS `index_journal_entries_noteId` ON `journal_entries` (`noteId`)",
        "CREATE INDEX IF NOT EXISTS `index_journal_entries_bookId` ON `journal_entries` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
        "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'c8883a3c9d70380462fc157803289095')",
    )

    // Copied from schemas/dev.readonmob.reader.data.ReaderDatabase/4.json.
    private val version4Schema = listOf(
        "CREATE TABLE IF NOT EXISTS `books` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `author` TEXT, `wordCount` INTEGER NOT NULL, `importedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `reading_runs` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `startedAtMillis` INTEGER NOT NULL, `finishedAtMillis` INTEGER, `resumeWord` INTEGER, `activeMillis` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_reading_runs_bookId` ON `reading_runs` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `notes` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `startWord` INTEGER NOT NULL, `endWordExclusive` INTEGER NOT NULL, `excerpt` TEXT, `body` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_notes_bookId` ON `notes` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `read_word_ranges` (`runId` TEXT NOT NULL, `startWord` INTEGER NOT NULL, `endWordExclusive` INTEGER NOT NULL, PRIMARY KEY(`runId`, `startWord`), FOREIGN KEY(`runId`) REFERENCES `reading_runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE TABLE IF NOT EXISTS `shelves` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `position` INTEGER NOT NULL, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `shelf_books` (`shelfId` TEXT NOT NULL, `bookId` TEXT NOT NULL, `position` INTEGER NOT NULL, PRIMARY KEY(`shelfId`, `bookId`), FOREIGN KEY(`shelfId`) REFERENCES `shelves`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_shelf_books_shelfId` ON `shelf_books` (`shelfId`)",
        "CREATE INDEX IF NOT EXISTS `index_shelf_books_bookId` ON `shelf_books` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
        "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'b1045e83251e5802838a6d8f6063cb1c')",
    )

    // Copied from schemas/dev.readonmob.reader.data.ReaderDatabase/3.json.
    private val version3Schema = listOf(
        "CREATE TABLE IF NOT EXISTS `books` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `author` TEXT, `wordCount` INTEGER NOT NULL, `importedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `reading_runs` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `startedAtMillis` INTEGER NOT NULL, `finishedAtMillis` INTEGER, `resumeWord` INTEGER, `activeMillis` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_reading_runs_bookId` ON `reading_runs` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `notes` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `startWord` INTEGER NOT NULL, `endWordExclusive` INTEGER NOT NULL, `excerpt` TEXT, `body` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_notes_bookId` ON `notes` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `read_word_ranges` (`runId` TEXT NOT NULL, `startWord` INTEGER NOT NULL, `endWordExclusive` INTEGER NOT NULL, PRIMARY KEY(`runId`, `startWord`), FOREIGN KEY(`runId`) REFERENCES `reading_runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
        "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '496a335cbd4977e5e4b081ebb1860018')",
    )

    // Copied from schemas/dev.readonmob.reader.data.ReaderDatabase/2.json.
    private val version2Schema = listOf(
        "CREATE TABLE IF NOT EXISTS `books` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `author` TEXT, `wordCount` INTEGER NOT NULL, `importedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `reading_runs` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `startedAtMillis` INTEGER NOT NULL, `finishedAtMillis` INTEGER, `resumeWord` INTEGER, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_reading_runs_bookId` ON `reading_runs` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `notes` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `startWord` INTEGER NOT NULL, `endWordExclusive` INTEGER NOT NULL, `excerpt` TEXT, `body` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_notes_bookId` ON `notes` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `read_word_ranges` (`runId` TEXT NOT NULL, `startWord` INTEGER NOT NULL, `endWordExclusive` INTEGER NOT NULL, PRIMARY KEY(`runId`, `startWord`), FOREIGN KEY(`runId`) REFERENCES `reading_runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
        "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'e1b71748476aefd5becfe767b8da328f')",
    )

    // Copied from schemas/dev.readonmob.reader.data.ReaderDatabase/1.json.
    private val version1Schema = listOf(
        "CREATE TABLE IF NOT EXISTS `books` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `author` TEXT, `wordCount` INTEGER NOT NULL, `comicPageCount` INTEGER NOT NULL, `importedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `reading_runs` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `startedAtMillis` INTEGER NOT NULL, `finishedAtMillis` INTEGER, `resumeWord` INTEGER, `resumePageIndex` INTEGER, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_reading_runs_bookId` ON `reading_runs` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `notes` (`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `startWord` INTEGER, `endWordExclusive` INTEGER, `pageIndex` INTEGER, `excerpt` TEXT, `body` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_notes_bookId` ON `notes` (`bookId`)",
        "CREATE TABLE IF NOT EXISTS `read_word_ranges` (`runId` TEXT NOT NULL, `startWord` INTEGER NOT NULL, `endWordExclusive` INTEGER NOT NULL, PRIMARY KEY(`runId`, `startWord`), FOREIGN KEY(`runId`) REFERENCES `reading_runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE TABLE IF NOT EXISTS `read_comic_pages` (`runId` TEXT NOT NULL, `pageIndex` INTEGER NOT NULL, PRIMARY KEY(`runId`, `pageIndex`), FOREIGN KEY(`runId`) REFERENCES `reading_runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
        "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '2e71d15f8f218b034a9db7fde72d503e')",
    )
}
