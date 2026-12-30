package dev.readonmob.reader.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.booksTab
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.epub.EpubImportState
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.showBooksAsList
import dev.readonmob.reader.text.SavedPlaceSnippet
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
internal class LibraryBrowseAndPreviewTest : LibraryBrowseAndPreviewFixture() {
    @Test
    fun listShowsOneSavedPassageAtATimeAndClosesItOnResume() {
        var expandedId by mutableStateOf<String?>(null)
        var grid by mutableStateOf(true)
        var openedBookId: String? = null

        val row0Book1 = activeBook("1", "Harbor Lights", "Author One", resumeWord = 20)
        val row0Unread = activeBook("2", "Fresh Volume", "Author Two", resumeWord = null)
        val row0Book3 = activeBook("3", "Winter Crossing", "Author Three", resumeWord = 88)
        val row1Book4 = activeBook("4", "Mountain Road", "Author Four", resumeWord = 155)
        val snippets = mapOf(
            row0Book1.book.id to SavedPlaceSnippet(row0Book1.book.id, 2, "The Pier", "Lanterns trembled above the dark water.", 20),
            row0Book3.book.id to SavedPlaceSnippet(row0Book3.book.id, 4, "Snowfall", "The pass narrowed beneath a quiet ridge of pines.", 88),
            row1Book4.book.id to SavedPlaceSnippet(row1Book4.book.id, 11, "Summit", "At dawn the valley opened into pale gold mist.", 155),
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                Box(Modifier.size(412.dp, 820.dp)) {
                    LibraryScreen(
                        state = LibraryUiState.Ready(
                            allBooks = listOf(row0Book1, row0Unread, row0Book3, row1Book4),
                            currentlyReading = listOf(row0Book1, row0Unread, row0Book3, row1Book4),
                            shelves = emptyList(),
                            unshelvedFinished = emptyList(),
                        ),
                        importState = EpubImportState.Idle,
                        coverFile = { File("/nonexistent") },
                        onImport = {},
                        onCancelImport = {},
                        onDismissImport = {},
                        onOpenBook = { openedBookId = it },
                        onOpenDetails = {},
                        onRereadBook = {},
                        onCreateShelf = {},
                        onRenameShelf = { _, _ -> },
                        onDeleteShelf = {},
                        onMoveShelf = { _, _ -> },
                        onSetBookShelves = { _, _ -> },
                        onMoveBookOnShelf = { _, _, _ -> },
                        expandedBookId = expandedId,
                        expandedSnippet = expandedId?.let { ExpandedPlace(it, snippets[it]) },
                        onToggleExpandBook = { id -> expandedId = if (expandedId == id) null else id },
                        gridView = grid,
                        onGridViewChange = { grid = it },
                    )
                }
            }
        }

        // Neither tab shows a saved passage by itself.
        composeRule.onNodeWithText("Resume").assertDoesNotExist()
        composeRule.showBooksAsList()
        composeRule.onNodeWithText("Resume").assertDoesNotExist()

        // A book with no saved place offers none.
        composeRule.onNodeWithContentDescription("Show saved place for Fresh Volume").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Show saved place for Winter Crossing").performClick()
        composeRule.onNodeWithText("Your place · Chapter 4").assertIsDisplayed()
        composeRule.onNodeWithText("The pass narrowed beneath a quiet ridge of pines.").assertIsDisplayed()

        // The passage stays open after a look at the covers.
        composeRule.onNodeWithText("Show covers").performClick()
        composeRule.onNodeWithText("Your place · Chapter 4").assertDoesNotExist()
        composeRule.showBooksAsList()
        composeRule.onNodeWithText("Your place · Chapter 4").assertIsDisplayed()

        // A second book replaces the first.
        composeRule.onNodeWithContentDescription("Show saved place for Mountain Road").performScrollTo().performClick()
        composeRule.onNodeWithText("Your place · Chapter 4").assertDoesNotExist()
        composeRule.onNodeWithText("Your place · Chapter 11").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("At dawn the valley opened into pale gold mist.").assertIsDisplayed()

