package dev.readonmob.reader.notes

import dev.readonmob.reader.AndroidHostTest
import org.junit.experimental.categories.Category
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.Bar
import dev.readonmob.reader.SideBarWindow
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.CategoryChange
import dev.readonmob.reader.data.HighlightMarker
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** New note, Category, on a phone on its side. The list shows that more rows follow, and no row lies under the corner. */
@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class NoteCategoriesOnTheSideTest {
    @get:Rule
    val ui = createComposeRule()

    private val names = listOf("Theme", "People", "Style", "Funny")
    private var bar by mutableStateOf(Bar.NONE)
    private var leftHanded by mutableStateOf(false)
    private var page by mutableStateOf(0)
    private var session by mutableStateOf(NoteEditorSessionState.fromNew(ReaderNoteRequest("a".repeat(64), 1, 3, "silver lantern")))
    private var density = 1f

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun everyCategoryAndNewCanBeSeenAndTouchedBesideTheCorner() {
        val categories = names.mapIndexed { i, name -> BookCategory("$i", name, HighlightMarker.entries[i]) }
        val actions = NotePanelActions({ session = it(session) }, {}, {}, {}, {}, { CategoryChange.Missing }, {}, {})
        ui.setContent {
            SideBarWindow(bar, onDensity = { density = it }) {
                val onItsSide = Configuration(LocalConfiguration.current).apply {
                    screenWidthDp = 832
                    screenHeightDp = 384
                }
                CompositionLocalProvider(LocalConfiguration provides onItsSide) {
                    key(page) {
                        InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) {
                            NotePanel(session, categories, "One", dark = false, leftHanded = leftHanded, asksOverlap = false, actions = actions) { _, modifier -> Box(modifier) }
                        }
                    }
                }
            }
        }
        for (hand in listOf(false, true)) for (side in listOf(Bar.LEFT, Bar.RIGHT)) {
            val case = "left hand $hand, bar $side"
            leftHanded = hand
            bar = side
            session = NoteEditorSessionState.fromNew(ReaderNoteRequest("a".repeat(64), 1, 3, "silver lantern"))
            page++
            ui.waitForIdle()
            ui.openNoteChoices()

            val fourth = seen("Funny")
            assertTrue("The fourth row shows ${fourth.height / density}, $case", fourth.height / density >= 24f)

            for (name in names + "+ New") {
                ui.onNodeWithText(name).performScrollTo()
                assertClear(name, case)
            }
            // At rest at its end, nothing that still shows lies under the corner or the bar.
            for (name in listOf("Funny", "+ New")) if (seen(name).height > 0f) assertClear(name, case)
            ui.onNodeWithText("Funny").performScrollTo()
            touch("Funny")
            ui.runOnIdle { assertEquals(case, "3", session.categoryId) }
            ui.onNodeWithText("+ New").performScrollTo()
            touch("+ New")
            ui.onNodeWithText("Add").assertIsDisplayed()
        }
    }

    private fun seen(text: String): Rect {
        ui.waitForIdle()
        return ui.onNodeWithText(text).fetchSemanticsNode().boundsInRoot
    }

    private fun assertClear(name: String, case: String) {
        val row = seen(name)
        val corner = seen("Done")
        val window = ui.onNodeWithTag("window").fetchSemanticsNode().boundsInRoot
        assertTrue("$name is not in view, $case", row.height > 0f)
        assertTrue("$name lies under the corner, $case", if (leftHanded) row.left >= corner.right - 1f else row.right <= corner.left + 1f)
        assertTrue("$name lies under the bar, $case", (row.left - window.left) / density >= if (bar == Bar.LEFT) 47.5f else 0f)
        assertTrue("$name lies under the bar, $case", (row.right - window.left) / density <= if (bar == Bar.RIGHT) 784.5f else 832.5f)
    }

    /** A new page of the panel takes no touch for the time of a double tap. */
    private fun touch(text: String) {
        ui.mainClock.advanceTimeBy(1_000)
        ui.onNodeWithText(text).performClick()
        ui.waitForIdle()
    }
}
