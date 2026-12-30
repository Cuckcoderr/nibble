package dev.readonmob.reader

import android.app.Application
import android.net.Uri
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.data.BookCategories
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.notes.SearchStage
import dev.readonmob.reader.notes.SearchViewModel
import dev.readonmob.reader.notes.searchSource
import dev.readonmob.reader.text.TextBookIndex
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/**
 * Isolated verification of stage 0.1 synthetic fixtures and exact baseline
 * reproductions for repeated-phrase selection note bounds and local search coverage.
 */
@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class RoadmapBaselineReproTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val testId = "roadmap-baseline-${UUID.randomUUID()}"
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
    fun editionsCoversAndPhraseOffsets() = runBlocking {
        val staging = File(directory, "epubs").apply { check(mkdirs()) }
        val ed1File = RoadmapBaselineFixtures.createRepeatedPhraseEpub(staging)
        val ed2File = RoadmapBaselineFixtures.createSecondEditionEpub(staging)
        val missingCoverFile = RoadmapBaselineFixtures.createMissingCoverEpub(staging)
        val longFile = RoadmapBaselineFixtures.createLongBookEpub(staging)

        importer.importBook(Uri.fromFile(ed1File)) {}
        importer.importBook(Uri.fromFile(ed2File)) {}
        importer.importBook(Uri.fromFile(missingCoverFile)) {}
        importer.importBook(Uri.fromFile(longFile)) {}

        val books = dao.allBooks()
        assertEquals(4, books.size)

        val ed1 = books.single { it.title == RoadmapBaselineFixtures.REPEATED_BOOK_TITLE && it.author == RoadmapBaselineFixtures.REPEATED_BOOK_AUTHOR }
        val ed2 = books.single { it.title == RoadmapBaselineFixtures.SECOND_EDITION_TITLE && it.author == RoadmapBaselineFixtures.SECOND_EDITION_AUTHOR }
        val missing = books.single { it.title == RoadmapBaselineFixtures.MISSING_COVER_TITLE }
        val longBook = books.single { it.title == RoadmapBaselineFixtures.LONG_BOOK_TITLE }

        // Same-title editions must have distinct SHA-256 IDs.
        assertEquals(ed1.title, ed2.title)
        assertNotEquals(ed1.id, ed2.id)

        // Cover expectations: embedded covers present, missing-cover fixture absent.
        assertTrue(importer.coverFile(ed1.id).isFile)
        assertTrue(importer.coverFile(ed2.id).isFile)
        assertFalse(importer.coverFile(missing.id).exists())
        assertTrue(importer.coverFile(longBook.id).isFile)

        // Repeated-phrase structural elements: 2 chapters, headings, marked page break, long sentence.
        val ed1Index = TextBookIndex(importer.indexDirectory(ed1.id))
        val chapters = ed1Index.chapters()
        assertEquals(2, chapters.size)

        val ch0Slides = ed1Index.slides(chapters[0], wordLimit = 50)
        assertTrue("Expected at least 3 slides in chapter 1, got ${ch0Slides.size}", ch0Slides.size >= 3)
        assertEquals(1, ch0Slides[0].paragraphs.first().headingLevel)
        assertTrue(ch0Slides[1].pageBreakBefore)
        assertEquals(RoadmapBaselineFixtures.MARKED_PAGE_BREAK_LABEL, ch0Slides[1].pageBreakLabel)
        val longSentenceSlide = ch0Slides.firstOrNull { slide ->
            val s = slide.startWord
            val e = slide.endWordExclusive
            s != null && e != null && (e - s) > 50
        }
        assertTrue("Expected a slide containing the >50-word long sentence", longSentenceSlide != null)

        // Ground-truth occurrences: 2 in chapter 1 paragraph 1, 1 in chapter 2.
        val occurrences = RoadmapBaselineFixtures.findPhraseOccurrencesInIndex(
            importer.indexDirectory(ed1.id),
            RoadmapBaselineFixtures.REPEATED_PHRASE,
        )
        assertEquals(3, occurrences.size)
        assertEquals(0, occurrences[0].chapterIndex)
        assertEquals(0, occurrences[1].chapterIndex)
        assertEquals(1, occurrences[2].chapterIndex)
        assertTrue(occurrences[1].startWord > occurrences[0].endWordExclusive)

        // Compare with independently mapped word offsets, including both matches in paragraph one.
        assertEquals(occurrences.map { it.startWord }, ed1Index.passages(RoadmapBaselineFixtures.REPEATED_PHRASE).map { it.word })

        // Long book check.
        val longIndex = TextBookIndex(importer.indexDirectory(longBook.id))
        assertEquals(12, longIndex.chapters().size)
        assertTrue("Expected long book > 3000 words, got ${longBook.wordCount}", longBook.wordCount > 3_000)
    }

    @Test
    fun libraryAndJournalAtRoadmapScale() = runBlocking {
        val seeded = RoadmapBaselineFixtures.seedRoadmapBaselineLibrary(
            dao = dao,
            importer = importer,
            epubStagingDir = File(directory, "epubs"),
        )
        assertEquals(RoadmapBaselineFixtures.TOTAL_LIBRARY_BOOKS, seeded.totalBookCount)
        assertEquals(RoadmapBaselineFixtures.TOTAL_LIBRARY_BOOKS, dao.allBooks().size)
        assertTrue("Expected missing cover records across library", seeded.missingCoverCount >= 20)
        assertEquals(3, seeded.shelves.size)
        assertTrue("Expected populated notes", seeded.notes.size >= 4)
        assertEquals(3, seeded.journalSections.size)
        assertTrue("Expected populated journal entries", seeded.journalEntries.size >= 4)
        assertEquals(null, seeded.unlinkedJournalEntry.bookId)
        assertEquals(seeded.repeatedPhraseBook.id, seeded.linkedJournalEntry.bookId)

        // Search across the seeded library finds book, note, and both linked & unlinked journal hits.
        val search = SearchViewModel(application, SavedStateHandle(), database, searchSource(database, importer::indexDirectory, { BookCategories(emptyMap(), emptyList()) }))
        search.type(RoadmapBaselineFixtures.REPEATED_PHRASE)
        val results = withTimeout(5_000) { search.state.first { it.stage == SearchStage.DONE } }
        assertTrue("Expected at least 2 passages across chapters", results.books.sumOf { it.passages.size } >= 2)
        assertTrue(results.books.any { it.slips.isNotEmpty() })
        val pages = results.journal.flatMap { it.pages }.map { it.entry.id }
        assertTrue(pages.containsAll(listOf(seeded.linkedJournalEntry.id, seeded.unlinkedJournalEntry.id)))
    }
}
