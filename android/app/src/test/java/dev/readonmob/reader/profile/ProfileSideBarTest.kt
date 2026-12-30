package dev.readonmob.reader.profile

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.Bar
import dev.readonmob.reader.R
import dev.readonmob.reader.SideBarWindow
import dev.readonmob.reader.data.VocabularyEntity
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/** Profile's pages on a phone on its side, with the three buttons at the left or the right edge. */
@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class ProfileSideBarTest {
    @get:Rule
    val ui = createComposeRule()

    private var bar by mutableStateOf(Bar.NONE)
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val today = LocalDate.of(2026, 12, 22).toEpochDay()
    private val data = Progress(today, ZoneOffset.UTC, emptyList(), emptyList(), emptyList(), emptyList(), today * 86_400_000L + 1)
    private val saved = SavedWords(WordCounts.entries(listOf(VocabularyEntity("w", "sanguine", "en", null, "Cheerful and hopeful", null, null, 1L))))
    private val words = WordActions({}, { _, _ -> }, { _, _ -> emptyList() }, { File("/nonexistent") }, { emptyMap() })

    private fun show(page: @Composable () -> Unit) = ui.setContent { SideBarWindow(bar) { page() } }

    private fun left(node: SemanticsNodeInteraction) = node.getUnclippedBoundsInRoot().left.value

    private fun right(node: SemanticsNodeInteraction) = node.getUnclippedBoundsInRoot().right.value

    private fun back() = ui.onNodeWithContentDescription(context.getString(R.string.book_page_back))

    private fun assertStartsBesideTheBar(vararg nodes: () -> SemanticsNodeInteraction) {
        bar = Bar.NONE
        val before = nodes.map { left(it()) }
        bar = Bar.LEFT
        nodes.forEachIndexed { i, node ->
            val start = left(node())
            assertTrue("Node $i starts at $start", start >= 47.5f)
            assertEquals("Node $i moves by the bar, once", before[i] + 48f, start, 1f)
        }
    }

    private fun assertEndsBesideTheBar(node: () -> SemanticsNodeInteraction) {
        bar = Bar.RIGHT
        val end = right(node())
        assertTrue("It ends at $end", end <= 832f - 47.5f)
    }

    @Test
    fun goalsStandBesideTheBar() {
        show { GoalsPage(data, {}, { true }, { File("/nonexistent") }, { emptyMap() }) }
        assertStartsBesideTheBar({ ui.onNodeWithContentDescription("Close") }, { ui.onNodeWithText(context.getString(R.string.goals_title)) })
        assertEndsBesideTheBar { ui.onAllNodesWithContentDescription("Raise to", substring = true).onFirst() }
    }

    @Test
    fun aPaleGoalButtonStillHasAName() {
        show { GoalsPage(data, {}, { true }, { File("/nonexistent") }, { emptyMap() }) }
        val button = hasClickAction() or SemanticsMatcher("is a button") { it.config.getOrNull(SemanticsProperties.Role) == Role.Button }
        val nameless = ui.onAllNodes(button).fetchSemanticsNodes().filter {
            it.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty() && it.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty()
        }
        assertEquals("Buttons without a name", 0, nameless.size)
    }

    @Test
    fun savedWordsStandBesideTheBar() {
        show { WordsPage(saved, {}, words) }
        assertStartsBesideTheBar({ back() }, { ui.onNodeWithText("sanguine") })
        assertEndsBesideTheBar { ui.onNodeWithText(context.getString(R.string.words_find)) }
    }

    @Test
    fun oneWordStandsBesideTheBar() {
        show { OneWordPage(saved.words[0], saved, false, PaddingValues(), {}, {}, {}, words) }
        assertStartsBesideTheBar({ back() }, { ui.onNodeWithText("sanguine") })
    }

    @Test
    fun aFinishedBookStandsBesideTheBar() {
        val page = FinishedPage(
            FinishedBook("b", "Emma", "Jane Austen", 90_000, 1, 1L), LastReading(today - 40, today - 2, 3_600_000L, 2),
            null, emptyList(), emptyList(), emptyList(), emptyList(), false,
        )
        val actions = FinishedActions({ File("/nonexistent") }, { null }, { "" }, { _, _ -> }, {}, {}, {})
        show { FinishedBookPage(page, today, PaddingValues(), {}, actions) }
        // The cover carries the title too, so the heading is the one that is measured.
        assertStartsBesideTheBar({ back() }, { ui.onNode(hasText("Emma") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)) })
    }
}
