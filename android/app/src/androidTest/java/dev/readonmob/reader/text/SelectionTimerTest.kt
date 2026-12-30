package dev.readonmob.reader.text

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SelectionTimerTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun selectionFanAndExternalOverlayPauseTimer() {
        val slides = listOf(
            TextSlide(listOf(TextParagraph("Focused prose paragraph for selection.")), 0, 5),
        )
        var externalOverlay by mutableStateOf(false)
        var timerRunning = false

        composeRule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides 0f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    TextReaderScreen(
                        state = readyState(slides, index = 0, passageId = 1L),
                        onClose = {},
                        onPrevious = {},
                        onNext = {},
                        onChapter = {},
                        onSettings = {},
                        onResumeHere = {},
                        onReturnToPlace = {},
                        onPauseTimer = { timerRunning = false },
                        onResumeTimer = { timerRunning = true },
                        externalOverlayOpen = externalOverlay,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue(timerRunning)

        composeRule.runOnIdle { externalOverlay = true }
        composeRule.waitForIdle()
        assertFalse("Timer must pause while an external dialog covers the reader", timerRunning)

        composeRule.runOnIdle { externalOverlay = false }
        composeRule.waitForIdle()
        assertTrue(timerRunning)

        composeRule.onNodeWithText("Focused prose paragraph for selection.").performTouchInput {
            longClick(center)
        }
        composeRule.waitForIdle()
        assertFalse("Timer must pause while the selection fan is open", timerRunning)
    }

    private fun readyState(
        slides: List<TextSlide>,
        index: Int,
        passageId: Long,
    ): TextReaderState.Ready = TextReaderState.Ready(
        bookTitle = "Motion Study",
        chapters = listOf(TextChapter(0, "Chapter One", wordStart = 0, wordCount = slides.size * 10, blocksFile = "section-0.json")),
        chapterIndex = 0,
        previous = slides.getOrNull(index - 1),
        current = slides[index],
        next = slides.getOrNull(index + 1),
        canGoBack = index > 0,
        canGoForward = index < slides.lastIndex,
        settings = ReaderSettings(),
        isPreview = false,
        passageId = passageId,
    )
}
