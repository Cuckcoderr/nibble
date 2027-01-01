package dev.readonmob.reader.text

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class PassageSelectionHostTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aMovingPageTellsWhereTheWordsAreAndRebuildsNothing() {
        val moved = mutableIntStateOf(0)
        var told = 0
        val actions = PassageSelectionActions(
            onTextChanged = {},
            onRangeChanged = {},
            onBoundsChanged = { told++ },
            onAttachNote = { _, _ -> },
            onLookup = { _, _, _ -> },
        )
        val geometry = PassageGeometry()
        composeRule.setContent {
            PassageSelectionHost(emptyList(), geometry, { moved.intValue }, clearToken = 0L, actions = actions) { BasicText("Words") }
        }
        val before = composeRule.runOnIdle { rebuilt() }
        val toldBefore = told

        repeat(5) {
            composeRule.runOnIdle { moved.intValue++ }
            composeRule.waitForIdle()
        }

        assertTrue("The page moved and nobody heard of it", told >= toldBefore + 5)
        assertEquals(before, composeRule.runOnIdle { rebuilt() })
    }

    /** The app closed here. Compose stored the choice itself, and read it again before the new page had a place on the screen. */
    @Test
    fun wordsInTwoParagraphsStayChosenWhenThePhoneTurns() {
        val texts = listOf("The silver lantern.", "The dark harbor.")
        val paragraphs = texts.mapIndexed { index, text ->
            TextParagraph(text, source = TextParagraphSource(0, index, 0, text.length, listOf(SourceWordSpan(index, 0, text.length))))
        }
        val all = mutableLongStateOf(0L)
        var chosen: ExactTextSelection? = null
        var beforeTheTurn: ExactTextSelection? = null
        val actions = PassageSelectionActions(
            onTextChanged = {},
            onRangeChanged = { chosen = it },
            onBoundsChanged = {},
            onAttachNote = { _, _ -> },
            onLookup = { _, _, _ -> },
        )
        val turn = StateRestorationTester(composeRule)
        turn.setContent {
            PassageSelectionHost(
                paragraphs, PassageGeometry(), { 0 }, clearToken = 0L, actions = actions, allToken = all.longValue, startWith = beforeTheTurn,
            ) { Column { texts.forEachIndexed { index, text -> BasicText(PassageSelectionCodec.encodeParagraph(text, index)) } } }
        }
        composeRule.runOnIdle { all.longValue = 1L }
        beforeTheTurn = composeRule.runOnIdle { chosen }
        assertEquals(WordRange(0, 2), beforeTheTurn?.range?.wordRange)

        turn.emulateSavedInstanceStateRestore()

        assertEquals(beforeTheTurn, composeRule.runOnIdle { chosen })
    }

    private fun rebuilt() = Recomposer.runningRecomposers.value.sumOf { it.changeCount }
}
