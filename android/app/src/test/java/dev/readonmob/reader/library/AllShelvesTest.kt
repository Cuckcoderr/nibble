package dev.readonmob.reader.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.ShelfPlacement
import dev.readonmob.reader.readerColorScheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
internal class AllShelvesTest : AllShelvesFixture() {
    private fun reach(text: String) = ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))

    @Test
    fun aTapOpensAShelfAndItsDotsOpenItsActions() {
        show()
        ui.onNodeWithText("1 book", substring = true, useUnmergedTree = true).assertIsDisplayed()
        row("Rain").performClick()
        ui.onNodeWithContentDescription("Actions for Rain").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        reach("+ New shelf")
        ui.onNodeWithText("+ New shelf").performClick()
        reach("Show as a list")
        ui.onNodeWithText("Show as a list").performClick()
        assertEquals(listOf("open Rain", "actions Rain", "new", "list"), asked)
    }

    @Test
    fun talkBackCanMoveAShelfWithoutDragging() {
        show()
        val node = row("Trains").fetchSemanticsNode()
        assertEquals("First of four", node.config.getOrNull(SemanticsProperties.StateDescription))
        val actions = node.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals(listOf("Move Trains shelf down", "Delete Trains"), actions.map { it.label })
        ui.runOnIdle { actions.first().action() }
        assertEquals(listOf("Trains" to "Old"), moves)
    }

    @Test
    fun theOpenShelfHasItsActions() {
        lateinit var open: ShelfDialogState
        val steps = ArrayList<Pair<String, Int>>()
        page { open = rememberShelfDialogs().also { ShelfPanel(it, ready, { File("/nonexistent") }) { id, by -> steps += id to by } } }
        ui.onNodeWithText("Old").assertDoesNotExist()

        ui.runOnIdle { open.panel = "Old" }
        ui.onNodeWithText("2 books").assertIsDisplayed()
        for (action in listOf("Move Old shelf up", "Move Old shelf down")) {
            ui.onNodeWithContentDescription(action).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        }
        assertEquals("The panel stays for the next step", listOf("Old" to -1, "Old" to 1), steps)
        ui.onNodeWithContentDescription("Rename shelf").performClick()
        ui.runOnIdle { assertEquals("Old", open.renaming) }
        ui.onNodeWithText("Arrange books").performClick()
        ui.runOnIdle { assertEquals("Old" to null, open.arranging to open.panel) }

        // The first shelf is empty here, so there is nothing to arrange and no way up.
        ui.runOnIdle { open.panel = "Trains" }
        ui.onNodeWithText("Arrange books").assertDoesNotExist()
        ui.onNodeWithContentDescription("Move Trains shelf up").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Move Trains shelf down").assertIsEnabled()
        ui.onNodeWithText("Delete shelf").performClick()
        ui.runOnIdle { assertEquals("Trains" to "Trains", open.deleting to open.panel) }

        // A shelf that is gone takes its panel with it.
        ui.runOnIdle { open.panel = "Rain" }
        ui.onNodeWithText("1 book").assertIsDisplayed()
        ready = shelves("Trains")
        ui.waitForIdle()
        ui.onNodeWithText("Delete shelf").assertDoesNotExist()
        ui.runOnIdle { assertEquals(null, open.panel) }
    }

    @Test
    fun aBookMovesToAGapOnItsOwnShelfOnly() {
        val placed = ArrayList<PlaceTarget>()
        val old = ready.shelves[3]
        var state by mutableStateOf(ready.copy(shelves = listOf(old)))
        var placing by mutableStateOf(Placing())
        ui.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                PlaceBookScreen(state, "New 3", emptyList(), placing, PlacingActions({ File("/nonexistent") }, { placed += it }, {}, {}, {}), moving = true)
            }
        }
        ui.onNodeWithText("Move this book").assertIsDisplayed()
        ui.onNodeWithText("Cancel").assertIsDisplayed()
        ui.onNodeWithText("+ New shelf").assertDoesNotExist()
        ui.onNodeWithContentDescription("Before New 1, on New").performClick()
        assertEquals(listOf(PlaceTarget("New", "New 1")), placed)
        placing = Placing(ShelfPlacement("New", "New 3", "New 1", 2))
        state = state.copy(shelves = listOf(old.copy(books = listOf(old.books[2], old.books[0], old.books[1]))))
        ui.onNodeWithText("At the start of\nNew").assertIsDisplayed()
    }
}
