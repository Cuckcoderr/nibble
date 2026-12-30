package dev.readonmob.reader.library

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class ShelfDragTest : AllShelvesFixture() {
    @Test
    fun aHeldShelfMovesAndIsSavedOnce() {
        show()
        drag("Trains", rows = 2.1f)
        assertEquals(listOf("Trains" to "New"), moves)
        // The app saves it, and the page shows the saved order.
        ready = shelves("Rain", "Old", "Trains", "New")
        drag("Old", rows = -1.2f)
        assertEquals("Old" to "Rain", moves.last())
        ready = shelves("Old", "Rain", "Trains", "New")
        drag("Rain", rows = 0.2f)
        assertEquals("A short pull changes nothing", 2, moves.size)
        assertEquals("A hold is not a tap", emptyList<String>(), asked)
    }

    private fun drag(name: String, rows: Float) {
        ui.waitForIdle()
        val at = row(name).fetchSemanticsNode().boundsInRoot
        val step = row("Rain").fetchSemanticsNode().boundsInRoot.height + with(ui.density) { 4.dp.toPx() }
        ui.onRoot().performTouchInput {
            down(at.center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(20) { moveBy(Offset(0f, rows * step / 20), 24) }
            up()
        }
        ui.waitForIdle()
    }
}
