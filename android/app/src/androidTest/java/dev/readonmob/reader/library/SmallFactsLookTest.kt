package dev.readonmob.reader.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.epub.EpubImportState
import dev.readonmob.reader.readerColorScheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The approved pictures draw small facts in Books paler than the other quiet words. */
@RunWith(AndroidJUnit4::class)
class SmallFactsLookTest {
    @get:Rule val ui = createComposeRule()

    private val book = LibraryBookItem(BookEntity("a", "Quiet Harbor", "M. Hale", 80_000, 1L), finishedRunCount = 0, hasActiveRun = false, firstFinishedAtMillis = null)

    /** Large text has strokes thick enough to show the plain color. */
    private fun show(content: @Composable () -> Unit) = ui.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
            MaterialTheme(colorScheme = readerColorScheme(dark = false), content = content)
        }
    }

    private fun assertColor(words: String, expected: Color) {
        val picture = ui.onNodeWithText(words, useUnmergedTree = true).captureToImage().toPixelMap()
        var darkest = Color.White
        for (x in 0 until picture.width) for (y in 0 until picture.height) {
            if (picture[x, y].run { red + green + blue } < darkest.run { red + green + blue }) darkest = picture[x, y]
        }
        assertEquals(words, expected, darkest)
    }

    @Test
    fun theBookPageHasPaleFacts() {
        show { BookPageRow("Shelf", "For rainy days", onClick = null) }
        assertColor("Shelf", ReaderTokens.Light.ink)
        assertColor("For rainy days", ReaderTokens.Light.neighbor)
    }

    @Test
    fun theAuthorOnTheBookPageIsPale() {
        show {
            BookDetailsScreen(
                state = BookDetailsState(book, emptyList(), emptySet(), null, BookRecords()), coverFile = File("/nonexistent"), onBack = {},
                onOpenBook = {}, onMarkFinished = {}, onReread = {}, onCreateShelf = {}, onSetBookShelves = {}, onDismissCompletionFeedback = {},
                onOpenWord = {}, place = null, savedPlace = { null },
            )
        }
        assertColor("M. Hale", ReaderTokens.Light.neighbor)
    }

    @Test
    fun theCountsOnAllShelvesArePale() {
        val shelves = listOf("Trains", "Rain").mapIndexed { i, name -> NamedShelf(ShelfEntity(name, name, i, 1L), List(i + 1) { n -> book.copy(book = book.book.copy(id = "$name $n")) }) }
        val ready = LibraryUiState.Ready(shelves.flatMap { it.books }, emptyList(), shelves, emptyList())
        lateinit var open: ShelfDialogState
        show {
            open = rememberShelfDialogs()
            AllShelves(ready, AllShelvesActions({ File("/nonexistent") }, {}, { _, _ -> }, {}, {}, {}, {}))
            ShelfPanel(open, ready.copy(shelves = ready.shelves + NamedShelf(ShelfEntity("Old", "Old", 2, 1L), emptyList())), { File("/nonexistent") }) { _, _ -> }
        }
        assertColor("1 book", ReaderTokens.Light.neighbor)
        // The open shelf stands on a panel, where the paler grey is too hard to read.
        ui.runOnIdle { open.panel = "Old" }
        assertColor("0 books", ReaderTokens.Light.panelFact)
    }

    @Test
    fun thePanelForAddingABookHasPaleFacts() {
        show { AddBookPanel(EpubImportState.Indexing(completed = 11, total = 34, bookTitle = "Wuthering Heights"), {}, {}, {}, {}) }
        assertColor("Adding chapter 12 of 34", ReaderTokens.Light.panelFact)
        assertColor("Keep reading while it finishes.", ReaderTokens.Light.panelFact)
    }
}
