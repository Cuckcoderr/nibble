package dev.readonmob.reader.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShelfDialogBackTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun manageShelvesCancelAndBackDiscardPendingEdits() {
        val favorites = ShelfEntity("shelf-fav", "Favorites", position = 0, createdAtMillis = 100L)
        val scifi = ShelfEntity("shelf-scifi", "Sci-Fi", position = 1, createdAtMillis = 200L)
        val book = BookEntity("2".repeat(64), "Starlight", "A. Writer", wordCount = 200, importedAtMillis = 10L)

        var open by mutableStateOf(true)
        var committed: Set<String>? = null
        var dismissCount = 0

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = true)) {
                if (open) {
                    ManageShelvesOverlay(
                        book = book,
                        coverFile = null,
                        shelves = listOf(favorites, scifi),
                        selectedIds = setOf(favorites.id),
                        onCreateShelf = {},
                        onDismiss = {
                            dismissCount++
                            open = false
                        },
                        onSave = {
                            committed = it
                            open = false
                        },
                    )
                }
            }
        }

        composeRule.onNodeWithText("Sci-Fi").performClick()
        composeRule.onNodeWithText("Sci-Fi").assertIsOn()
        composeRule.onNodeWithContentDescription("Cancel").performClick()
        assertEquals(1, dismissCount)
        assertNull(committed)

        // Reopening starts fresh from committed memberships.
        composeRule.runOnIdle { open = true }
        composeRule.onNodeWithText("Favorites").assertIsOn()
        composeRule.onNodeWithText("Sci-Fi").assertIsOff()

        composeRule.onNodeWithText("Sci-Fi").performClick()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        composeRule.waitForIdle()
        assertEquals(2, dismissCount)
        assertNull(committed)
    }
}
