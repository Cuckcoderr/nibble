package dev.readonmob.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/** Tabs a, b and c. Tab b has the two halves b1 and b2, and a strip that scrolls sideways stands at the top of each view. */
@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class SwipeViewsTest {
    @get:Rule
    val rule = createComposeRule()

    private var tab by mutableStateOf("a")
    private var half by mutableStateOf("b1")
    private var tapped = 0
    private val built = mutableSetOf<String>()

    private fun show(motion: Float = 1f) = rule.setContent {
        CompositionLocalProvider(LocalReaderMotionScale provides motion) {
            SwipeViews(tab, { view, step -> listOf("a", "b", "c").run { getOrNull(indexOf(view) + step) } }, { tab = it }, Modifier.testTag("all"), outermost = true) { view, _ ->
                if (view == "b") SwipeViews(half, { it, step -> listOf("b1", "b2").run { getOrNull(indexOf(it) + step) } }, { half = it }) { it, _ -> Page(it) }
                else Page(view)
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun Page(name: String) = Column(Modifier.fillMaxSize()) {
        built += name
        LazyRow(Modifier.fillMaxWidth().height(100.dp).testTag("strip $name")) { items(10) { Text("$name book $it", Modifier.width(120.dp)) } }
        LazyColumn(Modifier.fillMaxSize().testTag("list $name")) { items(100) { Text("$name line $it", Modifier.fillMaxWidth().clickable { tapped++ }.height(40.dp)) } }
    }

    private fun on(tag: String, move: TouchInjectionScope.() -> Unit) {
        rule.onNodeWithTag(tag).performTouchInput(move)
        rule.waitForIdle()
    }

    @Test
    fun aSwipeGoesThroughTheHalvesAndThenToTheNextTab() {
        show()
        assertEquals("Nothing is built before a swipe", setOf("a"), built)
        on("list a") { swipeLeft() }
        assertEquals("b", tab)
        rule.onNodeWithText("b1 line 0").assertIsDisplayed()
        on("list b1") { swipeLeft() }
        assertEquals("b" to "b2", tab to half)
        on("list b2") { swipeLeft() }
        assertEquals("c", tab)
        on("list c") { swipeLeft() }
        assertEquals("The last one stays", "c", tab)
        assertEquals("A swipe is not a tap", 0, tapped)
        on("list c") { swipeRight() }
        assertEquals("b" to "b2", tab to half)
        on("list b2") { swipeRight() }
        assertEquals("b" to "b1", tab to half)
        on("list b1") { swipeRight() }
        assertEquals("a", tab)
        rule.onNodeWithText("a line 0").assertIsDisplayed()
    }

    @Test
    fun aShortDragComesBackAndTheNextViewFollowsTheFinger() {
        show()
        rule.onNodeWithTag("list a").performTouchInput {
            down(center)
            repeat(10) { moveBy(androidx.compose.ui.geometry.Offset(-width / 50f, 0f), 60) }
        }
        rule.waitForIdle()
        assertTrue("b1 is built and comes in", "b1" in built)
        assertEquals("a", tab)
        rule.onNodeWithTag("list a").performTouchInput { up() }
        rule.waitForIdle()
        assertEquals("a", tab)
        assertEquals(0f, rule.onNodeWithTag("list a").fetchSemanticsNode().positionInRoot.x, 0.5f)
    }

    @Test
    fun aStripAndAListKeepTheirOwnScroll() {
        show()
        on("strip a") { swipeLeft() }
        assertEquals("The strip moved", "a", tab)
        on("list a") { swipeUp() }
        assertEquals("a", tab)
        rule.onNodeWithTag("strip a").performScrollToIndex(9)
        on("strip a") { swipeLeft() }
        assertEquals("The strip stood at its end", "b", tab)
        on("strip b1") { swipeRight() }
        assertEquals("The strip stood at its start", "a", tab)
    }

    @Test
    fun withoutAnimationsTheNextViewShowsAtOnce() {
        show(motion = 0f)
        on("list a") { swipeLeft() }
        assertEquals("b", tab)
        rule.onNodeWithText("b1 line 0").assertIsDisplayed()
        on("list b1") { swipeRight() }
        assertEquals("a", tab)
    }
}
