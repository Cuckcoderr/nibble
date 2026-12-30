package dev.readonmob.reader.backup

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.ApprovedPictures
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.appearance.AppearanceStyle
import dev.readonmob.reader.appearance.ReadingFont
import dev.readonmob.reader.lookup.DictionaryPackInfo
import dev.readonmob.reader.notes.QuoteCardComposerScreen
import dev.readonmob.reader.notes.QuoteCardDraftState
import dev.readonmob.reader.notes.QuoteCardFormat
import dev.readonmob.reader.notes.QuoteCardLook
import dev.readonmob.reader.notes.QuoteCardRenderer
import dev.readonmob.reader.notes.QuoteShareOutcome
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.waitForShownFrame
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/**
 * Run with -e sharingPictures true (or -e sharingShape NAME) on Medium_Phone to capture the six
 * approved Sharing and Settings screens plus Dark, Cream, left-handed, and layout checks.
 * Read-only on the library.
 */
class SharingSettingsPicturesTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private enum class ShotScreen { SETTINGS, BACKUP, RESTORE, QUOTE }

    @Test
    fun savePictures() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("sharingPictures") == "true")
        val jane = loadJaneEyreCover()
        val (preview, comparison) = sampleRestore()
        val stats = BackupLibraryStats(35, 164, 71, 14, 243, 38_000_000L)
        val dicts = listOf(DictionaryPackInfo("en", "English", 172_049, builtIn = true))

        var screen by mutableStateOf(ShotScreen.SETTINGS)
        var theme by mutableStateOf(AppTheme.LIGHT)
        var leftHanded by mutableStateOf(false)
        var quoteDraft by mutableStateOf(
            QuoteCardDraftState.create(
                excerpt = "I am no bird; and no net ensnares me",
                bookTitle = "Jane Eyre",
                bookAuthor = "Charlotte Brontë",
                defaultDark = false,
                bookId = jane.first,
                coverFilePath = jane.second,
                bookWordCount = jane.third,
            ),
        )

        ui.activity.runOnUiThread { ui.activity.enableEdgeToEdge() }
        ui.setContent {
            val appearance = AppearanceStyle(theme = theme, font = ReadingFont.LITERATA, fontSizeSp = 23)
            MaterialTheme(colorScheme = readerColorScheme(theme)) {
                CompositionLocalProvider(LocalLeftHanded provides leftHanded, LocalReaderMotionScale provides 0f) {
                    when (screen) {
                        ShotScreen.SETTINGS -> SettingsScreen(
                            dictionaryPacks = dicts,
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
                            appearance = appearance,
                            backupLibraryStats = stats,
                        )
                        ShotScreen.BACKUP -> BackupScreen(
                            stats = stats,
                            includeEpubs = true,
                            busy = false,
                            statusMessage = null,
                            statusIsError = false,
                            onToggleIncludeEpubs = {},
                            onSaveClick = {},
                            onRestoreClick = {},
                            onBack = {},
                        )
                        ShotScreen.RESTORE -> RestoreScreen(
                            preview = preview,
                            comparison = comparison,
                            busy = false,
                            onConfirm = {},
                            onDismiss = {},
                        )
                        ShotScreen.QUOTE -> QuoteCardComposerScreen(
                            draft = quoteDraft,
                            onDraftChange = { quoteDraft = it },
                            onDismiss = {},
                            onShare = { QuoteShareOutcome.ChooserOpened(it.formatPlainText()) },
                        )
                    }
                }
            }
        }

        // 1. Approved 6 light screens at 390x844.
        screen = ShotScreen.SETTINGS
        save("settings")
        theme = AppTheme.DARK; save("settings-dark")
        theme = AppTheme.CREAM; save("settings-cream")
        theme = AppTheme.LIGHT

        screen = ShotScreen.BACKUP
        // The previous frame can still show Settings in cream.
        val bringBack = ui.activity.getString(dev.readonmob.reader.R.string.backup_bring_back_title)
        ui.waitUntil(5_000) { ui.onAllNodesWithText(bringBack, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        save("backup")
        theme = AppTheme.DARK; save("backup-dark")
        theme = AppTheme.CREAM; save("backup-cream")
        theme = AppTheme.LIGHT
        leftHanded = true; save("backup-left"); leftHanded = false

        screen = ShotScreen.RESTORE
        save("restore")
        theme = AppTheme.DARK; save("restore-dark")
        theme = AppTheme.CREAM; save("restore-cream")
        theme = AppTheme.LIGHT
        leftHanded = true; save("restore-left"); leftHanded = false

        screen = ShotScreen.QUOTE
        quoteDraft = quoteDraft.copy(look = QuoteCardLook.CLOTH, format = QuoteCardFormat.PORTRAIT, clothSwatch = 0)
        saveQuote("quote-cloth")
        theme = AppTheme.DARK; saveQuote("quote-cloth-dark")
        theme = AppTheme.CREAM; saveQuote("quote-cloth-cream")
        theme = AppTheme.LIGHT
        leftHanded = true; saveQuote("quote-cloth-left"); leftHanded = false

        quoteDraft = quoteDraft.copy(look = QuoteCardLook.BOOK, format = QuoteCardFormat.STORY, bookSwatch = 0)
        saveQuote("quote-book")
        quoteDraft = quoteDraft.copy(coverFilePath = null)
        saveQuote("quote-book-nocover")
        quoteDraft = quoteDraft.copy(coverFilePath = jane.second)

        quoteDraft = quoteDraft.copy(look = QuoteCardLook.MARKED, format = QuoteCardFormat.SQUARE, markedSwatch = 0)
        saveQuote("quote-marked")

        // Export one full-resolution PNG of each look via the exact export pipeline.
        val outDir = File(checkNotNull(ui.activity.getExternalFilesDir(null)), "sharing-pictures").apply { mkdirs() }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        QuoteCardRenderer.renderToPngFile(
            quoteDraft.copy(look = QuoteCardLook.CLOTH, format = QuoteCardFormat.PORTRAIT, clothSwatch = 0).toSpec(),
            File(outDir, "exported-cloth.png"),
            context,
        )
        QuoteCardRenderer.renderToPngFile(
            quoteDraft.copy(look = QuoteCardLook.BOOK, format = QuoteCardFormat.STORY, bookSwatch = 0).toSpec(),
            File(outDir, "exported-book.png"),
            context,
        )
        QuoteCardRenderer.renderToPngFile(
            quoteDraft.copy(look = QuoteCardLook.MARKED, format = QuoteCardFormat.SQUARE, markedSwatch = 0).toSpec(),
            File(outDir, "exported-marked.png"),
            context,
        )
    }

    @Test
    fun saveOtherShapes() {
        val shape = InstrumentationRegistry.getArguments().getString("sharingShape")
        assumeTrue(shape != null)
        val jane = loadJaneEyreCover()
        val (preview, comparison) = sampleRestore()
        val stats = BackupLibraryStats(35, 164, 71, 14, 243, 38_000_000L)
        val dicts = listOf(DictionaryPackInfo("en", "English", 172_049, builtIn = true))
        var screen by mutableStateOf(ShotScreen.SETTINGS)
        val quoteDraft = QuoteCardDraftState.create(
            excerpt = "I am no bird; and no net ensnares me",
            bookTitle = "Jane Eyre",
            bookAuthor = "Charlotte Brontë",
            defaultDark = false,
            bookId = jane.first,
            coverFilePath = jane.second,
            bookWordCount = jane.third,
        )
        ui.activity.runOnUiThread { ui.activity.enableEdgeToEdge() }
        ui.setContent {
            MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                CompositionLocalProvider(LocalReaderMotionScale provides 0f) {
                    when (screen) {
                        ShotScreen.SETTINGS -> SettingsScreen(
                            dictionaryPacks = dicts, savedAiTarget = null, availableAiTargets = emptyList(),
                            backupStatus = null, pendingPreview = null, busy = false, onBack = {},
                            onImportDictionary = {}, onSaveAiTarget = {}, onClearAiTarget = {},
                            onExportBackup = { _, _ -> }, onSelectRestoreFile = {}, onConfirmRestore = {}, onCancelRestore = {},
                            appearance = AppearanceStyle(theme = AppTheme.LIGHT, font = ReadingFont.LITERATA, fontSizeSp = 23),
                            backupLibraryStats = stats,
                        )
                        ShotScreen.BACKUP -> BackupScreen(stats, true, false, null, false, {}, {}, {}, {})
                        ShotScreen.RESTORE -> RestoreScreen(preview, comparison, false, {}, {})
                        ShotScreen.QUOTE -> QuoteCardComposerScreen(quoteDraft, {}, {}, { QuoteShareOutcome.ChooserOpened(it.formatPlainText()) })
                    }
                }
            }
        }
        for (target in ShotScreen.entries) {
            screen = target
            val name = "$shape-${target.name.lowercase()}"
            if (target == ShotScreen.QUOTE) saveQuote(name) else save(name)
        }
    }

    private fun loadJaneEyreCover(): Triple<String?, String?, Int> {
        // pictures.sh puts the drawn cover on the phone, because the invented library has no Jane Eyre.
        ApprovedPictures.cover("jane-eyre").takeIf(File::isFile)?.let { return Triple("jane-eyre", it.path, 186_000) }
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ReaderApplication
        val books = runBlocking { app.database.readerDao().observeLibraryBooks().first() }
        val match = books.firstOrNull { it.book.title.contains("Jane Eyre", ignoreCase = true) }
            ?: books.firstOrNull { it.book.title.equals("Emma", ignoreCase = true) }
            ?: books.firstOrNull { app.epubImporter.coverFile(it.book.id).isFile }
        return if (match != null) {
            val file = app.epubImporter.coverFile(match.book.id)
            Triple(match.book.id, file.takeIf(File::isFile)?.path, match.book.wordCount)
        } else {
            Triple(null, null, 183_858)
        }
    }

    private fun sampleRestore(): Pair<BackupPreview, RestoreComparison> {
        val zone = ZoneId.systemDefault()
        val year = LocalDate.now(zone).year
        val dec14 = LocalDate.of(year, 12, 14).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val dec18 = LocalDate.of(year, 12, 18).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val dec20 = LocalDate.of(year, 12, 20).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val payload = BackupPayload(
            books = emptyList(), readingRuns = emptyList(), readWordRanges = emptyList(), notes = emptyList(),
            includedEpubs = emptyList(), shelves = emptyList(), shelfBooks = emptyList(), noteCategories = emptyList(),
            bookmarks = emptyList(), journalSections = emptyList(), journalEntries = emptyList(), vocabulary = emptyList(),
            readingActivityDays = emptyList(), darkTheme = null,
        )
        val summary = BackupPreviewSummary(
            bookCount = 33, includedEpubCount = 33, epubsToInstallCount = 0, alreadyInstalledEpubCount = 33,
            missingEpubCount = 0, readingRunCount = 33, noteCount = 158, journalEntryCount = 68, vocabularyCount = 13,
            readingPositionConflictCount = 0, noteConflictCount = 2, bookMismatchConflictCount = 0,
            hasSettingsInBackup = true, settingsChanges = emptyList(),
        )
        val preview = BackupPreview(
            stagingDirectory = File("/tmp/sample-restore"),
            payload = payload,
            stagedEpubs = emptyMap(),
            conflicts = listOf(
                BackupConflict("Note", "n1", "Diff", BackupConflictKind.NOTE_EDIT),
                BackupConflict("Note", "n2", "Diff", BackupConflictKind.NOTE_EDIT),
            ),
            summary = summary,
        )
        val comparison = RestoreComparison(dec14, 158, listOf(dec18, dec20))
        return preview to comparison
    }

    private fun saveQuote(name: String) {
        // Share becomes available only once the preview matches the current choices.
        val share = ui.activity.getString(dev.readonmob.reader.R.string.quote_share_button)
        ui.waitUntil(10_000) { ui.onAllNodes(hasText(share) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        save(name)
    }

    private fun save(name: String) {
        ui.waitForIdle()
        Thread.sleep(700)
        ui.waitForShownFrame()
        Thread.sleep(300)
        val folder = File(checkNotNull(ui.activity.getExternalFilesDir(null)), "sharing-pictures").apply { mkdirs() }
        val picture = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
