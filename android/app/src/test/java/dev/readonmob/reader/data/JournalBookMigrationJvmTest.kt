package dev.readonmob.reader.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JournalBookMigrationJvmTest {
    private lateinit var context: Context
    private val name = "journal-books-${UUID.randomUUID()}.db"
    private val book = "a".repeat(64)
    private var database: ReaderDatabase? = null
    private val oldTables = version9Tables - removedTables + listOf("book_categories", "usual_categories")

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    @After
    fun tearDown() {
        database?.close()
        context.deleteDatabase(name)
    }

    private fun SQLiteDatabase.section(number: Int, title: String, position: Int) =
        put("journal_sections", "id" to uuid(number), "title" to title, "position" to position, "createdAtMillis" to number.toLong())

    private fun SQLiteDatabase.entry(number: Int, section: Int, words: String, note: Int? = null, passage: Boolean = false) = put(
        "journal_entries", "id" to uuid(number), "sectionId" to uuid(section), "noteId" to note?.let(::uuid),
        "bookId" to book.takeIf { passage }, "startWord" to 7.takeIf { passage }, "excerpt" to "The passage".takeIf { passage },
        "reflection" to words, "position" to number, "createdAtMillis" to number.toLong(), "updatedAtMillis" to number + 1L,
    )

    private fun SQLiteDatabase.cover(leather: String = "forest", trim: String = "desk.trim") = put(
        "journal_appearance", "id" to 1, "leather" to leather, "title" to "Field notes", "paper" to "ruled", "font" to "system_serif", "trimId" to trim,
    )

    private fun SQLiteDatabase.sticker(number: Int, asset: String, layer: Int, x: Double = .3, rotation: Double = 0.0) = put(
        "journal_stickers", "id" to uuid(number), "coverId" to 1, "asset" to asset, "x" to x, "y" to .2,
        "width" to .15, "rotation" to rotation, "layer" to layer,
    )

    /** No row points at a missing one, and nothing is left of the badges and stickers. */
    private fun assertClean(db: ReaderDatabase) {
        db.openHelper.writableDatabase.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
        assertEquals(emptySet<String>(), rowsOf("sqlite_master") { db.openHelper.writableDatabase.query(it) }.map { it["name"] }.toSet() intersect removedTables)
    }

    /** Fills a version 10 database, upgrades it, and proves that no old field changed. */
    private fun upgrade(fill: (SQLiteDatabase) -> Unit): ReaderDatabase {
        val before = HashMap<String, List<Map<String, String?>>>()
        createOldDatabase(context, name, 10) { db ->
            fill(db)
            for (table in oldTables) before[table] = rowsOf(table) { db.rawQuery(it, null) }
        }
        val upgraded = ReaderDatabase.open(context, name).also { database = it }
        assertEquals(14, upgraded.openHelper.writableDatabase.version)
        for (table in oldTables) {
            assertEquals(table, before.getValue(table), upgraded.oldRows(table))
        }
        assertClean(upgraded)
        return upgraded
    }

    @Test
    fun theFirstBookReceivesTheColorAndTheWordsOfTheOldCover() = runBlocking {
        val db = upgrade { old ->
            old.put("books", "id" to book, "title" to "Book", "author" to null, "wordCount" to 200, "importedAtMillis" to 5L)
            old.put("notes", "id" to uuid(900), "bookId" to book, "startWord" to 7, "endWordExclusive" to 9, "excerpt" to "The passage",
                "body" to "A note", "createdAtMillis" to 1L, "updatedAtMillis" to 2L, "starred" to 1, "isQuote" to 0)
            old.put("reading_runs", "id" to uuid(901), "bookId" to book, "startedAtMillis" to 1L, "resumeWord" to 42, "activeMillis" to 900L)
            old.put("read_word_ranges", "runId" to uuid(901), "startWord" to 0, "endWordExclusive" to 42)
            old.put("bookmarks", "id" to uuid(902), "bookId" to book, "wordOffset" to 12, "label" to "Here", "createdAtMillis" to 2L)
            old.section(2, "Second", 1); old.section(1, "Days", 0); old.section(3, "Third", 2)
            old.entry(11, 1, "One page"); old.entry(12, 1, "Another", note = 900, passage = true); old.entry(13, 3, "Last")
            old.cover()
            old.sticker(21, "aviary.sticker.1", 1, .81, -12.5); old.sticker(22, "future.badge", 0)
            old.sticker(23, "aviary.sticker.1", 2, .4, 30.0); old.sticker(24, "aviary.sticker.1", 3)
            old.put("writing_drafts", "id" to uuid(31), "kind" to "journal_entry", "sectionId" to null, "payloadVersion" to 1,
                "payloadJson" to WritingDraftCodec.encode(WritingDraftPayload.JournalDraft(uuid(1), null, null, null, null, "Half a page")), "updatedAtMillis" to 6L)
        }
        for (table in listOf("notes", "reading_runs", "read_word_ranges", "bookmarks", "writing_drafts")) assertEquals(table, 1, db.rows(table).size)
        val looks = db.journalBookDao().looks()
        assertEquals(listOf(uuid(1), uuid(2), uuid(3)), looks.map { it.sectionId })
        with(looks[0]) {
            assertEquals(listOf("forest", "Field notes"), listOf(cloth, coverTitle))
            assertEquals(JournalLooks.FROM_OLD_COVER, updatedAtMillis)
        }
        // The other books start plain, each in its own cloth.
        assertEquals(listOf("navy", "chestnut"), looks.drop(1).map { it.cloth })
        assertTrue(looks.drop(1).all { it.coverTitle.isEmpty() && it.updatedAtMillis == JournalLooks.UNTOUCHED })
    }

    @Test
    fun aReaderWithoutACoverKeepsTheClothTheyKnow() = runBlocking {
        val db = upgrade { old -> for (i in 1..20) old.section(i, "Book $i", i) }
        val looks = db.journalBookDao().looks()
        assertEquals(20, looks.size)
        assertEquals(JournalLooks.FIRST_CLOTH, looks.first().cloth)
        assertEquals(6, looks.take(6).distinctBy { it.cloth }.size)
    }

    @Test
    fun aCoverWithoutABookIsGoneAndNewBooksTakeTheirOwnCloth() = runBlocking {
        val db = upgrade { old -> old.cover("unknown.leather", "unknown.trim"); old.sticker(21, "aviary.sticker.2", 0) }
        assertTrue(db.journalBookDao().looks().isEmpty())
        val first = db.createJournalBook("Days", 40)
        val second = db.createJournalBook("Trips", 41)
        assertEquals(listOf("navy", "chestnut"), db.journalBookDao().looks().map { it.cloth })
        for (id in listOf(first.id, second.id)) db.readerDao().deleteJournalSection(id)
        assertTrue(db.rows("journal_books").isEmpty())
    }

    /** The update that a phone with version 12 makes: every journal keeps its color, its words, its place and its pages. */
    @Test
    fun versionTwelveLosesOnlyItsBadgesAndStickers() = runBlocking {
        val kept = version9Tables - removedTables - "journal_sections" + listOf("book_categories", "usual_categories", "journal_sections")
        val before = HashMap<String, List<Map<String, String?>>>()
        createOldDatabase(context, name, 12) { old ->
            old.put("books", "id" to book, "title" to "Book", "author" to null, "wordCount" to 200, "importedAtMillis" to 5L, "bookmarkDesignId" to "mark_brass")
            old.section(1, "Days", 0); old.section(2, "Trips", 1); old.section(3, "Plain", 2)
            old.entry(11, 1, "One page"); old.entry(12, 2, "Another", passage = true)
            fun dressed(number: Int, cloth: String, title: String, at: Long, vararg place: Pair<String, Any?>) = old.put(
                "journal_books", "sectionId" to uuid(number), "cloth" to cloth, "stamp" to "desk.sticker.3", "edge" to "desk.trim", "paper" to "ruled",
                "font" to "system_serif", "coverTitle" to title, "updatedAtMillis" to at, *place,
            )
            dressed(1, "oxblood", "Old words", 70, "placeX" to .25, "placeY" to 1.5, "placeWidth" to .5, "placeLayer" to 2)
            dressed(2, "sand", "", 0)
            old.put("journal_book_stickers", "sectionId" to uuid(1), "id" to uuid(21), "asset" to "desk.sticker.1", "x" to .3, "y" to .2, "width" to .2,
                "rotation" to 5.0, "layer" to 0)
            old.cover(); old.sticker(22, "desk.sticker.2", 0)
            old.put("earned_badges", "badgeId" to "first_read", "earnedAtMillis" to 8L, "grantKind" to "live", "seen" to 0)
            for (table in kept) before[table] = rowsOf(table) { old.rawQuery(it, null) }
        }
        val db = ReaderDatabase.open(context, name).also { database = it }
        assertEquals(
            listOf(JournalLook(uuid(1), "oxblood", "Old words", 70, JournalPlace(.25f, 1.5f, .5f, 2)), JournalLook(uuid(2), "sand")),
            db.journalBookDao().looks(),
        )
        for (table in kept) assertEquals(table, before.getValue(table), db.oldRows(table))
        assertClean(db)
        // Deleting a journal still takes its look with it.
        db.readerDao().deleteJournalSection(uuid(1))
        assertEquals(listOf(uuid(2)), db.journalBookDao().looks().map { it.sectionId })
    }

    @Test
    fun anEmptyJournalStaysEmptyAndANewReaderStartsWithBlue() = runBlocking {
        val db = upgrade { }
        assertTrue(db.journalBookDao().looks().isEmpty())
        db.createJournalBook("Journal", 1)
        assertEquals("navy", db.journalBookDao().looks().single().cloth)
    }

    @Test
    fun everyOldVersionReachesTheNewestWithItsJournal() = runBlocking {
        for (version in 5..12) {
            createOldDatabase(context, name, version) { old ->
                old.section(1, "Days", 0); old.entry(11, 1, "One page")
                if (version >= 11) old.put("journal_books", "sectionId" to uuid(1), "cloth" to "forest", "stamp" to "none", "edge" to "plain",
                    "paper" to "ruled", "font" to "literata", "coverTitle" to "Days", "updatedAtMillis" to 5L)
                if (version >= 9) { old.cover(); old.sticker(21, "desk.sticker.2", 0) }
            }
            // Room compares every table with the newest exported version here and throws when one differs.
            val db = ReaderDatabase.open(context, name).also { database = it }
            assertEquals("From version $version", "One page", db.readerDao().allJournalEntries().single().reflection)
            assertEquals(if (version >= 9) "forest" else JournalLooks.FIRST_CLOTH, db.journalBookDao().looks().single().cloth)
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun theShelfShowsEveryBookAndAChangeStaysInItsBook() = runBlocking {
        val db = upgrade { old -> old.section(1, "Days", 0); old.section(2, "Trips", 1); old.cover(); old.sticker(21, "desk.sticker.2", 0) }
        val (days, trips) = db.observeJournalBooks().first()
        assertEquals(listOf("Days", "Trips"), listOf(days.section.title, trips.section.title))
        assertEquals("forest", days.look.cloth)
        val changed = db.changeJournalLook(uuid(2), 60) { it.copy(cloth = "charcoal") }
        assertEquals(trips.look.copy(cloth = "charcoal", updatedAtMillis = 60), changed)
        assertEquals(listOf(days.look, changed), db.observeJournalBooks().first().map { it.look })
        db.readerDao().deleteJournalSection(uuid(1))
        assertEquals(listOf(changed), db.observeJournalBooks().first().map { it.look })
        assertNull(db.changeJournalLook(uuid(1)) { it })
        // A section without a look still stands on the shelf.
        val late = db.readerDao().createJournalSection("Late", 70)
        assertEquals(late, db.observeJournalBooks().first().last().section)
    }

    /** A place is no look. A journal that the app dressed must stay free for the app, and its time must not change. */
    @Test
    fun aPlaceOnTheShelfIsKeptAndChangesNothingElse() = runBlocking {
        val db = upgrade { old -> old.section(1, "Days", 0); old.section(2, "Trips", 1); old.cover(); old.sticker(21, "desk.sticker.2", 0) }
        val before = db.journalBookDao().looks()
        assertTrue(before.all { it.place == null })
        val place = JournalPlace(.25f, 1.4f, .3f, 2)
        db.placeJournals(mapOf(uuid(2) to place, uuid(9) to place))
        assertEquals(listOf(before[0], before[1].copy(place = place)), db.journalBookDao().looks())
        // A new look keeps the place.
        db.changeJournalLook(uuid(2), 60) { it.copy(cloth = "charcoal") }
        assertEquals(place, db.journalBookDao().looks()[1].place)
    }
}
