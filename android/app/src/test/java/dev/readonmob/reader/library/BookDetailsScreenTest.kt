package dev.readonmob.reader.library

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.data.closeAfterReads
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.text.CompletionFeedback
import dev.readonmob.reader.text.SavedPlaceSnippet
import dev.readonmob.reader.textEpub
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class BookDetailsScreenTest {
    @get:Rule
    val ui = createComposeRule()

    private var state by mutableStateOf(state())
    private var opened = 0
    private var finished = 0
    private var reread = 0
    private var openedWord: Int? = null
    private var shelves: Set<String>? = null

    private fun book(title: String = "Quiet Harbor") = BookEntity("a".repeat(64), title, "M. Hale", wordCount = 1_200, importedAtMillis = 10L)

    private fun state(
        finishes: Int = 0,
        active: Boolean = false,
        word: Int? = null,
        title: String = "Quiet Harbor",
        records: BookRecords = BookRecords(),
        shelves: List<ShelfEntity> = emptyList(),
        on: Set<String> = emptySet(),
        feedback: CompletionFeedback? = null,
    ) = BookDetailsState(
        LibraryBookItem(book(title), finishes, active, 1_718_000_000_000L.takeIf { finishes > 0 }, word), shelves, on, feedback, records,
    )

    private fun show(now: BookDetailsState, place: BookPlace? = null, leftHanded: Boolean = false, fontScale: Float = 1f) {
        state = now
        ui.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalLeftHanded provides leftHanded, LocalDensity provides Density(density, fontScale)) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    BookDetailsScreen(
                        state = state, coverFile = File("/nonexistent"), onBack = {},
                        onOpenBook = { opened++ }, onMarkFinished = { finished++ }, onReread = { reread++ },
                        onCreateShelf = {}, onSetBookShelves = { shelves = it },
                        onDismissCompletionFeedback = { state = state.copy(completionFeedback = null) },
                        onOpenWord = { openedWord = it }, place = place,
                        savedPlace = { SavedPlaceSnippet("a", 1, null, "Lanterns burned along the quay.", it) },
                    )
                }
            }
        }
    }

    private fun reach(text: String) = ui.run {
        onNode(hasScrollAction()).performScrollToNode(hasText(text))
        onNodeWithText(text)
    }

    @Test
    fun newBookCanBeReadAndMarkedFinishedWithoutShelvesOrHistory() {
        show(state())
        ui.onNodeWithText("Quiet Harbor").assertIsDisplayed()
        ui.onNodeWithText("Resume").assertDoesNotExist()
        ui.onNodeWithText("Shelf").assertDoesNotExist()
        ui.onNodeWithText("First finished").assertDoesNotExist()
        ui.onNodeWithText("Notes and highlights").assertHasNoClickAction().assert(hasText("None yet"))
        ui.onNodeWithText("Read").performClick()
        ui.onNodeWithText("Mark as finished").assertDoesNotExist()
        reach("More").performClick()
        reach("Mark as finished").performClick()
        ui.onNodeWithText("Read it again").assertDoesNotExist()
        assertEquals(listOf(1, 1, 0), listOf(opened, finished, reread))
    }

    @Test
    fun savedPlaceAtTheFirstWordResumesAndMoreShowsItsWords() {
        show(state(active = true, word = 0), BookPlace(41, 55, 195))
        ui.onNodeWithText("Chapter 41 of 55").assertIsDisplayed()
        ui.onNodeWithText("3 h 15 min left").assertIsDisplayed()
        ui.onNodeWithText("Resume").performClick()
        assertEquals(1, opened)
        ui.onNodeWithText("Lanterns burned along the quay.").assertDoesNotExist()
        reach("More").performClick()
        reach("Lanterns burned along the quay.").assertIsDisplayed()
    }

    @Test
    fun finishedBookIsReadAgainOnlyOnPurpose() {
        show(state(finishes = 1))
        ui.onNodeWithText("Finished once").assertIsDisplayed()
        ui.onNodeWithText("Read").performClick()
        assertEquals(0, reread)
        reach("First finished").assert(hasText("June 2024", substring = true))
        reach("More").performClick()
        reach("Read it again").performClick()
        ui.onNodeWithText("Mark as finished").assertDoesNotExist()
        assertEquals(1 to 1, opened to reread)
    }

    @Test
    fun rereadKeepsTheEarlierHistory() {
        show(state(finishes = 2, active = true, word = 0), BookPlace(1, 9, 30))
        ui.onNodeWithText("Resume").assertIsDisplayed()
        reach("More").performClick()
        reach("Mark as finished").assertIsDisplayed()
        ui.onNode(hasText("Finished 2 times.", substring = true)).assertExists()
        ui.onNodeWithText("Read it again").assertDoesNotExist()
    }

    @Test
    fun countsOpenTheirListsAndEachPassageOpensInTheBook() {
        val note = NoteEntity("n", book().id, 77, 84, "Lanterns burned along the quay", "Revisit this opening image", 80L, 80L)
        val linked = HighlightEntity("h", "h", book().id, 77, 84, 0, 0, 0, 0, 0, 30, "honey", "n", 80L, 80L)
        val word = VocabularyEntity("w", "quay", "en", null, "A place where ships are loaded.", book().id, 90, 80L)
        val page = JournalEntryEntity("j", "s", null, book().id, null, null, "I waited like this once.", 0, 80L, 80L)
        show(state(active = true, word = 5, records = BookRecords(listOf(note), listOf(linked), listOf(word), listOf(page))))

        val closed = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Closed")
        ui.onNodeWithText("Notes and highlights").assertHasClickAction().assert(hasText("1")).assert(closed).assertHeightIsAtLeast(48.dp)
        ui.onNodeWithText("Notes and highlights").performClick()
        reach("Revisit this opening image").performClick()
        assertEquals(77, openedWord)

        reach("Saved words").performClick()
        ui.onNodeWithText("Revisit this opening image").assertDoesNotExist()
        reach("quay").performClick()
        assertEquals(90, openedWord)

        reach("Journal entries").performClick()
        reach("I waited like this once.").assertHasNoClickAction()
        assertEquals(0, opened)
    }

    @Test
    fun shelfRowNamesEveryShelfAndOpensThePicker() {
        val shelf = { id: String, name: String, at: Int -> ShelfEntity(id, name, at, 70L) }
        val all = listOf(shelf("1", "Essays", 0), shelf("2", "Travel", 1))
        show(state(finishes = 1, shelves = all))
        reach("Shelf").assert(hasText("None yet")).performClick()
        ui.onNodeWithText("Essays").performClick()
        ui.onNodeWithText("Save shelves").performClick()
        assertEquals(setOf("1"), shelves)
        state = state.copy(assignedShelfIds = setOf("1", "2"))
        reach("Shelves").assert(hasText("Essays, Travel"))
        assertEquals(0, opened)
    }

    @Test
    fun longTitleAndLargeTextKeepEveryActionInReach() {
        val title = "An Unusually Comprehensive Chronicle of Distant Archipelagos, Lantern Keepers, Autumn Tides, Forgotten Marginalia, and Quiet Evening Passages"
        show(state(finishes = 1, active = true, word = 15, title = title, feedback = CompletionFeedback.NotYet), BookPlace(12, 40, 700), fontScale = 2f)
        ui.onNodeWithText("Keep reading").performClick()
        ui.onNodeWithText("Resume").assertIsDisplayed().performClick()
        reach(title).assertExists()
        reach("More").performClick()
        reach("Mark as finished").performClick()
        assertEquals(1 to 1, opened to finished)
    }

    /** After Android ended the app the words at the saved place come late. The page must not lose its place meanwhile. */
    @Test
    fun theOpenPageStandsWhereItWasLeftWhileTheSavedPlaceIsStillRead() {
        var answer = CompletableDeferred(Unit)
        val restoration = scrolledToTheEnd { answer.await() }
        val before = ui.onNodeWithText("Mark as finished").getBoundsInRoot().top

        answer = CompletableDeferred()
        restoration.emulateSavedInstanceStateRestore()
        ui.waitForIdle()
        answer.complete(Unit)
        ui.waitForIdle()

        assertEquals(before.value, ui.onNodeWithText("Mark as finished").getBoundsInRoot().top.value, 1f)
    }

    @Test
    fun aReaderWhoScrollsBeforeTheSavedPlaceIsReadIsNotMoved() {
        var answer = CompletableDeferred(Unit)
        val restoration = scrolledToTheEnd { answer.await() }

        answer = CompletableDeferred()
        restoration.emulateSavedInstanceStateRestore()
        scrollBy(with(ui.density) { -150.dp.toPx() })
        val moved = ui.onNodeWithText("More").getBoundsInRoot().top
        answer.complete(Unit)
        ui.waitForIdle()

        assertEquals(moved.value, ui.onNodeWithText("More").getBoundsInRoot().top.value, 1f)
    }

    /** The words of a highlight without a note come from the book itself, so they are late too. */
    @Test
    fun theListOfMarksStandsWhereItWasLeftWhileItsWordsAreStillRead() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "book-page-${UUID.randomUUID()}"
        val directory = File(context.cacheDir, name).apply { check(mkdirs()) }
        val database = ReaderDatabase.open(context, "$name.db")
        try {
            val importer = EpubImporter(context, database.readerDao(), File(directory, "library"))
            val words = List(400) { "lantern$it" }.joinToString(" ")
            val id = runBlocking {
                importer.importBook(Uri.fromFile(textEpub(directory, "marks.epub", "Harbor Notes", listOf("Harbor" to "<p>$words.</p>")))) {}
                database.readerDao().observeBooks().first().single().id
            }
            val offsets = Regex("\\S+").findAll(words).map { it.range.first to it.range.last + 1 }.toList()
            val marks = List(10) { n ->
                val from = n * 40
                HighlightEntity("h$n", "h$n", id, from, from + 30, 0, 0, offsets[from].first, 0, 0, offsets[from + 29].second, "honey", null, 80L, 80L)
            }
            state = state(records = BookRecords(highlights = marks))
            val restoration = StateRestorationTester(ui)
            restoration.setContent {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    Box(Modifier.width(360.dp).height(480.dp)) {
                        BookDetailsScreen(
                            state = state, coverFile = File("/nonexistent"), onBack = {}, onOpenBook = {}, onMarkFinished = {},
                            onReread = {}, onCreateShelf = {}, onSetBookShelves = {}, onDismissCompletionFeedback = {},
                            indexDirectory = importer.indexDirectory(id),
                        )
                    }
                }
            }
            val last = hasText("lantern389", substring = true)
            fun lastIsRead() = ui.onAllNodes(last).fetchSemanticsNodes().isNotEmpty()
            reach("Notes and highlights").performClick()
            ui.waitUntil("The last mark is read", 10_000) { scrollBy(2_000f); lastIsRead() }
            scrollBy(10_000f)
            val before = ui.onNode(last).getBoundsInRoot().top

            restoration.emulateSavedInstanceStateRestore()
            ui.waitUntil("The last mark is read again", 10_000) { lastIsRead() }
            ui.waitForIdle()

            assertEquals(before.value, ui.onNode(last).getBoundsInRoot().top.value, 1f)
        } finally {
            database.closeAfterReads()
            context.deleteDatabase("$name.db")
            directory.deleteRecursively()
        }
    }

    /** With large text on a narrow phone the chapter stands under the cover, so the rest moves when it comes late. */
    @Test
    fun theTopOfThePageStandsWhereItWasLeftWhileTheChapterIsStillRead() {
        var place by mutableStateOf<BookPlace?>(BookPlace(3, 12, 95))
        state = state(active = true, word = 15)
        val restoration = StateRestorationTester(ui)
        restoration.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    Box(Modifier.width(320.dp).height(480.dp)) {
                        BookDetailsScreen(
                            state = state, coverFile = File("/nonexistent"), onBack = {}, onOpenBook = {}, onMarkFinished = {},
                            onReread = {}, onCreateShelf = {}, onSetBookShelves = {}, onDismissCompletionFeedback = {}, place = place,
                        )
                    }
                }
            }
        }
        scrollBy(with(ui.density) { 300.dp.toPx() })
        val before = ui.onNodeWithText("Quiet Harbor").getBoundsInRoot().top

        place = null
        restoration.emulateSavedInstanceStateRestore()
        ui.waitForIdle()

        assertEquals(before.value, ui.onNodeWithText("Quiet Harbor").getBoundsInRoot().top.value, 1f)
    }

    /** A small window with More open and scrolled to its last row. [read] holds the answer about the saved place back. */
    private fun scrolledToTheEnd(read: suspend () -> Unit): StateRestorationTester {
        state = state(active = true, word = 15)
        val restoration = StateRestorationTester(ui)
        restoration.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                Box(Modifier.width(360.dp).height(480.dp)) {
                    BookDetailsScreen(
                        state = state, coverFile = File("/nonexistent"), onBack = {}, onOpenBook = {}, onMarkFinished = {},
                        onReread = {}, onCreateShelf = {}, onSetBookShelves = {}, onDismissCompletionFeedback = {},
                        savedPlace = { read(); SavedPlaceSnippet("a", 1, null, "Lanterns burned along the quay. ".repeat(5), it) },
                    )
                }
            }
        }
        reach("More").performClick()
        scrollBy(10_000f)
        return restoration
    }

    private fun scrollBy(pixels: Float) {
        ui.onNode(hasScrollAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, pixels) }
        ui.waitForIdle()
    }

    @Test
    fun leftHandMovesMoreAwayFromTheCorner() {
        show(state(active = true, word = 15), leftHanded = true)
        val more = reach("More").getBoundsInRoot()
        val corner = ui.onNodeWithText("Resume").getBoundsInRoot()
        assertEquals("$corner", 20f, corner.left.value, 0.5f)
        assertTrue("$more $corner", more.left > corner.right)
    }
}
