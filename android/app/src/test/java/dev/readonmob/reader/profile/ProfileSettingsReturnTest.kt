package dev.readonmob.reader.profile

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class ProfileSettingsReturnTest {
    @get:Rule
    val ui = createEmptyComposeRule()

    @Test
    fun profileSettingsWordOpensSettingsAndBackReturnsToSameTab() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            ui.waitUntil(8_000) { ui.onAllNodesWithText("Profile").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Profile").performClick()
            ui.waitUntil(8_000) { ui.onAllNodesWithText("Kept").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Kept").performClick()
            ui.onNodeWithText("Kept").assertIsSelected()

            ui.onNodeWithText("Settings").performClick()
            ui.waitUntil(8_000) { ui.onAllNodesWithText("Reading settings").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Reading settings").assertIsDisplayed()

            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            ui.waitUntil(8_000) { ui.onAllNodesWithText("Kept").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Kept").assertIsSelected()
        }
    }
}
