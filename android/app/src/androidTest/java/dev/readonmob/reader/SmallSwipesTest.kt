package dev.readonmob.reader

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.filters.SdkSuppress
import dev.readonmob.reader.data.ReadingActivityDayEntity
import dev.readonmob.reader.notes.NoticeBar
import dev.readonmob.reader.profile.ActivityFacts
import dev.readonmob.reader.profile.HeatMap
import dev.readonmob.reader.profile.ActivityRecords
import dev.readonmob.reader.profile.rememberProfileWords
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The bar with Undo, the year map and Android's Back gesture. */
class SmallSwipesTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()
    private val felt = FeltVibrations()

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent { CompositionLocalProvider(LocalHapticFeedback provides felt) { ReaderTheme(readerColorScheme(dark = false), content) } }
        rule.waitForIdle()
    }

    @Test
    fun aSwipeTakesTheBarWithUndoAwayAndAShortOneLeavesIt() {
        var message by mutableStateOf<String?>("Note deleted.")
        var undone = 0
        show { message?.let { NoticeBar(it, { message = null }) { undone++ } } }
        fun swipe(far: Float) {
            rule.onNodeWithText("Note deleted.").performTouchInput {
                down(center)
                repeat(20) { moveBy(Offset(far.dp.toPx() / 20, 0f), 40) }
                repeat(3) { moveBy(Offset.Zero, 40) }
                up()
            }
            rule.waitForIdle()
        }
        swipe(40f)
        assertEquals("Note deleted.", message)
        swipe(200f)
        assertEquals(null, message)
        assertEquals(0, undone)
        assertEquals(listOf(HapticFeedbackType.GestureThresholdActivate), felt.kinds)
        rule.runOnIdle { message = "Note deleted." }
        rule.waitForIdle()
        swipe(-200f)
        assertEquals("The other side", null, message)
    }

    @Test
    fun atTheStartOfTheYearOneMoreSwipeOpensTheYearBefore() {
        val day = LocalDate.of(2026, 12, 20).toEpochDay()
        var before = 0
        show {
            Box(Modifier.testTag("map")) { HeatMap(year(day), day, {}, rememberProfileWords(), "map", "list", {}, onYearBefore = { before++ }) }
        }
        fun swipe() {
            rule.onNodeWithTag("map").performTouchInput { swipeRight(startX = width * 0.3f, endX = width * 0.9f, durationMillis = 250) }
            rule.waitForIdle()
        }
        swipe()
        assertEquals("The map scrolls first", 0, before)
        repeat(8) { if (before == 0) swipe() }
        assertEquals(1, before)
    }

    private fun year(day: Long) = ActivityFacts.year(
        2026, ActivityRecords(day, ZoneOffset.UTC, (0L..30L).map { ReadingActivityDayEntity(day - it, 1_320_000, 100) }, emptyList(), emptyList(), 1, null),
    )

    @SdkSuppress(minSdkVersion = 34)
    @Test
    fun thePanelFollowsAndroidsBackGestureAndACancelledOnePutsItBack() {
        var open by mutableStateOf(true)
        show {
            ReaderPanelHost(open, "Panel", { open = false }, panel = { Text("Words", Modifier.fillMaxWidth().height(200.dp).testTag("words")) }) { Text("Page") }
        }
        val top = { rule.onNodeWithTag("words").fetchSemanticsNode().positionInRoot.y }
        val place = top()
        gesture(0.8f)
        assertTrue("The panel moves down a little", top() - place > 10f)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.dispatchOnBackCancelled() }
        rule.waitForIdle()
        assertEquals(place, top(), 1f)
        assertTrue(open)
        gesture(0.8f)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(false, open)
    }

    @SdkSuppress(minSdkVersion = 34)
    @Test
    fun theBackGestureTurnsTheCoverAndItsEndShutsTheBook() {
        var closed = 0
        lateinit var cover: ClosingCover
        show {
            cover = rememberClosingCover(sideways = true)
            cover.enabled = true
            cover.onShut = { closed++ }
            Box(Modifier.fillMaxSize().dragToShut(cover))
            BookBack(cover, enabled = true) { closed += 10 }
        }
        gesture(0.5f)
        assertTrue("The cover turns a little", cover.turn > 0.05f)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.dispatchOnBackCancelled() }
        rule.waitForIdle()
        assertEquals(0f, cover.turn, 0.001f)
        assertEquals(0, closed)
        gesture(0.8f)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals("The gesture shuts the book like a swipe", 1, closed)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals("The button calls the screen", 11, closed)
    }

    private fun gesture(progress: Float) {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.dispatchOnBackStarted(BackEventCompat(0f, 500f, 0f, BackEventCompat.EDGE_LEFT)) }
        rule.waitForIdle()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.dispatchOnBackProgressed(BackEventCompat(80f, 500f, progress, BackEventCompat.EDGE_LEFT)) }
        rule.waitForIdle()
    }
}
