package dev.readonmob.reader.backup

import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.BookmarkEntity
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.data.NoteCategoryEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ProgressDao
import dev.readonmob.reader.data.ReadWordRangeEntity
import dev.readonmob.reader.data.ReadingActivityDayEntity
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.data.ShelfBookEntity
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.data.VocabularyEntity
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupManifestCodecJvmTest {
    @Test
    fun preservesLongJournalTextAndOrderWithMissingSourcesButRejectsAnUnknownSection() {
        val section = JournalSectionEntity(UUID.randomUUID().toString(), "Travel notes", 0, 100)
        val writing = List(10_000) { "word" }.joinToString(" ")
        val entries = List(100) { index ->
            JournalEntryEntity(UUID.randomUUID().toString(), section.id,
                noteId = UUID.randomUUID().toString(), bookId = "a".repeat(64), startWord = 7,
                excerpt = "Saved passage", reflection = if (index == 50) writing else "Page $index",
                position = index, createdAtMillis = 101L + index, updatedAtMillis = 101L + index)
        }
        val manifest = """{
            "format":"readonmob.local-backup","version":1,"books":[],"includedEpubs":[],
            "readingRuns":[],"readWordRanges":[],"notes":[]
        }"""
        val original = BackupManifestCodec.decodeAndValidate(manifest, emptySet())
            .copy(journalSections = listOf(section), journalEntries = entries)
        val restored = BackupManifestCodec.decodeAndValidate(BackupManifestCodec.encode(original), emptySet())
        assertEquals(entries.map { it.copy(noteId = null, bookId = null) }, restored.journalEntries)
        val stale = BackupManifestCodec.encode(original.copy(journalSections = emptyList()))
        assertTrue(runCatching { BackupManifestCodec.decodeAndValidate(stale, emptySet()) }
            .exceptionOrNull() is BackupFormatException)
    }

    @Test
    fun roundTripsFullVersion1ManifestAndIgnoresUnknownFutureSettingsKeys() {
        val bookId = "1".repeat(64)
        val runId = UUID.randomUUID().toString()
        val noteId = UUID.randomUUID().toString()
        val catId = UUID.randomUUID().toString()
        val shelfId = UUID.randomUUID().toString()
        val sectionId = UUID.randomUUID().toString()
        val entryId = UUID.randomUUID().toString()
        val bookmarkId = UUID.randomUUID().toString()
        val vocabId = UUID.randomUUID().toString()

        val original = BackupPayload(
            books = listOf(BookEntity(bookId, "Night Train", "Author", 200, 1000L, "plate_1", "mark_1", finishedPlace = 3)),
            readingRuns = listOf(ReadingRunEntity(runId, bookId, 1100L, 2000L, 50, 90_000L)),
            readWordRanges = listOf(ReadWordRangeEntity(runId, 0, 120)),
            notes = listOf(NoteEntity(noteId, bookId, 10, 20, "excerpt", "body", 1200L, 1300L, catId, true, true)),
            includedEpubs = listOf(bookId),
            shelves = listOf(ShelfEntity(shelfId, "Winter", 0, 1400L)),
            shelfBooks = listOf(ShelfBookEntity(shelfId, bookId, 0)),
            noteCategories = listOf(NoteCategoryEntity(catId, "Ideas", 0xFF112233, 1150L)),
            bookmarks = listOf(BookmarkEntity(bookmarkId, bookId, 30, "Ch 1", 1250L)),
            journalSections = listOf(JournalSectionEntity(sectionId, "Notebook", 0, 1350L)),
            journalEntries = listOf(JournalEntryEntity(entryId, sectionId, noteId, bookId, 10, "excerpt", "thought", 0, 1360L, 1370L)),
            vocabulary = listOf(VocabularyEntity(vocabId, "lantern", "en", "/l/", "lamp", bookId, 12, 1380L)),
            readingActivityDays = listOf(ReadingActivityDayEntity(20_000L, 90_000L, 120)),
            darkTheme = true,
        )

        val encoded = BackupManifestCodec.encode(original)
        // Simulate a future stage adding an extra key inside settings.
        val forwardJson = encoded.replace("\"dark\":true", "\"dark\":true,\"themeVariant\":\"sepia\"")
        assertNotEquals(encoded, forwardJson)
        val decoded = BackupManifestCodec.decodeAndValidate(forwardJson, setOf(bookId))
        assertEquals(original, decoded)
    }

    @Test
    fun decodesMinimalVersion1ManifestWithDefaults() {
        val bookId = "2".repeat(64)
        val runId = UUID.randomUUID().toString()
        val noteId = UUID.randomUUID().toString()
        val json = """
            {
              "format": "readonmob.local-backup",
              "version": 1,
              "books": [{"id": "$bookId", "title": "Minimal", "author": null, "wordCount": 50, "importedAtMillis": 10}],
              "readingRuns": [{"id": "$runId", "bookId": "$bookId", "startedAtMillis": 20, "finishedAtMillis": null, "resumeWord": null}],
              "readWordRanges": [{"runId": "$runId", "startWord": 0, "endWordExclusive": 10}],
              "notes": [{"id": "$noteId", "bookId": "$bookId", "startWord": 5, "endWordExclusive": 5, "excerpt": null, "body": "point note", "createdAtMillis": 30, "updatedAtMillis": 30}],
              "includedEpubs": []
            }
        """.trimIndent()

        val payload = BackupManifestCodec.decodeAndValidate(json, emptySet())
        assertEquals(1, payload.books.size)
        assertEquals(0L, payload.readingRuns.single().activeMillis)
        assertNull(payload.books.single().bookplateId)
        assertNull(payload.darkTheme)
        assertTrue(payload.shelves.isEmpty())
    }

    @Test
    fun rejectsInvalidManifestsDuplicateIdsAndOutOfBoundsRanges() {
        val bookId = "3".repeat(64)
        val runId = UUID.randomUUID().toString()

        // Duplicate declared EPUB
        val dupIncluded = """
            {
              "format": "readonmob.local-backup",
              "version": 1,
              "books": [{"id": "$bookId", "title": "B", "author": null, "wordCount": 50, "importedAtMillis": 10}],
              "readingRuns": [], "readWordRanges": [], "notes": [],
              "includedEpubs": ["$bookId", "$bookId"]
            }
        """.trimIndent()
        assertTrue(runCatching { BackupManifestCodec.decodeAndValidate(dupIncluded, setOf(bookId)) }.exceptionOrNull() is BackupFormatException)

        // Word range exceeding book.wordCount
        val badRange = """
            {
              "format": "readonmob.local-backup",
              "version": 1,
              "books": [{"id": "$bookId", "title": "B", "author": null, "wordCount": 50, "importedAtMillis": 10}],
              "readingRuns": [{"id": "$runId", "bookId": "$bookId", "startedAtMillis": 20, "finishedAtMillis": null, "resumeWord": 5}],
              "readWordRanges": [{"runId": "$runId", "startWord": 0, "endWordExclusive": 51}],
              "notes": [], "includedEpubs": []
            }
        """.trimIndent()
        assertTrue(runCatching { BackupManifestCodec.decodeAndValidate(badRange, emptySet()) }.exceptionOrNull() is BackupFormatException)

        // Duplicate readingActivityDays epoch
        val dupDay = """
            {
              "format": "readonmob.local-backup",
              "version": 1,
              "books": [], "readingRuns": [], "readWordRanges": [], "notes": [], "includedEpubs": [],
              "readingActivityDays": [
                {"dayEpoch": 20000, "activeMillis": 1000, "creditedWords": 10},
                {"dayEpoch": 20000, "activeMillis": 2000, "creditedWords": 20}
              ]
            }
        """.trimIndent()
        assertTrue(runCatching { BackupManifestCodec.decodeAndValidate(dupDay, emptySet()) }.exceptionOrNull() is BackupFormatException)

        // A day no calendar has closed Profile each time it opened, and Settings with it.
        fun oneDay(dayEpoch: Long) = """
            {
              "format": "readonmob.local-backup",
              "version": 1,
              "books": [], "readingRuns": [], "readWordRanges": [], "notes": [], "includedEpubs": [],
              "readingActivityDays": [{"dayEpoch": $dayEpoch, "activeMillis": 1000, "creditedWords": 10}]
            }
        """.trimIndent()
        listOf(-999_999_999_999L, -2L, ProgressDao.MAX_EPOCH_DAY + 1, Long.MAX_VALUE).forEach { day ->
            assertTrue("$day", runCatching { BackupManifestCodec.decodeAndValidate(oneDay(day), emptySet()) }.exceptionOrNull() is BackupFormatException)
        }
        // A phone whose clock starts at 1970 is a day behind it west of Greenwich.
        listOf(-1L, 0L, ProgressDao.MAX_EPOCH_DAY).forEach { day ->
            assertEquals(day, BackupManifestCodec.decodeAndValidate(oneDay(day), emptySet()).readingActivityDays.single().dayEpoch)
        }

        // Non-object settings field is rejected cleanly
        val badSettings = """
            {
              "format": "readonmob.local-backup",
              "version": 1,
              "books": [], "readingRuns": [], "readWordRanges": [], "notes": [], "includedEpubs": [],
              "settings": "not-an-object"
            }
        """.trimIndent()
        assertTrue(runCatching { BackupManifestCodec.decodeAndValidate(badSettings, emptySet()) }.exceptionOrNull() is BackupFormatException)
    }

    @Test
    fun roundTripsFullAppearanceAndLibraryGridSettings() {
        val settings = BackupSettings(
            appearanceEntries = linkedMapOf(
                "dark" to true,
                "theme" to "midnight",
                "reading_font" to "literata",
                "font_size" to 24,
                "line_height" to "relaxed",
                "reading_margin" to "wide",
                "word_limit" to 60,
                "alignment" to "JUSTIFY",
                "left_handed" to true,
            ),
            libraryGridView = false,
        )
        val original = BackupPayload(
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
            darkTheme = true,
            settings = settings,
        )
        val decoded = BackupManifestCodec.decodeAndValidate(BackupManifestCodec.encode(original), emptySet())
        assertEquals(original, decoded)
    }

    @Test
    fun roundTripsHighlightsAndNotePaperToneAndRejectsInvalidOrOverlappingHighlights() {
        val bookId = "4".repeat(64)
        val noteId = UUID.randomUUID().toString()
        val hlId = UUID.randomUUID().toString()
        val originalMarkId = UUID.randomUUID().toString()
        val original = BackupPayload(
            books = listOf(BookEntity(bookId, "Harbor", "Author", 100, 10L)),
            readingRuns = emptyList(),
            readWordRanges = emptyList(),
            notes = listOf(NoteEntity(noteId, bookId, 5, 10, "quote", "body", 20L, 30L, paperTone = "mint")),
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
                    id = hlId,
                    originalMarkId = originalMarkId,
                    bookId = bookId,
                    startWord = 5,
                    endWordExclusive = 10,
                    startChapterIndex = 0,
                    startBlockIndex = 1,
                    startCharOffset = 4,
                    endChapterIndex = 0,
                    endBlockIndex = 1,
                    endCharOffset = 22,
                    markerId = "sage",
                    noteId = noteId,
                    createdAtMillis = 25L,
                    updatedAtMillis = 35L,
                ),
            ),
        )
        val decoded = BackupManifestCodec.decodeAndValidate(BackupManifestCodec.encode(original), emptySet())
        assertEquals(original, decoded)

        // Inverted source coordinates rejected.
        val inverted = """
            {
              "format": "readonmob.local-backup",
              "version": 1,
              "books": [{"id": "$bookId", "title": "H", "author": null, "wordCount": 100, "importedAtMillis": 10}],
              "readingRuns": [], "readWordRanges": [], "notes": [], "includedEpubs": [],
              "highlights": [{
                "id": "$hlId", "originalMarkId": "$hlId", "bookId": "$bookId",
                "startWord": 1, "endWordExclusive": 3,
                "startChapterIndex": 0, "startBlockIndex": 1, "startCharOffset": 10,
                "endChapterIndex": 0, "endBlockIndex": 1, "endCharOffset": 5,
                "markerId": "honey", "noteId": null, "createdAtMillis": 10, "updatedAtMillis": 10
              }]
            }
        """.trimIndent()
        assertTrue(runCatching { BackupManifestCodec.decodeAndValidate(inverted, emptySet()) }.exceptionOrNull() is BackupFormatException)

        // Overlapping highlights inside the same archive rejected.
        val overlapping = """
            {
              "format": "readonmob.local-backup",
              "version": 1,
              "books": [{"id": "$bookId", "title": "H", "author": null, "wordCount": 100, "importedAtMillis": 10}],
              "readingRuns": [], "readWordRanges": [], "notes": [], "includedEpubs": [],
              "highlights": [
                {
                  "id": "${UUID.randomUUID()}", "originalMarkId": "$hlId", "bookId": "$bookId",
                  "startWord": 1, "endWordExclusive": 4,
                  "startChapterIndex": 0, "startBlockIndex": 0, "startCharOffset": 0,
                  "endChapterIndex": 0, "endBlockIndex": 0, "endCharOffset": 15,
                  "markerId": "honey", "noteId": null, "createdAtMillis": 10, "updatedAtMillis": 10
                },
                {
                  "id": "${UUID.randomUUID()}", "originalMarkId": "$hlId", "bookId": "$bookId",
                  "startWord": 3, "endWordExclusive": 6,
                  "startChapterIndex": 0, "startBlockIndex": 0, "startCharOffset": 10,
                  "endChapterIndex": 0, "endBlockIndex": 0, "endCharOffset": 25,
                  "markerId": "rose", "noteId": null, "createdAtMillis": 11, "updatedAtMillis": 11
                }
              ]
            }
        """.trimIndent()
        assertTrue(runCatching { BackupManifestCodec.decodeAndValidate(overlapping, emptySet()) }.exceptionOrNull() is BackupFormatException)
    }
}
