package dev.readonmob.reader.notes

import dev.readonmob.reader.AndroidHostTest
import org.junit.experimental.categories.Category
import android.content.res.Configuration
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.Bar
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.SideBarWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val WIDTH = 832f
private const val BAR = 48f

/** The pages of the Journal on a phone on its side. Nothing to read or touch stands under the phone's buttons. */
@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
class JournalSideBarTest {
    @get:Rule
    val ui = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<ReaderApplication>()
    private var bar by mutableStateOf(Bar.NONE)
    private var leftHanded by mutableStateOf(false)
    private var density = 1f

    @Test
    fun theDateAndTheWordsOfAnEntryStandBesideTheBar() {
        val date = JournalDates.writeHeaderDate(1_766_400_000_000, nowYear = 2026)
        show {
            JournalWriteScreen(
                textFieldState = rememberTextFieldState(), bookName = "Days", canChangeBook = true,
                books = listOf(JournalBookCard("a", "Days")), dateMillis = 1_766_400_000_000, passage = null,
                notes = { pickNotes() }, status = WritingStatus.SAVED, busy = false, dirty = false, canSave = true,
                actions = JournalWriteActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}), autoFocus = false, nowYear = 2026,
            )
        }
        val day = { ui.onNodeWithText(date) }
        val field = { ui.onNodeWithContentDescription(text(R.string.journal_entry_hint)) }
        val saved = { ui.onNodeWithText(text(R.string.diary_saved)) }
        val dayStart = left(day())
        val fieldStart = left(field())
        val savedEnd = right(saved())

        bar = Bar.LEFT
        assertEquals(dayStart + BAR, left(day()), 1f)
        assertEquals(fieldStart + BAR, left(field()), 1f)
        assertTrue(left(ui.onNodeWithContentDescription(text(R.string.journal_close_editor))) >= 47.5f)
        bar = Bar.RIGHT
        assertEquals(savedEnd - BAR, right(saved()), 1f)
        assertTrue(right(field()) <= WIDTH - 47.5f)
    }

    @Test
    fun eachHalfOfTheCoverPageKeepsClearOfTheBarAtItsOwnEdge() {
        show { JournalCoverScreen(JournalBookCard("a", "Days"), false, {}, {}, {}, {}) }
        val color = { ui.onNodeWithText(text(R.string.journal_color)) }
        val book = { ui.onNodeWithTag("large_book") }
        for (hand in listOf(false, true)) {
            leftHanded = hand
            bar = Bar.NONE
            val rows = left(color())
            val cover = left(book())
            // The bar at the book's edge moves the book and leaves the rows where they are.
            bar = if (hand) Bar.RIGHT else Bar.LEFT
            assertEquals("Rows, left hand $hand", rows, left(color()), 1f)
            assertTrue("The book, left hand $hand", if (hand) left(book()) < cover - 12f else left(book()) > cover + 12f)
            // The bar at the rows' edge leaves the book where it is.
            bar = if (hand) Bar.LEFT else Bar.RIGHT
            assertEquals("Book, left hand $hand", cover, left(book()), 1f)
            assertEquals("Rows beside the bar, left hand $hand", rows + if (hand) BAR else 0f, left(color()), 1f)
        }
    }

    @Test
    fun theWayBackToSearchAndAMissingEntryStandBesideTheBar() {
        val diary = JournalViewModel(app)
        diary.navigate(JournalLocation())
        show {
            JournalScreen(
                JournalUiState(), PaddingValues(), diary,
                onDeleteEntry = {}, onOpenSource = { _, _ -> }, focusedEntryId = "gone", focusToken = 1,
                returnBackLabel = "Search", onReturnBack = {},
            )
        }
        ui.waitUntil(10_000) { diary.coverLoaded }
        val back = { ui.onNodeWithText("Search") }
        val notice = { ui.onNodeWithText(text(R.string.journal_missing_focused_entry)) }
        val backStart = left(back())
        val noticeStart = left(notice())

        bar = Bar.LEFT
        assertEquals(backStart + BAR, left(back()), 1f)
        assertEquals(noticeStart + BAR, left(notice()), 1f)
    }

    private fun text(id: Int) = app.getString(id)

    private fun left(node: SemanticsNodeInteraction): Float {
        ui.waitForIdle()
        val window = ui.onNodeWithTag("window").fetchSemanticsNode().positionInRoot.x
        return (node.fetchSemanticsNode().positionInRoot.x - window) / density
    }

    private fun right(node: SemanticsNodeInteraction): Float = left(node) + node.fetchSemanticsNode().size.width / density

    private fun show(content: @Composable () -> Unit) = ui.setContent {
        SideBarWindow(bar, onDensity = { density = it }) {
            val onItsSide = Configuration(LocalConfiguration.current).apply {
                screenWidthDp = 832
                screenHeightDp = 384
            }
            CompositionLocalProvider(LocalConfiguration provides onItsSide, LocalLeftHanded provides leftHanded, content = content)
        }
    }
}
