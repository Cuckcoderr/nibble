package dev.readonmob.reader.text

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class PassageSwipeTest : PassageNotesFixture() {
    @Test
    fun aSwipeOpensChaptersAndGoesBackAndNeverOpensTheNotes() {
        show()
        val swipe = { compose.onRoot().performTouchInput { swipe(Offset(right * 0.9f, bottom * 0.75f), Offset(right * 0.1f, bottom * 0.75f), 300) }; compose.waitForIdle() }
        swipe()
        waitFor(words, shown = false)
        compose.onNodeWithText("3 on this slide").assertDoesNotExist()
        swipe()
        waitFor(words)
        compose.onNodeWithText("3 on this slide").assertDoesNotExist()
        compose.onNodeWithText("Mark as finished").assertDoesNotExist()
        swipe()
        compose.onRoot().performTouchInput { swipe(Offset(right * 0.1f, bottom * 0.75f), Offset(right * 0.9f, bottom * 0.75f), 300) }
        waitFor(words)

        compose.onNodeWithText("Notes").performClick()
        compose.waitUntil(8_000) { compose.onAllNodesWithTag("category_fan").fetchSemanticsNodes().isNotEmpty() }
    }
}
