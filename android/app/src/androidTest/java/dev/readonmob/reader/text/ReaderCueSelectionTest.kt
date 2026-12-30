package dev.readonmob.reader.text

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.readerColorScheme
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class ReaderCueSelectionTest : ReaderCueSelectionFixture() {
    @Test
    fun yourPlaceCueNeverShiftsPassageTextOnSelectionOrDismissalAndStaysOutOfSelection() {
        val paragraphText = "Lantern light steadied on the quiet harbor."
        var screenState by mutableStateOf(
            sampleState(
                current = TextSlide(listOf(TextParagraph(paragraphText)), 0, 7),
                showYourPlaceCue = true,
            ),
        )

        composeRule.setContent {
            run {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    TextReaderScreen(
                        state = screenState,
                        onClose = {},
                        onPrevious = {},
                        onNext = {},
                        onChapter = {},
                        onSettings = {},
                        onResumeHere = {},
                        onReturnToPlace = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("Your place").assertIsDisplayed()
        val initialTop = composeRule.onNodeWithText(paragraphText).getUnclippedBoundsInRoot().top

        // Long-pressing to select text hides "Your place" without shifting the prose.
        composeRule.onNodeWithText(paragraphText).performTouchInput {
            longClick(Offset(width * 0.15f, height * 0.5f))
        }
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithText("Look up").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Your place").assertDoesNotExist()
        val selectedTop = composeRule.onNodeWithText(paragraphText).getUnclippedBoundsInRoot().top
        assertTrue(
            "Expected zero vertical shift on selection (before=$initialTop, after=$selectedTop)",
            abs(initialTop.value - selectedTop.value) < 0.5f,
        )

        // Dismissing the resume cue on the same passage also causes zero vertical shift.
        screenState = screenState.copy(showYourPlaceCue = false)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Your place").assertDoesNotExist()
        val dismissedTop = composeRule.onNodeWithText(paragraphText).getUnclippedBoundsInRoot().top
        assertTrue(
            "Expected zero vertical shift on cue dismissal (before=$initialTop, after=$dismissedTop)",
            abs(initialTop.value - dismissedTop.value) < 0.5f,
        )
    }
}
