package dev.readonmob.reader.library

import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.booksTab
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.epub.EpubImportState
import dev.readonmob.reader.hold
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.showBooksAsList
import dev.readonmob.reader.text.SavedPlaceSnippet
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class LibraryScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun createsShelfArrangesBooksAndSeparatesBookOpenFromDetailsMenu() {
        var createdShelfName: String? = null
        var movedArgs: Triple<String, String, Int>? = null
        var openedBookId: String? = null
        var openedDetailsId: String? = null

        val active = LibraryBookItem(
            book = BookEntity("a".repeat(64), "Current Tale", "Author One", wordCount = 100, importedAtMillis = 10),
            finishedRunCount = 0,
            hasActiveRun = true,
            firstFinishedAtMillis = null,
            activeResumeWord = 24,
        )
        val firstFinished = LibraryBookItem(
            book = BookEntity("b".repeat(64), "First Classic", "Author Two", wordCount = 100, importedAtMillis = 20),
            finishedRunCount = 1,
            hasActiveRun = false,
            firstFinishedAtMillis = 1_000L,
        )
        val secondFinished = LibraryBookItem(
            book = BookEntity("c".repeat(64), "Second Classic", null, wordCount = 100, importedAtMillis = 30),
            finishedRunCount = 1,
            hasActiveRun = false,
            firstFinishedAtMillis = 2_000L,
        )
        val shelf = ShelfEntity(UUID.randomUUID().toString(), "Favorites", position = 0, createdAtMillis = 500L)

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                LibraryScreen(
                    state = LibraryUiState.Ready(
                        allBooks = listOf(active, firstFinished, secondFinished),
                        currentlyReading = listOf(active),
                        shelves = listOf(NamedShelf(shelf, listOf(firstFinished, secondFinished))),
                        unshelvedFinished = emptyList(),
                    ),
                    importState = EpubImportState.Idle,
                    coverFile = { File("/nonexistent") },
                    onImport = {},
                    onCancelImport = {},
                    onDismissImport = {},
                    onOpenBook = { openedBookId = it },
                    onOpenDetails = { openedDetailsId = it },
                    onRereadBook = {},
                    onCreateShelf = { createdShelfName = it },
                    onRenameShelf = { _, _ -> },
                    onDeleteShelf = {},
                    onMoveShelf = { _, _ -> },
                    onSetBookShelves = { _, _ -> },
                    onMoveBookOnShelf = { shelfId, bookId, dir -> movedArgs = Triple(shelfId, bookId, dir) },
                )
            }
        }

        // Holding a cover shows the book's page without starting to read.
        composeRule.onNodeWithContentDescription("Current Tale, Author One").assertIsDisplayed().hold()
        assertEquals(active.book.id, openedDetailsId)
        assertEquals(null, openedBookId)

        // Tapping the cover opens the book.
        composeRule.onNodeWithContentDescription("Current Tale, Author One").performClick()
        assertEquals(active.book.id, openedBookId)

        // All shelves makes a new one, and a tap there goes back to the books. A shelf's name opens its actions.
        composeRule.booksTab("Library").performClick()
        composeRule.onNodeWithContentDescription("First Classic, Author Two").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("All shelves").performClick()
        composeRule.onNodeWithText("+ New shelf").performClick()
        composeRule.onNodeWithText("Shelf name").performTextInput("Sci-Fi")
        composeRule.onNodeWithText("Save").performClick()
        assertEquals("Sci-Fi", createdShelfName)

        composeRule.onNodeWithText("Favorites").performClick()
        composeRule.onNodeWithText("+ New shelf").assertDoesNotExist()
        composeRule.onNodeWithText("Favorites").performClick()
        composeRule.onNodeWithText("Arrange books").performClick()
        composeRule.onNodeWithContentDescription("Move Second Classic up").performClick()
        assertEquals(Triple(shelf.id, secondFinished.book.id, -1), movedArgs)
        composeRule.onNodeWithContentDescription("Back").performClick()
    }

    @Test
    fun switchesToListViewAndExpandsSavedPlaceSnippet() {
        var expandedId by mutableStateOf<String?>(null)
        var resumedId: String? = null
        val active = LibraryBookItem(
            book = BookEntity("e".repeat(64), "The Secret Garden", "Frances Hodgson Burnett", wordCount = 100, importedAtMillis = 10),
            finishedRunCount = 0,
            hasActiveRun = true,
            firstFinishedAtMillis = null,
            activeResumeWord = 42,
        )
        val snippet = SavedPlaceSnippet(
            bookId = active.book.id,
            chapterNumber = 9,
            chapterTitle = "The Strangest House",
            excerpt = "It was the sweetest, most mysterious-looking place any one could imagine.",
            resumeWord = 42,
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = true)) {
                LibraryScreen(
                    state = LibraryUiState.Ready(
                        allBooks = listOf(active),
                        currentlyReading = listOf(active),
                        shelves = emptyList(),
                        unshelvedFinished = emptyList(),
                    ),
                    importState = EpubImportState.Idle,
                    coverFile = { File("/nonexistent") },
                    onImport = {},
                    onCancelImport = {},
                    onDismissImport = {},
                    onOpenBook = { resumedId = it },
                    onOpenDetails = {},
                    onRereadBook = {},
                    onCreateShelf = {},
                    onRenameShelf = { _, _ -> },
                    onDeleteShelf = {},
                    onMoveShelf = { _, _ -> },
                    onSetBookShelves = { _, _ -> },
                    onMoveBookOnShelf = { _, _, _ -> },
                    expandedBookId = expandedId,
                    expandedSnippet = if (expandedId == active.book.id) ExpandedPlace(active.book.id, snippet) else null,
                    onToggleExpandBook = { id -> expandedId = if (expandedId == id) null else id },
                )
            }
        }

        composeRule.showBooksAsList()
        composeRule.onNodeWithContentDescription("Show saved place for The Secret Garden").performClick()
        composeRule.onNodeWithText("Your place · Chapter 9").assertIsDisplayed()
        composeRule.onNodeWithText("It was the sweetest, most mysterious-looking place any one could imagine.").assertIsDisplayed()
        composeRule.onNodeWithText("Resume").performClick()
        assertEquals(active.book.id, resumedId)
    }

    @Test
    fun bookDetailsDisplaysNotesAndAssignsNamedShelves() {
        var assignedShelves: Set<String>? = null
        var rereadClicked = false
        val favorites = ShelfEntity(UUID.randomUUID().toString(), "Favorites", position = 0, createdAtMillis = 500L)
        val scifi = ShelfEntity(UUID.randomUUID().toString(), "Sci-Fi", position = 1, createdAtMillis = 501L)
        val book = BookEntity("d".repeat(64), "Starlight", "A. Writer", wordCount = 200, importedAtMillis = 10)
        val note = NoteEntity(
            id = UUID.randomUUID().toString(),
            bookId = book.id,
            startWord = 1,
            endWordExclusive = 4,
            excerpt = "Stars fell",
            body = "Memorable opening line",
            createdAtMillis = 100,
            updatedAtMillis = 100,
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                BookDetailsScreen(
                    state = BookDetailsState(
                        item = LibraryBookItem(
                            book = book,
                            finishedRunCount = 1,
                            hasActiveRun = false,
                            firstFinishedAtMillis = 1_700_000_000_000L,
                        ),
                        records = BookRecords(notes = listOf(note)),
                        allShelves = listOf(favorites, scifi),
                        assignedShelfIds = setOf(favorites.id),
                        completionFeedback = null,
                    ),
                    coverFile = File("/nonexistent"),
                    onBack = {},
                    onOpenBook = {},
                    onMarkFinished = {},
                    onReread = { rereadClicked = true },
                    onCreateShelf = {},
                    onSetBookShelves = { assignedShelves = it },
                    onDismissCompletionFeedback = {},
                )
            }
        }

        composeRule.onNodeWithText("Starlight").assertIsDisplayed()
        composeRule.onNodeWithText("Finished once").assertIsDisplayed()
        composeRule.onNodeWithText("Notes and highlights").performClick()
        composeRule.onNodeWithText("Memorable opening line").assertIsDisplayed()

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Shelf"))
        composeRule.onNodeWithText("Shelf").performClick()
        composeRule.onNodeWithText("Sci-Fi").performClick()
        composeRule.onNodeWithText("Save shelves").performClick()
        assertEquals(setOf(favorites.id, scifi.id), assignedShelves)

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("More"))
        composeRule.onNodeWithText("More").performClick()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Read it again"))
        composeRule.onNodeWithText("Read it again").performClick()
        assertEquals(true, rereadClicked)
    }
}
