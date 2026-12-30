package dev.readonmob.reader.notes

import dev.readonmob.reader.AndroidHostTest
import org.junit.experimental.categories.Category
import android.app.Application
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookCategories
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.numberedSentence
import dev.readonmob.reader.text.TextReaderState
import dev.readonmob.reader.text.TextReaderViewModel
import dev.readonmob.reader.textEpub
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class AnnotationsAndSearchTest {
    private val testId = "annotations-${UUID.randomUUID()}"
    private lateinit var application: Application
    private lateinit var directory: File
    private lateinit var database: ReaderDatabase
    private lateinit var dao: ReaderDao
    private lateinit var importer: EpubImporter

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        application = context.applicationContext as Application
        directory = File(context.cacheDir, testId).apply { check(mkdirs()) }
        database = ReaderDatabase.open(context, "$testId.db")
        dao = database.readerDao()
        importer = EpubImporter(context, dao, File(directory, "library"))
    }

    @After
    fun tearDown() {
        database.close()
        application.deleteDatabase("$testId.db")
        application.deleteSharedPreferences(testId)
        directory.deleteRecursively()
    }

    @Test
    fun rendersValidLocalQuoteCardPngForPaperAndDarkThemes() {
        for (dark in listOf(false, true)) {
            val file = File(directory, if (dark) "quote-dark.png" else "quote-paper.png")
            QuoteCardRenderer.renderToPngFile(
                spec = QuoteCardSpec(
                    excerpt = "The lantern stayed lit beside the river until dawn.",
                    bookTitle = "Lanterns by the River",
                    bookAuthor = "A. Storyteller",
                    format = QuoteCardFormat.PORTRAIT,
                    template = QuoteCardTemplate.defaultForTheme(dark),
                    includeBrandCredit = true,
                ),
                outputFile = file,
            )
            assertTrue(file.length() > 0)
            val bitmap = BitmapFactory.decodeFile(file.path)
            assertNotNull(bitmap)
            assertEquals(QuoteCardFormat.PORTRAIT.widthPx, bitmap.width)
            assertEquals(QuoteCardFormat.PORTRAIT.heightPx, bitmap.height)
            bitmap.recycle()
        }
    }

    @Test
    fun searchesAcrossBooksNotesAndJournalAndJumpsToExactWordInPreview() = runBlocking {
        val ch1 = (1..4).joinToString(" ") { numberedSentence("calm$it", 14) }
        val ch2 = numberedSentence("before", 12) + " A bright lantern glowed over the dark harbor. " +
            numberedSentence("after", 12)
        val epub = textEpub(
            directory,
            "lantern.epub",
            "Harbor Nights",
            listOf(
                "Morning" to "<h1>Morning</h1><p>$ch1</p>",
                "Harbor" to "<h1>Harbor</h1><p>$ch2</p>",
            ),
        )
        importer.importBook(Uri.fromFile(epub)) {}
        val book = dao.observeBooks().first().single()

        val vm = AnnotationsViewModel.createForTest(application, dao, AnnotationStore(database), clock = { 1_000L })
        val catId = dao.createNoteCategory("Imagery", ReaderTokens.categoryPaletteArgb.first(), createdAtMillis = 1_000L).id

        vm.saveNote(
            bookId = book.id,
            startWord = 60,
            endWordExclusive = 70,
            excerpt = "A bright lantern glowed over the dark harbor.",
            body = "Recurring lantern symbol",
            categoryId = catId,
            starred = true,
            isQuote = true,
        )
        val withNote = withTimeout(5_000) { vm.notesState.first { it.notes.size == 1 } }
        val savedNote = withNote.notes.single().note

        dao.createJournalSection("Motifs")
        val withSection = withTimeout(5_000) { vm.journalState.first { it.sections.size == 1 } }
        dao.addJournalEntry(
            withSection.sections.single().section.id,
            "Lantern imagery echoes chapter one",
            savedNote.id,
            savedNote.bookId,
            savedNote.startWord,
            savedNote.excerpt,
            1_000L,
        )
        withTimeout(5_000) { vm.journalState.first { it.sections.single().entries.size == 1 } }

        val search = search()
        search.type("lantern")
        val results = withTimeout(5_000) { search.state.first { it.stage == SearchStage.DONE } }
        val hit = results.books.single().passages.single()
        assertEquals(1, hit.chapterIndex)
        assertEquals("A bright lantern glowed over the dark harbor", hit.text)
        assertEquals(savedNote.id, results.books.single().slips.single().note?.id)
        assertEquals("Motifs", results.journal.single().section.title)

        // Jumping to the exact search word opens that chapter in preview without losing saved place (word 0).
        val prefs = application.getSharedPreferences(testId, Context.MODE_PRIVATE)
        val reader = TextReaderViewModel.createForTest(
            application = application,
            savedState = SavedStateHandle(),
            dao = dao,
            indexDirectoryFor = importer::indexDirectory,
            preferences = prefs,
        )
        reader.openAtWord(book.id, hit.word)
        val jumped = withTimeout(5_000) {
            reader.state.first { it is TextReaderState.Ready } as TextReaderState.Ready
        }
        assertEquals(1, jumped.chapterIndex)
        assertTrue(jumped.isPreview)
        assertTrue(jumped.current.paragraphs.any { it.text.contains("lantern", ignoreCase = true) })

        // Returning to saved place goes cleanly back to chapter 0 without preview banner.
        reader.returnToSavedPlace()
        val returned = withTimeout(5_000) {
            reader.state.first { it is TextReaderState.Ready && !it.isPreview } as TextReaderState.Ready
        }
        assertEquals(0, returned.chapterIndex)
        assertFalse(returned.isPreview)
    }

    @Test
    fun reportsPartialResultsWhenBookIndexIsUnavailableAndRestoresSavedQuery() = runBlocking {
        val intactEpub = textEpub(
            directory,
            "intact.epub",
            "Intact Harbor",
            listOf("Dawn" to "<h1>Dawn</h1><p>A silver compass rested on the dock.</p>"),
        )
        val brokenEpub = textEpub(
            directory,
            "broken.epub",
            "Missing Archive",
            listOf("One" to "<h1>One</h1><p>Another compass appeared here.</p>"),
        )
        importer.importBook(Uri.fromFile(intactEpub)) {}
        importer.importBook(Uri.fromFile(brokenEpub)) {}
        val books = dao.observeBooks().first()
        val intactBook = books.first { it.title == "Intact Harbor" }
        val brokenBook = books.first { it.title == "Missing Archive" }

        // Remove the second book's index to simulate a missing/corrupted EPUB index.
        File(importer.indexDirectory(brokenBook.id), "index.json").delete()

        val vm = AnnotationsViewModel.createForTest(application, dao, AnnotationStore(database), clock = { 2_000L })
        vm.saveNote(
            bookId = intactBook.id,
            startWord = 2,
            endWordExclusive = 6,
            excerpt = "silver compass",
            body = "Compass motif",
            categoryId = null,
            starred = false,
            isQuote = false,
        )
        withTimeout(5_000) { vm.notesState.first { it.notes.size == 1 } }

        val saved = SavedStateHandle()
        val search = search(saved)
        search.type("compass")
        val results = withTimeout(5_000) { search.state.first { it.stage == SearchStage.DONE } }
        assertEquals(listOf("Missing Archive"), results.unreadable)
        assertEquals(listOf(intactBook.id), results.books.map { it.book.id })
        assertEquals(1 to 1, results.books.single().run { passages.size to slips.size })

        // The word comes back after Android closed the app.
        val restored = search(SavedStateHandle(mapOf("search_query" to saved.get<String>("search_query"))))
        assertEquals("compass", restored.query.value)
        assertEquals(results.books, withTimeout(5_000) { restored.state.first { it.stage == SearchStage.DONE } }.books)
    }

    private fun search(saved: SavedStateHandle = SavedStateHandle()) =
        SearchViewModel(application, saved, database, searchSource(database, importer::indexDirectory, { BookCategories(emptyMap(), emptyList()) }))
}
