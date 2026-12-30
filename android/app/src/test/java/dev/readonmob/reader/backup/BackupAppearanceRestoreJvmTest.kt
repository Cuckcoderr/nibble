package dev.readonmob.reader.backup

import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.LibraryViewPreference
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.appearance.AppearanceKeys
import dev.readonmob.reader.appearance.AppearancePreferences
import dev.readonmob.reader.appearance.AppearanceStore
import dev.readonmob.reader.appearance.AppearanceStyle
import dev.readonmob.reader.appearance.ReadingFont
import dev.readonmob.reader.appearance.ReadingLineHeight
import dev.readonmob.reader.appearance.ReadingMargin
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.text.TextAlignment
import dev.readonmob.reader.text.TextBookIndex
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupAppearanceRestoreJvmTest {
    private class SimulatedProcessCrash(message: String) : Error(message)

    private lateinit var context: Context
    private lateinit var rootDir: File
    private lateinit var sourceDb: ReaderDatabase
    private lateinit var targetDb: ReaderDatabase

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        rootDir = File(context.cacheDir, "backup-appearance-${UUID.randomUUID()}").apply { check(mkdirs()) }
        sourceDb = Room.inMemoryDatabaseBuilder(context, ReaderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        targetDb = Room.inMemoryDatabaseBuilder(context, ReaderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        sourceDb.close()
        targetDb.close()
        rootDir.deleteRecursively()
    }

    @Test
    fun exportsAndDoubleRestoresFullAppearanceLibraryLayoutAndUnknownIdsWithoutPersonalText() = runBlocking {
        val sourceLib = File(rootDir, "src-full")
        val targetLib = File(rootDir, "dst-full")
        val secretPhrase = "SecretPersonalPassageTextXYZ"
        importSampleBook(sourceDb, sourceLib, "novel.epub", "Private Diary Title", wordSeed = secretPhrase)

        val srcPrefs = newPrefs()
        val expectedStyle = AppearanceStyle(
            theme = AppTheme.CREAM,
            font = ReadingFont.LITERATA,
            fontSizeSp = 26,
            lineHeight = ReadingLineHeight.RELAXED,
            margin = ReadingMargin.WIDE,
            wordLimit = 65,
            alignment = TextAlignment.JUSTIFY,
            leftHanded = true,
        )
        AppearancePreferences.write(srcPrefs, expectedStyle, synchronous = true)
        LibraryViewPreference.setGridView(srcPrefs, gridView = false)
        // Put unrelated local keys into prefs that must NEVER leak into exported settings.
        srcPrefs.edit()
            .putString("expanded_preview_excerpt", secretPhrase)
            .putString("ai_label", "Local Assistant")
            .putFloat("observed_wpm", 295f)
            .commit()

        val archive = File(rootDir, "full-settings.zip")
        manager(sourceDb, sourceLib, prefs = srcPrefs).exportBackupToFile(archive, includeEpubs = false)

        // Inspect manifest settings JSON directly for stable IDs, legacy dark flag, grid pref, and privacy.
        val manifestJson = ZipFile(archive).use { zip ->
            zip.getInputStream(zip.getEntry("manifest.json")).bufferedReader().readText()
        }
        val settingsObj = JSONObject(manifestJson).getJSONObject("settings")
        assertEquals(false, settingsObj.getBoolean(AppearanceKeys.DARK))
        assertEquals("sepia", settingsObj.getString(AppearanceKeys.THEME))
        assertEquals("literata", settingsObj.getString(AppearanceKeys.FONT))
        assertEquals(26, settingsObj.getInt(AppearanceKeys.FONT_SIZE))
        assertEquals("relaxed", settingsObj.getString(AppearanceKeys.LINE_HEIGHT))
        assertEquals("wide", settingsObj.getString(AppearanceKeys.MARGIN))
        assertEquals(65, settingsObj.getInt(AppearanceKeys.WORD_LIMIT))
        assertEquals("JUSTIFY", settingsObj.getString(AppearanceKeys.ALIGNMENT))
        assertEquals(true, settingsObj.getBoolean(AppearanceKeys.LEFT_HANDED))
        assertEquals(false, settingsObj.getBoolean(LibraryViewPreference.KEY_LIBRARY_GRID_VIEW))
        assertFalse(settingsObj.toString().contains(secretPhrase))
        assertFalse(settingsObj.toString().contains("Private Diary Title"))
        assertFalse(settingsObj.has("expanded_preview_excerpt"))
        assertFalse(settingsObj.has("ai_label"))

        // Restore #1 into fresh target.
        val dstPrefs = newPrefs()
        val dstStore = AppearanceStore(dstPrefs)
        val dstBackup = manager(targetDb, targetLib, prefs = dstPrefs)
        val preview1 = dstBackup.previewBackupFromFile(archive)
        // Preview must not prematurely publish settings.
        assertEquals(AppearanceStyle(), AppearancePreferences.read(dstPrefs))
        assertTrue(LibraryViewPreference.isGridView(dstPrefs))

        dstBackup.applyRestore(preview1, RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(expectedStyle, AppearancePreferences.read(dstPrefs))
        assertFalse(LibraryViewPreference.isGridView(dstPrefs))

        // Restore #2 of exact same archive must remain strictly idempotent.
        val preview2 = dstBackup.previewBackupFromFile(archive)
        dstBackup.applyRestore(preview2, RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(expectedStyle, AppearancePreferences.read(dstPrefs))
        assertFalse(LibraryViewPreference.isGridView(dstPrefs))
        assertEquals(false, dstPrefs.getBoolean(ReaderApplication.KEY_DARK_THEME, true))

        // Unknown future option IDs survive restore, double restore, and re-export.
        val futureArchive = writeCustomSettingsArchive(
            "future-ids.zip",
            """
            {
              "dark": true,
              "theme": "future_obsidian",
              "reading_font": "future_garamond",
              "line_height": "future_airy",
              "reading_margin": "future_bookish",
              "font_size": 24,
              "unknown_future_flag": "ignore_me"
            }
            """.trimIndent(),
        )
        val futurePrefs = newPrefs()
        val futureMgr = manager(targetDb, File(rootDir, "dst-future"), prefs = futurePrefs)
        futureMgr.applyRestore(futureMgr.previewBackupFromFile(futureArchive), RestoreConflictChoice.KEEP_EXISTING)
        futureMgr.applyRestore(futureMgr.previewBackupFromFile(futureArchive), RestoreConflictChoice.KEEP_EXISTING)

        val restoredFuture = AppearancePreferences.read(futurePrefs)
        assertEquals(AppTheme.DARK, restoredFuture.theme)
        assertEquals("future_obsidian", restoredFuture.preservedThemeId)
        assertEquals(ReadingFont.LITERATA, restoredFuture.font)
        assertEquals("future_garamond", restoredFuture.preservedFontId)
        assertEquals(ReadingLineHeight.STANDARD, restoredFuture.lineHeight)
        assertEquals("future_airy", restoredFuture.preservedLineHeightId)
        assertEquals(ReadingMargin.STANDARD, restoredFuture.margin)
        assertEquals("future_bookish", restoredFuture.preservedMarginId)
        assertEquals(24, restoredFuture.fontSizeSp)

        val reExported = File(rootDir, "future-reexported.zip")
        futureMgr.exportBackupToFile(reExported, includeEpubs = false)
        val reSettings = JSONObject(
            ZipFile(reExported).use { z -> z.getInputStream(z.getEntry("manifest.json")).bufferedReader().readText() },
        ).getJSONObject("settings")
        assertEquals("future_obsidian", reSettings.getString(AppearanceKeys.THEME))
        assertEquals("future_garamond", reSettings.getString(AppearanceKeys.FONT))
        assertEquals("future_airy", reSettings.getString(AppearanceKeys.LINE_HEIGHT))
        assertEquals("future_bookish", reSettings.getString(AppearanceKeys.MARGIN))
        assertEquals(true, reSettings.getBoolean(AppearanceKeys.DARK))
        assertNotNull(dstStore.state.value)
    }

    @Test
    fun minimalAndLegacyDarkOnlyArchivesPreserveAbsentLocalSettings() = runBlocking {
        val targetLib = File(rootDir, "dst-legacy")
        val dstPrefs = newPrefs()
        val existingStyle = AppearanceStyle(
            theme = AppTheme.CREAM,
            font = ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT,
            fontSizeSp = 28,
            lineHeight = ReadingLineHeight.COMPACT,
            margin = ReadingMargin.NARROW,
            wordLimit = 70,
            alignment = TextAlignment.RIGHT,
            leftHanded = true,
        )
        AppearancePreferences.write(dstPrefs, existingStyle, synchronous = true)
        LibraryViewPreference.setGridView(dstPrefs, gridView = false)

        val dstMgr = manager(targetDb, targetLib, prefs = dstPrefs)

        // 1. Minimal v1 archive with NO settings object preserves every existing setting.
        val minimalArchive = writeCustomSettingsArchive("minimal-no-settings.zip", settingsJson = null)
        dstMgr.applyRestore(dstMgr.previewBackupFromFile(minimalArchive), RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(existingStyle, AppearancePreferences.read(dstPrefs))
        assertFalse(LibraryViewPreference.isGridView(dstPrefs))

        // 2. Legacy v1 archive with ONLY `settings: { "dark": true }` updates theme to DARK while keeping typography & grid.
        val legacyDarkArchive = writeCustomSettingsArchive("legacy-dark-only.zip", """{"dark": true}""")
        dstMgr.applyRestore(dstMgr.previewBackupFromFile(legacyDarkArchive), RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(existingStyle.withTheme(AppTheme.DARK), AppearancePreferences.read(dstPrefs))
        assertFalse(LibraryViewPreference.isGridView(dstPrefs))
        assertTrue(dstPrefs.getBoolean(ReaderApplication.KEY_DARK_THEME, false))
    }

    @Test
    fun backupSavedOnMidnightRestoresToDarkTwiceAndKeepsEveryOtherSetting() = runBlocking {
        val targetLib = File(rootDir, "dst-midnight")
        val dstPrefs = newPrefs()
        val archive = writeCustomSettingsArchive(
            "midnight.zip",
            """{"dark": true, "theme": "midnight", "reading_font": "system_serif", "font_size": 20, "line_height": "compact",
               "reading_margin": "narrow", "word_limit": 35, "alignment": "RIGHT", "left_handed": true, "library_grid_view": false}""",
        )
        val expected = AppearanceStyle(
            theme = AppTheme.DARK,
            font = ReadingFont.SYSTEM_SERIF,
            fontSizeSp = 20,
            lineHeight = ReadingLineHeight.COMPACT,
            margin = ReadingMargin.NARROW,
            wordLimit = 35,
            alignment = TextAlignment.RIGHT,
            leftHanded = true,
        )
        val mgr = manager(targetDb, targetLib, prefs = dstPrefs)
        repeat(2) {
            mgr.applyRestore(mgr.previewBackupFromFile(archive), RestoreConflictChoice.KEEP_EXISTING)
            assertEquals(expected, AppearancePreferences.read(dstPrefs))
            assertEquals("dark", dstPrefs.getString(AppearanceKeys.THEME, null))
            assertFalse(LibraryViewPreference.isGridView(dstPrefs))
        }
    }

    @Test
    fun failedPreviewCancelledRestoreAndFailedDbWriteNeverPublishSettings() = runBlocking {
        val targetLib = File(rootDir, "dst-atomic")
        val dstPrefs = newPrefs()
        val initialStyle = AppearanceStyle(theme = AppTheme.LIGHT, font = ReadingFont.SYSTEM_SERIF, fontSizeSp = 20)
        AppearancePreferences.write(dstPrefs, initialStyle, synchronous = true)
        LibraryViewPreference.setGridView(dstPrefs, gridView = true)

        val settingsArchive = writeCustomSettingsArchive(
            "settings-atomic.zip",
            """{"dark": true, "theme": "midnight", "reading_font": "literata", "library_grid_view": false}""",
        )

        // 1. Cancelled restore before DB commit never publishes settings.
        val cancelHooks = object : RestoreTestHooks {
            override suspend fun beforeDbTransaction(txDir: File) {
                throw CancellationException("User cancelled")
            }
        }
        val cancelMgr = manager(targetDb, targetLib, prefs = dstPrefs, hooks = cancelHooks)
        val preview1 = cancelMgr.previewBackupFromFile(settingsArchive)
        assertTrue(runCatching { cancelMgr.applyRestore(preview1, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull() is CancellationException)
        assertEquals(initialStyle, AppearancePreferences.read(dstPrefs))
        assertTrue(LibraryViewPreference.isGridView(dstPrefs))
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))

        // 2. Failed DB write (IOException & SQLiteFullException) rolls back and never publishes settings even after recovery.
        val dbFailHooks = object : RestoreTestHooks {
            override suspend fun insideDbTransaction() {
                throw SQLiteFullException("Disk full during transaction")
            }
        }
        val dbFailMgr = manager(targetDb, targetLib, prefs = dstPrefs, hooks = dbFailHooks)
        val preview2 = dbFailMgr.previewBackupFromFile(settingsArchive)
        assertTrue(runCatching { dbFailMgr.applyRestore(preview2, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull() is BackupInsufficientSpaceException)
        assertEquals(initialStyle, AppearancePreferences.read(dstPrefs))
        assertTrue(LibraryViewPreference.isGridView(dstPrefs))
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))

        // 3. Simulated SIGKILL inside DB transaction (before COMMIT): recovery must NOT apply settings!
        val crashInsideDbHooks = object : RestoreTestHooks {
            override suspend fun insideDbTransaction() {
                throw SimulatedProcessCrash("SIGKILL before SQLite COMMIT")
            }
        }
        val crashInsideMgr = manager(targetDb, targetLib, prefs = dstPrefs, hooks = crashInsideDbHooks)
        val preview3 = crashInsideMgr.previewBackupFromFile(settingsArchive)
        assertTrue(runCatching { crashInsideMgr.applyRestore(preview3, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull() is SimulatedProcessCrash)
        val recoveryAfterUncommittedCrash = manager(targetDb, targetLib, prefs = dstPrefs).recoverInterruptedRestores()
        assertEquals(0, recoveryAfterUncommittedCrash.completedTransactions)
        assertEquals(1, recoveryAfterUncommittedCrash.cleanedTransactions)
        assertEquals(initialStyle, AppearancePreferences.read(dstPrefs))
        assertTrue(LibraryViewPreference.isGridView(dstPrefs))
    }

    @Test
    fun settingsOnlyCrashRightAfterSqliteCommitBeforeJournalUpdateRecoversSettings() = runBlocking {
        val targetLib = File(rootDir, "dst-settings-only-gap")
        val dstPrefs = newPrefs()
        val initialStyle = AppearanceStyle(theme = AppTheme.LIGHT, font = ReadingFont.SYSTEM_SERIF)
        AppearancePreferences.write(dstPrefs, initialStyle, synchronous = true)
        LibraryViewPreference.setGridView(dstPrefs, gridView = true)

        val settingsOnlyArchive = writeCustomSettingsArchive(
            "settings-only.zip",
            """
            {
              "dark": true,
              "theme": "midnight",
              "reading_font": "literata",
              "font_size": 24,
              "line_height": "relaxed",
              "reading_margin": "wide",
              "word_limit": 60,
              "alignment": "JUSTIFY",
              "left_handed": true,
              "library_grid_view": false
            }
            """.trimIndent(),
        )

        val crashGapHooks = object : RestoreTestHooks {
            override suspend fun afterDbCommitBeforeJournalUpdate(txDir: File) {
                throw SimulatedProcessCrash("SIGKILL after SQLite COMMIT before COMMITTED journal write")
            }
        }
        val crashingMgr = manager(targetDb, targetLib, prefs = dstPrefs, hooks = crashGapHooks)
        val preview = crashingMgr.previewBackupFromFile(settingsOnlyArchive)
        assertTrue(runCatching { crashingMgr.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull() is SimulatedProcessCrash)
        // Before recovery, settings have not been published yet and tx remains pending.
        assertEquals(initialStyle, AppearancePreferences.read(dstPrefs))
        assertTrue(LocalBackupManager.hasPendingRestoreWork(targetLib))

        // On reopen, recovery detects durable SQLite commit evidence even though expectedNewBookIds is empty!
        val recovery = manager(targetDb, targetLib, prefs = dstPrefs).recoverInterruptedRestores()
        assertEquals(1, recovery.completedTransactions)
        assertEquals(
            AppearanceStyle(
                theme = AppTheme.DARK,
                font = ReadingFont.LITERATA,
                fontSizeSp = 24,
                lineHeight = ReadingLineHeight.RELAXED,
                margin = ReadingMargin.WIDE,
                wordLimit = 60,
                alignment = TextAlignment.JUSTIFY,
                leftHanded = true,
            ),
            AppearancePreferences.read(dstPrefs),
        )
        assertFalse(LibraryViewPreference.isGridView(dstPrefs))
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    @Test
    fun existingBookCrashRightAfterSqliteCommitBeforeJournalUpdateRecoversEpubAndSettings() = runBlocking {
        val sourceLib = File(rootDir, "src-existing-gap")
        val targetLib = File(rootDir, "dst-existing-gap")
        val book = importSampleBook(sourceDb, sourceLib, "existing.epub", "Existing Book")
        // Target DB already has the book metadata row (e.g., from an earlier metadata-only restore), so expectedNewBookIds is empty!
        targetDb.readerDao().addBook(book)

        val srcPrefs = newPrefs()
        val expectedStyle = AppearanceStyle(theme = AppTheme.CREAM, font = ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT, fontSizeSp = 22)
        AppearancePreferences.write(srcPrefs, expectedStyle, synchronous = true)

        val archive = File(rootDir, "existing-book-gap.zip")
        manager(sourceDb, sourceLib, prefs = srcPrefs).exportBackupToFile(archive, includeEpubs = true)

        val crashGapHooks = object : RestoreTestHooks {
            override suspend fun afterDbCommitBeforeJournalUpdate(txDir: File) {
                throw SimulatedProcessCrash("SIGKILL after SQLite COMMIT with empty expectedNewBookIds")
            }
        }
        val dstPrefs = newPrefs()
        val crashingMgr = manager(targetDb, targetLib, prefs = dstPrefs, hooks = crashGapHooks)
        val preview = crashingMgr.previewBackupFromFile(archive)
        assertTrue(runCatching { crashingMgr.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull() is SimulatedProcessCrash)
        assertFalse(File(targetLib, "books/${book.id}/book.epub").exists())
        assertEquals(AppearanceStyle(), AppearancePreferences.read(dstPrefs))

        val recovery = manager(targetDb, targetLib, prefs = dstPrefs).recoverInterruptedRestores()
        assertEquals(1, recovery.completedTransactions)
        assertTrue(File(targetLib, "books/${book.id}/book.epub").isFile)
        assertEquals(1, TextBookIndex(File(targetLib, "books/${book.id}/index")).chapters().size)
        assertEquals(expectedStyle, AppearancePreferences.read(dstPrefs))
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    @Test
    fun failedFileReplacementRetainsPriorBookFilesAndAppliesFullAppearanceOnRecovery() = runBlocking {
        val sourceLib = File(rootDir, "src-replace-app")
        val targetLib = File(rootDir, "dst-replace-app")
        val book = importSampleBook(sourceDb, sourceLib, "replace-app.epub", "Replace App Book")

        val srcPrefs = newPrefs()
        val expectedStyle = AppearanceStyle(theme = AppTheme.CREAM, font = ReadingFont.LITERATA, fontSizeSp = 24)
        AppearancePreferences.write(srcPrefs, expectedStyle, synchronous = true)
        LibraryViewPreference.setGridView(srcPrefs, gridView = false)

        val archive = File(rootDir, "replace-app.zip")
        manager(sourceDb, sourceLib, prefs = srcPrefs).exportBackupToFile(archive, includeEpubs = true)

        val priorDir = File(targetLib, "books/${book.id}").apply { mkdirs() }
        val priorSentinel = File(priorDir, "cover.png").apply { writeText("old-cover") }
        val failMove = AtomicBoolean(true)
        val flakyOps = object : BackupFileOps by DefaultBackupFileOps {
            override fun moveDirectory(source: File, destination: File) {
                if (failMove.get() && destination == priorDir && source.parentFile?.name == "editions") {
                    throw IOException("Simulated publish error")
                }
                DefaultBackupFileOps.moveDirectory(source, destination)
            }
        }

        val dstPrefs = newPrefs()
        val failingMgr = manager(targetDb, targetLib, prefs = dstPrefs, fileOps = flakyOps)
        val preview = failingMgr.previewBackupFromFile(archive)
        assertTrue(runCatching { failingMgr.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING) }.exceptionOrNull() is BackupPublishException)
        assertEquals("old-cover", priorSentinel.readText())
        assertEquals(AppearanceStyle(), AppearancePreferences.read(dstPrefs))
        assertTrue(LibraryViewPreference.isGridView(dstPrefs))

        failMove.set(false)
        val recovery = manager(targetDb, targetLib, prefs = dstPrefs).recoverInterruptedRestores()
        assertEquals(1, recovery.completedTransactions)
        assertEquals(expectedStyle, AppearancePreferences.read(dstPrefs))
        assertFalse(LibraryViewPreference.isGridView(dstPrefs))
        assertTrue(File(targetLib, "books/${book.id}/index/index.json").isFile)
    }

    @Test
    fun pendingInterruptedRestoreRecoversBeforeNewRestoreSoOlderRecoveryCannotOverwriteNewerSettings() = runBlocking {
        val targetLib = File(rootDir, "dst-startup-race")
        val dstPrefs = newPrefs()

        val oldArchive = writeCustomSettingsArchive("old-midnight.zip", """{"dark": true, "theme": "midnight", "font_size": 30}""")
        val newArchive = writeCustomSettingsArchive("new-sepia.zip", """{"dark": false, "theme": "sepia", "font_size": 22}""")

        // Crash oldArchive right after DB commit before journal update.
        val crashHooks = object : RestoreTestHooks {
            override suspend fun afterDbCommitBeforeJournalUpdate(txDir: File) {
                throw SimulatedProcessCrash("Crash during old restore")
            }
        }
        val crashingMgr = manager(targetDb, targetLib, prefs = dstPrefs, hooks = crashHooks)
        assertTrue(
            runCatching {
                crashingMgr.applyRestore(crashingMgr.previewBackupFromFile(oldArchive), RestoreConflictChoice.KEEP_EXISTING)
            }.exceptionOrNull() is SimulatedProcessCrash,
        )

        // Simulate startup race: user initiates a new restore BEFORE background startup recovery runs.
        val reopenedMgr = manager(targetDb, targetLib, prefs = dstPrefs)
        reopenedMgr.applyRestore(reopenedMgr.previewBackupFromFile(newArchive), RestoreConflictChoice.KEEP_EXISTING)

        // Background startup recovery runs afterward and MUST NOT overwrite the newer restore's Sepia/22sp settings!
        reopenedMgr.recoverInterruptedRestores()
        val finalStyle = AppearancePreferences.read(dstPrefs)
        assertEquals(AppTheme.CREAM, finalStyle.theme)
        assertEquals(22, finalStyle.fontSizeSp)
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    @Test
    fun previewReportsHumanReadableSettingsChangesWithoutBookTextAndHandlesUnknownIds() = runBlocking {
        val sourceLib = File(rootDir, "src-preview-human")
        val targetLib = File(rootDir, "dst-preview-human")
        val secretSeed = "ConfidentialPreviewSnippet99"
        importSampleBook(sourceDb, sourceLib, "secret.epub", "Confidential Book", wordSeed = secretSeed)

        val srcPrefs = newPrefs()
        val style = AppearanceStyle(
            theme = AppTheme.CREAM,
            font = ReadingFont.LITERATA,
            fontSizeSp = 24,
            lineHeight = ReadingLineHeight.RELAXED,
            margin = ReadingMargin.WIDE,
            wordLimit = 65,
            alignment = TextAlignment.JUSTIFY,
            leftHanded = true,
        )
        AppearancePreferences.write(srcPrefs, style, synchronous = true)
        LibraryViewPreference.setGridView(srcPrefs, gridView = false)

        val archive = File(rootDir, "preview-human.zip")
        manager(sourceDb, sourceLib, prefs = srcPrefs).exportBackupToFile(archive, includeEpubs = false)

        val dstPrefs = newPrefs()
        AppearancePreferences.write(dstPrefs, AppearanceStyle(font = ReadingFont.SYSTEM_SERIF, fontSizeSp = 20), synchronous = true)
        val dstMgr = manager(targetDb, targetLib, prefs = dstPrefs)
        val preview = dstMgr.previewBackupFromFile(archive)
        assertTrue(preview.summary.hasSettingsInBackup)
        val changes = preview.summary.settingsChanges
        assertTrue(changes.any { it.contains("Light") && it.contains("Cream") })
        assertTrue(changes.any { it.contains("Phone serif") && it.contains("Literata") })
        assertTrue("Size 20 to 24" in changes)
        assertTrue(changes.any { it.contains("Normal") && it.contains("Open") })
        assertTrue(changes.any { it.contains("Normal") && it.contains("Wide") })
        assertTrue(changes.any { it.contains("50") && it.contains("65") })
        assertTrue(changes.any { it.contains("Left") && it.contains("Both") })
        assertTrue(changes.any { it.contains("Right-handed") && it.contains("Left-handed") })
        assertTrue("Library Covers to List" in changes)
        assertFalse(changes.joinToString("\n").contains(secretSeed))
        assertFalse(changes.joinToString("\n").contains("Confidential Book"))

        // After applying, previewing the exact same archive reports zero settings changes.
        dstMgr.applyRestore(preview, RestoreConflictChoice.KEEP_EXISTING)
        val secondPreview = dstMgr.previewBackupFromFile(archive)
        assertTrue(secondPreview.summary.hasSettingsInBackup)
        assertTrue(secondPreview.summary.settingsChanges.isEmpty())
        secondPreview.discard()

        // Unknown future option IDs render clearly with their fallback in preview.
        val futureArchive = writeCustomSettingsArchive("future-preview.zip", """{"dark": true, "theme": "future_olive"}""")
        val futurePreview = dstMgr.previewBackupFromFile(futureArchive)
        assertTrue(futurePreview.summary.settingsChanges.any { it.contains("future_olive") && it.contains("Dark") })
        futurePreview.discard()
    }

    @Test
    fun syncsAppearanceStoreOnCommitAndRecoveryAndRespectsPostLaunchUserEditRace() = runBlocking {
        val targetLib = File(rootDir, "dst-store-sync")
        val dstPrefs = newPrefs()
        val store = AppearanceStore(dstPrefs)
        val appLock = Any()
        val userEdited = AtomicBoolean(false)

        val archive1 = writeCustomSettingsArchive(
            "store-sync-1.zip",
            """{"dark": false, "theme": "sepia", "reading_font": "literata", "font_size": 24}""",
        )
        val syncedMgr = LocalBackupManager(
            context = context,
            database = targetDb,
            preferences = dstPrefs,
            onAppearanceChanged = { store.syncCommitted(it) },
            shouldApplyRecoveredAppearance = { !userEdited.get() },
            appearanceApplyLock = appLock,
            libraryDirectory = targetLib,
        )

        // Failed preview (malformed archive) must never touch AppearanceStore.
        val badArchive = File(rootDir, "bad-settings.zip").apply { writeText("not-a-zip") }
        assertTrue(runCatching { syncedMgr.previewBackupFromFile(badArchive) }.exceptionOrNull() is BackupFormatException)
        assertEquals(AppTheme.LIGHT, store.state.value.theme)

        // Committed restore syncs AppearanceStore immediately.
        syncedMgr.applyRestore(syncedMgr.previewBackupFromFile(archive1), RestoreConflictChoice.KEEP_EXISTING)
        assertEquals(AppTheme.CREAM, store.state.value.theme)
        assertEquals(ReadingFont.LITERATA, store.state.value.font)
        assertEquals(24, store.state.value.fontSizeSp)

        // Crash after file publish before settings apply -> startup recovery syncs AppearanceStore when user hasn't edited.
        val archive2 = writeCustomSettingsArchive(
            "store-sync-2.zip",
            """{"dark": true, "theme": "midnight", "reading_font": "atkinson_hyperlegible_next"}""",
        )
        val crashAfterPublish = object : RestoreTestHooks {
            override suspend fun afterFilePublishBeforeSettingsApply(txDir: File) {
                throw SimulatedProcessCrash("Crash right before settings apply")
            }
        }
        val crashingMgr = LocalBackupManager(
            context = context,
            database = targetDb,
            preferences = dstPrefs,
            onAppearanceChanged = { store.syncCommitted(it) },
            libraryDirectory = targetLib,
            hooks = crashAfterPublish,
        )
        assertTrue(
            runCatching {
                crashingMgr.applyRestore(crashingMgr.previewBackupFromFile(archive2), RestoreConflictChoice.KEEP_EXISTING)
            }.exceptionOrNull() is SimulatedProcessCrash,
        )
        assertEquals(AppTheme.CREAM, store.state.value.theme)

        val recovery1 = syncedMgr.recoverInterruptedRestores()
        assertEquals(1, recovery1.completedTransactions)
        assertEquals(AppTheme.DARK, store.state.value.theme)
        assertEquals(ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT, store.state.value.font)

        // Startup race: if user explicitly edits appearance after launch before background recovery finishes,
        // recovery completes transaction cleanup without clobbering the user's fresh edit.
        val archive3 = writeCustomSettingsArchive("store-sync-3.zip", """{"dark": false, "theme": "paper"}""")
        assertTrue(
            runCatching {
                crashingMgr.applyRestore(crashingMgr.previewBackupFromFile(archive3), RestoreConflictChoice.KEEP_EXISTING)
            }.exceptionOrNull() is SimulatedProcessCrash,
        )
        synchronized(appLock) {
            userEdited.set(true)
            store.setTheme(AppTheme.CREAM)
        }
        val recovery2 = syncedMgr.recoverInterruptedRestores()
        assertEquals(1, recovery2.completedTransactions)
        assertEquals(AppTheme.CREAM, store.state.value.theme)
        assertEquals(AppTheme.CREAM, AppearancePreferences.read(dstPrefs).theme)
        assertFalse(LocalBackupManager.hasPendingRestoreWork(targetLib))
    }

    private fun writeCustomSettingsArchive(fileName: String, settingsJson: String?): File {
        val settingsField = if (settingsJson != null) ",\n  \"settings\": $settingsJson" else ""
        val manifest = """
            {
              "format": "readonmob.local-backup",
              "version": 1,
              "books": [],
              "readingRuns": [],
              "readWordRanges": [],
              "notes": [],
              "includedEpubs": []$settingsField
            }
        """.trimIndent()
        val archive = File(rootDir, fileName)
        ZipOutputStream(archive.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return archive
    }

    private fun newPrefs(): SharedPreferences =
        context.getSharedPreferences("appearance-backup-${UUID.randomUUID()}", Context.MODE_PRIVATE)

    private fun manager(
        db: ReaderDatabase,
        libDir: File,
        prefs: SharedPreferences = newPrefs(),
        fileOps: BackupFileOps = DefaultBackupFileOps,
        hooks: RestoreTestHooks = RestoreTestHooks.None,
    ) = LocalBackupManager(
        context = context,
        database = db,
        preferences = prefs,
        libraryDirectory = libDir,
        fileOps = fileOps,
        hooks = hooks,
    )

    private suspend fun importSampleBook(
        db: ReaderDatabase,
        libDir: File,
        fileName: String,
        title: String,
        wordSeed: String = "lantern",
    ): BookEntity {
        val sentence = "$wordSeed ${(2..25).joinToString(" ") { "$wordSeed$it" }}."
        val ch0 = """
            <html xmlns="http://www.w3.org/1999/xhtml">
              <head><title>Opening</title></head>
              <body><h1>Opening</h1><p>$sentence</p></body>
            </html>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val nav = """
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
              <head><title>Nav</title></head>
              <body><nav epub:type="toc"><ol><li><a href="text/ch0.xhtml">Opening</a></li></ol></nav></body>
            </html>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val opf = """
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:identifier id="id">urn:uuid:${UUID.randomUUID()}</dc:identifier>
                <dc:title>$title</dc:title><dc:creator>Fixture Author</dc:creator><dc:language>en</dc:language>
              </metadata>
              <manifest>
                <item id="c0" href="text/ch0.xhtml" media-type="application/xhtml+xml"/>
                <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
              </manifest>
              <spine><itemref idref="c0"/></spine>
            </package>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val container = """
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles><rootfile full-path="OPS/package.opf" media-type="application/oebps-package+xml"/></rootfiles>
            </container>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val out = File(rootDir, fileName)
        ZipOutputStream(out.outputStream()).use { zip ->
            val mime = "application/epub+zip".toByteArray(Charsets.UTF_8)
            zip.putNextEntry(
                ZipEntry("mimetype").apply {
                    method = ZipEntry.STORED
                    size = mime.size.toLong()
                    crc = CRC32().apply { update(mime) }.value
                },
            )
            zip.write(mime)
            zip.closeEntry()
            fun writeEntry(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            writeEntry("META-INF/container.xml", container)
            writeEntry("OPS/package.opf", opf)
            writeEntry("OPS/nav.xhtml", nav)
            writeEntry("OPS/text/ch0.xhtml", ch0)
        }
        EpubImporter(context, db.readerDao(), libDir).importBook(Uri.fromFile(out)) {}
        return db.readerDao().observeBooks().first().first { it.title == title }
    }
}
