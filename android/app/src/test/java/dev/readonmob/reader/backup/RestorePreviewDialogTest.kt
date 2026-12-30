package dev.readonmob.reader.backup

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.appearance.AppearancePreferences
import dev.readonmob.reader.appearance.AppearanceStyle
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.readerColorScheme
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class RestorePreviewDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun savingKeepsBackDisabledAndAnnouncesProgress() {
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                BackupScreen(null, false, true, null, false, {}, {}, {}, {})
            }
        }
        composeRule.onNodeWithContentDescription("Back to Settings").assertIsNotEnabled()
        composeRule.onNodeWithText("Saving…").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Dismiss").assertDoesNotExist()
    }

    @Test
    fun displaysMissingEpubsConflictBreakdownSettingsChangesAndAppliesChosenResolution() {
        var confirmedChoice: RestoreConflictChoice? = null
        val zone = ZoneId.systemDefault()
        val dec14 = LocalDate.of(2026, 12, 14).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val payload = BackupPayload(
            books = listOf(
                BookEntity("a".repeat(64), "Book One", null, 100, 1L),
                BookEntity("b".repeat(64), "Book Two", null, 100, 2L),
            ),
            readingRuns = emptyList(),
            readWordRanges = emptyList(),
            notes = emptyList(),
            includedEpubs = listOf("a".repeat(64)),
            shelves = emptyList(),
            shelfBooks = emptyList(),
            noteCategories = emptyList(),
            bookmarks = emptyList(),
            journalSections = emptyList(),
            journalEntries = emptyList(),
            vocabulary = emptyList(),
            readingActivityDays = emptyList(),
            darkTheme = null,
        )
        val conflicts = listOf(
            BackupConflict("Reading position", "run-1", "Diff", BackupConflictKind.READING_POSITION),
            BackupConflict("Note", "note-1", "Diff", BackupConflictKind.NOTE_EDIT),
        )
        val summary = BackupPreviewSummary(
            bookCount = 2,
            includedEpubCount = 1,
            epubsToInstallCount = 1,
            alreadyInstalledEpubCount = 0,
            missingEpubCount = 1,
            readingRunCount = 1,
            noteCount = 1,
            journalEntryCount = 0,
            vocabularyCount = 0,
            readingPositionConflictCount = 1,
            noteConflictCount = 1,
            bookMismatchConflictCount = 0,
            hasSettingsInBackup = true,
            settingsChanges = listOf("Theme: Light → Cream", "Library layout: Cover grid → List view"),
            highlightCount = 3,
            highlightConflictCount = 1,
            categoryConflictCount = 1,
        )
        val preview = BackupPreview(
            stagingDirectory = File("/tmp/preview-test"),
            payload = payload,
            stagedEpubs = emptyMap(),
            conflicts = conflicts,
            summary = summary,
            missingEpubBookIds = setOf("b".repeat(64)),
        )
        val comparison = RestoreComparison(
            backupDateMillis = dec14,
            marksAndNotesCount = 4,
            localNoteConflictDatesMillis = emptyList(),
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                RestoreScreen(
                    preview = preview,
                    comparison = comparison,
                    busy = false,
                    onConfirm = { confirmedChoice = it },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithText("Bring back a copy").assertIsDisplayed()
        composeRule.onNodeWithText("2 books, 4 notes and highlights", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("4 items are different").assertIsDisplayed()
        composeRule.onNodeWithText("Books with another place for you: 1").assertIsDisplayed()
        composeRule.onNodeWithText("Edited notes: 1").assertIsDisplayed()
        composeRule.onNodeWithText("Highlights that differ or overlap: 1").assertIsDisplayed()
        composeRule.onNodeWithText("Categories with a different name or color: 1").assertIsDisplayed()

        composeRule.onNodeWithText("The copy's versions").performScrollTo().performClick()
        composeRule.onNodeWithText("Your reading settings will change:").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Theme: Light → Cream").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Library layout: Cover grid → List view").performScrollTo().assertIsDisplayed()
        val missingFile = composeRule.onNodeWithText("1 book has no EPUB file in this copy or on this phone", substring = true)
        missingFile.performScrollTo().assertIsDisplayed()
        val drawn = ArrayList<TextLayoutResult>()
        missingFile.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(drawn)
        assertEquals("Blue looks like a link", ReaderTokens.Light.ink, drawn.single().layoutInput.style.color)

        composeRule.onNodeWithText("Bring back").performClick()
        assertEquals(RestoreConflictChoice.USE_BACKUP, confirmedChoice)
    }

    @Test
    fun notesOnlyConflictShowsDatesAndCancelInvokesDismissWithoutConfirming() {
        var dismissed = false
        var confirmed = false
        val zone = ZoneId.systemDefault()
        val year = LocalDate.now(zone).year
        val dec14 = LocalDate.of(year, 12, 14).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val dec18 = LocalDate.of(year, 12, 18).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val dec20 = LocalDate.of(year, 12, 20).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val payload = BackupPayload(
            books = emptyList(),
            readingRuns = emptyList(),
            readWordRanges = emptyList(),
            notes = emptyList(),
            includedEpubs = emptyList(),
            shelves = emptyList(),
            shelfBooks = emptyList(),
            noteCategories = emptyList(),
            bookmarks = emptyList(),
            journalSections = emptyList(),
            journalEntries = emptyList(),
            vocabulary = emptyList(),
            readingActivityDays = emptyList(),
            darkTheme = null,
        )
        val summary = BackupPreviewSummary(
            bookCount = 33,
            includedEpubCount = 33,
            epubsToInstallCount = 0,
            alreadyInstalledEpubCount = 33,
            missingEpubCount = 0,
            readingRunCount = 33,
            noteCount = 158,
            journalEntryCount = 68,
            vocabularyCount = 13,
            readingPositionConflictCount = 0,
            noteConflictCount = 2,
            bookMismatchConflictCount = 0,
            hasSettingsInBackup = true,
            settingsChanges = emptyList(),
        )
        val preview = BackupPreview(
            stagingDirectory = File("/tmp/preview-notes"),
            payload = payload,
            stagedEpubs = emptyMap(),
            conflicts = listOf(
                BackupConflict("Note", "n1", "Diff", BackupConflictKind.NOTE_EDIT),
                BackupConflict("Note", "n2", "Diff", BackupConflictKind.NOTE_EDIT),
            ),
            summary = summary,
        )
        val comparison = RestoreComparison(
            backupDateMillis = dec14,
            marksAndNotesCount = 158,
            localNoteConflictDatesMillis = listOf(dec18, dec20),
        )

        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                RestoreScreen(
                    preview = preview,
                    comparison = comparison,
                    busy = false,
                    onConfirm = { confirmed = true },
                    onDismiss = { dismissed = true },
                )
            }
        }

        composeRule.onNodeWithText("14 December").assertIsDisplayed()
        composeRule.onNodeWithText("33 books, 158 notes and highlights, 68 journal entries, 13 saved words and 0 reading days.").assertIsDisplayed()
        composeRule.onNodeWithText("Two notes are different").assertIsDisplayed()
        composeRule.onNodeWithText("This phone's notes").assertIsDisplayed()
        composeRule.onNodeWithText("Changed on 18 and 20 December").assertIsDisplayed()
        composeRule.onNodeWithText("The copy's notes").assertIsDisplayed()
        composeRule.onNodeWithText("From 14 December").assertIsDisplayed()
        composeRule.onNodeWithText("Your reading settings already match.", substring = true).performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Close").performClick()
        assertTrue(dismissed)
        assertFalse(confirmed)
    }

    private fun show(summary: BackupPreviewSummary, dates: List<Long> = emptyList(), busy: Boolean = false) {
        val payload = BackupPayload(
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
            emptyList(), emptyList(), emptyList(), emptyList(), darkTheme = null,
        )
        composeRule.setContent {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                RestoreScreen(
                    BackupPreview(File("/tmp/preview"), payload, emptyMap(), emptyList(), summary),
                    RestoreComparison(null, 0, dates), busy, {}, {},
                )
            }
        }
    }

    private fun summary(highlights: Int = 0, notes: Int = 0, goals: Int = 0, shelves: Int = 0, overlap: HighlightOverlap = HighlightOverlap()) = BackupPreviewSummary(
        1, 0, 0, 1, 0, 0, 1, 0, 0, 0, notes, 0, highlightConflictCount = highlights, goalConflictCount = goals, shelfNameConflictCount = shelves,
        overlap = overlap,
    )

    @Test
    fun aShelfWithAnotherNameOffersBothVersions() {
        show(summary(shelves = 1))
        composeRule.onNodeWithText("Shelves with another name: 1").assertIsDisplayed()
        composeRule.onNodeWithText("This phone's versions").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("The copy's versions").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Nothing conflicts with this phone", substring = true).assertDoesNotExist()
    }

    @Test
    fun withoutAnotherShelfNameNoLineAboutItAppears() {
        show(summary(goals = 1))
        composeRule.onNodeWithText("Shelves with another name", substring = true).assertDoesNotExist()
    }

    @Test
    fun overlappingHighlightsSayWhatEachChoiceDoes() {
        show(summary(highlights = 1, overlap = HighlightOverlap(leftOutOfCopy = 1, replacedOnPhone = 3)))
        composeRule.onNodeWithText("1 highlight in the copy overlaps yours and is left out.").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("3 highlights on this phone are replaced.").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(
            "Anything missing from this phone is added. Where highlights overlap, your choice above decides which stay. Reading time is not counted twice.",
        ).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Nothing is removed", substring = true).assertDoesNotExist()
    }

    @Test
    fun withoutOverlapThePageKeepsItsApprovedWordsAndGoalsAreNamed() {
        show(summary(goals = 1))
        composeRule.onNodeWithText("One item is different").assertIsDisplayed()
        composeRule.onNodeWithText("Reading goals: 1").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Anything missing from this phone is added. Nothing is removed, and reading time is not counted twice.",
        ).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("overlap", substring = true).assertDoesNotExist()
    }

    @Test
    fun manyChangedDaysAreTheNewestAndACount() {
        val zone = ZoneId.systemDefault()
        val newest = LocalDate.of(LocalDate.now(zone).year, 8, 14)
        show(summary(notes = 40), List(40) { newest.minusDays(it * 2L).atTime(12, 0).atZone(zone).toInstant().toEpochMilli() })
        composeRule.onNodeWithText("Changed on 14 August and 39 earlier days").assertIsDisplayed()
    }

    @Test
    fun aRunningRestoreSaysSoAndTakesNoOtherChoice() {
        show(summary(notes = 1), busy = true)
        composeRule.onNodeWithText("Bringing back…").assertIsDisplayed()
        composeRule.onNodeWithText("The copy's notes").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Close").assertIsNotEnabled()
    }

    @Test
    fun cancelAndInvalidFilesPreserveDataAndPreferences() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val testId = "restore-safety-${UUID.randomUUID()}"
        val dir = File(context.cacheDir, testId).apply { check(mkdirs()) }
        val srcDb = ReaderDatabase.open(context, "$testId-src.db")
        val dstDb = ReaderDatabase.open(context, "$testId-dst.db")
        val srcPrefs = context.getSharedPreferences("$testId-src", Context.MODE_PRIVATE)
        val dstPrefs = context.getSharedPreferences("$testId-dst", Context.MODE_PRIVATE)

        try {
            val bookId = "c".repeat(64)
            val extraBookId = "d".repeat(64)
            val noteId = UUID.randomUUID().toString()
            srcDb.readerDao().addBook(BookEntity(bookId, "Shared Book", "Author", 100, 1000L))
            srcDb.readerDao().addBook(BookEntity(extraBookId, "Backup Only Book", "Author", 100, 2000L))
            srcDb.readerDao().addNote(NoteEntity(noteId, bookId, 0, 5, "excerpt", "From backup", 1000L, 1500L))
            AppearancePreferences.write(srcPrefs, AppearanceStyle(theme = AppTheme.DARK), synchronous = true)

            dstDb.readerDao().addBook(BookEntity(bookId, "Shared Book", "Author", 100, 1000L))
            dstDb.readerDao().addNote(NoteEntity(noteId, bookId, 0, 5, "excerpt", "On this phone", 1000L, 2500L))
            val initialLocalStyle = AppearanceStyle(theme = AppTheme.CREAM)
            AppearancePreferences.write(dstPrefs, initialLocalStyle, synchronous = true)

            val srcManager = LocalBackupManager(context, srcDb, srcPrefs, libraryDirectory = File(dir, "src-lib"))
            val dstManager = LocalBackupManager(context, dstDb, dstPrefs, libraryDirectory = File(dir, "dst-lib"))
            val archive = File(dir, "valid.zip")
            srcManager.exportBackupToFile(archive, includeEpubs = false)

            // 1. Read-only compare step must change zero DB records and zero preferences.
            val preview = dstManager.previewBackupFromFile(archive)
            val comparison = RestoreComparisonBuilder.build(preview, dstDb)
            assertEquals(1, preview.summary.noteConflictCount)
            assertEquals(listOf(2500L), comparison.localNoteConflictDatesMillis)
            assertEquals(1, dstDb.readerDao().allBooks().size)
            assertEquals("On this phone", dstDb.readerDao().note(noteId)?.body)
            assertEquals(initialLocalStyle, AppearancePreferences.read(dstPrefs))

            // 2. Cancel (discard) must clean staging and change nothing.
            preview.discard()
            assertFalse(preview.stagingDirectory.exists())
            assertEquals(1, dstDb.readerDao().allBooks().size)
            assertEquals("On this phone", dstDb.readerDao().note(noteId)?.body)
            assertEquals(initialLocalStyle, AppearancePreferences.read(dstPrefs))

            // 3. Foreign plain-text file must fail with BackupFormatException and change nothing.
            val foreignFile = File(dir, "notes.txt").apply { writeText("not a backup archive at all") }
            val foreignError = runCatching { dstManager.previewBackupFromFile(foreignFile) }.exceptionOrNull()
            assertTrue("Expected BackupFormatException for foreign file, got $foreignError", foreignError is BackupFormatException)
            assertEquals(1, dstDb.readerDao().allBooks().size)
            assertEquals("On this phone", dstDb.readerDao().note(noteId)?.body)
            assertEquals(initialLocalStyle, AppearancePreferences.read(dstPrefs))

            // 4. Damaged ZIP with corrupt manifest JSON must fail cleanly and change nothing.
            val damagedZip = File(dir, "damaged.zip")
            ZipOutputStream(damagedZip.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write("{broken-json".toByteArray())
                zip.closeEntry()
            }
            val damagedError = runCatching { dstManager.previewBackupFromFile(damagedZip) }.exceptionOrNull()
            assertTrue("Expected BackupFormatException for damaged archive, got $damagedError", damagedError is BackupFormatException)
            assertEquals(1, dstDb.readerDao().allBooks().size)
            assertEquals("On this phone", dstDb.readerDao().note(noteId)?.body)
            assertEquals(initialLocalStyle, AppearancePreferences.read(dstPrefs))
        } finally {
            srcDb.close()
            dstDb.close()
            context.deleteDatabase("$testId-src.db")
            context.deleteDatabase("$testId-dst.db")
            context.deleteSharedPreferences("$testId-src")
            context.deleteSharedPreferences("$testId-dst")
            dir.deleteRecursively()
        }
    }
}
