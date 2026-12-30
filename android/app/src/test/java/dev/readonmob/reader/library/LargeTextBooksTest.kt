package dev.readonmob.reader.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.booksTab
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.epub.EpubImportState
import dev.readonmob.reader.readerColorScheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/** Books with large text. Sizes are in the dp of the forced screen. */
@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class LargeTextBooksTest {
    @get:Rule val ui = createComposeRule()

    private var density = 1f
    private val reading = List(4) { book("Reading $it", finished = false) }

    @Test
    fun atTwiceTheTextSizeTheChapterIsWholeBelowTheFirstBook() {
        // A tall second book leaves little room beside the first one, as in the drawing.
        show(390, 2f, emptyList(), mapOf("Reading 1" to 1.8f))
        val chapter = ui.onNodeWithText("The Window")
        assertWhole(chapter)
        val words = chapter.bounds()
        val first = cover("Reading 0")
        assertTrue("Below the first row: $words $first", words.top >= first.bottom + 7f)
        assertEquals("From the edge of the first book", first.left, words.left, 1f)
        val time = ui.onNodeWithText("48 min left").bounds()
        assertTrue("The time follows the chapter", time.top >= words.bottom - 1f)
        assertTrue("Above the second row", time.bottom <= cover("Reading 2").top)
    }

    @Test
    fun atTwiceTheTextSizeEveryShelfNameStandsWholeAboveItsBooks() = namesStandAbove(390)

    @Test
    fun onANarrowPhoneEveryShelfNameStandsWholeAboveItsBooks() = namesStandAbove(320)

    @Test
    fun theNameAboveTheBooksOpensThePanelOfTheShelf() {
        show(390, 2f, shelves("Changed my mind", "Favorites"))
        ui.booksTab("Library").performClick()
        val name = ui.onNodeWithText("Favorites")
        assertTrue("At least 48 high", name.bounds().height >= 47.5f)
        assertTrue("Above its books", name.bounds().bottom <= cover("Favorites book").top)
        name.performClick()
        // Arrange books is not there, because the shelf holds one book.
        ui.onNodeWithText("Delete shelf").assertExists()
        ui.onNodeWithText("Arrange books").assertDoesNotExist()
    }

    @Test
    fun atNormalTextSizeTheNamesAndTheChapterStayWhereTheyWere() = stayBeside(1f)

    @Test
    fun whenEveryWordFitsLargerTextMovesNothing() = stayBeside(1.3f)

    private fun namesStandAbove(width: Int) {
        val names = listOf("Changed my mind", "Favorites")
        show(width, 2f, shelves(*names.toTypedArray()))
        ui.booksTab("Library").performClick()
        for (name in names) {
            val node = ui.onNodeWithText(name)
            assertWhole(node)
            val words = node.bounds()
            val first = cover("$name book")
            assertTrue("$name stands above its books: $words $first", words.bottom <= first.top)
            assertEquals("$name starts where its books start", first.left, words.left, 1f)
        }
    }

    private fun stayBeside(scale: Float) {
        show(390, scale, shelves("Trains", "Favorites"))
        val first = cover("Reading 0")
        val chapter = ui.onNodeWithText("The Window").bounds()
        assertTrue("Beside the first book", chapter.left >= first.right)
        assertTrue("Above the second book", ui.onNodeWithText("48 min left").bounds().bottom <= cover("Reading 1").top)
        ui.booksTab("Library").performClick()
        for (name in listOf("Trains", "Favorites")) {
            assertTrue("$name runs up beside its books", ui.onNodeWithText(name).bounds().right <= cover("$name book").left)
        }
    }

    private fun assertWhole(node: SemanticsNodeInteraction) {
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val text = results.single()
        val cut = text.multiParagraph.didExceedMaxLines || (0 until text.lineCount).any { text.isLineEllipsized(it) }
        assertFalse("Cut: ${text.layoutInput.text}", cut)
    }

    private fun SemanticsNodeInteraction.bounds(): Rect {
        val node = fetchSemanticsNode()
        val pixels = node.size.toSize().toRect().translate(node.positionInRoot)
        return Rect(pixels.left / density, pixels.top / density, pixels.right / density, pixels.bottom / density)
    }

    private fun cover(title: String) = ui.onNodeWithContentDescription(title).bounds()

    private fun book(title: String, finished: Boolean) = LibraryBookItem(
        BookEntity(title, title, null, wordCount = 80_000, importedAtMillis = 1L), finishedRunCount = if (finished) 1 else 0,
        hasActiveRun = !finished, firstFinishedAtMillis = if (finished) 1L else null,
    )

    private fun shelves(vararg names: String) = names.mapIndexed { i, name ->
        NamedShelf(ShelfEntity("s$i", name, i, 1L), listOf(book("$name book", finished = true)))
    }

    private fun show(width: Int, scale: Float, shelves: List<NamedShelf>, ratios: Map<String, Float> = emptyMap()) {
        val state = LibraryUiState.Ready(reading + shelves.flatMap { it.books }, reading, shelves, emptyList(), coverRatios = ratios)
        val window = DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, 844.dp)) then DeviceConfigurationOverride.FontScale(scale)
        ui.setContent {
            DeviceConfigurationOverride(window) {
                density = LocalDensity.current.density
                Screen(state)
            }
        }
    }

    @Composable
    private fun Screen(state: LibraryUiState) {
        MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
            LibraryScreen(
                state, EpubImportState.Idle, { File("/nonexistent") },
                onImport = {}, onCancelImport = {}, onDismissImport = {}, onOpenBook = {}, onOpenDetails = {}, onRereadBook = {},
                onCreateShelf = {}, onRenameShelf = { _, _ -> }, onDeleteShelf = {}, onMoveShelf = { _, _ -> },
                onSetBookShelves = { _, _ -> }, onMoveBookOnShelf = { _, _, _ -> },
                chapterPlace = ChapterPlace("The Window", 1, 48),
            )
        }
    }
}
