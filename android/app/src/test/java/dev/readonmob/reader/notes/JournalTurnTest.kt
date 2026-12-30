package dev.readonmob.reader.notes

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.readerColorScheme
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/** A page turn must use the pages of the section that is open now, not of one that was open before. */
@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class JournalTurnTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var diary: JournalViewModel
    private val ideas = group("Ideas", 0)
    private val quotes = group("Quotes", 1)

    /** The Journal was last open at the first of two Ideas. The reader then opens the first of two Quotes from Search. */
    @Before
    fun openQuoteFromSearch() {
        diary = JournalViewModel(ApplicationProvider.getApplicationContext())
        diary.navigate(JournalLocation(ideas.section.id, ideas.entries[0].entry.id))
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                JournalScreen(
                    state = JournalUiState(sections = listOf(ideas, quotes)),
                    contentPadding = PaddingValues(),
                    diary = diary,
                    onDeleteEntry = {},
                    onOpenSource = { _, _ -> },
                    focusedEntryId = quotes.entries[0].entry.id,
                    focusToken = 1,
                )
            }
        }
        composeRule.waitUntil(5_000) { diary.coverLoaded }
        composeRule.onNodeWithText("Quotes page 1").assertIsDisplayed()
    }

    private fun group(title: String, position: Int): JournalSectionGroup {
        val section = JournalSectionEntity(UUID.randomUUID().toString(), title, position = position, createdAtMillis = 10)
        val pages = (1..2).map { page ->
            JournalEntryItem(
                JournalEntryEntity(
                    id = UUID.randomUUID().toString(), sectionId = section.id, noteId = null, bookId = null, startWord = null,
                    excerpt = "", reflection = "$title page $page", position = page, createdAtMillis = 20, updatedAtMillis = 20,
                ),
                null, isOrphanedLink = false,
            )
        }
        return JournalSectionGroup(section, pages)
    }

    @Test
    fun nextButtonStaysInTheOpenSection() {
        composeRule.onNodeWithContentDescription("Next entry").performClick()
        assertSecondQuote()
    }

    @Test
    fun talkBackTurnStaysInTheOpenSection() {
        val actions = composeRule.onRoot(useUnmergedTree = true).fetchSemanticsNode()
            .let { root -> generateSequence(listOf(root)) { level -> level.flatMap { it.children }.ifEmpty { null } }.flatten() }
            .mapNotNull { it.config.getOrNull(SemanticsActions.CustomActions) }.flatten().toList()
        val next = actions.filter { it.label.contains("next", ignoreCase = true) }
        assertTrue("The page has one action for the next entry: ${actions.map { it.label }}", next.size == 1)
        composeRule.runOnIdle { next.single().action() }
        assertSecondQuote()
    }

    private fun assertSecondQuote() {
        composeRule.waitForIdle()
        assertEquals(quotes.section.id to quotes.entries[1].entry.id, diary.location.section to diary.location.entry)
        composeRule.onNodeWithText("Quotes page 2").assertIsDisplayed()
    }

    @Test
    fun aSwipeIsLeftToTheTabsAndKeepsTheEntry() {
        composeRule.onNodeWithText("Quotes page 1").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(quotes.entries[0].entry.id, diary.location.entry)
    }
}
