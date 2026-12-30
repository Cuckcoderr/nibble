package dev.readonmob.reader.notes

import android.content.res.Configuration
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class QuoteCardComposerHostTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun overflowDisablesShareOffersTallerFormatAndAllowsManualShortening() {
        val veryLongQuote = List(20) { "At the harbor, a beacon turned." }.joinToString("\n")
        var draft by mutableStateOf(
            QuoteCardDraftState.create(
                excerpt = veryLongQuote,
                bookTitle = "Harbor Chronicles",
                bookAuthor = "E. Mariner",
                defaultDark = false,
            ).copy(format = QuoteCardFormat.SQUARE, look = QuoteCardLook.MARKED),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides 0f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    QuoteCardComposerScreen(
                        draft = draft,
                        onDraftChange = { draft = it },
                        onDismiss = {},
                        onShare = { QuoteShareOutcome.ChooserOpened(it.formatPlainText()) },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Use Story").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Share").assertIsNotEnabled()
        composeRule.onNodeWithText(
            "These words don’t fit the Square shape. Try Story, or use fewer words.",
        ).performScrollTo().assertIsDisplayed()

        // Switching to Story resolves the fit and re-enables Share.
        composeRule.onNodeWithText("Use Story").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(QuoteCardFormat.STORY, draft.format)
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Making the picture…").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithText("Share").assertIsEnabled()
    }

    @Test
    fun systemBackLargeFontScaleAndLeftHandKeepControlsReachable() {
        var backDispatcher: OnBackPressedDispatcher? = null
        var dismissed = false
        var draft by mutableStateOf(
            QuoteCardDraftState.create(
                excerpt = "A quiet sentence in large system text.",
                bookTitle = "Evening Pages",
                bookAuthor = null,
                defaultDark = true,
            ),
        )

        composeRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            val baseConfig = LocalConfiguration.current
            val largeConfig = remember(baseConfig) {
                Configuration(baseConfig).apply { fontScale = 1.3f }
            }
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReaderMotionScale provides 0f,
                LocalLeftHanded provides true,
                LocalConfiguration provides largeConfig,
                LocalDensity provides Density(baseDensity.density, fontScale = 1.3f),
            ) {
                MaterialTheme(colorScheme = readerColorScheme(dark = true)) {
                    QuoteCardComposerScreen(
                        draft = draft,
                        onDraftChange = { draft = it },
                        onDismiss = { dismissed = true },
                        onShare = { QuoteShareOutcome.ChooserOpened(it.formatPlainText()) },
                    )
                }
            }
        }

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("Share") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Share").assertIsEnabled().assertHeightIsAtLeast(48.dp)
        composeRule.runOnUiThread { backDispatcher?.onBackPressed() }
        composeRule.waitForIdle()
        assertTrue(dismissed)
    }
}
