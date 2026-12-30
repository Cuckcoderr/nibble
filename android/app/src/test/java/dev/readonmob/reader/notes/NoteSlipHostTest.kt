package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class NoteSlipHostTest : NoteSlipFixture() {
    @Test
    fun quoteAndStarHaveSeparateTouchTargets() {
        show {
            NoteSlip(HighlightMarker.SKY, "A gull answered.", null, "Ideas", {},
                signs = SlipSigns(quoted = false, onQuote = {}, onStar = {}))
        }
        val quote = compose.onNodeWithContentDescription("Quote", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val star = compose.onNodeWithContentDescription("Star", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(48f, quote.width.value, 1f)
        assertEquals(48f, star.width.value, 1f)
        assertTrue(quote.right <= star.left)
    }

    /** Turning the phone changes the width, so the slip must look again whether its words fit. */
    @Test
    fun showMoreLeavesWhenAWiderSlipShowsAllWordsAndComesBack() {
        var width by mutableStateOf(200.dp)
        val words = "one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen"
        compose.setContent {
            MaterialTheme {
                Column {
                    Box(Modifier.width(width)) { NoteSlip(HighlightMarker.SKY, words, null, null, onOpen = {}, starred = true) }
                    Box(Modifier.width(width)) { NoteSlip(HighlightMarker.SKY, null, "$words $words", null, onOpen = {}) }
                }
            }
        }
        compose.onAllNodesWithText("Show more").assertCountEquals(2)
        compose.runOnIdle { width = 390.dp }
        compose.onAllNodesWithText("Show more").assertCountEquals(0)
        compose.runOnIdle { width = 200.dp }
        compose.onAllNodesWithText("Show more").assertCountEquals(2)
        compose.onAllNodesWithText("Show more").onFirst().performClick()
        compose.onNodeWithText("Show less").assertExists()
        compose.runOnIdle { width = 390.dp }
        compose.onNodeWithText("Show less").assertDoesNotExist()
    }

    @Test
    fun longWordsAreCutUntilTheReaderAsksForThem() {
        val passage = List(60) { "harbor" }.joinToString(" ")
        val note = List(80) { "lantern" }.joinToString(" ")
        show { NoteSlip(HighlightMarker.HONEY, passage, note, "Ideas", {}, starred = true) }
        assertEquals(4, rows(passage).size)
        assertEquals(6, rows(note).size)
        compose.onNodeWithText("Show more").performClick()
        assertTrue(rows(passage).size > 4 && rows(note).size > 6)
        compose.onNodeWithText("Show less").performClick()
        assertEquals(4, rows(passage).size)
    }

    @Test
    fun theStarStaysWithTheLastWordAtEveryWidth() {
        var width by mutableStateOf(200.dp)
        var passage by mutableStateOf("The old boat lay on its side by the quay till the sun was low.")
        compose.setContent {
            MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                Box(Modifier.width(width)) { NoteSlip(HighlightMarker.SKY, passage, null, null, onOpen = {}, starred = true) }
            }
        }
        /** The widths at which no letter of the last word stands on the line of the star. */
        fun alone(words: String) = (200..340 step 4).filter { at ->
            compose.runOnIdle { width = at.dp }
            val layout = layoutOf("The old boat")
            layout.getLineForOffset(words.length - 1) != layout.getLineForOffset(layout.layoutInput.text.length - 1)
        }

        val short = passage
        assertEquals(emptyList<Int>(), alone(short))
        compose.onNodeWithText("Show more").assertDoesNotExist()
        val joiner = layoutOf("The old boat").getBoundingBox(short.length)
        assertEquals("The joiner moves the star nowhere", 0f, joiner.width, 0.5f)

        compose.runOnIdle { passage = "$short \n" }
        assertEquals("A space and a line break at the end", emptyList<Int>(), alone(short))

        val long = List(5) { short }.joinToString(" ")
        compose.runOnIdle {
            width = 200.dp
            passage = long
        }
        compose.onNodeWithText("Show more").performClick()
        assertEquals("After Show more", emptyList<Int>(), alone(long))
    }

    @Test
    fun shortWordsHaveNoShowMore() {
        show { NoteSlip(HighlightMarker.HONEY, "to take place", null, null, {}) }
        compose.onAllNodesWithText("Show more").assertCountEquals(0)
    }

    @Test
    fun aTapOpensAHoldAsksAndTalkBackHasTheSameActions() {
        val calls = mutableListOf<String>()
        show {
            NoteSlip(
                HighlightMarker.ROSE, "Emma Woodhouse", "Austen tells us who she is.", "Style", { calls += "open" },
                Modifier.testTag("slip"), { calls += "hold" }, listOf(CustomAccessibilityAction("Star") { calls += "star"; true }), starred = true,
            )
        }
        val slip = compose.onNodeWithTag("slip").assertHasClickAction()
        slip.performClick()
        slip.performTouchInput { longClick() }
        val config = slip.fetchSemanticsNode().config
        config[SemanticsActions.CustomActions].single().action()
        assertEquals(listOf("open", "hold", "star"), calls)
        assertEquals("Open passage", config[SemanticsActions.OnClick].label)
        assertEquals("More actions", config[SemanticsActions.OnLongClick].label)
        assertTrue("Starred is read", "Starred" in config.getOrNull(SemanticsProperties.ContentDescription).orEmpty())
        assertEquals(listOf("Emma Woodhouse", "Austen tells us who she is.", "Style"), config[SemanticsProperties.Text].map { it.text.trim { c -> c.isWhitespace() || c == '\u2060' } })
    }

    /** The passages and line breaks of the approved Notes picture, on a slip of its width. */
    @Test
    fun passagesBreakWhereTheApprovedPictureBreaksThem() {
        val drawn = listOf(
            listOf("which he had", "looked forward"),
            listOf("as if it were settled, the", "expedition were bound", "to take place"),
            listOf("Emma Woodhouse,", "handsome, clever,", "and rich"),
            listOf("It is a way I have of", "driving off the spleen"),
            listOf("cutting out pictures", "from the illustrated", "catalogue"),
        )
        show {
            Column {
                drawn.forEach { NoteSlip(HighlightMarker.SKY, it.joinToString(" "), null, null, null) }
            }
        }
        assertEquals(drawn, drawn.map { rows(it.joinToString(" ")) })
    }

    private fun layoutOf(words: String): TextLayoutResult {
        val found = mutableListOf<TextLayoutResult>()
        val node = compose.onNodeWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNode()
        node.config[SemanticsActions.GetTextLayoutResult].action!!(found)
        return found.single()
    }

    private fun rows(words: String): List<String> {
        val layout = layoutOf(words)
        return (0 until layout.lineCount).map { layout.layoutInput.text.substring(layout.getLineStart(it), layout.getLineEnd(it, true)).trim() }
    }
}
