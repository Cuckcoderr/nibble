package dev.readonmob.reader.notes

import android.app.Application
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.BookCategoryStore
import dev.readonmob.reader.NotesFilterMode
import dev.readonmob.reader.NotesFilterState
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReaderDatabase
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class LocalSearchEngineJvmTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var database: ReaderDatabase
    private lateinit var engine: SearchSource
    private val dao get() = database.readerDao()

    @Before
    fun open() {
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), ReaderDatabase::class.java).allowMainThreadQueries().build()
        engine = searchSource(database, { File(folder.root, it) }, { BookCategoryStore(database).observeAll().first() })
    }

    @After
    fun close() = database.close()

    /** Books that came later have a higher [age]. */
    private suspend fun book(id: String, added: Long, vararg paragraphs: String) {
        dao.insertBookIgnore(BookEntity(id, "Book $id", null, 1_000, added))
        val directory = File(folder.root, id).apply { mkdirs() }
        var word = 0
        val blocks = JSONArray()
        for (text in paragraphs) {
            val words = Regex("\\S+").findAll(text).map { JSONArray(listOf(it.range.first, it.range.last + 1)) }.toList()
            blocks.put(JSONObject().put("kind", "paragraph").put("text", text).put("wordStart", word).put("wordOffsets", JSONArray(words)).put("sentenceEnds", JSONArray(listOf(text.length))))
            word += words.size
        }
        File(directory, "section-0.json").writeText(blocks.toString())
        File(directory, "index.json").writeText("""{"version":1,"wordCount":$word,"sections":[{"wordStart":0,"wordCount":$word,"blocks":"section-0.json"}]}""")
    }

    private fun uuid(id: String) = UUID.nameUUIDFromBytes(id.toByteArray()).toString()

    private fun note(id: String, book: String, words: IntRange, excerpt: String, body: String) =
        NoteEntity(uuid(id), book, words.first, words.last + 1, excerpt, body, 1, 1)

    private fun found(query: String, opened: Set<String> = emptySet(), marks: Boolean = false): SearchState = runBlocking {
        engine.search(query, opened, marks).toList().fold(SearchState(query)) { state, step -> state + step }
    }

    @Test
    fun accentedBookNoteAndJournalMatchesAgreeOnTheSameWord() = runBlocking {
        val word = "cafe\u0301"
        book("b", 1, "The $word opens.")
        dao.addNote(note("n", "b", 1..1, word, "My $word"))
        dao.insertJournalSectionIgnore(JournalSectionEntity("s", "Days", 0, 1))
        dao.insertJournalEntryIgnore(
            JournalEntryEntity("e", "s", reflection = word, position = 0, createdAtMillis = 1, updatedAtMillis = 1),
        )
        val state = found("caf\u00e9")
        assertEquals(1, state.books.single().passages.single().word)
        assertEquals("My $word", state.books.single().slips.single().note?.body)
        assertEquals(word, state.journal.single().pages.single().text)
    }

    @Test
    fun everyBookHasItsResultsWithTheNewestFirst() = runBlocking {
        // The old search spent its first 50 matches on the first books and never showed the rest.
        repeat(30) { n -> book("b%02d".format(n), added = n.toLong(), *Array(6) { "The lantern in room $it was lit, as before." }) }
        val state = found("lantern")
        assertEquals((29 downTo 0).map { "b%02d".format(it) }, state.books.map { it.book.id })
        assertEquals(setOf(3), state.books.map { it.passages.size }.toSet())
        assertEquals(setOf(true), state.books.map { it.more }.toSet())
        assertEquals(6, checkNotNull(engine.allIn("lantern", "b03")).passages.size)
        assertEquals(6, found("lantern", setOf("b03")).books.first { it.book.id == "b03" }.passages.size)
        assertNull(engine.allIn("lantern", "gone"))
    }

    @Test
    fun onePassageWithTheWordTwiceIsListedOnce() = runBlocking {
        book("sea", 1, "The wonder to which he had looked forward, for years and years it seemed, was within touch.")
        assertEquals(listOf("for years and years it seemed"), found("years").books.single().passages.map { it.text })
        assertEquals("The first years is word 9 of the book", 9, found("years").books.single().passages.single().word)
    }

    @Test
    fun aPassageThatASlipShowsIsNotListedTwice() = runBlocking {
        book("sea", 1, "A bright lantern glowed.", "Another lantern was dark.")
        dao.addNote(note("n1", "sea", 0..3, "A bright lantern glowed.", "Hope"))
        val passageOnly = found("lantern").books.single()
        assertEquals(listOf("Another lantern was dark"), passageOnly.passages.map { it.text })
        assertEquals(listOf("note:" + uuid("n1")), passageOnly.slips.map { it.key })

        val noteOnly = found("hope").books.single()
        assertEquals(0 to 1, noteOnly.passages.size to noteOnly.slips.size)

        dao.addNote(note("n2", "sea", 4..7, "Another lantern was dark.", "The lantern again"))
        assertEquals("The slip shows the note's words, so the passage stands alone", 1, found("lantern").books.single().passages.size)
    }

    @Test
    fun aBookWithoutItsFileIsNamedAndItsNotesAreStillFound() = runBlocking {
        book("sea", 1, "A bright lantern glowed.")
        dao.insertBookIgnore(BookEntity("lost", "Lost Folio", null, 100, 2))
        dao.addNote(note("n1", "lost", 0..3, "words", "My lantern note"))
        val state = found("lantern")
        assertEquals(listOf("lost", "sea"), state.books.map { it.book.id })
        assertEquals(listOf("Lost Folio"), state.unreadable)
        assertEquals("A word in no book leaves no result", true, found("zephyr").isEmpty)
    }

    @Test
    fun aNoteOnAJournalPageAsksBeforeItIsDeleted() = runBlocking {
        book("sea", 1, "A bright lantern glowed.")
        dao.addNote(note("n1", "sea", 0..1, "words", "My lantern note"))
        dao.addNote(note("n2", "sea", 2..3, "words", "Another lantern note"))
        dao.insertJournalSectionIgnore(JournalSectionEntity("s1", "Days", 0, 1))
        dao.insertJournalEntryIgnore(
            JournalEntryEntity("linked", "s1", noteId = uuid("n1"), reflection = "Kept", position = 0, createdAtMillis = 1, updatedAtMillis = 1),
        )
        for (slips in listOf(found("lantern").books.single().slips, checkNotNull(engine.allIn("lantern", "sea")).slips)) {
            val byKey = slips.associateBy { it.key }
            val onAPage = byKey.getValue("note:" + uuid("n1"))
            val alone = byKey.getValue("note:" + uuid("n2"))
            assertEquals(1 to true, onAPage.journalPages to onAPage.asksBeforeDelete)
            assertEquals(0 to false, alone.journalPages to alone.asksBeforeDelete)
        }
    }

    @Test
    fun journalPagesComeLastInTheOrderOfTheirSections() = runBlocking {
        book("sea", 1, "A bright lantern glowed.")
        dao.addNote(note("n1", "sea", 0..3, "words", "My lantern note"))
        dao.insertJournalSectionIgnore(JournalSectionEntity("s2", "Trips", 1, 1))
        dao.insertJournalSectionIgnore(JournalSectionEntity("s1", "Days", 0, 1))
        fun entry(id: String, section: String, words: String, excerpt: String? = null, note: String? = null) =
            JournalEntryEntity(id, section, noteId = note?.let(::uuid), excerpt = excerpt, reflection = words, position = 0, createdAtMillis = 1, updatedAtMillis = 1)
        dao.insertJournalEntryIgnore(entry("own", "s1", "A lantern of my own."))
        dao.insertJournalEntryIgnore(entry("quoted", "s2", "Nice.", excerpt = "The lantern went out."))
        dao.insertJournalEntryIgnore(entry("linked", "s2", "", note = "n1"))
        dao.insertJournalEntryIgnore(entry("other", "s1", "Nothing here."))
        val journal = found("lantern").journal
        assertEquals(listOf("Days", "Trips"), journal.map { it.section.title })
        assertEquals(listOf("A lantern of my own.", "My lantern note", "The lantern went out."), journal.flatMap { it.pages }.map { it.text }.sorted())
        assertEquals(listOf("quoted"), journal.flatMap { it.pages }.filter { it.fromBook }.map { it.entry.id })
    }

    @Test
    fun highlightsWithoutANoteAreFoundWhenTheFilterWantsThem() = runBlocking {
        book("sea", 1, "A bright lantern glowed.", "Another lantern was dark.")
        database.highlightDao().upsertAll(listOf(HighlightEntity(uuid("h1"), uuid("h1"), "sea", 4, 8, 0, 0, 0, 1, 0, 4, "sky", null, 1, 1)))
        assertEquals(0, found("lantern").books.single().marks.size)
        val only = NotesFilterState(NotesFilterMode.HIGHLIGHTS)
        val shown = found("lantern", marks = true).shown(only).books.single()
        assertEquals(listOf("Another lantern was dark"), shown.marks.map { it.text })
        assertEquals("A highlight is not a passage", 0, shown.passages.size)
        assertEquals("The word is in the book and not under the mark", true, found("bright", marks = true).shown(only).isEmpty)
    }

    @Test
    fun theFilterKeepsABookItsSlipsAndItsJournalPages() = runBlocking {
        book("sea", 1, "A bright lantern glowed.")
        book("hill", 2, "The lantern on the hill.")
        dao.addNote(note("n1", "sea", 0..1, "words", "My lantern note").copy(starred = true))
        dao.addNote(note("n2", "hill", 0..1, "words", "Another lantern note"))
        dao.insertJournalSectionIgnore(JournalSectionEntity("s1", "Days", 0, 1))
        for ((id, from) in listOf("j1" to "sea", "j2" to "hill")) {
            dao.insertJournalEntryIgnore(JournalEntryEntity(id, "s1", bookId = from, startWord = 1, reflection = "A lantern day", position = 0, createdAtMillis = 1, updatedAtMillis = 1))
        }
        val all = found("lantern")
        assertEquals(all, all.shown(NotesFilterState()))
        val sea = all.shown(NotesFilterState(selectedBookId = "sea"))
        assertEquals(listOf("sea"), sea.books.map { it.book.id })
        assertEquals(1 to 1, sea.books.single().run { passages.size to slips.size })
        assertEquals(listOf("j1"), sea.journal.single().pages.map { it.entry.id })
        val starred = all.shown(NotesFilterState(NotesFilterMode.STARRED))
        assertEquals(listOf("note:" + uuid("n1")), starred.books.single().slips.map { it.key })
        assertEquals("Only notes have stars", 0 to 0, starred.books.single().passages.size to starred.journal.size)
        assertEquals(true, all.shown(NotesFilterState(NotesFilterMode.STARRED, "hill")).isEmpty)
    }
}
