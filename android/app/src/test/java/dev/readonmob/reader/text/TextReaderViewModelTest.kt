package dev.readonmob.reader.text

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.numberedSentence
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class TextReaderViewModelTest {
    private val testId = "reader"
    private lateinit var application: Application
    private lateinit var directory: File
    private lateinit var database: ReaderDatabase
    private lateinit var dao: ReaderDao
    private lateinit var importer: EpubImporter
    private lateinit var preferences: SharedPreferences

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        application = context.applicationContext as Application
        directory = File(context.cacheDir, testId).apply { check(mkdirs()) }
        database = ReaderDatabase.open(context, "$testId.db")
        dao = database.readerDao()
        importer = EpubImporter(context, dao, File(directory, "library"))
        preferences = context.getSharedPreferences(testId, Context.MODE_PRIVATE)
    }

    @After
    fun tearDown() {
        database.close()
        application.deleteDatabase("$testId.db")
        application.deleteSharedPreferences(testId)
        directory.deleteRecursively()
    }

    @Test
    fun navigatesChaptersRebuildsOnSlideLengthChangeAndResumesAfterColdReopen() = runBlocking {
        val chapter1 = (1..8).joinToString(" ") { numberedSentence("first$it", 14) }
        val chapter2 = (1..4).joinToString(" ") { numberedSentence("second$it", 14) }
        val epub = textEpub(
            directory,
            "novel.epub",
            "River Novel",
            listOf("Opening" to "<h1>Opening</h1><p>$chapter1</p>", "Crossing" to "<h1>Crossing</h1><p>$chapter2</p>"),
        )
        importer.importBook(Uri.fromFile(epub)) {}
        val book = dao.observeBooks().first().single()

        var observedDark: Boolean? = null
        val reader = newViewModel(onThemeChanged = { observedDark = it })
        reader.open(book.id)
        val initial = reader.awaitReady()
        assertEquals("River Novel", initial.bookTitle)
        assertEquals(0, initial.chapterIndex)
        assertNull(initial.previous)
        assertNotNull(initial.next)
        assertEquals(50, initial.settings.wordLimit)
        assertFalse(initial.settings.dark)
        assertEquals(TextAlignment.LEFT, initial.settings.alignment)
        assertFalse(initial.canGoBack)
        assertTrue(initial.canGoForward)
        assertFalse(initial.isPreview)

        reader.next()
        val slide1 = reader.awaitReady { it.current.startWord != initial.current.startWord }
        val anchorBeforeResize = requireNotNull(slide1.current.startWord)
        val passagePrefix = slide1.current.paragraphs.first().text.substringBefore(".")
        assertNotNull(slide1.previous)
        assertEquals(anchorBeforeResize, dao.readingRuns(book.id).single().resumeWord)

        val updatedSettings = ReaderSettings(
            fontSize = 24,
            wordLimit = 25,
            dark = true,
            leftHanded = true,
            alignment = TextAlignment.JUSTIFY,
        )
        reader.applySettings(updatedSettings)
        val resized = reader.awaitReady { it.settings == updatedSettings }
        assertEquals(anchorBeforeResize, resized.current.startWord)
        assertTrue(resized.current.paragraphs.first().text.startsWith(passagePrefix))
        assertEquals(true, observedDark)

        // Advance to the last text slide of chapter 0 (no next chapter peeking below).
        var current = resized
        var steps = 0
        while (current.next != null && steps < 20) {
            val prevWord = current.current.startWord
            reader.next()
            current = reader.awaitReady { it.current.startWord != prevWord }
            steps++
        }
        assertEquals(0, current.chapterIndex)
        assertNull(current.next)
        assertTrue(current.canGoForward)
        val chapter1LastSlide = current.current

        // Next tap skips the visual blank chapter-break slide (moves 2 places) directly into chapter 1 slide 0.
        reader.next()
        val chapter2Start = reader.awaitReady { it.chapterIndex == 1 }
        assertNull(chapter2Start.previous)
        assertNotNull(chapter2Start.next)
        assertTrue(chapter2Start.canGoBack)
        assertTrue(chapter2Start.canGoForward)
        val chapter2StartWord = requireNotNull(chapter2Start.current.startWord)
        val chapter2FirstText = chapter2Start.current.paragraphs.first().text

        // Going back from slide 0 of chapter 1 skips the blank break (moves 2 places) straight to chapter 0's last slide.
        reader.previous()
        val backToChapter1 = reader.awaitReady { it.chapterIndex == 0 && it.current == chapter1LastSlide }
        assertNull(backToChapter1.next)
        assertTrue(backToChapter1.canGoForward)

        // Advance back to chapter 1 start in a single tap, then verify final chapter ends cleanly without a blank slide.
        reader.next()
        val returnedToChapter2 = reader.awaitReady { it.chapterIndex == 1 }
        assertEquals(chapter2StartWord, returnedToChapter2.current.startWord)
        assertEquals(chapter2FirstText, returnedToChapter2.current.paragraphs.first().text)

        var tail = returnedToChapter2
        steps = 0
        while (tail.canGoForward && steps < 20) {
            val prevWord = tail.current.startWord
            reader.next()
            tail = reader.awaitReady { it.current.startWord != prevWord }
            steps++
        }
        assertEquals(1, tail.chapterIndex)
        assertTrue(tail.current != TextSlide.BLANK)
        assertNull(tail.next)
        assertFalse(tail.canGoForward)

        // Return to chapter 1 start to verify cold reopen restores both position and alignment.
        reader.openChapter(1)
        reader.awaitReady { it.chapterIndex == 1 && it.current.startWord == chapter2StartWord }
        reader.resumeHere()
        reader.awaitReady { !it.isPreview }

        reader.close()
        assertEquals(TextReaderState.Closed, reader.state.value)

        val reopened = newViewModel()
        reopened.open(book.id)
        val resumed = reopened.awaitReady()
        assertEquals(1, resumed.chapterIndex)
        assertEquals(chapter2StartWord, resumed.current.startWord)
        assertEquals(chapter2FirstText, resumed.current.paragraphs.first().text)
        assertEquals(updatedSettings, resumed.settings)
    }

    @Test
    fun chapterJumpPreviewsWithoutChangingResumeAndSupportsReturnOrReadFromHere() = runBlocking {
        val chapter1 = (1..6).joinToString(" ") { numberedSentence("one$it", 14) }
        val chapter2 = (1..6).joinToString(" ") { numberedSentence("two$it", 14) }
        val epub = textEpub(
            directory,
            "preview.epub",
            "Preview Novel",
            listOf("Ch 1" to "<p>$chapter1</p>", "Ch 2" to "<p>$chapter2</p>"),
        )
        importer.importBook(Uri.fromFile(epub)) {}
        val book = dao.observeBooks().first().single()

        val reader = newViewModel()
        reader.open(book.id)
        val start = reader.awaitReady()

        reader.next()
        val reading = reader.awaitReady { it.current.startWord != start.current.startWord }
        val savedWord = requireNotNull(reading.current.startWord)
        assertEquals(savedWord, dao.readingRuns(book.id).single().resumeWord)

        reader.openChapter(1)
        val preview = reader.awaitReady { it.chapterIndex == 1 }
        assertTrue(preview.isPreview)
        assertEquals(savedWord, dao.readingRuns(book.id).single().resumeWord)

        val previewStart = preview.current.startWord
        reader.next()
        val previewNext = reader.awaitReady { it.current.startWord != previewStart }
        assertTrue(previewNext.isPreview)
        assertEquals(savedWord, dao.readingRuns(book.id).single().resumeWord)

        reader.returnToSavedPlace()
        val returned = reader.awaitReady { !it.isPreview }
        assertEquals(0, returned.chapterIndex)
        assertEquals(savedWord, returned.current.startWord)

        reader.openChapter(1)
        val previewAgain = reader.awaitReady { it.chapterIndex == 1 && it.isPreview }
        val chapter2Word = requireNotNull(previewAgain.current.startWord)
        reader.resumeHere()
        val committed = reader.awaitReady { !it.isPreview }
        assertEquals(1, committed.chapterIndex)
        assertEquals(chapter2Word, dao.readingRuns(book.id).single().resumeWord)
    }

    @Test
    fun marksBookWithMissingIndexUnavailableInTextReader() = runBlocking {
        val missingId = "c".repeat(64)
        dao.addBook(BookEntity(missingId, "Missing Index", null, wordCount = 10, importedAtMillis = 1))

        val reader = newViewModel()
        reader.open(missingId)
        val unavailable = withTimeout(5_000) { reader.state.first { it is TextReaderState.Unavailable } }
        assertEquals(TextReaderState.Unavailable, unavailable)
    }

    @Test
    fun queuesRapidBackToBackNavigationWithoutDroppingTaps() = runBlocking {
        val chapter = (1..12).joinToString(" ") { numberedSentence("rapid$it", 14) }
        val epub = textEpub(directory, "rapid.epub", "Rapid Book", listOf("Only" to "<p>$chapter</p>"))
        importer.importBook(Uri.fromFile(epub)) {}
        val book = dao.observeBooks().first().single()

        val reader = newViewModel()
        reader.open(book.id)
        reader.awaitReady()

        reader.next()
        reader.next()
        reader.next()
        val expectedSlide3Start = TextBookIndex(importer.indexDirectory(book.id))
            .let { idx -> idx.slides(idx.chapters().single(), wordLimit = 50)[3].startWord }
        val afterThree = reader.awaitReady { it.current.startWord == expectedSlide3Start }
        assertEquals(expectedSlide3Start, afterThree.current.startWord)
        assertEquals(expectedSlide3Start, dao.readingRuns(book.id).single().resumeWord)
    }

    @Test
    fun creditsOverlappingSlidesAdvancesPreviewOnQualifyingReadAndEstimatesFinishTime() = runBlocking {
        var now = 10_000L
        val contents = "<p>1. Opening</p><p>2. Journey</p>"
        val chapterBody = (1..12).joinToString(" ") { numberedSentence("story$it", 20) }
        val epub = textEpub(
            directory,
            "credit.epub",
            "Credit Novel",
            listOf(
                "Contents" to "<h1>Contents</h1>$contents",
                "Opening" to "<h1>Opening</h1><p>$chapterBody</p>",
            ),
        )
        importer.importBook(Uri.fromFile(epub)) {}
        val book = dao.observeBooks().first().single()

        val reader = newViewModel(clock = { now })
        reader.open(book.id)
        val first = reader.awaitReady()
        assertEquals(0, first.chapterIndex)

        // Jump to chapter 1 (preview mode). Quick flip stays in preview without saving resumeWord.
        reader.openChapter(1)
        val ch1Slide0 = reader.awaitReady { it.chapterIndex == 1 && it.isPreview }
        val ch1Slide0End = requireNotNull(ch1Slide0.current.endWordExclusive)
        reader.next()
        val ch1Slide1 = reader.awaitReady { it.current.startWord == ch1Slide0End }
        assertTrue(ch1Slide1.isPreview)
        assertEquals(0, dao.creditedWordCount(dao.readingRuns(book.id).single().id))

        // Qualifying read on ch1Slide1 credits its word range AND advances saved resume out of preview.
        now += 15_000L
        reader.next()
        val ch1Slide2 = reader.awaitReady { !it.isPreview }
        val runId = dao.readingRuns(book.id).single().id
        val creditedAfterSlide1 = dao.creditedWordCount(runId)
        assertTrue(creditedAfterSlide1 > 0)
        assertEquals(ch1Slide2.current.startWord, dao.readingRuns(book.id).single().resumeWord)

        // Changing slide length settles current slide and overlapping words are credited only once.
        now += 15_000L
        val ch1Slide2Start = requireNotNull(ch1Slide2.current.startWord)
        val ch1Slide2End = requireNotNull(ch1Slide2.current.endWordExclusive)
        reader.applySettings(ch1Slide2.settings.copy(wordLimit = 100))
        val wider = reader.awaitReady { it.settings.wordLimit == 100 }
        val creditedAfterResize = dao.creditedWordCount(runId)
        assertEquals(creditedAfterSlide1 + (ch1Slide2End - ch1Slide2Start), creditedAfterResize)

        // Reading the wider slide that overlaps ch1Slide2 adds credit only for the newly read words.
        now += 30_000L
        reader.next()
        reader.awaitReady { it.current.startWord != wider.current.startWord }
        val expectedExtra = requireNotNull(wider.current.endWordExclusive) - ch1Slide2End
        assertEquals(creditedAfterResize + expectedExtra, dao.creditedWordCount(runId))

    }

    @Test
    fun wordLimitResizeRepaginatesBeforeAndCurrentSlidesAndPreservesCreditAccuracy() = runBlocking {
        var now = 1_000L
        val body = (1..20).joinToString(" ") { numberedSentence("part$it", 10) }
        val epub = textEpub(directory, "resize-credit.epub", "Resize Credit", listOf("Chapter 1" to "<p>$body</p>"))
        importer.importBook(Uri.fromFile(epub)) {}
        val book = dao.observeBooks().first().single()

        val reader = newViewModel(clock = { now })
        reader.open(book.id)
        val s0 = reader.awaitReady() // 0..50
        assertEquals(0, s0.current.startWord)
        assertEquals(50, s0.current.endWordExclusive)

        // Read slides 0..50, 50..100, and 100..150 so 0..150 are credited.
        now += 15_000L
        reader.next()
        val s1 = reader.awaitReady { it.current.startWord == 50 }
        now += 15_000L
        reader.next()
        val s2 = reader.awaitReady { it.current.startWord == 100 }
        now += 15_000L
        reader.next()
        val s3 = reader.awaitReady { it.current.startWord == 150 }
        val runId = dao.readingRuns(book.id).single().id
        assertEquals(150, dao.creditedWordCount(runId))
        val prev = requireNotNull(s3.previous)
        assertEquals(50, requireNotNull(prev.endWordExclusive) - requireNotNull(prev.startWord))

        // Growing wordLimit to 80 repaginates before (0..80), current (80..160), and ahead (160..200).
        reader.applySettings(s3.settings.copy(wordLimit = 80))
        val resized = reader.awaitReady { it.settings.wordLimit == 80 }
        assertEquals(0, resized.previous?.startWord)
        assertEquals(80, resized.previous?.endWordExclusive)
        assertEquals(80, resized.current.startWord)
        assertEquals(160, resized.current.endWordExclusive)
        assertEquals(160, resized.next?.startWord)
        assertEquals(200, resized.next?.endWordExclusive)

        // On 80..160, only 10 words (150..160) are unread. Spending 2.5s (enough for 10 words, far below 80 words) earns credit!
        now += 2_500L
        reader.next()
        val tail = reader.awaitReady { it.current.startWord == 160 }
        assertEquals(160, dao.creditedWordCount(runId))

        // Spend partial time (3.5s) on 160..200 (40 words, threshold > 3.5s), then shrink wordLimit to 20.
        // Carried time lets the rebuilt overlapping slide (160..180) qualify without losing the reader's time.
        now += 3_500L
        reader.applySettings(tail.settings.copy(wordLimit = 20))
        val shrunk = reader.awaitReady { it.settings.wordLimit == 20 }
        assertEquals(140, shrunk.previous?.startWord)
        assertEquals(160, shrunk.previous?.endWordExclusive)
        assertEquals(160, shrunk.current.startWord)
        assertEquals(180, shrunk.current.endWordExclusive)

        now += 500L
        reader.next()
        reader.awaitReady { it.current.startWord == 180 }
        assertEquals(180, dao.creditedWordCount(runId))
    }

    @Test
    fun finishesOnlyAtEightyPercentAndRereadsPreserveFirstFinishDateAndNotes() = runBlocking {
        var now = 1_000L
        val body = (1..10).joinToString(" ") { numberedSentence("word$it", 10) }
        val epub = textEpub(directory, "finish.epub", "Finish Book", listOf("Only" to "<p>$body</p>"))
        importer.importBook(Uri.fromFile(epub)) {}
        val book = dao.observeBooks().first().single()
        assertEquals(100, book.wordCount)

        val note = NoteEntity(
            id = UUID.randomUUID().toString(),
            bookId = book.id,
            startWord = 5,
            endWordExclusive = 10,
            excerpt = "word1",
            body = "Keep across rereads",
            createdAtMillis = 500L,
            updatedAtMillis = 500L,
        )
        dao.addNote(note)

        val reader = newViewModel(clock = { now })
        reader.open(book.id)
        var current = reader.awaitReady()
        val firstRunId = dao.readingRuns(book.id).single().id

        // Quickly flipping to the last slide earns zero credit; Mark as finished stays in Reading.
        while (current.canGoForward) {
            val prevStart = current.current.startWord
            reader.next()
            current = reader.awaitReady { it.current.startWord != prevStart }
        }
        assertEquals(0, dao.creditedWordCount(firstRunId))

        reader.markAsFinished()
        val notYetAtZero = reader.awaitReady { it.completionFeedback == CompletionFeedback.NotYet }
        assertFalse(notYetAtZero.isFinished)
        assertNull(dao.readingRun(firstRunId)?.finishedAtMillis)
        reader.dismissCompletionFeedback()
        reader.awaitReady { it.completionFeedback == null }

        // At 79% credited words, Mark as finished still shows the playful message.
        dao.addWordCredit(firstRunId, startWord = 0, endWordExclusive = 79)
        reader.close()
        val atSeventyNine = newViewModel(clock = { now })
        atSeventyNine.open(book.id)
        atSeventyNine.awaitReady()
        atSeventyNine.markAsFinished()
        val stillNotYet = atSeventyNine.awaitReady { it.completionFeedback == CompletionFeedback.NotYet }
        assertFalse(stillNotYet.isFinished)
        assertNull(dao.readingRun(firstRunId)?.finishedAtMillis)
        atSeventyNine.dismissCompletionFeedback()
        atSeventyNine.awaitReady { it.completionFeedback == null }

        // At 80%, Mark as finished completes the run and celebrates.
        dao.addWordCredit(firstRunId, startWord = 79, endWordExclusive = 80)
        atSeventyNine.close()
        now = 50_000L
        val atEighty = newViewModel(clock = { now })
        atEighty.open(book.id)
        atEighty.awaitReady()
        atEighty.markAsFinished()
        val celebrated = atEighty.awaitReady { it.completionFeedback == CompletionFeedback.Celebrated(1) }
        assertTrue(celebrated.isFinished)
        assertEquals(50_000L, dao.readingRun(firstRunId)?.finishedAtMillis)

        // Reread starts a fresh run with zero credit while preserving the first finish date and notes.
        now = 60_000L
        atEighty.startReread()
        val rereadState = atEighty.awaitReady { !it.isFinished && it.completionFeedback == null }
        assertEquals(0, rereadState.chapterIndex)
        assertEquals(0, rereadState.current.startWord)
        val runs = dao.readingRuns(book.id)
        assertEquals(2, runs.size)
        assertEquals(50_000L, runs[0].finishedAtMillis)
        assertNull(runs[1].finishedAtMillis)
        assertEquals(80, dao.creditedWordCount(runs[0].id))
        assertEquals(0, dao.creditedWordCount(runs[1].id))
        assertEquals(listOf(note), dao.notes(book.id))
    }

    private fun newViewModel(
        savedState: SavedStateHandle = SavedStateHandle(),
        onThemeChanged: (Boolean) -> Unit = {},
        clock: () -> Long = System::currentTimeMillis,
    ): TextReaderViewModel = TextReaderViewModel.createForTest(
        application = application,
        savedState = savedState,
        dao = dao,
        indexDirectoryFor = importer::indexDirectory,
        preferences = preferences,
        onThemeChanged = onThemeChanged,
        clock = clock,
    )

    private suspend fun TextReaderViewModel.awaitReady(
        predicate: (TextReaderState.Ready) -> Boolean = { true },
    ): TextReaderState.Ready = withTimeout(5_000) {
        state.first { current -> current is TextReaderState.Ready && predicate(current) } as TextReaderState.Ready
    }
}
