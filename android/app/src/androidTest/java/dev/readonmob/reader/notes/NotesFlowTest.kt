package dev.readonmob.reader.notes

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.data.CategoryRules
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class NotesFlowTest : NotesFlowFixture() {
    /** A reader with a keyboard or a switch goes on from the place where the panel was opened. */
    @Test
    fun focusReturnsToTheButtonOrTheSlipThatOpenedAPanel() {
        val phone = InstrumentationRegistry.getInstrumentation()
        phone.setInTouchMode(false)
        try {
            show()
            compose.onNodeWithContentDescription("Filter notes").performSemanticsAction(SemanticsActions.OnClick)
            waitFor("Choose a book")
            pressBack()
            waitFor("Choose a book", there = false)
            compose.onNodeWithContentDescription("Filter notes").assertIsFocused()

            openPanelOf("The wall is wet.")
            pressBack()
            waitFor("Quote picture", there = false)
            compose.onNode(hasText("The wall is wet.", substring = true) and isFocusable()).assertIsFocused()
        } finally {
            phone.setInTouchMode(true)
        }
    }

    @Test
    fun categoriesOfOneBookCanBeRenamedAddedAndDeleted() {
        show()
        compose.onNodeWithContentDescription("Filter notes").performClick()
        compose.onNodeWithContentDescription("The sea wall, Ada Moss").performClick()
        compose.onNode(hasScrollToNodeAction() and hasAnyDescendant(hasText("Ideas")) and hasAnyDescendant(hasText("People")) and !hasAnyDescendant(hasText("passage", substring = true))).performScrollToKey("edit categories")
        compose.onNodeWithText("Edit categories").performClick()
        compose.onNodeWithText("Categories in The sea wall").assertIsDisplayed()

        compose.onNodeWithContentDescription("Rename Ideas").performClick()
        compose.onNodeWithContentDescription("Category name").performTextInput(" and tides")
        compose.onNodeWithText("Save").performClick()
        waitFor("Ideas and tides")
        assertEquals("Another book keeps its name", "Ideas", runBlocking { notes.categories.forBook(hill.id) }.first().name)

        compose.onNodeWithText("Add a category").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Category name").performTextInput("People")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        waitFor("This list already has that name.")
        compose.onNodeWithText("Cancel").performScrollTo().performClick()

        compose.onNodeWithContentDescription("Delete Ideas and tides").performScrollTo().performClick()
        compose.onNodeWithText("Where should everything in Ideas and tides go?").assertIsDisplayed()
        compose.onNode(hasText("Habits") and hasClickAction()).performClick()
        compose.waitUntil(8_000) { stored("n-quote")?.categoryId == CategoryRules.starting[1].id }
        pressBack()
        compose.onNodeWithText("Quotes only").assertIsDisplayed()
        pressBack()
        waitFor("Category deleted.")
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil(8_000) { stored("n-quote")?.categoryId == ideas.id }
    }

    @Test
    fun talkBackOpensTheNoteAndTheQuotePicture() {
        show()
        compose.runOnIdle { named("The wall is wet.").first { it.label == "Quote picture" }.action() }
        waitFor("Edit the words")
        pressBackInDialog("Edit the words")
        compose.runOnIdle { named("The road is steep.").first { it.label == "Edit note" }.action() }
        compose.noteColor().assertExists()
    }

    private fun pressBackInDialog(text: String) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        waitFor(text, there = false)
    }
}
