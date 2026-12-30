package dev.readonmob.reader.notes

import android.view.KeyEvent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class QuoteCardComposerTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun composerSwitchesLooksWithoutGestureChangesSwatchShapeEditsWordsAndShares() {
        var draft by mutableStateOf(
            QuoteCardDraftState.create(
                excerpt = "The lantern stayed lit beside the river until dawn.",
                bookTitle = "Lanterns by the River",
                bookAuthor = "A. Storyteller",
                defaultDark = false,
            ),
        )
        var sharedSpec: QuoteCardSpec? = null
        var dismissed = false

        composeRule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides 0f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    QuoteCardComposerScreen(
                        draft = draft,
                        onDraftChange = { draft = it },
                        onDismiss = { dismissed = true },
                        onShare = { spec ->
                            sharedSpec = spec
                            QuoteShareOutcome.ChooserOpened(spec.formatPlainText())
                        },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        // Gold on cloth, Terracotta, Tall are selected by default, preview renders, and Share is enabled.
        composeRule.onNodeWithText("Quote picture").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(
            "The lantern stayed lit beside the river until dawn. Lanterns by the River, A. Storyteller. Gold on cloth, Terracotta cloth.",
        ).assertIsDisplayed()
        composeRule.onNodeWithText("Tall").assertIsSelected().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Square").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Story").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithContentDescription("Terracotta cloth").assertIsSelected().assertHeightIsAtLeast(48.dp)

        // Plain tap alternative switches from Gold on cloth to Beside the book, then Marked by you.
        composeRule.onNodeWithContentDescription("Next look: Beside the book").performClick()
        composeRule.waitForIdle()
        assertEquals(QuoteCardLook.BOOK, draft.look)
        composeRule.onNodeWithContentDescription("Charcoal background").performClick()
        composeRule.waitForIdle()
        assertEquals(1, draft.bookSwatch)

        // Switch shape to Story.
        composeRule.onNodeWithText("Story").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription(
            "The lantern stayed lit beside the river until dawn. Lanterns by the River, A. Storyteller. Beside the book, Charcoal background.",
        ).assertIsDisplayed()

        // Edit the words panel uses TextFieldState, preserves original excerpt, and toggles brand credit.
        composeRule.onNodeWithText("Edit the words").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNode(isHeading() and hasText("Edit the words")).assertIsDisplayed()
        val field = composeRule.onNodeWithTag(QUOTE_EXCERPT_EDITOR_TAG)
        field.performTextClearance()
        field.performTextInput("The lantern stayed lit.")
        composeRule.onNodeWithText("Show “Nibble” on the picture").performClick()
        composeRule.onNodeWithText("Done").performClick()
        composeRule.waitForIdle()

        assertEquals("The lantern stayed lit.", draft.draftExcerpt)
        assertEquals("The lantern stayed lit beside the river until dawn.", draft.originalExcerpt)
        assertEquals(true, draft.includeBrandCredit)

        // Share opens the sheet only on an explicit tap, without an extra confirmation.
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("Share") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Share").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertNotNull(sharedSpec)
        assertEquals(QuoteCardFormat.STORY, sharedSpec?.format)
        assertEquals(QuoteCardLook.BOOK, sharedSpec?.look)
        assertEquals(1, sharedSpec?.swatchIndex)
        assertEquals(true, sharedSpec?.includeBrandCredit)
        assertEquals("The lantern stayed lit.", sharedSpec?.excerpt)
        assertEquals("Lanterns by the River", sharedSpec?.bookTitle)
        assertEquals("A. Storyteller", sharedSpec?.bookAuthor)
        composeRule.onNodeWithText("Share sheet opened.").assertDoesNotExist()

        // Close button dismisses composer cleanly.
        composeRule.onNodeWithContentDescription("Close").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun backKeepsTheTypedWordsAndOnlyCancelThrowsThemAway() {
        var draft by mutableStateOf(QuoteCardDraftState.create("The lantern stayed lit.", "Lanterns by the River", "A. Storyteller", defaultDark = false))
        composeRule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides 0f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    QuoteCardComposerScreen(draft, { draft = it }, {}, { QuoteShareOutcome.ChooserOpened(it.formatPlainText()) })
                }
            }
        }
        fun open() = composeRule.onNodeWithText("Edit the words").performScrollTo().performClick()
        fun editors() = composeRule.onAllNodesWithTag(QUOTE_EXCERPT_EDITOR_TAG).fetchSemanticsNodes().size
        open()
        composeRule.onNodeWithTag(QUOTE_EXCERPT_EDITOR_TAG).performClick()
        composeRule.onNodeWithTag(QUOTE_EXCERPT_EDITOR_TAG).performTextInput(" Until dawn.")
        // The first Back may only close the keyboard.
        composeRule.waitUntil(10_000) {
            if (editors() > 0) InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            composeRule.waitForIdle()
            editors() == 0
        }
        assertTrue(draft.draftExcerpt, "Until dawn." in draft.draftExcerpt)
        val kept = draft.draftExcerpt

        open()
        composeRule.onNodeWithTag(QUOTE_EXCERPT_EDITOR_TAG).performTextClearance()
        composeRule.onNodeWithTag(QUOTE_EXCERPT_EDITOR_TAG).performTextInput("Thrown away")
        composeRule.onNodeWithText("Cancel").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(0, editors())
        assertEquals(kept, draft.draftExcerpt)
    }
}
