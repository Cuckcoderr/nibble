package dev.readonmob.reader.notes

import dev.readonmob.reader.AndroidHostTest
import org.junit.experimental.categories.Category
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasNoClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.RoundEndTabs
import dev.readonmob.reader.readerColorScheme
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Cancel throws the typed words of a quote away, so Done must be in view beside it while the keyboard is open. */
@OptIn(ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class QuoteWordsAboveKeyboardTest {
    @get:Rule
    val ui = createComposeRule()

    private var draft by mutableStateOf(QuoteCardDraftState.create("The lantern stayed lit.", "Lanterns by the River", "A. Storyteller", defaultDark = false))
    private var leftHanded by mutableStateOf(false)
    private var keyboardTop = 0.dp

    /** The panel with the words, an open keyboard below it and one typed change. */
    private fun editWords(window: DpSize? = null, fontScale: Float = 1f, keyboardHeight: Dp = 290.dp) {
        var arrived = false
        ui.setContent {
            val phone = @Composable {
                BoxWithConstraints {
                    keyboardTop = maxHeight - keyboardHeight
                    val size = Insets.of(0, 0, 0, with(LocalDensity.current) { keyboardHeight.roundToPx() })
                    val keyboard = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), size).setVisible(WindowInsetsCompat.Type.ime(), true).build()
                    DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(keyboard)) {
                        CompositionLocalProvider(LocalReaderMotionScale provides 0f, LocalLeftHanded provides leftHanded) {
                            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                                arrived = WindowInsets.ime.getBottom(LocalDensity.current) == size.bottom
                                // The field asks for the real keyboard, and its opening would take the place of this one.
                                InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) {
                                    QuoteCardComposerScreen(draft, { draft = it }, {}, { QuoteShareOutcome.ChooserOpened(it.formatPlainText()) })
                                }
                            }
                        }
                    }
                }
            }
            if (window == null) phone() else DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(window) then DeviceConfigurationOverride.FontScale(fontScale)) { phone() }
        }
        ui.waitUntil("The keyboard arrives", 5_000) { arrived }
        // A quote that is too long for its picture has the same button on the picture too.
        // The picture arrives later and moves the buttons, so a tap at the old place could miss.
        ui.onAllNodesWithText("Edit the words").onLast().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitUntil("The quote editor opens", 5_000) {
            ui.onAllNodesWithTag(QUOTE_EXCERPT_EDITOR_TAG).fetchSemanticsNodes().size == 1
        }
        ui.onNodeWithTag(QUOTE_EXCERPT_EDITOR_TAG).performTextInput("Until dawn. ")
    }

    @Test
    fun doneStandsAboveTheKeyboardAndKeepsTheWords() {
        editWords()
        val done = ui.onNodeWithText("Done").getUnclippedBoundsInRoot()
        assertTrue("Done ends at ${done.bottom} and the keyboard starts at $keyboardTop", done.bottom <= keyboardTop + 1.dp)
        val cancel = ui.onNodeWithText("Cancel").getUnclippedBoundsInRoot()
        assertTrue("Done starts at ${done.left} and Cancel ends at ${cancel.right}", done.left >= cancel.right)
        ui.onNodeWithText("Done").performClick()
        ui.waitForIdle()
        assertTrue(draft.draftExcerpt, "Until dawn." in draft.draftExcerpt)
    }

    /** Done once covered the start of Cancel for the left hand, after the keyboard was closed. */
    @Test
    fun doneCoversNoPartOfCancelWithoutAKeyboard() {
        editWords(keyboardHeight = 0.dp)

        for (left in listOf(false, true)) {
            leftHanded = left
            ui.waitForIdle()
            val done = ui.onNodeWithText("Done").getUnclippedBoundsInRoot()
            val cancel = ui.onNodeWithText("Cancel").getUnclippedBoundsInRoot()
            val free = if (left) cancel.left >= done.right else cancel.right <= done.left
            assertTrue("Cancel is at ${cancel.left} to ${cancel.right} and Done at ${done.left} to ${done.right}", free)
            // Cancel stands at the edge of the field, as it does with the keyboard.
            val field = ui.onNodeWithTag(QUOTE_EXCERPT_EDITOR_TAG).getUnclippedBoundsInRoot()
            if (left) assertEquals(field.right.value, cancel.right.value, 1f) else assertEquals(field.left.value, cancel.left.value, 1f)
        }
    }

    @Test
    fun theResetStaysFreeOfDoneForBothHands() {
        editWords()

        for (left in listOf(false, true)) {
            leftHanded = left
            ui.waitForIdle()
            val done = ui.onNodeWithText("Done").getUnclippedBoundsInRoot()
            // The row scrolls past the corner, so the control has to keep free of its whole side.
            val control = ui.onNodeWithText("Reset the words").getUnclippedBoundsInRoot()
            val free = if (left) control.left >= done.right else control.right <= done.left
            assertTrue("Reset is at ${control.left} to ${control.right} and Done at ${done.left} to ${done.right}", free)
        }
    }

    @Test
    fun theTypedLineOfALongQuoteStaysAboveDoneForBothHands() {
        draft = longQuote()
        editWords(window = DpSize(320.dp, 568.dp), fontScale = 2f)

        for (left in listOf(false, true)) {
            leftHanded = left
            ui.waitForIdle()
            ui.onNodeWithTag(QUOTE_EXCERPT_EDITOR_TAG).performTextInput("Again. ")
            ui.waitForIdle()
            val field = ui.onNodeWithTag(QUOTE_EXCERPT_EDITOR_TAG)
            val text = mutableListOf<TextLayoutResult>().also { found ->
                field.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(found) }
            }.single()
            assertTrue("The quote has ${text.lineCount} lines", text.lineCount > 6)
            val cursor = text.getCursorRect(text.layoutInput.text.length)
            // The cursor is in the last line, so the field has scrolled to its end. The line ends 16 dp above the field's edge.
            val bottom = field.getUnclippedBoundsInRoot().bottom - 16.dp
            val top = bottom - with(text.layoutInput.density) { cursor.height.toDp() }
            val done = ui.onNodeWithText("Done").getUnclippedBoundsInRoot()
            assertTrue("The typed line is at $top to $bottom and Done starts at ${done.top}", bottom <= done.top + 1.dp)
            assertTrue("The typed line starts at $top", top >= 0.dp)
        }
    }

    @Test
    fun withNormalTextThePanelDoesNotMoveWhileTheReaderTypes() {
        draft = longQuote()
        editWords(window = DpSize(390.dp, 844.dp))
        ui.waitForIdle()

        // The panel takes nine tenths of the screen and its title stands 28 dp below the panel's top, so nothing has scrolled.
        val title = ui.onNode(hasText("Edit the words") and hasNoClickAction()).getUnclippedBoundsInRoot()
        assertEquals(112.4f, title.top.value, 2f)
        val field = ui.onNodeWithTag(QUOTE_EXCERPT_EDITOR_TAG).getUnclippedBoundsInRoot()
        assertEquals(28f, field.left.value, 1f)
        assertEquals(362f, field.right.value, 1f)
    }

    private fun longQuote() = QuoteCardDraftState.create("The lantern stayed lit. ".repeat(12), "Lanterns by the River", "A. Storyteller", defaultDark = false)

    @Test
    fun aFrameNameWiderThanItsRowStaysWhole() {
        ui.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                Box(Modifier.width(150.dp)) { RoundEndTabs(listOf(0 to "Engraved border", 1 to "None"), 0, {}, small = true, wrap = true) }
            }
        }
        fun layout(name: String) = mutableListOf<TextLayoutResult>().also { found ->
            ui.onNodeWithText(name, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(found) }
        }.single()
        assertEquals(2, layout("Engraved border").lineCount)
        assertFalse(layout("Engraved border").hasVisualOverflow)
        assertEquals(1, layout("None").lineCount)
    }
}
