package dev.readonmob.reader

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class ReaderChromeAndMotionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val fiveTabs = listOf(
        BottomNavTab("library", R.string.nav_library, ReaderIcon.BOOK),
        BottomNavTab("notes", R.string.nav_notes, ReaderIcon.NOTE),
        BottomNavTab("journal", R.string.nav_journal, ReaderIcon.JOURNAL),
        BottomNavTab("search", R.string.nav_search, ReaderIcon.SEARCH),
        BottomNavTab("profile", R.string.nav_profile, ReaderIcon.PERSON),
    )

    @Test
    fun sharedControlsMeetTouchTargetsAndExposeTalkBackSemantics() {
        var backClicks = 0
        var disabledClicks = 0
        var bookmarked by mutableStateOf(false)
        var starred by mutableStateOf(false)
        var checked by mutableStateOf(false)
        var selectedTab by mutableStateOf("library")

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    BackBar(
                        backLabel = "Back",
                        onBack = { backClicks++ },
                        trailingLabel = "Done",
                        onTrailing = {},
                    )
                    ActionTextButton(
                        label = "Locked",
                        onClick = { disabledClicks++ },
                        primaryFilled = true,
                        enabled = false,
                    )
                    PrimaryWideButton(label = "Read", onClick = {})
                    ReaderIconButton(
                        icon = ReaderIcon.BOOKMARK,
                        contentDescription = if (bookmarked) "Bookmarked" else "Bookmark",
                        filled = bookmarked,
                        stateDescription = if (bookmarked) "Saved" else "Not saved",
                        onClick = { bookmarked = !bookmarked },
                    )
                    ReaderIconButton(
                        icon = ReaderIcon.STAR,
                        contentDescription = if (starred) "Starred" else "Star",
                        filled = starred,
                        onClick = { starred = !starred },
                    )
                    ReaderCheckboxRow(
                        label = "Include EPUB files",
                        checked = checked,
                        onToggle = { checked = !checked },
                        minHeight = 36.dp,
                    )
                    ReaderCheckboxRow(
                        label = "Disabled option",
                        checked = true,
                        onToggle = { disabledClicks++ },
                        enabled = false,
                    )
                    ReaderBottomNav(
                        tabs = fiveTabs,
                        selected = selectedTab,
                        onSelect = { selectedTab = it },
                    )
                }
            }
        }

        // Minimum 48x48 dp touch targets on short and compact controls.
        composeRule.onNodeWithText("Back").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Read").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithContentDescription("Bookmark")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // Disabled state exposed and blocks clicks.
        composeRule.onNodeWithText("Locked").assertIsNotEnabled().performClick()
        composeRule.onNodeWithText("Disabled option").assertIsNotEnabled().assertIsOn().performClick()
        assertEquals(0, disabledClicks)

        // Checkbox row exposes ToggleableState for TalkBack and enforces >= 48 dp height.
        composeRule.onNodeWithText("Include EPUB files")
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .assertIsOff()
            .performClick()
        composeRule.onNodeWithText("Include EPUB files").assertIsOn()
        assertTrue(checked)

        // Back button, bookmark, and rapid star toggles follow committed state cleanly.
        composeRule.onNodeWithText("Back").performClick()
        assertEquals(1, backClicks)

        composeRule.onNodeWithContentDescription("Bookmark")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Not saved"))
            .performClick()
        composeRule.onNodeWithContentDescription("Bookmarked")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Saved"))

        composeRule.onNodeWithContentDescription("Star").performClick()
        composeRule.onNodeWithContentDescription("Starred").performClick()
        composeRule.onNodeWithContentDescription("Star").assertIsDisplayed()
        assertFalse(starred)

        // Bottom nav exposes all 5 labels, tab selection state, and 48 dp touch targets.
        composeRule.onNodeWithText("Books").assertIsSelected().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Notes").assertIsNotSelected().performClick()
        composeRule.onNodeWithText("Notes").assertIsSelected()
        composeRule.onNodeWithText("Journal").assertIsDisplayed()
        composeRule.onNodeWithText("Search").assertIsDisplayed()
        composeRule.onNodeWithText("Profile").assertIsDisplayed()
        assertEquals("notes", selectedTab)
    }

    @Test
    fun responsiveHeadersAndBottomNavStayReadableAtLargeFontScale() {
        var selectedTab by mutableStateOf("library")
        composeRule.setContent {
            val baseConfig = LocalConfiguration.current
            val largeConfig = remember(baseConfig) {
                Configuration(baseConfig).apply { fontScale = 1.5f }
            }
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalConfiguration provides largeConfig,
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    Column(Modifier.width(360.dp)) {
                        BackBar(
                            backLabel = "Book details",
                            onBack = {},
                            trailingLabel = "Save shelves",
                            onTrailing = {},
                        )
                        PrimaryWideButton(
                            label = "Return to my saved reading place",
                            onClick = {},
                        )
                        ReaderBottomNav(
                            tabs = fiveTabs,
                            selected = selectedTab,
                            onSelect = { selectedTab = it },
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithText("Book details").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Save shelves").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("Return to my saved reading place").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        for (label in listOf("Books", "Notes", "Journal", "Search", "Profile")) {
            composeRule.onNodeWithText(label).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun readerTabTransitionSwitchesImmediatelyUnderReducedMotionAndPreservesStateOnReselect() {
        var currentTab by mutableStateOf("library")
        var counter by mutableIntStateOf(0)

        composeRule.setContent {
            CompositionLocalProvider(LocalReaderMotionScale provides 0f) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    Column(Modifier.fillMaxWidth()) {
                        AppDestinationTransition(targetState = currentTab, modifier = Modifier.weight(1f)) { tab, _ ->
                            val rememberedTag = remember(tab) { "tab_$tab" }
                            Text("$rememberedTag:$counter")
                        }
                        ReaderBottomNav(
                            tabs = fiveTabs,
                            selected = currentTab,
                            onSelect = { selected ->
                                if (selected == currentTab) counter++
                                currentTab = selected
                            },
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithText("tab_library:0").assertIsDisplayed()

        // Reselecting active tab updates counter without crossfading away or duplicating nodes.
        composeRule.onNodeWithText("Books").performClick()
        composeRule.onNodeWithText("tab_library:1").assertIsDisplayed()

        // Switching under reduced motion applies destination immediately with no lingering old tab.
        composeRule.onNodeWithText("Notes").performClick()
        composeRule.onAllNodesWithText("tab_library:1").assertCountEquals(0)
        composeRule.onNodeWithText("tab_notes:1").assertIsDisplayed()
    }
}
