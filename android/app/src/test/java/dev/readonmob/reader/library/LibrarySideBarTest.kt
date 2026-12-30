package dev.readonmob.reader.library

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.Bar
import dev.readonmob.reader.SideBarWindow
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.data.ShelfPlacement
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

private const val WIDTH = 832f
private const val HEIGHT = 384f

/** A phone on its side with three buttons has their bar at one edge. No page of the books stands under it. */
@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class LibrarySideBarTest {
    @get:Rule
    val ui = createComposeRule()

    private var bar by mutableStateOf(Bar.NONE)
    private var size by mutableStateOf(DpSize(WIDTH.dp, HEIGHT.dp))
    private var density = 1f

    private val favorites = ShelfEntity("favorites", "Favorites", position = 0, createdAtMillis = 1L)
    private val carried = book("New")

    private fun book(title: String) =
        LibraryBookItem(BookEntity(title, title, null, 80_000, 1L), finishedRunCount = 1, hasActiveRun = false, firstFinishedAtMillis = 1L)

    private fun shelves(vararg names: String): LibraryUiState.Ready {
        val rows = names.mapIndexed { i, name -> NamedShelf(ShelfEntity(name, name, i, 1L), List(3) { book("$name ${it + 1}") }) }
        return LibraryUiState.Ready(rows.flatMap { it.books } + carried, emptyList(), rows, emptyList())
    }

    @Test
    fun theBookPageStandsBesideTheBar() {
        val state = BookDetailsState(book("Quiet Harbor"), listOf(favorites), setOf(favorites.id), completionFeedback = null)
        show {
            BookDetailsScreen(
                state = state, coverFile = File("/nonexistent"), onBack = {}, onOpenBook = {}, onMarkFinished = {}, onReread = {},
                onCreateShelf = {}, onSetBookShelves = {}, onDismissCompletionFeedback = {},
            )
        }
        startsBesideTheBar("Back") { ui.onNodeWithContentDescription("Back") }
        startsBesideTheBar("The title") { ui.onNodeWithText("Quiet Harbor") }
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Shelf"))
        startsBesideTheBar("Shelf") { ui.onNodeWithText("Shelf", useUnmergedTree = true) }
        endsBesideTheBar("The shelf's name") { ui.onNodeWithText("Favorites", useUnmergedTree = true) }
    }

    @Test
    fun allShelvesStandBesideTheBar() {
        val ready = shelves("Trains", "Rain")
        show { AllShelves(ready, AllShelvesActions({ File("/nonexistent") }, {}, { _, _ -> }, {}, {}, {}, {})) }
        startsBesideTheBar("The title") { ui.onNodeWithText("All shelves") }
        endsBesideTheBar("The dots") { ui.onNodeWithContentDescription("Actions for Trains") }
    }

    @Test
    fun theShelvesForAFinishedBookStandBesideTheBarAndTakeTheCarriedBook() {
        val library = shelves("Trains", "Rain")
        val placed = ArrayList<PlaceTarget>()
        show { PlaceBookScreen(library, carried.book.id, emptyList(), Placing(), PlacingActions({ File("/nonexistent") }, { placed += it }, {}, {}, {})) }
        startsBesideTheBar("The title") { ui.onNodeWithText("Finished today") }
        endsBesideTheBar("Later") { ui.onNodeWithText("Later") }
        endsBesideTheBar("The End place") { ui.onNodeWithContentDescription("End of Trains") }
        endsBesideTheBar("The carried book") { ui.onNodeWithContentDescription("New") }

        for (side in Bar.entries) {
            bar = side
            placed.clear()
            ui.waitForIdle()
            // A little to the right of the gap, where a finger counted from the wrong edge would reach the next one.
            val to = ui.onNodeWithContentDescription("Before Trains 2, on Trains").fetchSemanticsNode().boundsInRoot.center + Offset(30 * density, 0f)
            val from = ui.onNodeWithContentDescription("New").fetchSemanticsNode()
            ui.onNodeWithContentDescription("New").performTouchInput {
                down(center)
                val way = to - (from.positionInRoot + center)
                repeat(10) { moveBy(way / 10f, 20) }
                up()
            }
            ui.waitForIdle()
            assertEquals("The bar $side", listOf(PlaceTarget("Trains", "Trains 2")), placed)
        }
    }

    @Test
    fun theLandedBooksWordsStandBesideTheBar() {
        val library = shelves("Trains")
        val trains = library.shelves[0]
        val landed = library.copy(shelves = listOf(trains.copy(books = trains.books + carried)))
        val placing = Placing(ShelfPlacement("Trains", "New", null, null))
        show { PlaceBookScreen(landed, carried.book.id, emptyList(), placing, PlacingActions({ File("/nonexistent") }, {}, {}, {}, {})) }
        startsBesideTheBar("The place") { ui.onNodeWithText("At the end of\nTrains", useUnmergedTree = true) }
        startsBesideTheBar("Undo") { ui.onNodeWithText("Undo") }
    }

    @Test
    fun arrangingBooksStandsBesideTheBarAndLeavesItsRoomOnce() {
        val shelf = shelves("Rain").shelves[0]
        show { ArrangeShelfOverlay(shelf, { File("/nonexistent") }, { _, _ -> }, {}, window = { it() }) }
        startsBesideTheBar("Back") { ui.onNode(hasContentDescription("Back")) }
        ui.onNodeWithText("Done").assertDoesNotExist()

        val down = { ui.onAllNodes(hasContentDescription("down", substring = true))[0] }
        bar = Bar.NONE
        val end = right(down())
        bar = Bar.RIGHT
        assertEquals("The arrows move by the bar and no further", end - 48f, right(down()), 1f)
    }

    /** E39. A fixed button left the list of shelves a strip of a few dp. */
    @Test
    fun aLowWindowGivesTheShelvesItsWholeHeightAndSaveEndsTheList() {
        show(status = 36) { ManageShelves() }
        val list = { ui.onNode(hasScrollToNodeAction()) }
        val row = { ui.onNodeWithText("Favorites") }
        val save = { ui.onNodeWithText("Save shelves") }
        startsBesideTheBar("Cancel") { ui.onNode(hasContentDescription("Cancel")) }
        startsBesideTheBar("The title") { ui.onNodeWithText("Manage shelves") }

        for (side in Bar.entries) {
            bar = side
            list().performScrollToNode(hasText("Manage shelves"))
            val start = left(ui.onNodeWithText("Manage shelves"))
            assertEquals("The list reaches the bottom", HEIGHT, bottom(list()), 1f)
            list().performScrollToNode(hasText("Favorites"))
            assertTrue("The row is not whole", bottom(row()) <= HEIGHT + 1f && bottom(row()) - top(row()) >= 63f)
            list().performScrollToNode(hasText("Save shelves"))
            assertEquals("Save starts with the page, $side", start, left(save()), 1f)
            assertEquals("Save starts with the rows, $side", left(row()), left(save()), 1f)
            assertEquals("Save ends with the rows, $side", right(row()), right(save()), 1f)
        }
    }

    @Test
    fun uprightSaveShelvesStaysAtTheBottom() {
        size = DpSize(390.dp, 844.dp)
        show { ManageShelves() }
        val save = ui.onNodeWithText("Save shelves")
        assertEquals(310f, left(save), 1f)
        assertEquals(370f, right(save), 1f)
        assertEquals(828f, bottom(save), 1f)
        save.performClick()
    }

    @Composable
    private fun ManageShelves() = ManageShelvesOverlay(
        book = carried.book, coverFile = null, shelves = listOf(favorites), selectedIds = emptySet(),
        onCreateShelf = {}, onDismiss = {}, window = { it() }, onSave = {},
    )

    private fun startsBesideTheBar(what: String, node: () -> SemanticsNodeInteraction) {
        bar = Bar.NONE
        val before = left(node())
        bar = Bar.LEFT
        assertTrue("$what starts at ${left(node())}", left(node()) >= 47.5f)
        bar = Bar.NONE
        assertEquals("$what without a bar", before, left(node()), 1f)
    }

    private fun endsBesideTheBar(what: String, node: () -> SemanticsNodeInteraction) {
        bar = Bar.NONE
        val before = right(node())
        bar = Bar.RIGHT
        assertTrue("$what ends at ${right(node())}", right(node()) <= WIDTH - 47.5f)
        bar = Bar.NONE
        assertEquals("$what without a bar", before, right(node()), 1f)
    }

    private fun place(node: SemanticsNodeInteraction): Offset {
        ui.waitForIdle()
        val window = ui.onNodeWithTag("window").fetchSemanticsNode().positionInRoot
        return (node.fetchSemanticsNode().positionInRoot - window) / density
    }

    private fun left(node: SemanticsNodeInteraction) = place(node).x

    private fun top(node: SemanticsNodeInteraction) = place(node).y

    private fun right(node: SemanticsNodeInteraction) = left(node) + node.fetchSemanticsNode().size.width / density

    private fun bottom(node: SemanticsNodeInteraction) = top(node) + node.fetchSemanticsNode().size.height / density

    /** The window's height is also what the pages read from the configuration. */
    private fun show(status: Int = 0, content: @Composable () -> Unit) = ui.setContent {
        SideBarWindow(bar, size, status = status.dp, onDensity = { density = it }) {
            val configuration = Configuration(LocalConfiguration.current).apply { screenHeightDp = size.height.value.toInt() }
            CompositionLocalProvider(LocalConfiguration provides configuration, content = content)
        }
    }
}
