package dev.readonmob.reader

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction

internal fun SemanticsNodeInteractionsProvider.booksTab(name: String): SemanticsNodeInteraction =
    onNode(hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

/** The list is offered at the end of All shelves, or on its own while there are no shelves. [tab] is where to end up. */
internal fun SemanticsNodeInteractionsProvider.showBooksAsList(tab: String = "Reading") {
    booksTab("Library").performClick()
    if (onAllNodesWithText("Show as a list").fetchSemanticsNodes().isEmpty()) {
        onNodeWithContentDescription("All shelves").performClick()
        onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Show as a list"))
    }
    onNodeWithText("Show as a list").performClick()
    booksTab(tab).performClick()
}

/** The name of the chapter over an open book leads to them. */
internal fun SemanticsNodeInteractionsProvider.openReadingSettings() {
    onNode(SemanticsMatcher("opens Reading settings") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Reading settings" }).performClick()
}

internal fun SemanticsNodeInteraction.hold(): SemanticsNodeInteraction = performSemanticsAction(SemanticsActions.OnLongClick)

/** Waits for a cover and returns the first edition with that title. */
internal fun ComposeTestRule.cover(title: String): SemanticsNodeInteraction {
    val match = hasContentDescription(title, substring = true)
    waitUntil(15_000) { onAllNodes(match).fetchSemanticsNodes().isNotEmpty() }
    return onAllNodes(match).onFirst()
}
