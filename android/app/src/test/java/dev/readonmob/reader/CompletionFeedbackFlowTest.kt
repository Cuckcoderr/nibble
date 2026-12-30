package dev.readonmob.reader

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.data.closeAfterReads
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.library.BookDetailsDestination
import dev.readonmob.reader.library.LibraryViewModel
import dev.readonmob.reader.library.PlaceFinishedBook
import dev.readonmob.reader.text.CompletionFeedback
import dev.readonmob.reader.text.ReaderSettings
import dev.readonmob.reader.text.TextChapter
import dev.readonmob.reader.text.TextParagraph
import dev.readonmob.reader.text.TextReaderScreen
import dev.readonmob.reader.text.TextReaderState
import dev.readonmob.reader.text.TextSlide
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class CompletionFeedbackFlowTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun prematureFinishShowsClearGuidanceWithoutInternalPercentages() {
        var dismissed = false
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                StillInProgressDialog(bookTitle = "Harbor Lights", onDismiss = { dismissed = true })
            }
        }

        composeRule.onNodeWithText("Still in progress").assertIsDisplayed()
        composeRule.onNodeWithText("Harbor Lights").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Read most of the book before marking it as finished. Skipping ahead leaves those passages unread.",
        ).assertIsDisplayed()
        composeRule.onNodeWithText("Keep reading").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun bookDetailsCompletionOpensPlaceBookForSameBook() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as Application
        val dbName = "completion-details-${UUID.randomUUID()}.db"
        val database = ReaderDatabase.open(context, dbName)
        try {
            val dao = database.readerDao()
            val book = BookEntity("a".repeat(64), "Quiet Field", "A. Author", wordCount = 100, importedAtMillis = 10L)
            val runId = UUID.randomUUID().toString()
            val essays = runBlocking {
                dao.addBook(book)
                dao.addRun(ReadingRunEntity(runId, book.id, startedAtMillis = 10L))
                dao.addWordCredit(runId, 0, 85)
                dao.createShelf("Essays")
            }
            val library = LibraryViewModel.createForTest(application = app, dao = dao, placements = database.shelfPlacementDao())
            val importer = EpubImporter(context, dao, File(context.cacheDir, "imp-${UUID.randomUUID()}"))
            library.openDetails(book.id)
            var openBookCalls = 0

            composeRule.setContent {
                val details by library.bookDetails.collectAsState()
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    details?.let {
                        BookDetailsDestination(
                            details = it,
                            library = library,
                            importer = importer,
                            onOpen = { openBookCalls++ },
                            onOpenWord = { _, _ -> openBookCalls++ },
                            onReread = { openBookCalls++ },
                        )
                    }
                }
            }

            composeRule.waitUntil(5_000) { composeRule.onAllNodes(hasText("Quiet Field")).fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("More"))
            composeRule.onNodeWithText("More").performClick()
            composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Mark as finished"))
            composeRule.onNodeWithText("Mark as finished").performClick()

            composeRule.waitUntil(5_000) { composeRule.onAllNodes(hasText("How you read it")).fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNodeWithText("Put it on a shelf").performScrollTo().performClick()
            composeRule.waitUntil(5_000) { composeRule.onAllNodes(hasText("Finished today")).fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNodeWithContentDescription("End of Essays").performClick()
            composeRule.waitUntil(5_000) { composeRule.onAllNodes(hasText("Done")).fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNodeWithText("Done").performClick()

            composeRule.waitUntil(5_000) { composeRule.onAllNodes(hasText("Finished today")).fetchSemanticsNodes().isEmpty() }
            assertEquals(listOf(essays.id), runBlocking { dao.shelfIdsForBook(book.id) })
            assertEquals(0, openBookCalls)
        } finally {
            database.closeAfterReads()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun readerCompletionOpensPlaceBookWithoutLosingReturnNavigation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as Application
        val dbName = "completion-reader-${UUID.randomUUID()}.db"
        val database = ReaderDatabase.open(context, dbName)
        try {
            val dao = database.readerDao()
            val book = BookEntity("b".repeat(64), "Evening Tide", "R. Shore", wordCount = 100, importedAtMillis = 10L)
            val favorites = runBlocking {
                dao.addBook(book)
                dao.addRun(ReadingRunEntity(UUID.randomUUID().toString(), book.id, startedAtMillis = 10L, finishedAtMillis = 20L))
                dao.createShelf("Favorites")
            }
            val library = LibraryViewModel.createForTest(application = app, dao = dao, placements = database.shelfPlacementDao())
            var closeCalls = 0
            var screenState by mutableStateOf(
                TextReaderState.Ready(
                    bookId = book.id,
                    bookTitle = book.title,
                    bookAuthor = book.author,
                    chapters = listOf(TextChapter(index = 0, title = "Chapter One", wordStart = 0, wordCount = 100, blocksFile = "section-0.json")),
                    chapterIndex = 0,
                    previous = null,
                    current = TextSlide(listOf(TextParagraph("Final quiet line.")), startWord = 95, endWordExclusive = 98),
                    next = null,
                    canGoBack = true,
                    canGoForward = false,
                    settings = ReaderSettings(),
                    isPreview = false,
                    isFinished = true,
                    completionFeedback = CompletionFeedback.Celebrated(runNumber = 2, activeMillis = 3_600_000L),
                ),
            )

            composeRule.setContent {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    TextReaderScreen(
                        state = screenState,
                        onClose = { closeCalls++ },
                        onPrevious = {},
                        onNext = {},
                        onChapter = {},
                        onSettings = {},
                        onResumeHere = {},
                        onReturnToPlace = {},
                        onDismissCompletionFeedback = { screenState = screenState.copy(completionFeedback = null) },
                    )
                    if (screenState.completionFeedback is CompletionFeedback.Celebrated) {
                        PlaceFinishedBook(
                            library = library,
                            bookId = book.id,
                            coverFile = { File("/nonexistent") },
                            onLeave = { screenState = screenState.copy(completionFeedback = null) },
                        )
                    }
                }
            }

            composeRule.waitUntil(5_000) { composeRule.onAllNodes(hasText("How you read it")).fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNodeWithText("Put it on a shelf").performScrollTo().performClick()
            composeRule.waitUntil(5_000) { composeRule.onAllNodes(hasText("Finished today")).fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNodeWithContentDescription("End of Favorites").performClick()
            composeRule.waitUntil(5_000) { composeRule.onAllNodes(hasText("Done")).fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNodeWithText("Done").performClick()

            composeRule.waitUntil(5_000) { composeRule.onAllNodes(hasText("Finished today")).fetchSemanticsNodes().isEmpty() }
            assertEquals(listOf(favorites.id), runBlocking { dao.shelfIdsForBook(book.id) })
            assertEquals(0, closeCalls)
            composeRule.onNodeWithText("Final quiet line.").assertIsDisplayed()
        } finally {
            database.closeAfterReads()
            context.deleteDatabase(dbName)
        }
    }
}
