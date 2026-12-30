package dev.readonmob.reader.text

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.readerColorScheme
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class ReaderReflowTest : ReaderCueSelectionFixture() {
    @Test
    fun realUserScrollAfterReflowAndReflowAfterManualScrollPreserveVisibleRegion() {
        val words = (0 until 150).map { i -> if (i == 110) "beaconanchor" else "word$i" }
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
            endWordExclusive = 150,
        )

        val reportedExposures = mutableListOf<Float>()
        val reportedRanges = mutableListOf<List<WordRange>>()
        var screenState by mutableStateOf(
            sampleState(
                current = slide,
                anchorWord = 110,
                settings = ReaderSettings(fontSize = 32),
                showYourPlaceCue = false,
            ),
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                Surface {
                    Box(Modifier.width(280.dp).height(240.dp)) {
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
        val initialMinWord = reportedRanges.last().minOf { it.startWord }
        assertTrue("Initial anchor scroll should start well past word 0 (got $initialMinWord)", initialMinWord > 40)

        // 1. Font reflow (32sp -> 24sp, still scrollable) must NOT emit exposure.
        screenState = screenState.copy(settings = screenState.settings.copy(fontSize = 24))
        composeRule.waitForIdle()
        assertEquals(1, reportedExposures.size)

        // 2. Real user drag scroll UP after reflow reveals earlier words and DOES report new exposure.
        composeRule.onNodeWithText(text).performTouchInput {
            swipeDown(startY = centerY - 60f, endY = centerY + 120f)
        }
        composeRule.waitUntil(5_000) { reportedExposures.size > 1 }
        composeRule.waitForIdle()
        val countAfterScroll = reportedExposures.size
        val minWordAfterScroll = reportedRanges.last().minOf { it.startWord }
        assertTrue(
            "User scroll up should expose earlier words (before=$initialMinWord, after=$minWordAfterScroll)",
            minWordAfterScroll < initialMinWord,
        )
        // Compare the same source word across layouts. The paragraph height and its top
        // offset change when text wraps onto more lines at the larger font size.
        fun visibleWordIndices(): List<Int> {
            val node = composeRule.onNodeWithText(text).fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            val action = node.config[SemanticsActions.GetTextLayoutResult].action
            check(action != null && action(layouts))
            val layout = layouts.single()
            val top = node.positionInRoot.y
            val viewport = node.boundsInRoot
            return spans.filter { word ->
                val glyph = layout.getBoundingBox(word.charStart)
                top + glyph.bottom > viewport.top && top + glyph.top < viewport.bottom
            }.map { it.wordIndex }
        }
        val scrolledAnchor = visibleWordIndices().first()
        assertTrue("The manual scroll must have reached an earlier line", scrolledAnchor < initialMinWord)

        // 3. Reflow AFTER manual scroll (24sp -> 28sp) must NOT emit new exposure or jump back to word 110.
        screenState = screenState.copy(settings = screenState.settings.copy(fontSize = 28))
        composeRule.waitForIdle()
        assertEquals(countAfterScroll, reportedExposures.size)
        val afterReflow = visibleWordIndices()
        assertTrue(
            "The first visible word $scrolledAnchor must stay visible after reflow. Visible words were $afterReflow",
            scrolledAnchor in afterReflow,
        )
    }
}
