package dev.readonmob.reader

import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
internal class ThumbWheelSemanticsTest : ThumbWheelFixture() {
    @Test
    fun theListHasTheSameSettings() {
        composeRule.setContent { Wheel(false, asList = true) }
        composeRule.onNodeWithContentDescription("Third").performScrollTo().performClick()
        composeRule.onNodeWithContentDescription("Increase Size").performScrollTo().performClick()
        composeRule.onNodeWithText("Run").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(listOf("c", 24, 1), listOf(chosen, letters, ran)) }
    }

    @Test
    fun theListMovesASliderByItsStepsAndShowsALockedChoicePale() {
        var words by mutableIntStateOf(50)
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                val choices = WheelOuter.Choices(listOf(WheelChoice("open", "Open"), WheelChoice("locked", "Locked", enabled = false)), "open") { }
                val settings = listOf(
                    WheelSetting("color", "Color", "open", choices),
                    WheelSetting("words", "Words", words.toString(), WheelOuter.Slider(words, 20..100, 5, "20", "100") { words = it }),
                )
                ThumbWheel(settings, "words", { }, "Apply", { }, false, true, Modifier.requiredSize(WIDTH.dp, HEIGHT.dp))
            }
        }
        fun alpha(name: String): Float {
            val drawn = mutableListOf<TextLayoutResult>()
            composeRule.onNodeWithText(name, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(drawn) }
            return drawn.single().layoutInput.style.color.alpha
        }
        assertEquals(1f, alpha("Open"), 0.01f)
        assertEquals(0.4f, alpha("Locked"), 0.01f)
        val slider = composeRule.onNodeWithContentDescription("Words")
        assertEquals(15, slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].steps)
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(54f) }
        composeRule.runOnIdle { assertEquals(55, words) }
    }
}
