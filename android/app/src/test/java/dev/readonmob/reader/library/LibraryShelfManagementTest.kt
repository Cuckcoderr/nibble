package dev.readonmob.reader.library

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.TextPromptDialog
import dev.readonmob.reader.booksTab
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.epub.EpubImportState
import dev.readonmob.reader.readerColorScheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class LibraryShelfManagementTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun manageShelvesPreservesPendingSelectionAcrossRecompositionAndRotation() {
        val restorationTester = StateRestorationTester(composeRule)
        val favorites = ShelfEntity("shelf-fav", "Favorites", position = 0, createdAtMillis = 100L)
        val scifi = ShelfEntity("shelf-scifi", "Sci-Fi", position = 1, createdAtMillis = 200L)
        val essays = ShelfEntity("shelf-essays", "Essays", position = 2, createdAtMillis = 300L)
        val book = BookEntity("1".repeat(64), "Starlight", "A. Writer", wordCount = 200, importedAtMillis = 10L)

        var shelves by mutableStateOf(listOf(favorites, scifi))
        var committed: Set<String>? = null

        restorationTester.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                ManageShelvesOverlay(
                    book = book,
                    coverFile = null,
                    shelves = shelves,
                    selectedIds = setOf(favorites.id),
                    onCreateShelf = {},
                    onDismiss = {},
                    onSave = { committed = it },
                )
            }
        }

        composeRule.onNodeWithText("Favorites").assertIsOn()
        composeRule.onNodeWithText("Sci-Fi").assertIsOff()
        composeRule.onNodeWithText("1 shelf selected").assertIsDisplayed()

        composeRule.onNodeWithText("Sci-Fi").performClick()
        composeRule.onNodeWithText("Favorites").performClick()
        composeRule.onNodeWithText("Sci-Fi").assertIsOn()
        composeRule.onNodeWithText("Favorites").assertIsOff()
        assertNull(committed)

        // Adding a shelf recomposes the overlay; pending checkbox edits must remain intact.
        composeRule.runOnIdle { shelves = listOf(favorites, scifi, essays) }
        composeRule.onNodeWithText("Sci-Fi").assertIsOn()
        composeRule.onNodeWithText("Favorites").assertIsOff()
        composeRule.onNodeWithText("Essays").assertIsOff()

        // Rotating / recreating state restores the pending selection without resetting to initial selectedIds.
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Sci-Fi").assertIsOn()
        composeRule.onNodeWithText("Favorites").assertIsOff()
        composeRule.onNodeWithText("1 shelf selected").assertIsDisplayed()

        composeRule.onNodeWithText("Save shelves").performClick()
        assertEquals(setOf(scifi.id), committed)
    }

    @Test
    fun arrangeShelfDisablesImpossibleMovesAnnouncesConfirmedPositionAndPreservesTopPosition() {
        val shelf = ShelfEntity("shelf-1", "Favorites", position = 0, createdAtMillis = 100L)
        val initialBooks = listOf("Alpha", "Beta", "Gamma", "Delta", "Epsilon").mapIndexed { index, title ->
            finishedItem(id = "${index + 1}".repeat(64), title = title, author = "Author ${index + 1}", importedAt = index.toLong())
        }
        var books by mutableStateOf(initialBooks)
        var applyMoves = false

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                ArrangeShelfOverlay(
                    namedShelf = NamedShelf(shelf, books),
                    coverFile = { File("/nonexistent") },
                    onMoveBook = { bookId, dir ->
                        if (applyMoves) {
                            val list = books.toMutableList()
                            val idx = list.indexOfFirst { it.book.id == bookId }
                            val target = idx + dir
                            if (idx >= 0 && target in list.indices) {
                                list.add(target, list.removeAt(idx))
                                books = list
                            }
                        }
                    },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithContentDescription("Move Alpha up").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Move Alpha down").assertIsEnabled()
        composeRule.onNodeWithContentDescription("Move Epsilon up").assertIsEnabled()
        composeRule.onNodeWithContentDescription("Move Epsilon down").assertIsNotEnabled()

        // While the backing order has not updated, no confirmed announcement should appear.
        composeRule.onNodeWithContentDescription("Move Gamma up").performClick()
        composeRule.onNodeWithContentDescription("Gamma, Second of five").assertDoesNotExist()

        // Once the backing order confirms the move, announce "Gamma, Second of five" in a polite live region.
        applyMoves = true
        composeRule.onNodeWithContentDescription("Move Gamma up").performClick()
        composeRule.onNodeWithContentDescription("Gamma, Second of five")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        // Moving the top book (Alpha) down preserves list position so the new first book (Gamma) stays displayed.
        composeRule.onNodeWithContentDescription("Move Alpha down").performClick()
        composeRule.onNodeWithContentDescription("Alpha, Second of five").assertIsDisplayed()
        composeRule.onNodeWithText("Gamma").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Move Gamma up").assertIsNotEnabled()
    }

    @Test
    fun arrangeShelfDistinguishesIdenticalTitlesAndDisablesSingleBookMoves() {
        val shelf = ShelfEntity("shelf-2", "Sci-Fi", position = 0, createdAtMillis = 100L)
        val dune1 = finishedItem("a".repeat(64), "Dune", "Frank Herbert", importedAt = 10L)
        val dune2 = finishedItem("b".repeat(64), "Dune", "Frank Herbert", importedAt = 20L)
        val duneBrian = finishedItem("c".repeat(64), "Dune", "Brian Herbert", importedAt = 30L)
        val duneUnknown = finishedItem("d".repeat(64), "Dune", null, importedAt = 40L)
        var books by mutableStateOf(listOf(dune1, dune2, duneBrian, duneUnknown))

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                ArrangeShelfOverlay(
                    namedShelf = NamedShelf(shelf, books),
                    coverFile = { File("/nonexistent") },
                    onMoveBook = { bookId, dir ->
                        val list = books.toMutableList()
                        val idx = list.indexOfFirst { it.book.id == bookId }
                        val target = idx + dir
                        if (idx >= 0 && target in list.indices) {
                            list.add(target, list.removeAt(idx))
                            books = list
                        }
                    },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithContentDescription("Move Dune, Frank Herbert, Copy 1 up").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Move Dune, Frank Herbert, Copy 2 up").assertIsEnabled()
        composeRule.onNodeWithContentDescription("Move Dune, Brian Herbert up").assertIsEnabled()
        composeRule.onNodeWithContentDescription("Move Dune, Unknown author down").assertIsNotEnabled()

        composeRule.onNodeWithContentDescription("Move Dune, Frank Herbert, Copy 2 up").performClick()
        composeRule.onNodeWithContentDescription("Dune, Frank Herbert, Copy 2, First of four").assertIsDisplayed()

        // Reducing shelf to one book disables both move buttons.
        composeRule.runOnIdle { books = listOf(dune1) }
        composeRule.onNodeWithContentDescription("Move Dune up").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Move Dune down").assertIsNotEnabled()
    }

    @Test
    fun deleteShelfDialogExplainsBooksStayIntactAndDeletesOnlyOnConfirm() {
        val shelf = ShelfEntity("shelf-del", "Favorites", position = 0, createdAtMillis = 100L)
        val book1 = finishedItem("e".repeat(64), "Book One", "Author A", importedAt = 10L)
        val book2 = finishedItem("f".repeat(64), "Book Two", "Author B", importedAt = 20L)
        var deletedShelfId: String? = null

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                LibraryScreen(
                    state = LibraryUiState.Ready(
                        allBooks = listOf(book1, book2),
                        currentlyReading = emptyList(),
                        shelves = listOf(NamedShelf(shelf, listOf(book1, book2))),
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
                    onDeleteShelf = { deletedShelfId = it },
                    onMoveShelf = { _, _ -> },
                    onSetBookShelves = { _, _ -> },
                    onMoveBookOnShelf = { _, _, _ -> },
                )
            }
        }

        composeRule.booksTab("Library").performClick()
        composeRule.onNodeWithText("Favorites").performClick()
        composeRule.onNodeWithText("Delete shelf").performClick()
        composeRule.onNodeWithText(
            "Its 2 books stay in your library, with their notes and reading history.",
        ).assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        assertNull(deletedShelfId)

        composeRule.onNodeWithText("Delete shelf").performClick()
        composeRule.onNode(hasText("Delete shelf") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(shelf.id, deletedShelfId)
    }

    @Test
    fun newShelfDialogIgnoresSecondQuickTapOnSave() {
        val created = ArrayList<String>()
        val field = TextFieldState("Travel")
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                TextPromptDialog(
                    title = "New shelf",
                    label = "Shelf name",
                    onDismiss = {},
                    onSave = { created += it },
                    state = field,
                )
            }
        }
        // A letter typed just before Save must reach onSave without waiting for recomposition.
        composeRule.runOnIdle { field.edit { append("s") } }
        composeRule.onNodeWithText("Save").performClick()
        composeRule.onNodeWithText("Save").performClick()
        assertEquals(listOf("Travels"), created)
    }

    private fun finishedItem(id: String, title: String, author: String?, importedAt: Long) = LibraryBookItem(
        book = BookEntity(id = id, title = title, author = author, wordCount = 100, importedAtMillis = importedAt),
        finishedRunCount = 1,
        hasActiveRun = false,
        firstFinishedAtMillis = 1_000L,
    )
}
