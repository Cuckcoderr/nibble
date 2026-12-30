package dev.readonmob.reader.text

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableIntStateOf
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

    private fun rebuilt() = Recomposer.runningRecomposers.value.sumOf { it.changeCount }
}
