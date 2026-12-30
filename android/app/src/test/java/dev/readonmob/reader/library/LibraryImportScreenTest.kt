package dev.readonmob.reader.library

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.booksTab
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.epub.EpubImportFailure
import dev.readonmob.reader.epub.EpubImportState
import dev.readonmob.reader.readerColorScheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class LibraryImportScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun emptyLibraryShowsSingleImportActionAndAPlusButtonWhenPopulated() {
        var pickerLaunches = 0
        var uiState by mutableStateOf<LibraryUiState>(
            LibraryUiState.Ready(
                allBooks = emptyList(),
                currentlyReading = emptyList(),
                shelves = emptyList(),
                unshelvedFinished = emptyList(),
            ),
        )
        val book = sampleBook("a".repeat(64), "The Lighthouse")

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                LibraryScreen(
                    state = uiState,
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
                    onLaunchImportPicker = { pickerLaunches++ },
                )
            }
        }

        composeRule.onNodeWithText("Add your first book").assertIsDisplayed()
        composeRule.onNodeWithText("Choose an EPUB file", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Choose a file").performClick()
        composeRule.onNodeWithContentDescription("Add a book").performClick()
        assertEquals("The button and the blank book both open the picker", 2, pickerLaunches)

        uiState = LibraryUiState.Ready(
            allBooks = listOf(book),
            currentlyReading = listOf(book),
            shelves = emptyList(),
            unshelvedFinished = emptyList(),
        )
        composeRule.onAllNodesWithText("Add your first book").assertCountEquals(0)
        composeRule.onNodeWithContentDescription("Add a book").performClick()
        assertEquals(3, pickerLaunches)
    }

    @Test
    fun keepsLibraryUsableDuringImportAndOpensExactBookIdForSuccessAndDuplicate() {
        val exactId = "12".repeat(32)
        val existingBook = sampleBook("34".repeat(32), "Existing Novel")
        var importState by mutableStateOf<EpubImportState>(
            EpubImportState.Copying(bytesCopied = 2048, totalBytes = 4096, fileName = "new-novel.epub"),
        )
        var cancelledCount = 0
        var dismissedCount = 0
        var openedBookId: String? = null

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = true)) {
                LibraryScreen(
                    state = LibraryUiState.Ready(
                        allBooks = listOf(existingBook),
                        currentlyReading = listOf(existingBook),
                        shelves = emptyList(),
                        unshelvedFinished = emptyList(),
                    ),
                    importState = importState,
                    coverFile = { File("/nonexistent") },
                    onImport = {},
                    onCancelImport = { cancelledCount++ },
                    onDismissImport = { dismissedCount++ },
                    onOpenBook = { openedBookId = it },
                    onOpenDetails = {},
                    onRereadBook = {},
                    onCreateShelf = {},
                    onRenameShelf = { _, _ -> },
                    onDeleteShelf = {},
                    onMoveShelf = { _, _ -> },
                    onSetBookShelves = { _, _ -> },
                    onMoveBookOnShelf = { _, _, _ -> },
                )
            }
        }

        // Copying stage shows filename, live region, Cancel, disables Import, and keeps Library clickable.
        composeRule.onNodeWithContentDescription("Copying the file").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        composeRule.onNodeWithText("new-novel").assertIsDisplayed()
        composeRule.onNodeWithText("Keep reading while it finishes.").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Add a book").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Existing Novel, Fixture Author").performClick()
        assertEquals(existingBook.book.id, openedBookId)

        // Indexing stage updates progress and Cancel works.
        importState = EpubImportState.Indexing(completed = 3, total = 8, fileName = "new-novel.epub", bookTitle = "New Novel")
        composeRule.onNodeWithContentDescription("Adding chapters").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        composeRule.onNodeWithText("New Novel").assertIsDisplayed()
        composeRule.onNodeWithText("Adding chapter 4 of 8").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        assertEquals(1, cancelledCount)

        // Success shows Open book and passes exact book ID to onOpenBook.
        openedBookId = null
        importState = EpubImportState.Imported(
            bookId = exactId,
            title = "New Novel",
            alreadyInLibrary = false,
            fileName = "new-novel.epub",
        )
        composeRule.onNodeWithText("Open book").assertIsDisplayed().performClick()
        assertEquals(exactId, openedBookId)
        assertEquals(1, dismissedCount)

        // Duplicate shows Open existing book and passes exact book ID to onOpenBook.
        openedBookId = null
        importState = EpubImportState.Imported(
            bookId = existingBook.book.id,
            title = existingBook.book.title,
            alreadyInLibrary = true,
            fileName = "duplicate.epub",
        )
        composeRule.onNodeWithText("You already have this book.", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Open book").performClick()
        assertEquals(existingBook.book.id, openedBookId)
        assertEquals(2, dismissedCount)
    }

    @Test
    fun explainsFailureAndCancelCasesAndPreservesLibraryScrollAnchorOnRetryAndDismiss() {
        val books = (1..9).map { idx ->
            sampleBook(idx.toString().repeat(64).take(64), "Book $idx")
        }
        val shelves = (1..14).map { idx ->
            NamedShelf(
                shelf = ShelfEntity("shelf-$idx", "Shelf $idx", position = idx - 1, createdAtMillis = idx.toLong()),
                books = listOf(books[idx % books.size]),
            )
        }
        var importState by mutableStateOf<EpubImportState>(EpubImportState.Idle)
        val listState = LazyListState(firstVisibleItemIndex = 2, firstVisibleItemScrollOffset = 24)
        var retryClicks = 0

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                LibraryScreen(
                    state = LibraryUiState.Ready(
                        allBooks = books,
                        currentlyReading = books.take(3),
                        shelves = shelves,
                        unshelvedFinished = emptyList(),
                    ),
                    importState = importState,
                    coverFile = { File("/nonexistent") },
                    onImport = {},
                    onCancelImport = {},
                    onDismissImport = { importState = EpubImportState.Idle },
                    onOpenBook = {},
                    onOpenDetails = {},
                    onRereadBook = {},
                    onCreateShelf = {},
                    onRenameShelf = { _, _ -> },
                    onDeleteShelf = {},
                    onMoveShelf = { _, _ -> },
                    onSetBookShelves = { _, _ -> },
                    onMoveBookOnShelf = { _, _, _ -> },
                    libraryState = listState,
                    onLaunchImportPicker = { retryClicks++ },
                )
            }
        }

        composeRule.booksTab("Library").performClick()
        composeRule.waitForIdle()
        val initialIndex = listState.firstVisibleItemIndex
        assertTrue(initialIndex >= 1)

        // Cancelled state offers Try again and preserves scroll anchor.
        importState = EpubImportState.Cancelled(fileName = "paused.epub")
        composeRule.onNodeWithText("Adding cancelled").assertIsDisplayed()
        composeRule.onNodeWithText("Choose another file").performClick()
        assertEquals(1, retryClicks)
        assertEquals(initialIndex, listState.firstVisibleItemIndex)

        // Check each distinct failure reason shows its specific explanation and action.
        val cases = listOf(
            Triple(EpubImportFailure.INVALID_EPUB, "The file is damaged", "Choose another file"),
            Triple(EpubImportFailure.UNSUPPORTED_EPUB, "read the text in it", "Choose another file"),
            Triple(EpubImportFailure.FIXED_PAGES, "Its pages are fixed", "Choose another file"),
            Triple(EpubImportFailure.PICTURES_ONLY, "It is a comic", "Choose another file"),
            Triple(EpubImportFailure.LOCKED_EPUB, "It is locked", "Choose another file"),
            Triple(EpubImportFailure.SOURCE_UNAVAILABLE, "save a copy on this phone", "Try again"),
            Triple(EpubImportFailure.NO_SPACE, "Free some space", "Try again"),
            Triple(EpubImportFailure.STORAGE_ERROR, "Try adding it again", "Try again"),
        )
        cases.forEachIndexed { idx, (reason, expectedWords, expectedAction) ->
            importState = EpubImportState.Failed(reason = reason, fileName = "case-$idx.epub")
            composeRule.onNodeWithText(expectedWords, substring = true).assertIsDisplayed()
            composeRule.onNodeWithText(expectedAction).performClick()
            assertEquals(idx + 2, retryClicks)
            assertEquals(initialIndex, listState.firstVisibleItemIndex)
        }

        // Dismissing restores Idle without shifting shelf scroll position.
        composeRule.onNodeWithText("Close").performClick()
        composeRule.waitForIdle()
        assertEquals(EpubImportState.Idle, importState)
        assertEquals(initialIndex, listState.firstVisibleItemIndex)
    }

    @Test
    fun terminalImportPanelDismissesOnBackAndScrollsInLandscapeAt2xText() {
        val book = sampleBook("a".repeat(64), "Emma")
        val ready = LibraryUiState.Ready(listOf(book), listOf(book), emptyList(), emptyList())
        var importState by mutableStateOf<EpubImportState>(
            EpubImportState.Failed(EpubImportFailure.INVALID_EPUB, "broken.epub"),
        )
        var dismissed = 0
        var retried = 0
        lateinit var back: OnBackPressedDispatcher
        composeRule.setContent {
            back = requireNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            val d = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(d, 2f), LocalReaderMotionScale provides 0f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    Box(Modifier.size(844.dp, 390.dp)) {
                        LibraryScreen(
                            state = ready,
                            importState = importState,
                            coverFile = { File("/nonexistent") },
                            onImport = {},
                            onCancelImport = {},
                            onDismissImport = { dismissed++; importState = EpubImportState.Idle },
                            onOpenBook = {},
                            onOpenDetails = {},
                            onRereadBook = {},
                            onCreateShelf = {},
                            onRenameShelf = { _, _ -> },
                            onDeleteShelf = {},
                            onMoveShelf = { _, _ -> },
                            onSetBookShelves = { _, _ -> },
                            onMoveBookOnShelf = { _, _, _ -> },
                            onLaunchImportPicker = { retried++ },
                        )
                    }
                }
            }
        }
        val titleBounds = composeRule.onNodeWithText("This book can’t be added").getBoundsInRoot()
        assertTrue("Outcome title clipped off top in landscape 2x: $titleBounds", titleBounds.top >= 0.dp)
        composeRule.onNodeWithText("Choose another file").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, retried)
        composeRule.runOnIdle { back.onBackPressed() }
        composeRule.waitForIdle()
        assertEquals(1, dismissed)
        assertEquals(EpubImportState.Idle, importState)
    }

    private fun sampleBook(id: String, title: String) = LibraryBookItem(
        book = BookEntity(
            id = id,
            title = title,
            author = "Fixture Author",
            wordCount = 120,
            importedAtMillis = 10L,
        ),
        finishedRunCount = 0,
        hasActiveRun = true,
        firstFinishedAtMillis = null,
    )
}
