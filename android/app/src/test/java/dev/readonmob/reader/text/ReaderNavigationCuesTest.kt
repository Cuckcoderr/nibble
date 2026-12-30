package dev.readonmob.reader.text

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.readerColorScheme
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class ReaderNavigationCuesTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun firstVisitTipAdaptsToHandednessDismissesExplicitlyAndStaysInReadingSettings() {
        var dismissCallbacks = 0
        var turns = 0
        var screenState by mutableStateOf(
            sampleState(
                current = TextSlide(listOf(TextParagraph("Opening lantern sentence.")), 0, 3),
                settings = ReaderSettings(leftHanded = false),
                showNavigationTip = true,
            ),
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                TextReaderScreen(
                    state = screenState,
                    onClose = {},
                    onPrevious = { turns++ },
                    onNext = { turns++ },
                    onChapter = {},
                    onSettings = {},
                    onResumeHere = {},
                    onReturnToPlace = {},
                    onDismissNavigationTip = { dismissCallbacks++ },
                )
            }
        }

        composeRule.onNodeWithText("Reading controls").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Tap the lower right for the next passage and the upper right for the one before.",
        ).assertIsDisplayed()

        // Switching handedness updates the tip copy to the left navigation edge.
        screenState = screenState.copy(settings = screenState.settings.copy(leftHanded = true))
        composeRule.onNodeWithText(
            "Tap the lower left for the next passage and the upper left for the one before.",
        ).assertIsDisplayed()

        // Explicit dismissal hides the tip without turning a passage.
        composeRule.onNodeWithText("Got it").performClick()
        composeRule.waitForIdle()
        assertEquals(1, dismissCallbacks)
        assertEquals(0, turns)
        composeRule.onNodeWithText("Reading controls").assertDoesNotExist()
    }

    @Test
    fun firstVisitTipWaitsForGotItAndTenTapsTurnTenPassages() {
        var dismissCallbacks = 0
        var passageIndex by mutableIntStateOf(0)
        var screenState by mutableStateOf(
            sampleState(
                current = TextSlide(listOf(TextParagraph("Passage 0.")), 0, 2),
                canGoBack = false,
                canGoForward = true,
                showNavigationTip = true,
            ),
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                TextReaderScreen(
                    state = screenState,
                    onClose = {},
                    onPrevious = {
                        if (passageIndex > 0) {
                            passageIndex--
                            screenState = screenState.copy(
                                current = TextSlide(listOf(TextParagraph("Passage $passageIndex.")), passageIndex * 2, passageIndex * 2 + 2),
                                canGoBack = passageIndex > 0,
                                showNavigationTip = false,
                            )
                        }
                    },
                    onNext = {
                        passageIndex++
                        screenState = screenState.copy(
                            current = TextSlide(listOf(TextParagraph("Passage $passageIndex.")), passageIndex * 2, passageIndex * 2 + 2),
                            canGoBack = true,
                            showNavigationTip = false,
                        )
                    },
                    onChapter = {},
                    onSettings = {},
                    onResumeHere = {},
                    onReturnToPlace = {},
                    onDismissNavigationTip = { dismissCallbacks++ },
                )
            }
        }

        // The page behind the tip cannot turn. Back or Got it closes the tip.
        composeRule.onNodeWithText("Reading controls").assertIsDisplayed()
        composeRule.onNodeWithText("Passage 0.").assertDoesNotExist()
        composeRule.onNodeWithText("Got it").performClick()
        composeRule.waitForIdle()
        assertEquals(0, passageIndex)
        assertEquals(1, dismissCallbacks)
        composeRule.onNodeWithText("Reading controls").assertDoesNotExist()

        // An upper-right tap on the first passage does nothing. Ten lower-right taps produce exactly ten turns.
        composeRule.onRoot().performTouchInput { click(Offset(width * 0.85f, height * 0.35f)) }
        repeat(10) {
            composeRule.onRoot().performTouchInput { click(Offset(width * 0.85f, height * 0.72f)) }
            composeRule.waitForIdle()
        }
        assertEquals(10, passageIndex)
        assertEquals(1, dismissCallbacks)
        composeRule.onNodeWithText("Reading controls").assertDoesNotExist()
    }

    @Test
    fun longPassageScrollsToAnchoredSourceLineWithoutCreditingUnseenTextOrReflow() {
        val words = (0 until 120).map { i -> if (i == 92) "beaconanchor" else "word$i" }
        val text = words.joinToString(" ") + "."
        val spans = mutableListOf<SourceWordSpan>()
        var cursor = 0
        words.forEachIndexed { index, w ->
            val start = text.indexOf(w, cursor)
            val end = start + w.length
            spans.add(SourceWordSpan(wordIndex = index, charStart = start, charEndExclusive = end))
            cursor = end
        }
        val slide = TextSlide(
            paragraphs = listOf(
                TextParagraph(
                    text = text,
                    source = TextParagraphSource(
                        chapterIndex = 0,
                        blockIndex = 0,
                        charStart = 0,
                        charEndExclusive = text.length,
                        words = spans,
                    ),
                ),
            ),
            startWord = 0,
            endWordExclusive = 120,
        )

        val reportedExposures = mutableListOf<Float>()
        val reportedRanges = mutableListOf<List<WordRange>>()
        var screenState by mutableStateOf(
            sampleState(
                current = slide,
                anchorWord = 92,
                settings = ReaderSettings(fontSize = 32),
                showYourPlaceCue = true,
            ),
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                Surface {
                    Box(Modifier.width(300.dp).height(260.dp)) {
                        FocusedPassages(
                            state = screenState,
                            onPrevious = {},
                            onNext = {},
                            onScrollExposure = { reportedExposures.add(it) },
                            onAttachNote = {},
                            onLookupSelection = {},
                            modifier = Modifier.fillMaxSize(),
                            onExposedWordRanges = { reportedRanges.add(it) },
                        )
                    }
                }
            }
        }

        composeRule.waitUntil(5_000) { reportedExposures.isNotEmpty() }
        composeRule.waitForIdle()
        assertEquals(1, reportedExposures.size)
        val initialExposure = reportedExposures.last()
        assertTrue(
            "Expected exposure strictly below mid-slide anchor fraction (got $initialExposure)",
            initialExposure in 0.05f..0.55f,
        )
        val initialRanges = reportedRanges.last()
        assertTrue(
            "Expected exact visible ranges containing word 92 without prefix 0, got $initialRanges",
            initialRanges.any { 92 in it.startWord until it.endWordExclusive } &&
                initialRanges.none { 0 in it.startWord until it.endWordExclusive },
        )

        // Verify the anchored line containing "beaconanchor" is inside the visible box bounds.
        val textNode = composeRule.onNodeWithText(text)
        val layouts = mutableListOf<TextLayoutResult>()
        val action = textNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        assertTrue(action != null && action(layouts))
        val layout = layouts.single()
        val anchorChar = text.indexOf("beaconanchor")
        val anchorBox = layout.getBoundingBox(anchorChar)
        val textRootTop = textNode.fetchSemanticsNode().positionInRoot.y
        val anchorViewportY = textRootTop + anchorBox.top
        val boxBottom = composeRule.onRoot().fetchSemanticsNode().boundsInRoot.bottom
        assertTrue(
            "Anchored line should be scrolled into visible bounds (y=$anchorViewportY, bottom=$boxBottom)",
            anchorViewportY >= 0f && anchorViewportY < boxBottom,
        )

        // Reflowing font size (32sp -> 18sp) must NOT emit a new/higher exposure report.
        val countBeforeReflow = reportedExposures.size
        screenState = screenState.copy(settings = screenState.settings.copy(fontSize = 18))
        composeRule.waitForIdle()
        assertEquals(countBeforeReflow, reportedExposures.size)
        assertEquals(countBeforeReflow, reportedRanges.size)
    }

    @Test
    fun returnNeverCoversReadFromHereAtLargeText() {
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) { PreviewReturnPanel("41. Moby Dick", leftHanded = false, onReturn = {}, onReadFromHere = {}) }
            }
        }
        val back = composeRule.onNodeWithText("Back to your place").fetchSemanticsNode().boundsInRoot
        val stay = composeRule.onNodeWithText("Read from here").fetchSemanticsNode().boundsInRoot
        assertTrue("$back covers $stay", !back.overlaps(stay))
    }

    @Test
    fun previewPanelNamesTheSavedChapterAndOffersBothWays() {
        var returned = false
        var adopted = false
        val chapters = listOf(
            TextChapter(0, "Lantern Watch", wordStart = 0, wordCount = 20, blocksFile = "section-0.json"),
            TextChapter(1, "Harbor Dawn", wordStart = 20, wordCount = 20, blocksFile = "section-1.json"),
        )
        val previewState = sampleState(
            chapters = chapters,
            chapterIndex = 1,
            current = TextSlide(listOf(TextParagraph("Previewing dawn over the harbor.")), 20, 25),
            isPreview = true,
            savedChapterIndex = 0,
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                TextReaderScreen(
                    state = previewState,
                    onClose = {},
                    onPrevious = {},
                    onNext = {},
                    onChapter = {},
                    onSettings = {},
                    onResumeHere = { adopted = true },
                    onReturnToPlace = { returned = true },
                )
            }
        }

        composeRule.onNode(androidx.compose.ui.test.hasContentDescription("River Notes, 2. Harbor Dawn")).assertIsDisplayed()
        composeRule.onNodeWithText("Your place").assertIsDisplayed()
        composeRule.onNodeWithText("1. Lantern Watch").assertIsDisplayed()
        composeRule.onNodeWithText("Back to your place").performClick()
        assertTrue(returned)
        composeRule.onNodeWithText("Read from here").performClick()
        assertTrue(adopted)
    }

    private fun sampleState(
        current: TextSlide,
        chapters: List<TextChapter> = listOf(
            TextChapter(0, "Chapter One", wordStart = 0, wordCount = 120, blocksFile = "section-0.json"),
            TextChapter(1, "Chapter Two", wordStart = 120, wordCount = 120, blocksFile = "section-1.json"),
        ),
        chapterIndex: Int = 0,
        canGoBack: Boolean = true,
        canGoForward: Boolean = true,
        settings: ReaderSettings = ReaderSettings(),
        isPreview: Boolean = false,
        savedChapterIndex: Int = 0,
        showYourPlaceCue: Boolean = false,
        anchorWord: Int? = current.startWord,
        showNavigationTip: Boolean = false,
    ): TextReaderState.Ready = TextReaderState.Ready(
        bookTitle = "River Notes",
        chapters = chapters,
        chapterIndex = chapterIndex,
        previous = null,
        current = current,
        next = null,
        canGoBack = canGoBack,
        canGoForward = canGoForward,
        settings = settings,
        isPreview = isPreview,
        savedChapterIndex = savedChapterIndex,
        showYourPlaceCue = showYourPlaceCue,
        anchorWord = anchorWord,
        showNavigationTip = showNavigationTip,
    )
}
