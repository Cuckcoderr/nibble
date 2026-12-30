package dev.readonmob.reader.backup

import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.BookmarkEntity
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.data.NoteCategoryEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReadWordRangeEntity
import dev.readonmob.reader.data.ReadingActivityDayEntity
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.data.ShelfBookEntity
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.data.VocabularyEntity
import java.io.File
import java.io.IOException

internal enum class RestoreConflictChoice { KEEP_EXISTING, USE_BACKUP }

internal enum class BackupConflictKind {
    READING_POSITION,
    NOTE_EDIT,
    HIGHLIGHT_EDIT,
    JOURNAL_EDIT,
    CATEGORY_EDIT,
    GOAL_EDIT,
    SHELF_NAME,
    RUN_BOOK_MISMATCH,
    NOTE_BOOK_MISMATCH,
    HIGHLIGHT_BOOK_MISMATCH,
}

internal data class BackupConflict(
    val kind: String,
    val recordId: String,
    val detail: String,
    val type: BackupConflictKind = BackupConflictKind.NOTE_EDIT,
)

internal data class BackupExportSummary(
    val bookCount: Int,
    val includedEpubCount: Int,
)

internal data class BackupRestoreResult(
    val bookCount: Int,
    val restoredEpubCount: Int,
    val noteCount: Int,
    val missingEpubCount: Int = 0,
    val resolvedConflictCount: Int = 0,
)

internal data class BackupPreviewSummary(
    val bookCount: Int,
    val includedEpubCount: Int,
    val epubsToInstallCount: Int,
    val alreadyInstalledEpubCount: Int,
    val missingEpubCount: Int,
    val readingRunCount: Int,
    val noteCount: Int,
    val journalEntryCount: Int,
    val vocabularyCount: Int,
    val readingPositionConflictCount: Int,
    val noteConflictCount: Int,
    val bookMismatchConflictCount: Int,
    val hasSettingsInBackup: Boolean = false,
    val settingsChanges: List<String> = emptyList(),
    val highlightCount: Int = 0,
    val highlightConflictCount: Int = 0,
    val journalConflictCount: Int = 0,
    val categoryConflictCount: Int = 0,
    val goalConflictCount: Int = 0,
    val shelfNameConflictCount: Int = 0,
    val overlap: HighlightOverlap = HighlightOverlap(),
) {
    val totalConflictCount: Int
        get() = readingPositionConflictCount + noteConflictCount + highlightConflictCount + bookMismatchConflictCount +
            journalConflictCount + categoryConflictCount + goalConflictCount + shelfNameConflictCount
}

/** What each choice does where highlights of the copy overlap other highlights on this phone. */
internal data class HighlightOverlap(val leftOutOfCopy: Int = 0, val replacedOnPhone: Int = 0)

internal data class BackupRecoveryResult(
    val completedTransactions: Int,
    val cleanedTransactions: Int,
    val restoredPriorEditions: Int,
    val cleanedStagingDirectories: Int,
)

internal data class BackupPreview(
    val stagingDirectory: File,
    val payload: BackupPayload,
    val stagedEpubs: Map<String, File>,
    val conflicts: List<BackupConflict>,
    val summary: BackupPreviewSummary = defaultPreviewSummary(payload, conflicts),
    val missingEpubBookIds: Set<String> = emptySet(),
    /** When the copy was made. The archive notes it by itself. Null if another app has packed it without a date. */
    val madeAtMillis: Long? = null,
    internal val onDiscard: (() -> Unit)? = null,
) {
    fun discard() {
        onDiscard?.invoke()
        stagingDirectory.deleteRecursively()
    }
}

internal data class BackupPayload(
    val books: List<BookEntity>,
    val readingRuns: List<ReadingRunEntity>,
    val readWordRanges: List<ReadWordRangeEntity>,
    val notes: List<NoteEntity>,
    val includedEpubs: List<String>,
    val shelves: List<ShelfEntity>,
    val shelfBooks: List<ShelfBookEntity>,
    val noteCategories: List<NoteCategoryEntity>,
    val bookmarks: List<BookmarkEntity>,
    val journalSections: List<JournalSectionEntity>,
    val journalEntries: List<JournalEntryEntity>,
    val vocabulary: List<VocabularyEntity>,
    val readingActivityDays: List<ReadingActivityDayEntity>,
    val darkTheme: Boolean?,
    val settings: BackupSettings = BackupSettings.fromLegacyDark(darkTheme),
    val highlights: List<HighlightEntity> = emptyList(),
    val goals: List<dev.readonmob.reader.data.GoalRevisionEntity> = emptyList(),
    val periods: List<dev.readonmob.reader.data.GoalPeriodEntity> = emptyList(),
    /** The one cover of an older archive. A new archive has none. */
    val journalAppearance: dev.readonmob.reader.data.OldJournalCover? = null,
    /** Null for an archive from before each journal book had its own look. */
    val journalBooks: List<dev.readonmob.reader.data.JournalLook>? = null,
    /** Null for an archive from before each book had its own categories. */
    val categories: CategoryLists? = null,
)

/** [plain] is true if the message helps a reader. Any other message is for the developer. */
internal open class BackupFormatException(message: String, cause: Throwable? = null, val plain: Boolean = false) : IOException(message, cause)

/** The records of a copy are over the size limit, on a save or on a restore. */
internal class BackupTooLargeException : BackupFormatException("Backup manifest is too large.")

/** A save stopped before its end. An unfinished file must not look like a copy, so it is removed if the other app allows it. */
internal class BackupNotSavedException(val fileRemoved: Boolean, cause: Throwable? = null) : IOException("Backup not saved.", cause)

internal class BackupInsufficientSpaceException(message: String, cause: Throwable? = null) : IOException(message, cause)

internal class BackupPublishException(message: String, cause: Throwable? = null) : IOException(message, cause)

internal fun defaultPreviewSummary(
    payload: BackupPayload,
    conflicts: List<BackupConflict>,
): BackupPreviewSummary = BackupPreviewSummary(
    bookCount = payload.books.size,
    includedEpubCount = payload.includedEpubs.size,
    epubsToInstallCount = payload.includedEpubs.size,
    alreadyInstalledEpubCount = 0,
    missingEpubCount = (payload.books.size - payload.includedEpubs.size).coerceAtLeast(0),
    readingRunCount = payload.readingRuns.size,
    noteCount = payload.notes.size,
    journalEntryCount = payload.journalEntries.size,
    vocabularyCount = payload.vocabulary.size,
    readingPositionConflictCount = conflicts.count { it.type == BackupConflictKind.READING_POSITION },
    noteConflictCount = conflicts.count { it.type == BackupConflictKind.NOTE_EDIT },
    bookMismatchConflictCount = conflicts.count {
        it.type == BackupConflictKind.RUN_BOOK_MISMATCH ||
            it.type == BackupConflictKind.NOTE_BOOK_MISMATCH ||
            it.type == BackupConflictKind.HIGHLIGHT_BOOK_MISMATCH
    },
    hasSettingsInBackup = !payload.settings.isEmpty,
    highlightCount = payload.highlights.size,
    highlightConflictCount = conflicts.count { it.type == BackupConflictKind.HIGHLIGHT_EDIT },
    journalConflictCount = conflicts.count { it.type == BackupConflictKind.JOURNAL_EDIT },
    categoryConflictCount = conflicts.count { it.type == BackupConflictKind.CATEGORY_EDIT },
    goalConflictCount = conflicts.count { it.type == BackupConflictKind.GOAL_EDIT },
    shelfNameConflictCount = conflicts.count { it.type == BackupConflictKind.SHELF_NAME },
)
