package dev.readonmob.reader.text

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.R
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** While words are chosen, the panel over the page cuts no line of it in half. */
@RunWith(AndroidJUnit4::class)
class LinesUnderPanelTest {
    @get:Rule
    val ui = createComposeRule()

    private val long = List(60) { "The silver lantern lit the dark harbor quay." }.joinToString(" ")

    @Test
    fun anUprightPhoneShowsNoHalfLineAboveTheFan() = noHalfLine(DpSize(390.dp, 844.dp))

    @Test
    fun aPhoneOnItsSideShowsNoHalfLineAboveThePanel() = noHalfLine(DpSize(844.dp, 390.dp))

    @Test
    fun theNextPassageEndsAboveTheFan() {
        val short = "The silver lantern lit the dark harbor quay."
        holdAWord(DpSize(390.dp, 844.dp), short, next = long)
        val panelTop = panelTop()
        val next = ui.onAllNodesWithTag(NEXT_PASSAGE_TAG, useUnmergedTree = true).fetchSemanticsNodes().single()
        val bottom = next.positionInRoot.y + next.size.height
        assertTrue("The next passage ends at $bottom, the panel begins at $panelTop", bottom <= panelTop + 1f)
    }

    @Test
    fun aPageMovedUpShowsNoHalfLineUnderTheTitleBar() {
        var windowTop = 0f
        holdAWord(DpSize(390.dp, 844.dp), long, next = null, low = true) { windowTop = passageTop() }
        assertTrue("The page did not move up", passageTop() < windowTop)
        val layout = layoutOfLong()

        // Scrolls until the edge of the window is at the middle of a line, which is the worst place for it.
        val line = (0 until layout.lineCount).first { textTop() + middleOf(layout, it) >= windowTop }
        val by = textTop() + middleOf(layout, line) - windowTop
        ui.onNode(hasScrollAction() and hasAnyDescendant(hasText(long))).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, by) }
        ui.waitForIdle()

        val rows = windowTop.toInt() + 1 until (textTop() + layout.getLineBottom(line)).toInt() - 1
        assertTrue("The scroll did not reach the line", rows.count() > 4)
        assertEquals("Rows with half a line under the title bar", emptyList<Int>(), inkedRows(rows))
    }

    @Test
    fun aPageWithNoPanelKeepsTheLineTheReaderScrolledHalfAway() {
        show(DpSize(390.dp, 844.dp), long, next = null)
        val windowTop = passageTop()
        val layout = layoutOfLong()
        ui.onNode(hasScrollAction() and hasAnyDescendant(hasText(long))).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, middleOf(layout, 3)) }
        ui.waitForIdle()

        val rows = windowTop.toInt() + 1 until (textTop() + layout.getLineBottom(3)).toInt() - 1
        assertTrue("The lower half of the line is gone", inkedRows(rows).isNotEmpty())
    }

    private fun passageTop() = ui.onNode(hasScrollAction() and hasAnyDescendant(hasText(long))).fetchSemanticsNode().positionInRoot.y

    private fun textTop() = ui.onNodeWithText(long).fetchSemanticsNode().positionInRoot.y

    private fun middleOf(layout: TextLayoutResult, line: Int) = (layout.getLineTop(line) + layout.getLineBottom(line)) / 2

    private fun layoutOfLong(): TextLayoutResult {
        val found = mutableListOf<TextLayoutResult>()
        ui.onNodeWithText(long).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(found)
        return found.single()
    }

    private fun inkedRows(rows: IntRange): List<Int> {
        val picture = ui.onRoot().captureToImage().toPixelMap()
        // Only as wide as the passage, since the forced window can be narrower than the screen.
        val passage = ui.onNode(hasScrollAction() and hasAnyDescendant(hasText(long))).fetchSemanticsNode()
        val left = passage.positionInRoot.x.toInt()
        val across = left until minOf(left + passage.size.width, picture.width)
        return rows.filter { y -> across.any { x -> picture[x, y] != picture[left, y] } }
    }

    private fun noHalfLine(window: DpSize) {
        holdAWord(window, long, next = null)
        val panelTop = panelTop()
        val found = mutableListOf<TextLayoutResult>()
        ui.onNodeWithText(long).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(found)
        val layout = found.single()
        fun textTop() = ui.onNodeWithText(long).fetchSemanticsNode().positionInRoot.y
        fun middle(line: Int) = textTop() + (layout.getLineTop(line) + layout.getLineBottom(line)) / 2

        // Scrolls until the panel begins at the middle of a line, which is the worst place for it.
        val line = (0 until layout.lineCount).first { middle(it) >= panelTop }
        val passage = ui.onNode(hasScrollAction() and hasAnyDescendant(hasText(long)))
        val by = middle(line) - panelTop
        passage.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, by) }
        ui.waitForIdle()

        val viewTop = passage.fetchSemanticsNode().positionInRoot.y
        val from = (textTop() + layout.getLineTop(line) - viewTop).toInt() + 1
        val to = (panelTop - viewTop).toInt() - 1
        assertTrue("The scroll did not reach the line", to - from > 4)
        val picture = passage.captureToImage().toPixelMap()
        val inked = (from until to).filter { y -> (0 until picture.width).any { x -> picture[x, y] != picture[0, y] } }
        assertEquals("Rows with half a line above the panel", emptyList<Int>(), inked)
    }

    private fun panelTop(): Float {
        val name = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.fan_panel)
        return ui.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, name)).fetchSemanticsNode().positionInRoot.y
    }

    private fun holdAWord(window: DpSize, passage: String, next: String?, low: Boolean = false, beforeTheHold: () -> Unit = {}) {
        show(window, passage, next)
        beforeTheHold()
        val visible = ui.onNode(hasScrollAction() and hasAnyDescendant(hasText(passage))).fetchSemanticsNode().size.height
        ui.onNodeWithText(passage).performTouchInput { longClick(percentOffset(0.1f, 0f).copy(y = if (low) visible * 0.9f else 12f * density)) }
        val copy = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.reader_copy)
        ui.waitUntil(5_000) { ui.onAllNodesWithText(copy).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }

    private fun show(window: DpSize, passage: String, next: String?) {
        // Only words with their place in the book have bounds, and the page moves up by those.
        fun slide(text: String): TextSlide {
            val spans = Regex("\\w+").findAll(text).mapIndexed { i, word -> SourceWordSpan(i, word.range.first, word.range.last + 1) }.toList()
            return TextSlide(listOf(TextParagraph(text, source = TextParagraphSource(0, 0, 0, text.length, spans))), 0, spans.size)
        }
        val state = TextReaderState.Ready(
            bookId = "a".repeat(64), bookTitle = "Harbor Notes",
            chapters = listOf(TextChapter(0, "Harbor", 0, 1_000, "section-0.json")), chapterIndex = 0,
            previous = null, current = slide(passage), next = next?.let(::slide), canGoBack = false, canGoForward = true,
            settings = ReaderSettings(), isPreview = false,
        )
        ui.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(window)) {
                val real = LocalWindowInfo.current
                val forced = with(LocalDensity.current) { IntSize(window.width.roundToPx(), window.height.roundToPx()) }
                val info = remember(real, forced) { object : WindowInfo by real { override val containerSize = forced } }
                CompositionLocalProvider(LocalWindowInfo provides info) {
                    MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                        TextReaderScreen(
                            state = state, onClose = {}, onPrevious = {}, onNext = {}, onChapter = {}, onSettings = {},
                            onResumeHere = {}, onReturnToPlace = {},
                        )
                    }
                }
            }
        }
    }
}
