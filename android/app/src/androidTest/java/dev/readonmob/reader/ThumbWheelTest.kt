package dev.readonmob.reader

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.FileInputStream
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real touches on the wheel, at the angles and distances the picture gives. */
@RunWith(AndroidJUnit4::class)
internal class ThumbWheelTest : ThumbWheelFixture() {
    @Test
    fun tapsOpenSettingsAndChooseAndDragsMoveTheSliderForBothHands() {
        var left by mutableStateOf(false)
        composeRule.setContent { Wheel(left) }
        for (hand in listOf(false, true)) {
            composeRule.runOnIdle { left = hand; openId = "size"; letters = 23; chosen = "b" }
            // The slider follows the thumb.
            touch { down(at(WheelGeometry.SLIDER, 40f, hand)); moveTo(at(WheelGeometry.SLIDER, 60f, hand)); moveTo(at(WheelGeometry.SLIDER, 81f, hand)); up() }
            composeRule.runOnIdle { assertEquals(36, letters) }
            // The first setting is the lowest slice.
            touch { click(at(180f, 8f, hand)) }
            composeRule.runOnIdle { assertEquals("color", openId) }
            // Three choices share the quarter.
            touch { click(at(285f, 75f, hand)) }
            composeRule.runOnIdle { assertEquals("c", chosen) }
        }
        composeRule.onNodeWithText("Apply").performClick()
        composeRule.runOnIdle { assertEquals(1, applied) }
    }

    @Test
    fun turningTheInnerRingBringsTheLastSettingAndOpensNothing() {
        composeRule.setContent { Wheel(false) }
        touch { down(at(180f, 80f, false)); for (angle in 70 downTo 5 step 5) moveTo(at(180f, angle.toFloat(), false)); up() }
        composeRule.runOnIdle { assertEquals("A turn must not open a setting", "size", openId) }
        touch { click(at(180f, 82f, false)) }
        composeRule.runOnIdle { assertEquals("last", openId) }
        touch { click(at(285f, 45f, false)) }
        composeRule.runOnIdle { assertEquals(1, ran) }
    }

    /** Android's own Back gesture, sent through the system the way a finger sends it. */
    @Test
    fun aDragFromTheScreensEdgeTurnsTheWheelAndIsNotBack() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val mode = Settings.Secure.getInt(instrumentation.targetContext.contentResolver, "navigation_mode", 0)
        assumeTrue("This phone has system buttons and no Back gesture", mode == 2)
        val backEvents = Semaphore(0)
        var backs = 0
        var bottom = 0f
        var density = 1f
        var width = 0
        composeRule.setContent {
            BackHandler { backs++; backEvents.release() }
            density = LocalDensity.current.density
            bottom = WindowInsets.navigationBars.getBottom(LocalDensity.current) / density
            Box(Modifier.fillMaxSize().onSizeChanged { width = it.width }.testTag("screen"), contentAlignment = Alignment.BottomEnd) {
                Wheel(false, size = Modifier.fillMaxWidth().height(HEIGHT.dp))
            }
        }
        composeRule.waitForIdle()
        val height = composeRule.onNodeWithTag("screen").fetchSemanticsNode().size.height
        fun swipeFromEdge(up: Float) {
            val y = (height - up * density).toInt()
            instrumentation.uiAutomation.executeShellCommand("input swipe ${width - 3} $y ${width - (110 * density).toInt()} ${y + (30 * density).toInt()} 250")
                .use { FileInputStream(it.fileDescriptor).readBytes() }
            // Give Android time to dispatch Back even when the wheel should intercept it.
            backEvents.tryAcquire(600, TimeUnit.MILLISECONDS)
            composeRule.waitForIdle()
        }
        swipeFromEdge(HEIGHT + 120f)
        composeRule.runOnIdle { assertEquals("The gesture must reach Android, or this test proves nothing", 1, backs) }
        val lost = listOf("inner ring" to 180f, "outer ring" to 285f).filter { (_, radius) ->
            val before = composeRule.runOnIdle { backs }
            swipeFromEdge(radius + WheelGeometry.lift(bottom))
            composeRule.runOnIdle { backs } != before
        }
        assertEquals("Android took these drags as Back", emptyList<Pair<String, Float>>(), lost)
    }

    private fun touch(block: TouchInjectionScope.() -> Unit) = composeRule.onNodeWithTag("wheel").performTouchInput(block)

    private fun TouchInjectionScope.at(radius: Float, angle: Float, left: Boolean): Offset {
        val (x, y) = WheelGeometry.point(radius, angle, left)
        return Offset((if (left) 0f else width.toFloat()) + x.dp.toPx(), height - WheelGeometry.lift(0f).dp.toPx() + y.dp.toPx())
    }
}