        // Resuming from the inline preview opens the book and collapses the preview.
        composeRule.onNodeWithText("Resume").performScrollTo().performClick()
        assertEquals(row1Book4.book.id, openedBookId)
        assertNull(expandedId)
    }

    @Test
    fun aBookWithoutItsTextSaysSoInPlaceOfThePassage() {
        val book = activeBook("7", "Missing File", "Some Author", resumeWord = 30)

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                LibraryScreen(
                    state = LibraryUiState.Ready(
                        allBooks = listOf(book),
                        currentlyReading = listOf(book),
                        shelves = emptyList(),
                        unshelvedFinished = emptyList(),
                    ),
                    importState = EpubImportState.Idle,
                    coverFile = { File("/nonexistent") },
                    onImport = {},
                    onCancelImport = {},
                    onDismissImport = {},
                    onOpenBook = {},
                    onOpenDetails = {},
                    onRereadBook = {},
                    onCreateShelf = {},
                    onRenameShelf = { _, _ -> },
                    onDeleteShelf = {},
                    onMoveShelf = { _, _ -> },
                    onSetBookShelves = { _, _ -> },
                    onMoveBookOnShelf = { _, _, _ -> },
                    expandedBookId = book.book.id,
                    expandedSnippet = ExpandedPlace(book.book.id, null),
                    gridView = false,
                    onGridViewChange = {},
                )
            }
        }

        composeRule.onNodeWithText("Couldn’t open this book’s text. Add the same EPUB file again.").assertIsDisplayed()
        composeRule.onNodeWithText("Loading your saved place…").assertDoesNotExist()
        composeRule.onNodeWithText("Resume").assertIsDisplayed()
    }

    @Test
    fun listModeOmitsDisclosureForBookWithoutSavedPosition() {
        val unread = activeBook("5", "Unopened Novel", "New Author", resumeWord = null)
        val started = activeBook("6", "Started Novel", "Returning Author", resumeWord = 30)

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                LibraryScreen(
                    state = LibraryUiState.Ready(
                        allBooks = listOf(unread, started),
                        currentlyReading = listOf(unread, started),
                        shelves = emptyList(),
                        unshelvedFinished = emptyList(),
                    ),
                    importState = EpubImportState.Idle,
                    coverFile = { File("/nonexistent") },
                    onImport = {},
                    onCancelImport = {},
                    onDismissImport = {},
                    onOpenBook = {},
                    onOpenDetails = {},
                    onRereadBook = {},
                    onCreateShelf = {},
                    onRenameShelf = { _, _ -> },
                    onDeleteShelf = {},
                    onMoveShelf = { _, _ -> },
                    onSetBookShelves = { _, _ -> },
                    onMoveBookOnShelf = { _, _, _ -> },
                    gridView = false,
                    onGridViewChange = {},
                )
            }
        }

        composeRule.onNodeWithContentDescription("Show saved place for Unopened Novel").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Show saved place for Started Novel").assertIsDisplayed()
    }

    @Test
    fun largeTextAndWideScreensKeepFinishedBooksOnScreen() {
        val finished = LibraryBookItem(
            book = BookEntity("7".repeat(64), "Completed Saga", "Long Author", wordCount = 500, importedAtMillis = 7),
            finishedRunCount = 1,
            hasActiveRun = false,
            firstFinishedAtMillis = 1_000L,
        )
        val finishedTwo = LibraryBookItem(
            book = BookEntity("8".repeat(64), "Second Saga", "Another Author", wordCount = 500, importedAtMillis = 8),
            finishedRunCount = 1,
            hasActiveRun = false,
            firstFinishedAtMillis = 2_000L,
        )

        var widthDp by mutableStateOf(380.dp)
        var fontScale by mutableStateOf(1.35f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            // Fit the full tablet layout inside the phone window instead of clamping it to 411 dp.
            val screenPx = LocalWindowInfo.current.containerSize.width
            val density = minOf(baseDensity.density, screenPx / widthDp.value)
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale = fontScale)) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    Box(Modifier.size(widthDp, 800.dp)) {
                        LibraryScreen(
                            state = LibraryUiState.Ready(
                                allBooks = listOf(finished, finishedTwo),
                                currentlyReading = emptyList(),
                                shelves = emptyList(),
                                unshelvedFinished = listOf(finished, finishedTwo),
                            ),
                            importState = EpubImportState.Idle,
                            coverFile = { File("/nonexistent") },
                            onImport = {},
                            onCancelImport = {},
                            onDismissImport = {},
                            onOpenBook = {},
                            onOpenDetails = {},
                            onRereadBook = {},
                            onCreateShelf = {},
                            onRenameShelf = { _, _ -> },
                            onDeleteShelf = {},
                            onMoveShelf = { _, _ -> },
                            onSetBookShelves = { _, _ -> },
                            onMoveBookOnShelf = { _, _, _ -> },
                            gridView = true,
                            onGridViewChange = {},
                        )
                    }
                }
            }
        }

        // Large text and a tablet both keep every finished book on screen.
        composeRule.booksTab("Library").performClick()
        for ((width, scale) in listOf(380.dp to 1.35f, 900.dp to 1f)) {
            widthDp = width
            fontScale = scale
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("Completed Saga, Long Author").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Second Saga, Another Author").assertIsDisplayed()
        }
    }
}
