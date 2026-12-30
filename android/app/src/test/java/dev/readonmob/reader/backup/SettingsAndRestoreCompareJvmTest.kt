package dev.readonmob.reader.backup

import dev.readonmob.reader.R
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.appearance.ReadingFont
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.NoteEntity
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsAndRestoreCompareJvmTest {

    @Test
    fun formatsReadingSummaryFontAndThemeLabelsAndEpubSizes() {
        assertEquals(R.string.settings_font_short_literata, SettingsSummaryFormat.shortFontLabelRes(ReadingFont.LITERATA))
        assertEquals(R.string.settings_font_short_atkinson, SettingsSummaryFormat.shortFontLabelRes(ReadingFont.ATKINSON_HYPERLEGIBLE_NEXT))
        assertEquals(R.string.settings_font_short_serif, SettingsSummaryFormat.shortFontLabelRes(ReadingFont.SYSTEM_SERIF))
        assertEquals(R.string.settings_font_short_sans, SettingsSummaryFormat.shortFontLabelRes(ReadingFont.SYSTEM_SANS))

        assertEquals(R.string.settings_theme_lower_light, SettingsSummaryFormat.lowerThemeLabelRes(AppTheme.LIGHT))
        assertEquals(R.string.settings_theme_lower_dark, SettingsSummaryFormat.lowerThemeLabelRes(AppTheme.DARK))
        assertEquals(R.string.settings_theme_lower_cream, SettingsSummaryFormat.lowerThemeLabelRes(AppTheme.CREAM))

        assertEquals("172,049", SettingsSummaryFormat.formatEntryCount(172_049, Locale.US))
        assertNull(SettingsSummaryFormat.formatEpubBytes(0L, Locale.US))
        assertEquals("420 KB", SettingsSummaryFormat.formatEpubBytes(420_000L, Locale.US))
        assertEquals("1.5 MB", SettingsSummaryFormat.formatEpubBytes(1_500_000L, Locale.US))
        assertEquals("38 MB", SettingsSummaryFormat.formatEpubBytes(38_200_000L, Locale.US))
    }

    @Test
    fun formatsBackupDateAndDistinctLocalConflictDates() {
        val zone = ZoneOffset.UTC
        val dec14 = LocalDate.of(2026, 12, 14).atStartOfDay(zone).toInstant().toEpochMilli()
        val dec18a = LocalDate.of(2026, 12, 18).atTime(9, 0).toInstant(zone).toEpochMilli()
        val dec18b = LocalDate.of(2026, 12, 18).atTime(21, 0).toInstant(zone).toEpochMilli()
        val dec20 = LocalDate.of(2026, 12, 20).atTime(10, 0).toInstant(zone).toEpochMilli()
        val nov28 = LocalDate.of(2026, 11, 28).atTime(10, 0).toInstant(zone).toEpochMilli()
        val prevYear = LocalDate.of(2025, 12, 14).atStartOfDay(zone).toInstant().toEpochMilli()

        assertEquals("14 December", RestoreComparisonBuilder.formatDayMonth(dec14, zone, Locale.US, currentYear = 2026))
        assertEquals("14 December 2025", RestoreComparisonBuilder.formatDayMonth(prevYear, zone, Locale.US, currentYear = 2026))

        assertEquals("18 December", RestoreComparisonBuilder.formatDistinctDateList(listOf(dec18a, dec18b), zone, Locale.US, currentYear = 2026))
        assertEquals("18 and 20 December", RestoreComparisonBuilder.formatDistinctDateList(listOf(dec20, dec18a, dec18b), zone, Locale.US, currentYear = 2026))
        assertEquals("28 November and 18 December", RestoreComparisonBuilder.formatDistinctDateList(listOf(nov28, dec18a), zone, Locale.US, currentYear = 2026))
        assertEquals("14, 18 and 20 December", RestoreComparisonBuilder.formatDistinctDateList(listOf(dec14, dec18a, dec20), zone, Locale.US, currentYear = 2026))
        assertNull(RestoreComparisonBuilder.newestAndEarlierDays(listOf(dec14, dec18a, dec18b, dec20), zone))
        assertEquals(dec20 to 3, RestoreComparisonBuilder.newestAndEarlierDays(listOf(dec20, dec14, dec18a, dec18b, nov28), zone))
        assertNull(RestoreComparisonBuilder.formatDistinctDateList(emptyList(), zone, Locale.US, currentYear = 2026))

        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("14 December", RestoreComparisonBuilder.formatDayMonth(dec14, zone, currentYear = 2026))
            assertEquals("18 and 20 December", RestoreComparisonBuilder.formatDistinctDateList(listOf(dec20, dec18a, dec18b), zone, currentYear = 2026))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun comparisonCountsLinkedHighlightOnceAndIdentifiesNotesOnlyConflicts() {
        val bookId = "a".repeat(64)
        val noteId = "11111111-1111-1111-1111-111111111111"
        val payload = BackupPayload(
            books = listOf(BookEntity(bookId, "Jane Eyre", "Charlotte Brontë", 180_000, 1000L)),
            readingRuns = emptyList(),
            readWordRanges = emptyList(),
            notes = listOf(NoteEntity(noteId, bookId, 1, 5, "quote", "body", 2000L, 5000L)),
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
            highlights = listOf(
                HighlightEntity(
                    "22222222-2222-2222-2222-222222222222", "22222222-2222-2222-2222-222222222222",
                    bookId, 1, 5, 0, 0, 0, 0, 0, 10, HighlightMarker.HONEY.id, noteId = noteId, 2000L, 2000L,
                ),
                HighlightEntity(
                    "33333333-3333-3333-3333-333333333333", "33333333-3333-3333-3333-333333333333",
                    bookId, 10, 15, 0, 0, 20, 0, 0, 30, HighlightMarker.SAGE.id, noteId = null, 3000L, 3000L,
                ),
            ),
        )

        val comparison = RestoreComparisonBuilder.fromPayload(payload, localNoteConflictDatesMillis = listOf(6000L), madeAtMillis = 5000L)
        // 1 note (linked highlight counted once) + 1 standalone highlight = 2.
        assertEquals(2, comparison.marksAndNotesCount)
        assertEquals(5000L, comparison.backupDateMillis)

        val notesOnlySummary = defaultPreviewSummary(payload, listOf(BackupConflict("Note", noteId, "Diff", BackupConflictKind.NOTE_EDIT)))
        assertTrue(comparison.isNotesOnlyConflict(notesOnlySummary))

        val mixedSummary = defaultPreviewSummary(
            payload,
            listOf(
                BackupConflict("Note", noteId, "Diff", BackupConflictKind.NOTE_EDIT),
                BackupConflict("Position", "run-1", "Diff", BackupConflictKind.READING_POSITION),
            ),
        )
        assertFalse(comparison.isNotesOnlyConflict(mixedSummary))
    }
}
