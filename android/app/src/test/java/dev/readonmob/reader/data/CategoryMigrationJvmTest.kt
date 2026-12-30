package dev.readonmob.reader.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import dev.readonmob.reader.AndroidHostTest
import java.util.UUID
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CategoryMigrationJvmTest {
    private lateinit var context: Context
    private val name = "categories-${UUID.randomUUID()}.db"
    private val bookA = "a".repeat(64)
    private val bookB = "b".repeat(64)
    private val bookC = "c".repeat(64)
    private val unmarked = "d".repeat(64)
    private var database: ReaderDatabase? = null

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    @After
    fun tearDown() {
        database?.close()
        context.deleteDatabase(name)
    }

    private fun SQLiteDatabase.book(id: String) =
        put("books", "id" to id, "title" to "Book ${id.first()}", "author" to "Author", "wordCount" to 200, "importedAtMillis" to 5L)

    private fun SQLiteDatabase.category(number: Int, name: String, color: Long) =
        put("note_categories", "id" to uuid(number), "name" to name, "colorArgb" to color, "createdAtMillis" to number.toLong())

    private fun SQLiteDatabase.note(number: Int, book: String, category: Int?, paper: String? = null) = put(
        "notes", "id" to uuid(number), "bookId" to book, "startWord" to 1, "endWordExclusive" to 4, "excerpt" to "Words $number",
        "body" to "Note $number", "createdAtMillis" to number.toLong(), "updatedAtMillis" to number + 7L,
        "categoryId" to category?.let(::uuid), "starred" to number % 2, "isQuote" to number % 3 % 2, "paperTone" to paper,
    )

    private fun SQLiteDatabase.mark(number: Int, book: String, marker: String, note: Int? = null) = put(
        "highlights", "id" to uuid(number), "originalMarkId" to uuid(number), "bookId" to book, "startWord" to number % 100,
        "endWordExclusive" to number % 100 + 1, "startChapterIndex" to 0, "startBlockIndex" to 0, "startCharOffset" to number * 10,
        "endChapterIndex" to 0, "endBlockIndex" to 0, "endCharOffset" to number * 10 + 5, "markerId" to marker, "noteId" to note?.let(::uuid),
        "createdAtMillis" to number.toLong(), "updatedAtMillis" to number + 3L,
    )

    /** One row or more in every table that has no part in this change. */
    private fun SQLiteDatabase.everythingElse() {
        put("reading_runs", "id" to uuid(500), "bookId" to bookA, "startedAtMillis" to 1L, "finishedAtMillis" to null, "resumeWord" to 42, "activeMillis" to 900L)
        put("read_word_ranges", "runId" to uuid(500), "startWord" to 0, "endWordExclusive" to 42)
        put("bookmarks", "id" to uuid(501), "bookId" to bookA, "wordOffset" to 12, "label" to "Here", "createdAtMillis" to 2L)
        put("journal_sections", "id" to uuid(502), "title" to "Days", "position" to 0, "createdAtMillis" to 3L)
        put("journal_entries", "id" to uuid(503), "sectionId" to uuid(502), "noteId" to uuid(101), "bookId" to bookA, "startWord" to 1,
            "excerpt" to "Words", "reflection" to "A page", "position" to 0, "createdAtMillis" to 4L, "updatedAtMillis" to 5L)
        put("journal_appearance", "id" to 1, "leather" to "forest", "title" to "Field notes", "paper" to "ruled", "font" to "literata", "trimId" to "desk.trim")
        put("journal_stickers", "id" to uuid(504), "coverId" to 1, "asset" to "desk.sticker.1", "x" to .3, "y" to .2, "width" to .2, "rotation" to 5.0, "layer" to 0)
        put("shelves", "id" to uuid(505), "name" to "Favorites", "position" to 0, "createdAtMillis" to 6L)
        put("shelf_books", "shelfId" to uuid(505), "bookId" to bookA, "position" to 0)
        put("vocabulary", "id" to uuid(506), "word" to "river", "language" to "en", "pronunciation" to null, "definition" to "A stream",
            "bookId" to bookA, "startWord" to 3, "createdAtMillis" to 7L)
        put("reading_activity_days", "dayEpoch" to 20000L, "activeMillis" to 900L, "creditedWords" to 42)
        put("earned_badges", "badgeId" to "first_read", "earnedAtMillis" to 8L, "grantKind" to "legacy", "seen" to 1)
        put("goal_revisions", "id" to uuid(507), "familyId" to uuid(508), "goalType" to "daily", "target" to 10L, "startEpochDay" to 20000L,
            "endEpochDayExclusive" to null, "zoneId" to "UTC", "includeRereads" to 1, "createdAtMillis" to 9L)
        put("goal_periods", "familyId" to uuid(508), "periodKey" to "20000", "revisionId" to uuid(507), "goalType" to "daily", "startEpochDay" to 20000L,
            "endEpochDayExclusive" to 20001L, "target" to 10L, "actual" to 4L, "state" to "active", "completedAtMillis" to null, "updatedAtMillis" to 10L, "seen" to 1)
    }

    private fun draft(category: Int?) = WritingDraftPayload.NoteDraft(
        bookId = bookB, startWord = 2, endWordExclusive = 6, excerpt = "Draft words", body = "Not finished", categoryId = category?.let(::uuid),
        starred = true, isQuote = false, paperTone = "mint", linkedHighlightIds = listOf(uuid(202)),
    )

    private fun SQLiteDatabase.noteDraft(number: Int, payload: WritingDraftPayload.NoteDraft) = put(
        "writing_drafts", "id" to uuid(number), "kind" to "note", "targetId" to null, "bookId" to payload.bookId, "startWord" to payload.startWord,
        "endWordExclusive" to payload.endWordExclusive, "sectionId" to null, "payloadVersion" to 1,
        "payloadJson" to WritingDraftCodec.encode(payload), "updatedAtMillis" to 11L, "baseRevisionMillis" to null,
    )

    /** Fills a version 9 database, upgrades it, and proves that no old field changed. */
    private fun upgrade(fill: (SQLiteDatabase) -> Unit): ReaderDatabase {
        val before = HashMap<String, List<Map<String, String?>>>()
        createOldDatabase(context, name, 9) { db ->
            fill(db)
            for (table in version9Tables) before[table] = rowsOf(table) { db.rawQuery(it, null) }
        }
        val upgraded = ReaderDatabase.open(context, name).also { database = it }
        assertEquals(14, upgraded.openHelper.writableDatabase.version)
        for (table in version9Tables - removedTables) {
            var after = upgraded.oldRows(table)
            if (table == "highlights") {
                assertTrue(after.all { "categoryId" in it && it["categoryId"] == null })
                after = after.map { it - "categoryId" }
            }
            assertEquals(table, before.getValue(table), after)
        }
        upgraded.openHelper.writableDatabase.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
        return upgraded
    }

    @Test
    fun sixCategoriesReachEveryBookThatUsedThem() = runBlocking {
        val db = upgrade { old ->
            listOf(bookA, bookB, bookC, unmarked).forEach { old.book(it) }
            old.category(1, "Doubts", 0xFFB85D3B); old.category(2, "Nature", 0xFF4E7A5B); old.category(3, "Friends", 0xFF3E6B89)
            old.category(4, "Quotes", 0xFFC28E2C); old.category(5, "Jokes", 0xFF83557A); old.category(6, "Facts", 0xFF6B5B4D)
            old.note(101, bookA, 1, "blush"); old.note(102, bookA, 2); old.note(103, bookA, 3, "category")
            old.note(104, bookB, 1); old.note(105, bookB, 4, "mint"); old.note(106, bookC, 5); old.note(107, bookC, 6); old.note(108, bookC, null, "powder")
            old.mark(201, bookA, "rose", 101); old.mark(202, bookB, "honey"); old.mark(203, bookC, "lilac", 106)
            old.noteDraft(301, draft(4))
            old.everythingElse()
        }
        assertTrue((version9Tables - removedTables).all { db.rows(it).isNotEmpty() })
        val byBook = db.bookCategoryDao().all().groupBy { it.bookId }
        assertEquals(setOf(bookA, bookB, bookC), byBook.keys)
        fun used(book: String, count: Int) = byBook.getValue(book).take(count).map { Triple(it.id, it.name, it.colorId) }
        assertEquals(listOf(Triple(uuid(1), "Doubts", "peach"), Triple(uuid(2), "Nature", "sage"), Triple(uuid(3), "Friends", "sky")), used(bookA, 3))
        assertEquals(listOf(Triple(uuid(1), "Doubts", "peach"), Triple(uuid(4), "Quotes", "honey")), used(bookB, 2))
        assertEquals(listOf(Triple(uuid(5), "Jokes", "lilac"), Triple(uuid(6), "Facts", "stone")), used(bookC, 2))
        assertEquals(
            listOf("Doubts", "Nature", "Friends", "Quotes", "Jokes", "Facts", "Style"),
            db.bookCategoryDao().usual().map { it.name },
        )
        val store = BookCategoryStore(db)
        assertEquals(db.bookCategoryDao().usual().map { it.name }, store.forBook(unmarked).map { it.name })
        for (note in db.readerDao().allNotes().filter { it.categoryId != null }) {
            assertEquals(note.categoryId, store.forBook(note.bookId).of(note, null)?.id)
        }
    }

    @Test
    fun oddRecordsAllSurvive() = runBlocking {
        val db = upgrade { old ->
            listOf(bookA, bookB, bookC).forEach { old.book(it) }
            for (i in 1..10) old.category(i, "Clay $i", 0xFFB85D3B)
            old.category(11, "Never used", 0xFF4E7A5B); old.category(12, "Gold", 0xFFC28E2C); old.category(13, "Gold too", 0xFFC28E2C)
            old.category(14, "An old name that is longer than the new limit", 0xFF123456)
            for (i in 1..10) old.note(100 + i, bookA, i)
            old.note(120, bookB, 12); old.note(121, bookB, 13); old.note(122, bookB, 14)
            old.note(130, bookC, 999, "blush"); old.mark(230, bookC, "neon"); old.mark(231, bookC, "sage", 130)
        }
        val dao = db.bookCategoryDao()
        assertEquals((1..10).map(::uuid), dao.forBook(bookA).filter { it.colorId == "peach" }.map { it.id })
        assertEquals(listOf("Gold", "Gold too"), dao.forBook(bookB).filter { it.colorId == "honey" }.map { it.name })
        assertTrue(dao.forBook(bookB).any { it.name == "An old name that is longer than the new limit" })
        assertTrue(dao.forBook(bookC).isEmpty())
        assertTrue(dao.usual().any { it.id == uuid(11) })
        assertNull(BookCategoryStore(db).forBook(bookC).of(null, db.highlightDao().byId(uuid(230))))
        assertEquals("neon", db.highlightDao().byId(uuid(230))?.markerId)
        assertEquals(uuid(999), db.readerDao().note(uuid(130))?.categoryId)
    }

    @Test
    fun aReaderWithoutCategoriesGetsEmptyTablesAndHoneyMeansIdeas() = runBlocking {
        val db = upgrade { old -> old.book(bookA); old.note(101, bookA, null, "butter"); old.mark(201, bookA, "honey") }
        assertTrue(db.bookCategoryDao().all().isEmpty())
        assertTrue(db.bookCategoryDao().usual().isEmpty())
        assertEquals("Ideas", BookCategoryStore(db).forBook(bookA).of(null, db.highlightDao().byId(uuid(201)))?.name)
    }

    @Test
    fun aDraftFromVersionNineOpensWithItsCategoryAndBringsItToTheBook() = runBlocking {
        val payload = draft(4)
        val db = upgrade { old ->
            old.book(bookB); old.category(4, "Quotes", 0xFFC28E2C); old.mark(202, bookB, "honey"); old.noteDraft(301, payload)
            old.put("writing_drafts", "id" to uuid(302), "kind" to "note", "bookId" to bookB, "payloadVersion" to 1, "payloadJson" to "{broken", "updatedAtMillis" to 1L)
        }
        assertEquals(payload, AnnotationStore(db).getDraft(uuid(301))?.payload)
        assertEquals("Quotes", BookCategoryStore(db).forBook(bookB).single { it.id == uuid(4) }.name)
    }

    @Test
    fun everyOldVersionReachesTheNewestThroughTheChain() = runBlocking {
        for (version in 1..9) {
            createOldDatabase(context, name, version) { old ->
                if (version == 1) {
                    old.put("books", "id" to bookA, "title" to "Book", "author" to null, "wordCount" to 200, "comicPageCount" to 0, "importedAtMillis" to 5L)
                } else {
                    old.book(bookA)
                }
            }
            // Room compares every table with the newest exported version here and throws when one differs.
            val db = ReaderDatabase.open(context, name).also { database = it }
            assertEquals("From version $version", bookA, db.readerDao().allBooks().single().id)
            assertTrue(db.bookCategoryDao().all().isEmpty())
            db.close()
            context.deleteDatabase(name)
        }
    }
}
