package dev.readonmob.reader.text

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class PassageTurnAndTimerScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aTapShowsTheNextPassageInItsPlaceAtOnce() {
        val slides = (0..2).map { TextSlide(listOf(TextParagraph("Passage number $it text.")), it * 10, (it + 1) * 10) }
        var screenState by mutableStateOf(readyState(slides, index = 1, passageId = 1L))
        val settledIds = mutableListOf<Long>()
        composeRule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides 1f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    TextReaderScreen(
                        state = screenState,
                        onClose = {},
                        onPrevious = { screenState = readyState(slides, index = 0, passageId = 3L) },
                        onNext = { screenState = readyState(slides, index = 2, passageId = 2L) },
                        onChapter = {},
                        onSettings = {},
                        onResumeHere = {},
                        onReturnToPlace = {},
                        onPauseTimer = {},
                        onResumeTimer = {},
                        onPassageSettled = { settledIds.add(it) },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false
        for ((height, words) in listOf(0.70f to "Passage number 2 text.", 0.35f to "Passage number 0 text.")) {
            composeRule.onRoot().performTouchInput { click(Offset(width * 0.85f, this.height * height)) }
            repeat(2) { composeRule.mainClock.advanceTimeByFrame() }
            val atOnce = composeRule.onNodeWithText(words).fetchSemanticsNode().boundsInRoot
            composeRule.mainClock.advanceTimeBy(300L)
            assertEquals(atOnce, composeRule.onNodeWithText(words).fetchSemanticsNode().boundsInRoot)
        }
        assertEquals(listOf(1L, 2L, 3L), settledIds)
    }

    @Test
    fun everyQuickTapTurnsOnePassageAndTheTimeStartsAtOnce() {
        val slides = (0..10).map { idx ->
            TextSlide(
                paragraphs = listOf(TextParagraph("Passage number $idx text.")),
                startWord = idx * 10,
                endWordExclusive = (idx + 1) * 10,
            )
        }
        var currentIndex = 0
        var nextPassageId = 1L
        var screenState by mutableStateOf(readyState(slides, index = 0, passageId = nextPassageId++))
        val settledIds = mutableListOf<Long>()
        var timerRunning = false

        fun advance() {
            if (currentIndex < slides.lastIndex) {
                currentIndex++
                screenState = readyState(slides, index = currentIndex, passageId = nextPassageId++)
            }
        }

        fun goBack() {
            if (currentIndex > 0) {
                currentIndex--
                screenState = readyState(slides, index = currentIndex, passageId = nextPassageId++)
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides 1f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    TextReaderScreen(
                        state = screenState,
                        onClose = {},
                        onPrevious = ::goBack,
                        onNext = ::advance,
                        onChapter = {},
                        onSettings = {},
                        onResumeHere = {},
                        onReturnToPlace = {},
                        onPauseTimer = { timerRunning = false },
                        onResumeTimer = { timerRunning = true },
                        onPassageSettled = { settledIds.add(it) },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(listOf(1L), settledIds)
        assertTrue(timerRunning)
        composeRule.onNodeWithText("Passage number 0 text.").assertIsDisplayed()

        // A second tap 40 ms after the first turns one more passage, and each one starts its time as it appears.
        composeRule.mainClock.autoAdvance = false
        composeRule.onRoot().performTouchInput { click(Offset(width * 0.85f, height * 0.70f)) }
        composeRule.mainClock.advanceTimeBy(40L)
        composeRule.onAllNodesWithText("Passage number 0 text.").assertCountEquals(0)
        composeRule.onNodeWithText("Passage number 1 text.").assertIsDisplayed()
        assertEquals(listOf(1L, 2L), settledIds)
        assertTrue(timerRunning)
        composeRule.onRoot().performTouchInput { click(Offset(width * 0.85f, height * 0.70f)) }
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertEquals(2, currentIndex)
        assertEquals(listOf(1L, 2L, 3L), settledIds)
        assertTrue(timerRunning)
        composeRule.onNodeWithText("Passage number 2 text.").assertIsDisplayed()

        // Eight more taps advance cleanly through remaining 8 passages (10 total taps = 10 passages).
        repeat(8) {
            composeRule.onRoot().performTouchInput { click(Offset(width * 0.85f, height * 0.70f)) }
            composeRule.waitForIdle()
        }
        assertEquals(10, currentIndex)
        composeRule.onNodeWithText("Passage number 10 text.").assertIsDisplayed()

        // A tap on the upper half goes one back.
        composeRule.onRoot().performTouchInput { click(Offset(width * 0.85f, height * 0.35f)) }
        composeRule.waitForIdle()
        assertEquals(9, currentIndex)
        composeRule.onNodeWithText("Passage number 9 text.").assertIsDisplayed()
    }

    @Test
    fun nonTurnUpdatesDoNotReanimateOrRestartSettlementAndOverlaysOrBackgroundPauseTimer() {
        val slides = listOf(
            TextSlide(listOf(TextParagraph("Focused prose paragraph.")), 0, 3),
            TextSlide(listOf(TextParagraph("Second prose paragraph.")), 3, 6),
        )
        var screenState by mutableStateOf(
            readyState(slides, index = 0, passageId = 1L)
                .copy(isPreview = true),
        )
        val settledIds = mutableListOf<Long>()
        var timerRunning = false
        val fakeLifecycleOwner = composeRule.runOnUiThread {
            object : LifecycleOwner {
                val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
                override val lifecycle: Lifecycle get() = registry
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides fakeLifecycleOwner,
                LocalReaderMotionScale provides 1f,
            ) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    TextReaderScreen(
                        state = screenState,
                        onClose = {},
                        onPrevious = {},
                        onNext = {},
                        onChapter = {},
                        onSettings = {},
                        onResumeHere = {
                            screenState = screenState.copy(isPreview = false)
                        },
                        onReturnToPlace = {},
                        onPauseTimer = { timerRunning = false },
                        onResumeTimer = { timerRunning = true },
                        onPassageSettled = { settledIds.add(it) },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(listOf(1L), settledIds)
        assertTrue(timerRunning)

        // Updating preview metadata and visual settings on the same passageId must not re-run turn settlement.
        screenState = screenState.copy(
            isPreview = false,
            settings = screenState.settings.copy(fontSize = 26, dark = true),
        )
        composeRule.waitForIdle()
        assertEquals(listOf(1L), settledIds)
        assertTrue(timerRunning)

        // Opening Chapters pauses the timer; dismissing it resumes.
        composeRule.onNodeWithText("Chapters").performClick()
        composeRule.waitForIdle()
        assertFalse("Timer must pause while Chapters is open", timerRunning)
        composeRule.onNodeWithContentDescription("Close").performClick()
        composeRule.waitForIdle()
        assertTrue("Timer must resume once Chapters closes", timerRunning)

        // Backgrounding via lifecycle ON_PAUSE pauses timer even if a passage settles while paused.
        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        }
        composeRule.waitForIdle()
        assertFalse("Timer must pause when lifecycle pauses", timerRunning)

        screenState = readyState(slides, index = 1, passageId = 2L)
        composeRule.waitForIdle()
        assertEquals(listOf(1L, 2L), settledIds)
        assertFalse("Timer must remain paused while backgrounded even after turn settles", timerRunning)

        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        assertTrue("Timer must resume on returning to foreground", timerRunning)
    }

    @Test
    fun reducedMotionSettlesImmediatelyOnForwardAndBackwardTurns() {
        val slides = listOf(
            TextSlide(listOf(TextParagraph("Alpha passage.")), 0, 2),
            TextSlide(listOf(TextParagraph("Beta passage.")), 2, 4),
        )
        var screenState by mutableStateOf(readyState(slides, index = 0, passageId = 1L))
        val settledIds = mutableListOf<Long>()
        var timerRunning = false

        composeRule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides 0f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    TextReaderScreen(
                        state = screenState,
                        onClose = {},
                        onPrevious = {
                            screenState = readyState(slides, index = 0, passageId = 3L)
                        },
                        onNext = {
                            screenState = readyState(slides, index = 1, passageId = 2L)
                        },
                        onChapter = {},
                        onSettings = {},
                        onResumeHere = {},
                        onReturnToPlace = {},
                        onPauseTimer = { timerRunning = false },
                        onResumeTimer = { timerRunning = true },
                        onPassageSettled = { settledIds.add(it) },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(listOf(1L), settledIds)
        assertTrue(timerRunning)

        composeRule.mainClock.autoAdvance = false
        composeRule.onRoot().performTouchInput { click(Offset(width * 0.85f, height * 0.70f)) }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        assertEquals(listOf(1L, 2L), settledIds)
        assertTrue(timerRunning)
        composeRule.onNodeWithText("Beta passage.").assertIsDisplayed()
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
