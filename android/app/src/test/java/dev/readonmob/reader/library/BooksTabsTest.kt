package dev.readonmob.reader.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.LocalLeftHanded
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

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class BooksTabsTest {
    @get:Rule val ui = createComposeRule()

    private val reading = List(30) { book(it, "Reading $it", finished = false) }
    private val finished = List(30) { book(100 + it, "Finished $it", finished = true) }
    private val shelves = List(10) { s ->
        NamedShelf(ShelfEntity("s$s", "Shelf $s", s, s.toLong()), finished.filterIndexed { i, _ -> i % 10 == s })
    }
    private val state = LibraryUiState.Ready(reading + finished, reading, shelves, emptyList())
    private var top = 0f
    private val place = ChapterPlace("The Bell Buoy", 3, minutesLeft = 72)

    @Test
    fun eachTabKeepsItsOwnPlaceAndSurvivesRotation() {
        val restoration = StateRestorationTester(ui)
        restoration.setContent { Screen() }
        ui.booksTab("Reading").assertIsSelected()
        scrollTo("Reading 25")
        ui.booksTab("Library").performClick()
        scrollTo("Finished 9")
        ui.booksTab("Reading").performClick()
        ui.onNode(cover("Reading 25")).assertIsDisplayed()
        ui.booksTab("Library").performClick()
        ui.onNode(cover("Finished 9")).assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        ui.booksTab("Library").assertIsSelected()
        ui.onNode(cover("Finished 9")).assertIsDisplayed()
        ui.booksTab("Reading").performClick()
        ui.onNode(cover("Reading 25")).assertIsDisplayed()
    }

    @Test
    fun currentBookIsFirstLargestAndShowsItsChapterAndTimeLeft() {
        ui.setContent { Screen() }
        val first = ui.onNode(cover("Reading 0")).getUnclippedBoundsInRoot()
        val second = ui.onNode(cover("Reading 1")).getUnclippedBoundsInRoot()
        assertTrue(first.bottom - first.top > second.bottom - second.top)
        assertEquals("On one line", first.bottom.value, second.bottom.value, 1f)
        val chapter = ui.onNodeWithText("The Bell Buoy").assertIsDisplayed().getUnclippedBoundsInRoot()
        val time = ui.onNodeWithText("1 h 12 min left").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("Beside the current book", chapter.left >= first.right)
        assertTrue("Above the second book", time.bottom <= second.top)
        assertEquals("The time is one full line of 21 below the chapter", 21f, (time.top - chapter.top).value, 0.6f)
    }

    @Test
    fun narrowPhonesAndLargeTextKeepTextOffTheBooksAndControlsLargeEnough() {
        var scale by mutableStateOf(1f)
        ui.setContent { Screen(360, scale) }
        for (size in listOf(1f, 1.3f, 2f)) {
            scale = size
            ui.waitForIdle()
            for (control in listOf(ui.booksTab("Reading"), ui.booksTab("Library"), ui.onNodeWithContentDescription("Add a book"))) {
                control.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            }
            val words = mutableListOf<TextLayoutResult>()
            ui.onNodeWithText("1 h 12 min left").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(words) }
            assertFalse("The time left is cut at $size", words.single().multiParagraph.didExceedMaxLines)
            val time = ui.onNodeWithText("1 h 12 min left").assertIsDisplayed().getUnclippedBoundsInRoot()
            val second = ui.onNode(cover("Reading 1")).getUnclippedBoundsInRoot()
            assertTrue("Text at $size covers a book: $time $second", time.bottom <= second.top + 1.dp || time.left >= second.right || time.top >= second.bottom)
        }
    }

    @Test
    fun booksHeaderKeepsBothTabsOnOneRowAt360DpAnd2xText() {
        ui.setContent {
            val d = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(d, 2f)) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    Box(Modifier.width(360.dp)) {
                        BooksHeader(BooksTab.READING, {}, onAdd = {}, addEnabled = true, background = Color.White)
                    }
                }
            }
        }
        val library = ui.booksTab("Library").assertIsDisplayed().getUnclippedBoundsInRoot()
        val reading = ui.booksTab("Reading").assertIsDisplayed().getUnclippedBoundsInRoot()
        val add = ui.onNodeWithContentDescription("Add a book").assertIsDisplayed().getBoundsInRoot()
        assertEquals(reading.top.value, library.top.value, 1f)
        assertTrue("Reading and Library overlap", reading.right <= library.left + 1.dp)
        assertTrue("Library ($library) clipped behind Add ($add)", library.right <= add.left + 1.dp)
    }

    @Test
    fun leftHandKeepsAddOnTheLeftAndBothTabsOnTheRight() {
        ui.setContent {
            CompositionLocalProvider(LocalLeftHanded provides true) {
                MaterialTheme(colorScheme = readerColorScheme(dark = true)) {
                    Box(Modifier.width(390.dp)) {
                        BooksHeader(BooksTab.LIBRARY, {}, onAdd = {}, addEnabled = true, background = Color.Black)
                    }
                }
            }
        }
        val add = ui.onNodeWithContentDescription("Add a book").getBoundsInRoot()
        val reading = ui.booksTab("Reading").getBoundsInRoot()
        val library = ui.booksTab("Library").getBoundsInRoot()
        assertTrue(add.right < reading.left)
        assertTrue(reading.right <= library.left)
        assertEquals(368f, library.right.value, 1f)
    }

    @Test
    fun upwardShelfNameDoesNotClipVerticallyAt2xText() {
        ui.setContent {
            val d = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(d, 2f)) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    Box(Modifier.width(54.dp).height(200.dp)) {
                        UpwardName("For rainy days", hiddenBelow = { 0 })
                    }
                }
            }
        }
        val node = ui.onNodeWithText("For rainy days")
        val results = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        val layout = results.single()
        assertFalse("UpwardName overflowed height: size=${layout.size}, lineBottom=${layout.getLineBottom(0)}", layout.didOverflowHeight)
        assertTrue("UpwardName clipped line bottom (${layout.getLineBottom(0)}px > ${layout.size.height}px)", layout.getLineBottom(0) <= layout.size.height + 1f)
    }

    @Test
    fun theNameOfAHalfHiddenShelfKeepsItsDistanceFromTheEdge() {
        var hidden by mutableStateOf(0.dp)
        ui.setContent {
            val density = LocalDensity.current
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                Box(Modifier.size(44.dp, 170.dp)) { UpwardName("Favorites", hiddenBelow = { with(density) { hidden.roundToPx() } }) }
            }
        }
        // The name's lower end, with 0, 3 and 40 dp of the shelf below the end of the list. The approved Library leaves 6 dp.
        for ((below, end) in listOf(0f to 0f, 3f to 6f, 40f to 46f)) {
            hidden = below.dp
            ui.waitForIdle()
            val shelf = ui.onNodeWithText("Favorites").getBoundsInRoot()
            if (below == 0f) top = shelf.top.value
            assertEquals("With $below hidden", end, top - shelf.top.value, 0.6f)
        }
    }

    @Test
    fun plainListShowsEmptyMessageWhenLibraryHasNoShelvesOrFinishedBooks() {
        val readingOnly = LibraryUiState.Ready(listOf(reading.first()), listOf(reading.first()), emptyList(), emptyList())
        ui.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                LibraryScreen(
                    readingOnly, EpubImportState.Idle, { File("/nonexistent") },
                    onImport = {}, onCancelImport = {}, onDismissImport = {}, onOpenBook = {}, onOpenDetails = {}, onRereadBook = {},
                    onCreateShelf = {}, onRenameShelf = { _, _ -> }, onDeleteShelf = {}, onMoveShelf = { _, _ -> },
                    onSetBookShelves = { _, _ -> }, onMoveBookOnShelf = { _, _, _ -> },
                    gridView = false,
                    onGridViewChange = {},
                )
            }
        }
        ui.booksTab("Library").performClick()
        val sentence = ui.onNodeWithText("Finished books stand here on shelves you name.").assertIsDisplayed().getUnclippedBoundsInRoot()
        // The tabs and the plus sign stand under the books, where the thumb is.
        val bottom = ui.onRoot().getUnclippedBoundsInRoot().bottom
        for (part in listOf(ui.booksTab("Reading"), ui.booksTab("Library"), ui.onNodeWithContentDescription("Add a book"))) {
            val at = part.assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$at is not at the bottom $bottom", at.bottom > bottom - 12.dp && at.top > sentence.bottom)
        }
    }

    @Test
    fun theButtonsOfAnEmptyLibraryStayInPlaceWhenTheViewChanges() {
        var grid by mutableStateOf(true)
        var shown by mutableStateOf(LibraryUiState.Ready(listOf(reading.first()), listOf(reading.first()), emptyList(), emptyList()))
        ui.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                LibraryScreen(
                    shown, EpubImportState.Idle, { File("/nonexistent") },
                    onImport = {}, onCancelImport = {}, onDismissImport = {}, onOpenBook = {}, onOpenDetails = {}, onRereadBook = {},
                    onCreateShelf = {}, onRenameShelf = { _, _ -> }, onDeleteShelf = {}, onMoveShelf = { _, _ -> },
                    onSetBookShelves = { _, _ -> }, onMoveBookOnShelf = { _, _, _ -> },
                    gridView = grid,
                    onGridViewChange = { grid = it },
                )
            }
        }
        ui.booksTab("Library").performClick()
        fun bounds(text: String) = ui.onNodeWithText(text).getUnclippedBoundsInRoot()
        val sentence = "Finished books stand here on shelves you name."
        val before = listOf(bounds(sentence), bounds("New shelf"))
        val view = bounds("Show as a list")

        ui.onNodeWithText("Show as a list").performClick()

        val after = listOf(bounds(sentence), bounds("New shelf"))
        for ((was, now) in before.zip(after)) {
            assertEquals(was.left.value, now.left.value, 0.5f)
            assertEquals(was.top.value, now.top.value, 0.5f)
            assertEquals(was.right.value, now.right.value, 0.5f)
            assertEquals(was.bottom.value, now.bottom.value, 0.5f)
        }
        assertEquals(view.left.value, bounds("Show covers").left.value, 0.5f)
        assertEquals(view.top.value, bounds("Show covers").top.value, 0.5f)

        // With a book in it, the list keeps its buttons at the top.
        shown = LibraryUiState.Ready(listOf(finished.first()), emptyList(), emptyList(), listOf(finished.first()))
        assertTrue(bounds("Show covers").bottom <= bounds("Finished 0").top)
    }

    private fun scrollTo(title: String) = ui.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(cover(title))

    private fun cover(title: String) = hasContentDescription("$title, Author")

    @Composable
    private fun Screen(width: Int = 390, scale: Float = 1f) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                Box(Modifier.size(width.dp, 780.dp)) {
                    LibraryScreen(
                        state, EpubImportState.Idle, { File("/nonexistent") },
                        onImport = {}, onCancelImport = {}, onDismissImport = {}, onOpenBook = {}, onOpenDetails = {}, onRereadBook = {},
                        onCreateShelf = {}, onRenameShelf = { _, _ -> }, onDeleteShelf = {}, onMoveShelf = { _, _ -> },
                        onSetBookShelves = { _, _ -> }, onMoveBookOnShelf = { _, _, _ -> },
                        chapterPlace = place,
                    )
                }
            }
        }
    }

    private fun book(n: Int, title: String, finished: Boolean) = LibraryBookItem(
        BookEntity(n.toString().padStart(64, '0'), title, "Author", wordCount = 40_000 + n * 1_000, importedAtMillis = n.toLong()),
        finishedRunCount = if (finished) 1 else 0,
        hasActiveRun = !finished,
        firstFinishedAtMillis = if (finished) 1L else null,
        activeResumeWord = if (finished) null else 10,
    )
}
