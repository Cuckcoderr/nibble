package dev.readonmob.reader.text

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.appearance.ReadingFont
import dev.readonmob.reader.appearance.ReadingLineHeight
import dev.readonmob.reader.appearance.ReadingMargin
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.openReadingSettings
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.textEpub
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

private const val SETTINGS = "Reading settings"

/** The reader scrolls into the middle of a long passage. The first word in view must stay in view after any change. */
@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class SamePlaceTest {
    @get:Rule
    val ui = createComposeRule()

    private val id = "same-place-${UUID.randomUUID()}"
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val application = context.applicationContext as Application
    private val preferences = context.getSharedPreferences(id, Context.MODE_PRIVATE)
    private val directory = File(context.cacheDir, id)
    private lateinit var database: ReaderDatabase
    private lateinit var reader: TextReaderViewModel
    private lateinit var runId: String
    private lateinit var bookId: String
    @Volatile
    private var now = 1_000L
    private var pageHeight by mutableStateOf(640.dp)
    private val restoration by lazy { StateRestorationTester(ui) }

    @Before
    fun openALongPassage() = runBlocking {
        check(directory.mkdirs())
        database = ReaderDatabase.open(context, "$id.db")
        val importer = EpubImporter(context, database.readerDao(), File(directory, "library"))
        // Every word is different, and a sentence has ten words.
        fun words(range: IntRange) = "<p>" + range.chunked(10).joinToString(" ") { ten -> ten.joinToString(" ") { "Word$it" } + "." } + "</p>"
        importer.importBook(Uri.fromFile(textEpub(directory, "a.epub", "Long passages", listOf("One" to words(1..300), "Two" to words(301..600))))) {}
        preferences.edit().putInt("word_limit", 75).putInt("font_size", 36).commit()
        ReaderNavigationTipPreferences.markDismissed(preferences)
        reader = TextReaderViewModel.createForTest(
            application = application, savedState = SavedStateHandle(), dao = database.readerDao(),
            indexDirectoryFor = importer::indexDirectory, preferences = preferences, clock = { now },
        )
        val book = database.readerDao().observeBooks().first().single()
        reader.open(book.id)
        restoration.setContent {
            val state by reader.state.collectAsState()
            // Reading settings shows named rows at this text size, which a test can press.
            val large = Configuration(LocalConfiguration.current).apply { fontScale = 1.6f }
            CompositionLocalProvider(LocalConfiguration provides large) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    Box(Modifier.width(360.dp).height(pageHeight)) {
                        (state as? TextReaderState.Ready)?.let {
                            TextReaderScreen(
                                state = it, onClose = {}, onPrevious = reader::previous, onNext = reader::next, onChapter = reader::openChapter,
                                onSettings = reader::applySettings, onResumeHere = {}, onReturnToPlace = {}, onPageOf = reader::pageOf,
                            )
                        }
                    }
                }
            }
        }
        ui.waitUntil(10_000) { reader.state.value is TextReaderState.Ready }
        bookId = book.id
        runId = database.readerDao().readingRuns(book.id).single().id
    }

    @After
    fun tearDown() {
        ui.runOnUiThread { reader.close() }
        // The reader may still be saving its place, and the app itself never closes the database.
        runBlocking { reader.viewModelScope.coroutineContext.job.cancelAndJoin() }
        database.close()
        application.deleteDatabase("$id.db")
        application.deleteSharedPreferences(id)
        directory.deleteRecursively()
    }

    @Test
    fun everyChangeOfStyleKeepsTheFirstWordInView() {
        val word = scrollDown()
        val credit = credit()
        val changes = listOf<(ReaderSettings) -> ReaderSettings>(
            { it.copy(fontSize = 28) },
            { it.copy(font = ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT) },
            { it.copy(lineHeight = ReadingLineHeight.RELAXED) },
            { it.copy(margin = ReadingMargin.WIDE) },
            { it.copy(alignment = TextAlignment.JUSTIFY) },
            { it.copy(wordLimit = 20) },
            { it.copy(wordLimit = 60) },
        )
        changes.forEachIndexed { index, change ->
            val settings = change(ready().settings)
            ui.runOnUiThread { reader.applySettings(settings) }
            ui.waitUntil(5_000) { ready().settings == settings }
            ui.waitForIdle()
            assertTrue("Change $index lost Word$word, the page shows ${inView()}", word in inView())
        }
        assertEquals(credit, credit())
    }

    /** The size changes step by step under the fingers, and each step lays the passage out again. */
    @Test
    fun aPinchKeepsTheFirstWordInViewAndCountsNothing() {
        val word = scrollDown()
        val credit = credit()
        val before = ready().settings.fontSize
        ui.onRoot().performTouchInput {
            pinch(center - Offset(0f, 200f), center - Offset(0f, 120f), center + Offset(0f, 200f), center + Offset(0f, 120f), 600)
        }
        ui.waitUntil(5_000) { ready().settings.fontSize < before }
        ui.waitForIdle()
        assertTrue("The pinch from $before to ${ready().settings.fontSize} lost Word$word, the page shows ${inView()}", word in inView())
        assertEquals(credit, credit())
    }

    @Test
    fun aRebuiltScreenKeepsTheFirstWordInView() {
        val word = scrollDown()
        restoration.emulateSavedInstanceStateRestore()
        ui.waitForIdle()
        assertTrue("The page lost Word$word and shows ${inView()}", word in inView())
    }

    @Test
    fun closingWaitsForTheLastPlaceEvenWhenStorageIsBusy() {
        scrollDown()
        val place = requireNotNull(ready().timerHost?.placeInView(ready().passageId))
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = thread { database.runInTransaction { started.countDown(); release.await() } }
        val scope = reader.viewModelScope.coroutineContext.job
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            ui.runOnUiThread { reader.close(); scope.cancel() }
            ui.waitForIdle()
            assertFalse("The final save must stay attached until storage is available", scope.isCompleted)
        } finally {
            release.countDown()
            holder.join()
        }
        runBlocking {
            scope.join()
            assertEquals(place, database.readerDao().readingRuns(bookId).single().resumeWord)
        }
    }

    @Test
    fun aBookOpensAgainAtTheWordThatWasInView() {
        val word = scrollDown()
        ui.runOnUiThread { reader.close(); reader.open(bookId) }
        ui.waitUntil(10_000) { reader.state.value is TextReaderState.Ready }
        ui.waitForIdle()
        assertTrue("The book lost Word$word and opens at ${inView()}", word in inView())
        assertFalse(ready().isPreview)

        // The start of this same passage is no preview of another place.
        ui.runOnUiThread { reader.openChapter(ready().chapterIndex) }
        ui.waitUntil(5_000) { ready().anchorWord == ready().current.startWord }
        assertFalse("The passage that holds the saved word is no preview", ready().isPreview)
    }

    /** Android may close the app any time after the reader leaves it. */
    @Test
    fun leavingTheAppAndLookingAtAnotherChapterKeepTheWordThatWasInView() {
        val word = scrollDown()
        val place = requireNotNull(ready().timerHost?.placeInView(ready().passageId))
        ui.runOnUiThread { reader.keepPlaceInView() }
        ui.waitUntil(5_000) { runBlocking { database.readerDao().readingRuns(bookId).single().resumeWord } == place }

        ui.runOnUiThread { reader.openChapter(1) }
        ui.waitUntil(5_000) { ready().isPreview }
        ui.waitForIdle()
        ui.runOnUiThread { reader.returnToSavedPlace() }
        ui.waitUntil(5_000) { !ready().isPreview }
        ui.waitForIdle()
        assertTrue("Return lost Word$word and shows ${inView()}", word in inView())
    }

    @Test
    fun readingSettingsShowTheSentenceThatWasInView() {
        val word = scrollDown()
        ui.openReadingSettings()
        ui.waitForIdle()
        assertTrue("The settings page lost Word$word and shows ${inView(SETTINGS)}", word in inView(SETTINGS))
        ui.onNode(hasContentDescription("Words") and SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performSemanticsAction(SemanticsActions.SetProgress) { it(35f) }
        ui.waitForIdle()
        assertTrue("Fewer words lost the sentence of Word$word, the page shows ${inView(SETTINGS)}", inView(SETTINGS).any { (it - 1) / 10 == (word - 1) / 10 })
        ui.onNodeWithText("Apply").performClick()
        ui.waitUntil(5_000) { ready().settings.wordLimit < 75 }
        ui.waitForIdle()
        assertTrue("Apply lost Word$word, the page shows ${inView()}", word in inView())
    }

    @Test
    fun wordsBelowThePageAreNotCountedAfterStillInProgress() {
        ui.waitForIdle()
        val opened = ready()
        val start = requireNotNull(opened.current.startWord)
        val shown = inView(touchingTheEdge = true)
        // Word1 has offset 0, so the offset of WordN is N - 1.
        assertEquals(start + 1, shown.first())
        val seen = shown.last()
        assertTrue("The passage must go below the page, it shows up to Word$seen", seen < requireNotNull(opened.current.endWordExclusive))

        ui.runOnUiThread { reader.markAsFinished() }
        ui.waitUntil(5_000) { ready().completionFeedback == CompletionFeedback.NotYet && ready().passageId != opened.passageId }
        ui.waitForIdle()
        ui.runOnUiThread { reader.dismissCompletionFeedback() }
        ui.waitUntil(5_000) { ready().completionFeedback == null }
        ui.waitForIdle()
        now += 20_000L
        ui.runOnUiThread { reader.next() }
        ui.waitUntil(5_000) { ready().current.startWord != start && credit() > 0 }

        val ranges = runBlocking { database.readerDao().wordCredit(runId) }
        assertTrue(ranges.isNotEmpty())
        assertTrue("Words after Word$seen were never on the page: $ranges", ranges.all { it.endWordExclusive <= seen })
    }

    @Test
    fun turningThePhoneKeepsTheWordsThatWereAlreadySeen() {
        ui.waitForIdle()
        val small = ready().settings.copy(fontSize = 16)
        ui.runOnUiThread { reader.applySettings(small) }
        ui.waitUntil(5_000) { ready().settings == small }
        ui.waitForIdle()
        val opened = requireNotNull(ready().current.startWord)
        ui.runOnUiThread { reader.next() }
        ui.waitUntil(5_000) { ready().current.startWord != opened }
        ui.waitForIdle()
        val start = requireNotNull(ready().current.startWord)
        val end = requireNotNull(ready().current.endWordExclusive)
        // Word1 has offset 0, so the last word of the passage is Word[end].
        assertTrue("The whole passage must fit, the page shows ${inView()}", end in inView())

        now += 5_000L
        pageHeight = 240.dp
        restoration.emulateSavedInstanceStateRestore()
        ui.waitForIdle()
        assertTrue("The low page must show some words", inView(touchingTheEdge = true).isNotEmpty())
        assertFalse("The passage must go below the low page", end in inView(touchingTheEdge = true))

        now += 15_000L
        ui.runOnUiThread { reader.next() }
        ui.waitUntil(5_000) { ready().current.startWord != start && credit() > 0 }

        val ranges = runBlocking { database.readerDao().wordCredit(runId) }
        assertTrue("Words $start to $end were all seen: $ranges", ranges.any { it.startWord <= start && it.endWordExclusive >= end })
    }

    @Test
    fun tappingTheCurrentChapterScrollsBackToItsStart() {
        val word = scrollDown()
        val opened = ready()

        ui.runOnUiThread { reader.openChapter(opened.chapterIndex) }
        ui.waitUntil(5_000) { ready().passageId != opened.passageId }
        ui.waitForIdle()

        assertEquals("The page stays at Word$word", 1, inView(touchingTheEdge = true).first())
        // Leaving the app now must not bring the old place back.
        ui.runOnUiThread { reader.keepPlaceInView() }
        ui.waitUntil(5_000) { runBlocking { database.readerDao().readingRuns(bookId).single().resumeWord } == opened.current.startWord }
    }

    private fun ready() = reader.state.value as TextReaderState.Ready

    private fun credit() = runBlocking { database.readerDao().creditedWordCount(runId) }

    /** Scrolls down inside the passage and returns the first word that is then in view. */
    private fun scrollDown(): Int {
        ui.waitForIdle()
        repeat(2) {
            ui.onRoot().performTouchInput { swipe(Offset(120.dp.toPx(), 480.dp.toPx()), Offset(120.dp.toPx(), 180.dp.toPx()), durationMillis = 500) }
            ui.waitForIdle()
        }
        val first = inView(touchingTheEdge = true).first()
        assertTrue("The passage must stand in its middle, it starts at Word$first", first in 21..60)
        return first
    }

    /** The numbers of the words on the page, whose middle is in view. [touchingTheEdge] also counts a line that is partly cut. */
    private fun inView(pane: String? = null, touchingTheEdge: Boolean = false): List<Int> {
        val words = hasText("Word", substring = true)
        val inPane = pane?.let { words and hasAnyAncestor(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, it)) } ?: words
        return ui.onAllNodes(inPane, useUnmergedTree = true).fetchSemanticsNodes().flatMap { node ->
            val layouts = mutableListOf<TextLayoutResult>()
            if (SemanticsActions.GetTextLayoutResult in node.config) node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val layout = layouts.firstOrNull() ?: return@flatMap emptyList()
            val page = node.boundsInRoot
            Regex("Word(\\d+)").findAll(layout.layoutInput.text.text).filter { match ->
                val letter = layout.getBoundingBox(match.range.first).translate(node.positionInRoot)
                if (touchingTheEdge) letter.bottom > page.top + 1 && letter.top < page.bottom - 1 else letter.center.y in page.top..page.bottom
            }.map { it.groupValues[1].toInt() }.toList()
        }.sorted()
    }
}
