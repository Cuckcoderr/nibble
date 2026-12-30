package dev.readonmob.reader.backup

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.ApprovedPictures
import dev.readonmob.reader.R
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.appearance.AppearanceStyle
import dev.readonmob.reader.appearance.ReadingFont
import dev.readonmob.reader.lookup.AiTarget
import dev.readonmob.reader.lookup.DictionaryEditionFormat
import dev.readonmob.reader.lookup.DictionaryPackInfo
import dev.readonmob.reader.notes.QuoteCardComposerScreen
import dev.readonmob.reader.notes.QuoteCardDraftState
import dev.readonmob.reader.notes.QuoteShareOutcome
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test

/** Saves the parts of Settings that no approved picture shows, so the owner can judge them. Run with -e extras true. */
class SettingsExtraPicturesTest {
    @get:Rule
    val ui = createAndroidComposeRule<ComponentActivity>()

    private val pictures by lazy { ApprovedPictures(ui, "extras") }
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var shown by mutableStateOf<Pair<String, @Composable () -> Unit>>("" to {})
    private val english = DictionaryPackInfo("en", "English", 172_049, builtIn = true, installedSizeBytes = 61_000_000L)
    private val dutch = DictionaryPackInfo("nl", "Dutch", 58_310, builtIn = false, installedSizeBytes = 24_000_000L, format = DictionaryEditionFormat.SQLITE_INDEX)
    private val stats = BackupLibraryStats(35, 164, 71, 14, 243, 38_000_000L)

    @Test
    fun savePictures() {
        pictures.start()
        ui.setContent { pictures.Screen { key(shown.first) { shown.second() } } }
        dictionariesAndAskAi()
        show("quote") { Quote() }
        press(R.string.quote_edit_words)
        pictures.save("settings-05-quote-edit-the-words")
        restore()
        backup()
    }

    private fun word(id: Int, vararg values: Any) = context.getString(id, *values)

    private fun press(id: Int) = ui.onNodeWithText(word(id)).performClick()

    private fun show(name: String, content: @Composable () -> Unit) {
        ui.runOnIdle { shown = name to content }
        ui.waitForIdle()
    }

    private fun dictionariesAndAskAi() {
        show("dictionaries") { Settings(SettingsRoute.DICTIONARIES) }
        pictures.save("settings-01-dictionaries")
        show("credits") { Settings(SettingsRoute.CREDITS) }
        pictures.save("settings-02-credits")
        val chosen = AiTarget.InstalledApp("invented.one", "One", "Assistant One")
        val apps = listOf(AiTarget.DeviceAssistant("Phone assistant"), chosen, AiTarget.InstalledApp("invented.two", "Two", "Assistant Two"))
        show("ask") { Settings(SettingsRoute.ROOT, apps, chosen) }
        press(R.string.settings_row_ask_ai)
        pictures.save("settings-03-ask-ai")
        show("ask nobody") { Settings(SettingsRoute.ROOT) }
        press(R.string.settings_row_ask_ai)
        pictures.save("settings-04-ask-ai-without-an-app")
    }

    private fun restore() {
        val summary = BackupPreviewSummary(
            bookCount = 33, includedEpubCount = 32, epubsToInstallCount = 2, alreadyInstalledEpubCount = 30, missingEpubCount = 1, readingRunCount = 33,
            noteCount = 158, journalEntryCount = 68, vocabularyCount = 13, readingPositionConflictCount = 2, noteConflictCount = 3,
            bookMismatchConflictCount = 0, hasSettingsInBackup = true, highlightCount = 40, highlightConflictCount = 4, journalConflictCount = 1,
            categoryConflictCount = 1, overlap = HighlightOverlap(leftOutOfCopy = 2, replacedOnPhone = 2),
            settingsChanges = listOf(word(R.string.restore_preview_setting_change, word(R.string.restore_preview_setting_font_size), "21 sp", "23 sp")),
        )
        val payload = BackupPayload(
            books = emptyList(), readingRuns = emptyList(), readWordRanges = emptyList(), notes = emptyList(), includedEpubs = emptyList(), shelves = emptyList(),
            shelfBooks = emptyList(), noteCategories = emptyList(), bookmarks = emptyList(), journalSections = emptyList(), journalEntries = emptyList(),
            vocabulary = emptyList(), readingActivityDays = emptyList(), darkTheme = null,
        )
        val preview = BackupPreview(File(context.cacheDir, "no-restore"), payload, emptyMap(), emptyList(), summary)
        fun day(of: Int) = LocalDate.of(LocalDate.now().year, 12, of).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        show("restore") { RestoreScreen(preview, RestoreComparison(day(14), 158, listOf(day(16), day(18), day(20))), false, {}, {}) }
        pictures.save("settings-06-restore-more-differences")
        repeat(2) { ui.onNode(hasScrollToNodeAction()).performTouchInput { swipeUp() } }
        pictures.save("settings-07-restore-more-differences-end")
    }

    private fun backup() {
        val problems = listOf(
            "settings-08-backup-damaged-file" to R.string.backup_error_damaged_file,
            "settings-09-backup-not-saved" to R.string.backup_error_not_saved,
            "settings-10-backup-not-saved-file-left" to R.string.backup_error_not_saved_file_left,
        )
        for ((name, problem) in problems) {
            show(name) { Settings(SettingsRoute.BACKUP, problem = word(problem)) }
            pictures.save(name)
        }
    }

    @Composable
    private fun Quote() {
        val draft = QuoteCardDraftState.create(
            excerpt = "I am no bird; and no net ensnares me", bookTitle = "Jane Eyre", bookAuthor = "Charlotte Brontë", defaultDark = false,
            bookId = "jane-eyre", coverFilePath = ApprovedPictures.cover("jane-eyre").path, bookWordCount = ApprovedPictures.words("jane-eyre"),
        )
        QuoteCardComposerScreen(draft, {}, {}, { QuoteShareOutcome.ChooserOpened(it.formatPlainText()) })
    }

    @Composable
    private fun Settings(route: SettingsRoute, apps: List<AiTarget> = emptyList(), chosen: AiTarget? = null, problem: String? = null) = SettingsScreen(
        dictionaryPacks = listOf(english, dutch), savedAiTarget = chosen, availableAiTargets = apps, backupStatus = problem, pendingPreview = null,
        busy = false, onBack = {}, onImportDictionary = {}, onSaveAiTarget = {}, onClearAiTarget = {},
        onExportBackup = { _, _ -> }, onSelectRestoreFile = {}, onConfirmRestore = {}, onCancelRestore = {},
        appearance = AppearanceStyle(theme = AppTheme.LIGHT, font = ReadingFont.LITERATA, fontSizeSp = 23),
        onReadDictionaryCredits = { null }, onRepairBuiltInDictionary = {}, initialRoute = route, backupLibraryStats = stats, backupStatusIsError = problem != null,
    )
}
