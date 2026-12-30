package dev.readonmob.reader.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.data.ShelfPlacement
import dev.readonmob.reader.readerColorScheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class PlaceBookScreenTest {
    @get:Rule val ui = createComposeRule()

    private val carried = book("New")
    private var library by mutableStateOf(library("Trains" to 3, "Rain" to 8))
    private var placing by mutableStateOf(Placing())
    private val placed = ArrayList<PlaceTarget>()
    private val created = ArrayList<String>()
    private var undone = 0
    private var left = 0

    private fun book(title: String) =
        LibraryBookItem(BookEntity(title, title, null, 80_000, 1L), finishedRunCount = 1, hasActiveRun = false, firstFinishedAtMillis = 1L)

    private fun library(vararg shelves: Pair<String, Int>): LibraryUiState.Ready {
        val rows = shelves.mapIndexed { i, (name, count) -> NamedShelf(ShelfEntity(name, name, i, 1L), List(count) { book("$name ${it + 1}") }) }
        return LibraryUiState.Ready(rows.flatMap { it.books } + carried, emptyList(), rows, emptyList())
    }

    private fun show(leftHanded: Boolean = false) = ui.setContent {
        MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
            CompositionLocalProvider(LocalLeftHanded provides leftHanded) {
                val actions = PlacingActions({ File("/nonexistent") }, { placed += it }, { undone++ }, { created += it }, { left++ })
                PlaceBookScreen(library, carried.book.id, emptyList(), placing, actions)
            }
        }
    }

    @Test
    fun everyGapAndEndTakesATap() {
        show()
        for (gap in listOf("Before Trains 1, on Trains", "Before Trains 2, on Trains", "End of Trains", "End of Rain")) {
            ui.onNodeWithContentDescription(gap).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        }
        val far = "Before Rain 8, on Rain"
        ui.onAllNodes(hasScrollToNodeAction()).let { lists ->
            val row = List(lists.fetchSemanticsNodes().size) { lists[it] }.first { runCatching { it.performScrollToNode(hasContentDescription(far)) }.isSuccess }
            row.assertIsDisplayed()
        }
        ui.onNodeWithContentDescription(far).performClick()
        assertEquals(
            listOf(PlaceTarget("Trains", "Trains 1"), PlaceTarget("Trains", "Trains 2"), PlaceTarget("Trains", null), PlaceTarget("Rain", null), PlaceTarget("Rain", "Rain 8")),
            placed,
        )
    }

    @Test
    fun theLandedBookHasItsPlaceInWordsWithUndoAndDone() {
        show()
        val trains = library.shelves[0]
        placing = Placing(ShelfPlacement("Trains", "New", null, null))
        // The library has not caught up yet, so the gaps stay.
        ui.onNodeWithText("Later").assertIsDisplayed()
        library = library.copy(shelves = listOf(trains.copy(books = trains.books + carried)) + library.shelves.drop(1))
        ui.onNodeWithText("At the end of\nTrains").assertIsDisplayed()
        ui.onNodeWithContentDescription("New. At the end of Trains. Fourth of four.").assertIsDisplayed()
        ui.onNodeWithContentDescription("New").assertIsDisplayed()
        ui.onNodeWithText("Later").assertDoesNotExist()
        ui.onNodeWithText("Undo").performClick()
        ui.onNodeWithText("Done").performClick()
        assertEquals(1 to 1, undone to left)

        library = library.copy(shelves = listOf(trains.copy(books = listOf(trains.books[0], carried) + trains.books.drop(1))) + library.shelves.drop(1))
        placing = Placing(ShelfPlacement("Trains", "New", "Trains 2", null))
        ui.onNodeWithText("After Trains 1\non Trains").assertIsDisplayed()
    }

    @Test
    fun withNoShelvesTheReaderCanMakeOneOrLeave() {
        library = library()
        show()
        ui.onNodeWithText("Make a shelf for it, or choose Later").assertIsDisplayed()
        ui.onNodeWithText("+ New shelf").performClick()
        ui.onNodeWithText("Shelf name").performTextInput("Trains")
        ui.onNodeWithText("Save").performClick()
        assertEquals(listOf("Trains"), created)
        library = library("Trains" to 0)
        ui.onNodeWithText("No finished books on this shelf yet.").assertIsDisplayed()
        ui.onNodeWithContentDescription("End of Trains").performClick()
        assertEquals(listOf(PlaceTarget("Trains", null)), placed)
        ui.onNodeWithText("Later").performClick()
        assertEquals(1, left)
    }

    @Test
    fun aGapThatIsGoneIsNamedAndTheLeftHandGetsAMirroredBook() {
        placing = Placing(missed = true)
        show(leftHanded = true)
        ui.onNodeWithText("That gap has changed. Choose another one.").assertIsDisplayed()
        val book = ui.onNodeWithContentDescription("New").fetchSemanticsNode().boundsInRoot
        val words = ui.onNodeWithText("That gap has changed. Choose another one.").fetchSemanticsNode().boundsInRoot
        assertTrue(book.right < words.left)
    }

    @Test
    fun landscapeWithLargeTextKeepsOneFullShelfRowAndActionsInReach() {
        var scale by mutableStateOf(1f)
        ui.setContent {
            val d = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(d, scale)) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    Box(Modifier.size(844.dp, 390.dp)) {
                        val actions = PlacingActions({ File("/nonexistent") }, { placed += it }, { undone++ }, { created += it }, { left++ })
                        PlaceBookScreen(library, carried.book.id, emptyList(), placing, actions)
                    }
                }
            }
        }
        for (s in listOf(1f, 2f)) {
            scale = s
            placed.clear()
            ui.waitForIdle()
            val end = ui.onNodeWithContentDescription("End of Trains").getBoundsInRoot()
            assertTrue("End clipped at landscape $s: $end", end.height >= 96.dp && end.bottom <= 390.dp)
            ui.onNodeWithContentDescription("End of Trains").performClick()
            assertEquals(listOf(PlaceTarget("Trains", null)), placed)
            ui.onNodeWithText("Later").assertIsDisplayed()
            ui.onNodeWithContentDescription("New").assertIsDisplayed()
        }
    }

    @Test
    fun carryingTheBookToAGapPlacesItThereAndLettingGoElsewhereDoesNot() {
        show()
        carryTo("Before Trains 2, on Trains")
        assertEquals(listOf(PlaceTarget("Trains", "Trains 2")), placed)
        carryTo("End of Trains")
        assertEquals(PlaceTarget("Trains", null), placed.last())
        ui.onNodeWithContentDescription("New").performTouchInput {
            down(center)
            moveBy(Offset(-60f, 0f))
            moveBy(Offset(-60f, 0f))
            up()
        }
        ui.waitForIdle()
        assertEquals(2, placed.size)
    }

    private fun carryTo(gap: String) {
        val to = ui.onNodeWithContentDescription(gap).fetchSemanticsNode().boundsInRoot.center
        val from = ui.onNodeWithContentDescription("New").fetchSemanticsNode()
        ui.onNodeWithContentDescription("New").performTouchInput {
            down(center)
            val way = to - (from.positionInRoot + center)
            repeat(10) { moveBy(way / 10f, 20) }
            up()
        }
        ui.waitForIdle()
    }

    @Test
    fun leftHandedLandedDoneDoesNotCoverUndo() {
        val trains = library.shelves[0]
        library = library.copy(shelves = listOf(trains.copy(books = trains.books + carried)) + library.shelves.drop(1))
        placing = Placing(ShelfPlacement("Trains", "New", null, null))
        var width by mutableStateOf(390.dp)
        var height by mutableStateOf(844.dp)
        ui.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                CompositionLocalProvider(LocalLeftHanded provides true) {
                    Box(Modifier.size(width, height)) {
                        val actions = PlacingActions({ File("/nonexistent") }, { placed += it }, { undone++ }, { created += it }, { left++ })
                        PlaceBookScreen(library, carried.book.id, emptyList(), placing, actions)
                    }
                }
            }
        }
        fun DpRect.overlaps(other: DpRect) = left < other.right && right > other.left && top < other.bottom && bottom > other.top
        for ((w, h) in listOf(390.dp to 844.dp, 844.dp to 390.dp)) {
            width = w
            height = h
            undone = 0
            left = 0
            ui.waitForIdle()
            val undo = ui.onNodeWithText("Undo").getBoundsInRoot()
            val done = ui.onNodeWithText("Done").getBoundsInRoot()
            assertFalse("Done ($done) overlaps Undo ($undo) at ${w}x$h", undo.overlaps(done))
            ui.onNodeWithText("Undo").performTouchInput { click(center) }
            assertEquals("Tap on Undo at ${w}x$h", 1 to 0, undone to left)
        }
    }
}
