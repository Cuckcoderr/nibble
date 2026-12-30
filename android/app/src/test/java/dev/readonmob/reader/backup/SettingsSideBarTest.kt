package dev.readonmob.reader.backup

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.Bar
import dev.readonmob.reader.R
import dev.readonmob.reader.SideBarWindow
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.lookup.DictionaryPackInfo
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/** Settings and the pages under it on a phone on its side. */
@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class SettingsSideBarTest {
    @get:Rule
    val ui = createAndroidComposeRule<ComponentActivity>()

    private var bar by mutableStateOf(Bar.NONE)
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun text(id: Int) = context.getString(id)

    private fun show(page: @Composable () -> Unit) = ui.setContent { SideBarWindow(bar) { page() } }

    private fun settings(route: SettingsRoute) = show {
        SettingsScreen(
            dictionaryPacks = listOf(DictionaryPackInfo("en", "English", 120, builtIn = true)),
            savedAiTarget = null,
            availableAiTargets = emptyList(),
            backupStatus = null,
            pendingPreview = null,
            busy = false,
            onBack = {},
            onImportDictionary = {},
            onSaveAiTarget = {},
            onClearAiTarget = {},
            onExportBackup = { _, _ -> },
            onSelectRestoreFile = {},
            onConfirmRestore = {},
            onCancelRestore = {},
            initialRoute = route,
        )
    }

    private fun left(node: SemanticsNodeInteraction) = node.getUnclippedBoundsInRoot().left.value

    private fun right(node: SemanticsNodeInteraction) = node.getUnclippedBoundsInRoot().right.value

    private fun back(id: Int) = ui.onNodeWithContentDescription(text(id))

    private fun assertStartsBesideTheBar(vararg nodes: () -> SemanticsNodeInteraction) {
        bar = Bar.NONE
        val before = nodes.map { left(it()) }
        bar = Bar.LEFT
        nodes.forEachIndexed { i, node ->
            val start = left(node())
            assertEquals("Node $i moves by the bar, once", before[i] + 48f, start, 1f)
        }
    }

    private fun assertEndsBesideTheBar(node: () -> SemanticsNodeInteraction) {
        bar = Bar.RIGHT
        val end = right(node())
        assertTrue("It ends at $end", end <= 832f - 47.5f)
    }

    @Test
    fun settingsStandBesideTheBar() {
        settings(SettingsRoute.ROOT)
        val card = { ui.onNodeWithText(text(R.string.settings_reading_title)) }
        assertStartsBesideTheBar({ back(R.string.settings_back_to_profile) }, { ui.onNodeWithText(text(R.string.settings_title)) }, card)
        assertEndsBesideTheBar(card)
    }

    @Test
    fun dictionariesStandBesideTheBar() {
        settings(SettingsRoute.DICTIONARIES)
        assertStartsBesideTheBar({ back(R.string.settings_back_to_settings) }, { ui.onNodeWithText(text(R.string.settings_row_dictionaries)) })
    }

    @Test
    fun creditsStandBesideTheBar() {
        settings(SettingsRoute.CREDITS)
        assertStartsBesideTheBar({ back(R.string.settings_back_to_settings) }, { ui.onNodeWithText(text(R.string.settings_row_credits)) })
        assertEndsBesideTheBar { ui.onNodeWithText(text(R.string.settings_credits_fonts_title)) }
    }

    @Test
    fun backupStandsBesideTheBar() {
        settings(SettingsRoute.BACKUP)
        val books = { ui.onNodeWithText(text(R.string.backup_row_books)) }
        assertStartsBesideTheBar({ back(R.string.settings_back_to_settings) }, { ui.onNodeWithText(text(R.string.backup_screen_title)) })
        assertEndsBesideTheBar(books)
    }

    @Test
    fun aCopyToBringBackStandsBesideTheBar() {
        val payload = BackupPayload(
            books = listOf(BookEntity("a".repeat(64), "Book One", null, 100, 1L)),
            readingRuns = emptyList(), readWordRanges = emptyList(), notes = emptyList(), includedEpubs = emptyList(),
            shelves = emptyList(), shelfBooks = emptyList(), noteCategories = emptyList(), bookmarks = emptyList(),
            journalSections = emptyList(), journalEntries = emptyList(), vocabulary = emptyList(),
            readingActivityDays = emptyList(), darkTheme = null,
        )
        val preview = BackupPreview(
            stagingDirectory = File(context.cacheDir, "side-bar-preview"),
            payload = payload,
            stagedEpubs = emptyMap(),
            conflicts = listOf(BackupConflict("Note", "n1", "Diff", BackupConflictKind.NOTE_EDIT)),
        )
        show { RestoreScreen(preview, RestoreComparison(null, 1, emptyList()), false, {}, {}) }
        val choice = { ui.onNodeWithText(text(R.string.restore_choice_phone_notes)) }
        assertStartsBesideTheBar(
            { ui.onNodeWithContentDescription(text(R.string.restore_screen_close)) },
            { ui.onNodeWithText(text(R.string.restore_date_fallback)) },
            choice,
        )
        assertEndsBesideTheBar(choice)
    }
}
