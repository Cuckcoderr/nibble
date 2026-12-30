package dev.readonmob.reader.notes

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick

/** The color square of a note. A tap on it opens the wheel, or the list on a phone on its side and with large text. */
internal fun ComposeTestRule.noteColor(): SemanticsNodeInteraction = onNode(hasContentDescription("Category, ", substring = true))

/** The list of categories with the kept words. The wheel leads to it with More. Each step waits out a double tap. */
internal fun ComposeTestRule.openNoteChoices() {
    noteColor().performClick()
    mainClock.advanceTimeBy(1_000)
    waitForIdle()
    if (onAllNodesWithText("More").fetchSemanticsNodes().isNotEmpty()) {
        onNodeWithText("More").performClick()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
    }
}
