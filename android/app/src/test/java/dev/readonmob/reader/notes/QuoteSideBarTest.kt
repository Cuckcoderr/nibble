package dev.readonmob.reader.notes

import dev.readonmob.reader.AndroidHostTest
import org.junit.experimental.categories.Category
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.Bar
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.SideBarWindow
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val PICTURE = "were. Lanterns by the River, A. Storyteller. Gold on cloth, Terracotta cloth."

/** The quote picture on a phone on its side, with the phone's three buttons at one edge. */
@OptIn(ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class QuoteSideBarTest {
    @get:Rule
    val ui = createComposeRule()

    private var bar by mutableStateOf(Bar.NONE)
    private var keyboard by mutableStateOf(0.dp)
    private var leftHanded by mutableStateOf(false)
    private var draft by mutableStateOf(QuoteCardDraftState.create("were", "Lanterns by the River", "A. Storyteller", defaultDark = false))

    private fun show(size: DpSize = DpSize(832.dp, 384.dp), status: Dp = 24.dp) = ui.setContent {
        SideBarWindow(bar, size = size, status = status, keyboard = keyboard) {
            CompositionLocalProvider(LocalLeftHanded provides leftHanded) {
                // The field asks for the real keyboard, and its opening would take the place of this one.
                InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) {
                    QuoteCardComposerScreen(draft, { draft = it }, {}, { QuoteShareOutcome.ChooserOpened(it.formatPlainText()) })
                }
            }
        }
    }

    private fun bounds(description: String) = ui.onNodeWithContentDescription(description).getUnclippedBoundsInRoot()

    @Test
    fun theTitleBarStandsStillBesideTheBarAndTheCardIsInTheMiddle() {
        show()
        for ((side, start, end) in listOf(Triple(Bar.NONE, 0f, 832f), Triple(Bar.LEFT, 48f, 832f), Triple(Bar.RIGHT, 0f, 784f))) {
            bar = side
            ui.waitForIdle()
            assertEquals("The cross with the bar $side", start + 10f, bounds("Close").left.value, 1f)
            assertEquals("The cross with the bar $side", 47f, bounds("Close").top.value, 1f)
            val card = bounds(PICTURE)
            assertEquals("The card with the bar $side", (start + end) / 2, (card.left + card.right).value / 2, 1f)
            assertTrue(bounds("Next look: Beside the book").right.value <= end + 0.5f)
            for (name in listOf("Tall", "Edit the words")) {
                val left = ui.onNodeWithText(name).getUnclippedBoundsInRoot().left.value
                assertTrue("$name starts at $left with the bar $side", left >= start)
            }

            ui.onNodeWithText("Edit the words").performScrollTo()
            ui.waitForIdle()
            assertEquals("The cross after a scroll", 47f, bounds("Close").top.value, 1f)
        }
    }

    @Test
    fun uprightTheTitleBarKeepsItsPlace() {
        show(size = DpSize(390.dp, 844.dp))
        assertEquals(10f, bounds("Close").left.value, 1f)
        assertEquals(47f, bounds("Close").top.value, 1f)
    }

    @Test
    fun theTypedLineStaysAboveTheKeyboardWithTheBarOnTheRight() = typedLineStaysInView(Bar.RIGHT, left = false)

    @Test
    fun theTypedLineStaysAboveTheKeyboardWithTheBarOnTheLeft() = typedLineStaysInView(Bar.LEFT, left = true)

    private fun typedLineStaysInView(side: Bar, left: Boolean) {
        bar = side
        leftHanded = left
        show()
        ui.onAllNodesWithText("Edit the words").onLast().performScrollTo().performClick()
        // As on a phone, the tap comes first and the keyboard rises after it.
        ui.onNodeWithTag(QUOTE_EXCERPT_EDITOR_TAG).performClick()
        ui.waitForIdle()
        keyboard = 200.dp
        ui.waitForIdle()
        assertLineInView("when the keyboard rises")

        ui.onNodeWithTag(QUOTE_EXCERPT_EDITOR_TAG).performTextInput("Again. ")
        ui.waitForIdle()
        assertLineInView("after typing")
    }

    /** The words are one line. It starts 24 dp under the field's top: 8 for the label and 16 of padding. */
    private fun assertLineInView(moment: String) {
        val field = ui.onNodeWithTag(QUOTE_EXCERPT_EDITOR_TAG)
        val text = mutableListOf<TextLayoutResult>().also { found ->
            field.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(found) }
        }.single()
        val top = field.getUnclippedBoundsInRoot().top + 24.dp
        val bottom = top + with(text.layoutInput.density) { text.getCursorRect(text.layoutInput.text.length).height.toDp() }
        val done = ui.onNodeWithText("Done").getUnclippedBoundsInRoot()
        assertTrue("The line is at $top to $bottom and Done starts at ${done.top} $moment", bottom <= done.top + 1.dp)
        assertTrue("The line starts at $top $moment", top >= 24.dp)
    }
}
