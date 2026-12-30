package dev.readonmob.reader.notes

import dev.readonmob.reader.AndroidHostTest
import org.junit.experimental.categories.Category
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.epub.EpubImportState
import dev.readonmob.reader.library.LibraryScreen
import dev.readonmob.reader.library.LibraryUiState
import dev.readonmob.reader.readerColorScheme
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class SearchAndReturnNavigationTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun journalScreenFocusesExactEntryAndExplainsWhenEntryDisappeared() {
        val diary = JournalViewModel(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        var returned = false
        var focusedId by mutableStateOf<String?>("entry-2")
        val sec1 = JournalSectionEntity("s1", "First", position = 0, createdAtMillis = 10)
        val sec2 = JournalSectionEntity("s2", "Second", position = 1, createdAtMillis = 20)
        val entry1 = JournalEntryEntity("entry-1", "s1", null, null, null, null, "First note", 0, 10, 10)
        val entry2 = JournalEntryEntity("entry-2", "s2", null, null, null, null, "Target free writing", 0, 20, 20)

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = true)) {
                JournalScreen(
                    state = JournalUiState(
                        sections = listOf(
                            JournalSectionGroup(sec1, listOf(JournalEntryItem(entry1, null, isOrphanedLink = false))),
                            JournalSectionGroup(sec2, listOf(JournalEntryItem(entry2, null, isOrphanedLink = false))),
                        ),
                        isLoaded = true,
                    ),
                    contentPadding = PaddingValues(),
                    diary = diary,
                    onDeleteEntry = {},
                    onOpenSource = { _, _ -> },
                    focusedEntryId = focusedId,
                    returnBackLabel = "Search",
                    onReturnBack = { returned = true },
                )
            }
        }

        composeRule.waitUntil(5_000) { diary.coverLoaded }
        composeRule.onNodeWithText("Matched entry").assertIsDisplayed()
        composeRule.onNodeWithText("Target free writing").assertIsDisplayed()

        // If the target entry disappears, list stays intact and explains why.
        composeRule.runOnIdle { focusedId = "deleted-entry" }
        composeRule.onNodeWithText("That journal entry is no longer available. Your remaining entries are still here.")
            .assertIsDisplayed()
        composeRule.onNodeWithContentDescription("First").performClick()
        composeRule.onNodeWithText("First note").assertIsDisplayed()

        composeRule.onNodeWithText("Search").performClick()
        assertTrue(returned)
    }

    @Test
    fun libraryScreenHonorsPersistedListModeWithoutExpandingPrivatePreview() {
        var gridMode by mutableStateOf(false)
        val active = LibraryBookItem(
            book = BookEntity("f".repeat(64), "Quiet Harbor", "Author", wordCount = 100, importedAtMillis = 10),
            finishedRunCount = 0,
            hasActiveRun = true,
            firstFinishedAtMillis = null,
            activeResumeWord = 25,
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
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
                    onOpenBook = {},
                    onOpenDetails = {},
                    onRereadBook = {},
                    onCreateShelf = {},
                    onRenameShelf = { _, _ -> },
                    onDeleteShelf = {},
                    onMoveShelf = { _, _ -> },
                    onSetBookShelves = { _, _ -> },
                    onMoveBookOnShelf = { _, _, _ -> },
                    expandedBookId = null,
                    expandedSnippet = null,
                    gridView = gridMode,
                    onGridViewChange = { gridMode = it },
                )
            }
        }

        // Restores the list while private saved-place preview stays collapsed.
        composeRule.onNodeWithText("Show covers").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Show saved place for Quiet Harbor").assertIsDisplayed()
        composeRule.onNodeWithText("Resume").assertDoesNotExist()

        composeRule.onNodeWithText("Show covers").performClick()
        assertTrue(gridMode)
        composeRule.onNodeWithContentDescription("Quiet Harbor, Author").assertIsDisplayed()
    }
}
