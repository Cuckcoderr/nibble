package dev.readonmob.reader

import androidx.compose.foundation.layout.size
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.text.TextReaderState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class CoverMotionTest : ClosingCoverFixture() {
    /** A book that is not in view has no place to come from. */
    @Test
    fun aBookOutsideTheScreenOpensWithoutTheMovement() {
        onShelf = false
        state = TextReaderState.Closed
        show()
        rule.runOnUiThread { cover.openOver("b1"); state = ready }
        rule.waitForIdle()
        assertEquals(false, cover.opening)
        rule.onNodeWithText("The lantern lit the stone pier.").assertIsDisplayed()
    }

    @Test
    fun aBookThatIsNotInViewStillCloses() {
        onShelf = false
        show()
        swipe(right = true)
        assertEquals(1, closed)
        rule.onNodeWithText("The shelf").assertIsDisplayed()
    }

    @Test
    fun withoutAnimationsTheShelfShowsAtOnce() {
        show(speed = 0f)
        swipe(right = false)
        assertEquals("Only to the right", 0, closed)
        swipe(right = true)
        assertEquals(1, closed)
        assertEquals(1, rule.onAllNodesWithText("The shelf").fetchSemanticsNodes().size)
    }
}
