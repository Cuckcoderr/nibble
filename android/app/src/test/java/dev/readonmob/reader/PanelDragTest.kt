package dev.readonmob.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/** A drag down on a panel does what Back does. */
@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class PanelDragTest {
    @get:Rule
    val rule = createComposeRule()

    private var open by mutableStateOf(true)
    private var asks = false
    private var closed = 0

    private fun show(long: Boolean = false) = rule.setContent {
        ReaderTheme(readerColorScheme(dark = false)) {
            ReaderPanelHost(
                open = open, title = "Panel", onClose = { closed++; if (!asks) open = false },
                panel = { Text("Words", Modifier.fillMaxWidth().clickable { }.height(300.dp).testTag("words")) },
                list = if (long) ({ items((0..99).toList()) { Text("Row $it", Modifier.fillMaxWidth().height(48.dp).testTag("row $it")) } }) else null,
            ) { Text("Page") }
        }
    }

    private fun on(tag: String, move: TouchInjectionScope.() -> Unit) {
        rule.onNodeWithTag(tag).performTouchInput(move)
        rule.waitForIdle()
    }

    /** Slow, so that only the distance counts. */
    private fun TouchInjectionScope.slowly(distance: Float, end: Boolean = true) {
        down(center)
        repeat(20) { moveBy(Offset(0f, distance / 20), 40) }
        repeat(3) { moveBy(Offset.Zero, 40) }
        if (end) up()
    }

    private fun top(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y

    @Test
    fun aLongDragClosesAndAShortOneComesBack() {
        show()
        rule.waitForIdle()
        val place = top("words")
        on("words") { slowly(60.dp.toPx()) }
        assertEquals("It rises again", place, top("words"), 1f)
        assertTrue(open)
        on("words") { slowly(200.dp.toPx()) }
        assertFalse(open)
        assertEquals(1, closed)
        rule.onNodeWithTag("words").assertDoesNotExist()
        rule.runOnIdle { open = true }
        rule.waitForIdle()
        assertEquals("It opens in its place", place, top("words"), 1f)
    }

    @Test
    fun thePanelStaysUnderTheFinger() {
        show()
        rule.waitForIdle()
        val place = top("words")
        val far = with(rule.density) { 100.dp.toPx() }
        on("words") { slowly(far, end = false) }
        val slop = with(rule.density) { 20.dp.toPx() }
        assertEquals(far, top("words") - place, slop)
        on("words") { up() }
    }

    @Test
    fun aPanelWithAQuestionComesBackToAskIt() {
        asks = true
        show()
        rule.waitForIdle()
        val place = top("words")
        on("words") { slowly(200.dp.toPx()) }
        assertEquals(1, closed)
        assertEquals(place, top("words"), 1f)
    }

    @Test
    fun aListScrollsBackToItsTopBeforeThePanelMoves() {
        show(long = true)
        on("row 3") { slowly(-300.dp.toPx()) }
        rule.onNodeWithTag("row 0").assertDoesNotExist()
        on("row 9") { slowly(500.dp.toPx()) }
        assertEquals("This drag began in the middle of the list", 0, closed)
        rule.onNodeWithText("Row 0").assertIsDisplayed()
        on("row 3") { slowly(200.dp.toPx()) }
        assertEquals(1, closed)
    }
}
