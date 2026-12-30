package dev.readonmob.reader

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.appearance.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class SharedControlsSemanticsTest : SharedControlsFixture() {
    @Test
    fun bottomBarShowsFiveWholeWordsAtEveryTextSize() {
        var scale by mutableStateOf(1f)
        var selected by mutableStateOf(AppDestination.LIBRARY)
        rule.setContent {
            Phone(textScale = scale) { ReaderBottomNav(navTabs, selected, { selected = it }) }
        }
        for (size in listOf(1f, 1.3f, 2f)) {
            scale = size
            rule.waitForIdle()
            var right = 0f
            for (word in words) {
                val node = rule.onNodeWithText(word).assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
                val bounds = node.getUnclippedBoundsInRoot()
                assertEquals("Touch areas meet at $word, $size", right, bounds.left.value, 1.5f)
                right = bounds.right.value
            }
            assertEquals("The bar fills 360 dp at $size", 360f, right, 1.5f)
        }
        rule.onNodeWithText("Books").assertIsSelected()
        rule.onNodeWithText("Search").assertIsNotSelected().performClick().assertIsSelected()
    }

    @Test
    fun roundEndTabsExposeSelectionAndScrollWhenTheyDoNotFit() {
        var selected by mutableStateOf("Reading")
        val names = listOf("Reading", "Library", "Highlights", "Starred notes")
        rule.setContent {
            Phone(textScale = 1.3f) { RoundEndTabs(names.map { it to it }, selected, { selected = it }) }
        }
        rule.onNodeWithText("Reading").assertIsSelected().assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        rule.onNodeWithText("Starred notes").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
        rule.onNodeWithText("Reading").assertIsNotSelected()
    }

    @Test
    fun panelClosesWithBackThenReturnsFocusToItsOpener() {
        var open by mutableStateOf(false)
        var closed = 0
        val opener = FocusRequester()
        lateinit var input: InputModeManager
        lateinit var back: OnBackPressedDispatcher
        rule.setContent {
            input = LocalInputModeManager.current
            back = requireNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            Phone {
                ReaderPanelHost(
                    open = open,
                    title = "Filter",
                    onClose = { open = false; closed++ },
                    opener = opener,
                    panel = {
                        repeat(30) { Text("Choice $it", Modifier.clickable { }) }
                    },
                ) {
                    ActionTextButton("Open filter", { open = true }, Modifier.focusRequester(opener))
                }
            }
        }
        rule.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        rule.onNodeWithText("Open filter").performClick()
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Filter")).assertIsDisplayed()
        rule.onAllNodesWithText("Open filter").assertCountEquals(0)
        rule.onNodeWithText("Choice 29").performScrollTo().assertIsDisplayed()

        rule.runOnIdle { back.onBackPressed() }
        rule.waitForIdle()
        assertEquals(1, closed)
        rule.onAllNodesWithText("Choice 0").assertCountEquals(0)
        rule.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        rule.onNodeWithText("Open filter").assertIsDisplayed()
        if (rule.runOnIdle { input.inputMode } == InputMode.Keyboard) rule.onNodeWithText("Open filter").assertIsFocused()
    }

    @Test
    fun panelWithoutDimmingLeavesTheScreenInUse() {
        var used = 0
        var count by mutableIntStateOf(0)
        rule.setContent {
            Phone {
                ReaderPanelHost(true, "Adding a book", { }, panel = { Text("Adding $count") }, dims = false) {
                    ActionTextButton("Keep reading", { used++ })
                }
            }
        }
        rule.onNodeWithText("Keep reading").performClick()
        count = 3
        rule.onNodeWithText("Adding 3").assertIsDisplayed()
        assertEquals(1, used)
    }

    @Test
    fun cornerStandsBesidePhoneButtonsAtItsSide() {
        var leftHanded by mutableStateOf(false)
        var saved = 0
        rule.setContent {
            Phone {
                GlassButton(
                    icon = ReaderIcon.CHECK,
                    label = "Save",
                    onClick = { saved++ },
                    modifier = Modifier.align(corner(leftHanded)),
                    leftHanded = leftHanded,
                    insets = if (leftHanded) WindowInsets(left = 48.dp) else WindowInsets(right = 48.dp),
                )
            }
        }
        for (left in listOf(false, true)) {
            leftHanded = left
            saved = 0
            rule.waitForIdle()
            val word = rule.onNodeWithText("Save").getUnclippedBoundsInRoot()
            if (left) assertTrue("The word stands under the bar: $word", word.left >= 48.dp)
            else assertTrue("The word stands under the bar: $word", word.right <= 312.dp)
            rule.onNodeWithText("Save").performTouchInput {
                click(center)
            }
            assertEquals("A touch beside the bar", 1, saved)
        }
    }

    @Test
    fun theGlassButtonIsRoundWaitsAndLeavesTheScreenBesideItInUse() {
        var leftHanded by mutableStateOf(false)
        var enabled by mutableStateOf(false)
        var saved = 0
        var behind = 0
        rule.setContent {
            Phone(textScale = 2f) {
                Box(Modifier.fillMaxSize().clickable { behind++ })
                GlassButton(ReaderIcon.CHECK, "Save", { saved++ }, Modifier.align(corner(leftHanded)), leftHanded, enabled, noInsets)
            }
        }
        rule.onNodeWithText("Save").assertIsNotEnabled().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).performClick()
        assertEquals(0, saved)
        enabled = true
        for (left in listOf(false, true)) {
            leftHanded = left
            saved = 0
            behind = 0
            rule.waitForIdle()
            val button = rule.onNodeWithText("Save").getUnclippedBoundsInRoot()
            assertEquals("The same size with large text", 60f, button.width.value, 1f)
            assertEquals(60f, button.height.value, 1f)
            assertEquals(if (left) 20f else 280f, button.left.value, 1f)
            assertEquals(536f, button.bottom.value, 1f)
            rule.onNodeWithText("Save").performTouchInput { click(center) }
            rule.onNodeWithTag("phone").performTouchInput { click(Offset(if (left) width * 0.9f else width * 0.1f, height * 0.9f)) }
            assertEquals(1 to 1, saved to behind)
        }
    }

    /** The shared controls together, in every color mode, for both hands and with larger text. */
    @Test
    fun sampleScreenInEveryMode() {
        var theme by mutableStateOf(AppTheme.LIGHT)
        var leftHanded by mutableStateOf(false)
        var scale by mutableStateOf(1f)
        rule.setContent {
            Phone(textScale = scale, theme = theme) {
                ReaderPanelHost(
                    open = true,
                    title = "Sample",
                    onClose = { },
                    dims = false,
                    leftHanded = leftHanded,
                    insets = noInsets,
                    panel = {
                        Text("Choose a book", style = ReaderType.title(16.sp, 22.sp))
                        Box(Modifier.size(1.dp, 110.dp))
                    },
                ) {
                    Column {
                        RoundEndTabs(listOf(0 to "Reading", 1 to "Library"), 0, { }, Modifier.padding(start = 22.dp, top = 12.dp))
                        ReaderBottomNav(navTabs, AppDestination.LIBRARY, { })
                        Box(Modifier.width(360.dp).padding(top = 12.dp)) {
                            EdgeAction("Choose a file", { }, Modifier.align(corner(leftHanded)), leftHanded)
                        }
                        Box(Modifier.width(360.dp).padding(top = 12.dp)) {
                            GlassButton(ReaderIcon.CHECK, "Save", { }, Modifier.align(corner(!leftHanded)), !leftHanded, enabled = false, insets = noInsets)
                        }
                    }
                }
                GlassButton(ReaderIcon.CHECK, "Apply", { }, Modifier.align(corner(leftHanded)), leftHanded, insets = noInsets)
            }
        }
        for (mode in AppTheme.entries) {
            theme = mode
            leftHanded = mode == AppTheme.DARK
            scale = if (mode == AppTheme.CREAM) 1.3f else 1f
            rule.waitForIdle()
            rule.onNodeWithText("Apply").assertIsDisplayed()
        }
    }
}
