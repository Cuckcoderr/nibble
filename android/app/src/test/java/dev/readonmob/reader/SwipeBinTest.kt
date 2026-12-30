package dev.readonmob.reader

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/** A swipe shows the bin and only a tap on it deletes. */
@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class SwipeBinTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val rows = mutableStateListOf<Int>().apply { addAll(0..39) }
    private val opened = mutableListOf<Int>()
    private val felt = FeltVibrations()
    private var view by mutableStateOf("notes")

    private fun show() {
        rule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides felt) {
                ReaderTheme(readerColorScheme(dark = false)) {
                    SwipeViews(view, { v, step -> if (v == "notes" && step < 0) "before" else if (v == "before" && step > 0) "notes" else null }, { view = it }) { shown, _ ->
                        val list = rememberLazyListState()
                        val bins = rememberBinRows(list)
                        if (shown == "notes") LazyColumn(state = list) {
                            items(rows, key = { it }) { row ->
                                BinRow(bins, row, "Delete $row", { rows.remove(row) }) {
                                    Text("Row $row", Modifier.fillMaxWidth().clickable { opened += row }.height(64.dp).testTag("row $row"))
                                }
                            }
                        } else Text("Before")
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun on(row: Int, move: TouchInjectionScope.() -> Unit) {
        rule.onNodeWithTag("row $row").performTouchInput(move)
        rule.waitForIdle()
    }

    private fun TouchInjectionScope.slowly(distance: Float) {
        down(center)
        repeat(20) { moveBy(Offset(distance / 20, 0f), 40) }
        repeat(3) { moveBy(Offset.Zero, 40) }
        up()
    }

    private fun left(row: Int) = rule.onNodeWithTag("row $row").fetchSemanticsNode().positionInRoot.x
    private fun bin(row: Int) = rule.onNodeWithContentDescription("Delete $row")
    private fun dp(px: Float) = px / rule.density.density

    @Test
    fun aSwipeAloneNeverDeletesHoweverLongAndTheBinDeletesOneRow() {
        show()
        on(1) { slowly(-320.dp.toPx()) }
        assertEquals(40, rows.size)
        assertEquals("It stops at the bin", -56f, dp(left(1)), 1f)
        assertEquals("One vibration for the bin", listOf(HapticFeedbackType.GestureThresholdActivate), felt.kinds)
        bin(1).performClick()
        rule.waitForIdle()
        assertEquals((0..39).toList() - 1, rows.toList())
        assertEquals(HapticFeedbackType.Confirm, felt.kinds.last())
        assertEquals("The swipe opened no row", emptyList<Int>(), opened)
        assertEquals("The next row stands in its place", 0f, left(2), 1f)
    }

    @Test
    fun aShortSwipeComesBack() {
        show()
        on(1) { slowly(-24.dp.toPx()) }
        assertEquals(0f, left(1), 1f)
        bin(1).assertDoesNotExist()
        assertEquals(emptyList<HapticFeedbackType>(), felt.kinds)
    }

    @Test
    fun aTapASwipeBackAnotherRowAScrollAndBackEachCloseIt() {
        show()
        fun open(row: Int = 1) {
            on(row) { slowly(-120.dp.toPx()) }
            assertEquals(-56f, dp(left(row)), 1f)
        }
        open()
        on(1) { click(center) }
        assertEquals("A tap", 0f, left(1), 1f)
        assertEquals("A tap on an open row only closes it", emptyList<Int>(), opened)
        open()
        on(1) { slowly(80.dp.toPx()) }
        assertEquals("A swipe back", 0f, left(1), 1f)
        open()
        open(2)
        assertEquals("Another row", 0f, left(1), 1f)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals("Back", 0f, left(2), 1f)
        open(3)
        on(6) { swipeUp(startY = centerY, endY = centerY - 100.dp.toPx(), durationMillis = 400) }
        assertEquals("A scroll", 0f, left(3), 1f)
        assertEquals(40, rows.size)
    }

    @Test
    fun aSwipeTheOtherWayGoesToTheViewBefore() {
        show()
        on(1) { slowly(260.dp.toPx()) }
        assertEquals("before", view)
        assertEquals(40, rows.size)
    }
}
