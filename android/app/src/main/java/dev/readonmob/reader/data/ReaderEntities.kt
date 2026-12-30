package dev.readonmob.reader.data

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey val id: String,
    val title: String,
    val author: String?,
    val wordCount: Int,
    val importedAtMillis: Long,
    /** Older versions had bookplates and bookmark designs. Nothing shows them now. They stay, so old copies can still be read. */
    @ColumnInfo(defaultValue = "NULL") val bookplateId: String? = null,
    @ColumnInfo(defaultValue = "NULL") val bookmarkDesignId: String? = null,
    /** Where the reader put it among the finished books on no shelf. Null for a book that was never moved there. */
    @ColumnInfo(defaultValue = "NULL") val finishedPlace: Int? = null,
)

@Entity(
    tableName = "reading_runs",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("bookId")],
)
data class ReadingRunEntity(
    @PrimaryKey val id: String,
    val bookId: String,
    val startedAtMillis: Long,
    val finishedAtMillis: Long? = null,
    val resumeWord: Int? = null,
    @ColumnInfo(defaultValue = "0") val activeMillis: Long = 0L,
)

/** The run that the app opens: the newest unfinished one, or else the newest. A wrong clock can make a finished run seem newer. */
internal fun List<ReadingRunEntity>.openedRun(): ReadingRunEntity? =
    maxWithOrNull(compareBy<ReadingRunEntity> { it.finishedAtMillis == null }.thenBy { it.startedAtMillis }.thenBy { it.id })

data class LibraryBookItem(
    @Embedded val book: BookEntity,
    val finishedRunCount: Int,
    val hasActiveRun: Boolean,
    val firstFinishedAtMillis: Long?,
    val activeResumeWord: Int? = null,
    val activeStartedAtMillis: Long? = null,
) {
    val isFinished: Boolean get() = finishedRunCount > 0 && !hasActiveRun
}

@Entity(
    tableName = "notes",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("bookId")],
)
data class NoteEntity(
    @PrimaryKey val id: String,
    val bookId: String,
    val startWord: Int,
    val endWordExclusive: Int,
    val excerpt: String?,
    val body: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    @ColumnInfo(defaultValue = "NULL") val categoryId: String? = null,
    @ColumnInfo(defaultValue = "0") val starred: Boolean = false,
    @ColumnInfo(defaultValue = "0") val isQuote: Boolean = false,
    @ColumnInfo(defaultValue = "NULL") val paperTone: String? = null,
)

@Entity(
    tableName = "highlights",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["noteId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index("bookId"),
        Index(value = ["bookId", "startWord", "endWordExclusive"]),
        Index("noteId"),
        Index("originalMarkId"),
    ],
)
data class HighlightEntity(
    @PrimaryKey val id: String,
    val originalMarkId: String,
    val bookId: String,
    val startWord: Int,
    val endWordExclusive: Int,
    val startChapterIndex: Int,
    val startBlockIndex: Int,
    val startCharOffset: Int,
    val endChapterIndex: Int,
    val endBlockIndex: Int,
    val endCharOffset: Int,
    val markerId: String,
    @ColumnInfo(defaultValue = "NULL") val noteId: String? = null,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    /** A category in this book. Null on older marks, whose color alone decides. */
    @ColumnInfo(defaultValue = "NULL") val categoryId: String? = null,
)

@Entity(
    tableName = "writing_drafts",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = JournalSectionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sectionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("kind"),
        Index("targetId"),
        Index("bookId"),
        Index("sectionId"),
    ],
)
data class WritingDraftEntity(
    @PrimaryKey val id: String,
    val kind: String,
    @ColumnInfo(defaultValue = "NULL") val targetId: String? = null,
    @ColumnInfo(defaultValue = "NULL") val bookId: String? = null,
    @ColumnInfo(defaultValue = "NULL") val startWord: Int? = null,
    @ColumnInfo(defaultValue = "NULL") val endWordExclusive: Int? = null,
    @ColumnInfo(defaultValue = "NULL") val sectionId: String? = null,
    @ColumnInfo(defaultValue = "1") val payloadVersion: Int = 1,
    val payloadJson: String,
    val updatedAtMillis: Long,
    @ColumnInfo(defaultValue = "NULL") val baseRevisionMillis: Long? = null,
)

@Entity(tableName = "note_categories")
data class NoteCategoryEntity(
    @PrimaryKey val id: String,
    val name: String,
    val colorArgb: Long,
    val createdAtMillis: Long,
)

@Entity(
    tableName = "bookmarks",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("bookId")],
)
data class BookmarkEntity(
    @PrimaryKey val id: String,
    val bookId: String,
    val wordOffset: Int,
    val label: String?,
    val createdAtMillis: Long,
)

@Entity(tableName = "journal_sections")
data class JournalSectionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val position: Int,
    val createdAtMillis: Long,
)

@Entity(
    tableName = "journal_entries",
    foreignKeys = [
        ForeignKey(
            entity = JournalSectionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sectionId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["noteId"],
            onDelete = ForeignKey.SET_NULL,
        ),
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("sectionId"), Index("noteId"), Index("bookId")],
)
data class JournalEntryEntity(
    @PrimaryKey val id: String,
    val sectionId: String,
    val noteId: String? = null,
    val bookId: String? = null,
    val startWord: Int? = null,
    val excerpt: String? = null,
    val reflection: String,
    val position: Int,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
)

@Entity(
    tableName = "vocabulary",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("bookId")],
)
data class VocabularyEntity(
    @PrimaryKey val id: String,
    val word: String,
    val language: String,
    val pronunciation: String?,
    val definition: String,
    val bookId: String? = null,
    val startWord: Int? = null,
    val createdAtMillis: Long,
)

@Entity(tableName = "reading_activity_days")
data class ReadingActivityDayEntity(
    @PrimaryKey val dayEpoch: Long,
    val activeMillis: Long,
    val creditedWords: Int,
)

@Entity(
    tableName = "read_word_ranges",
    primaryKeys = ["runId", "startWord"],
    foreignKeys = [
        ForeignKey(
            entity = ReadingRunEntity::class,
            parentColumns = ["id"],
            childColumns = ["runId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ReadWordRangeEntity(
    val runId: String,
    val startWord: Int,
    val endWordExclusive: Int,
)

@Entity(tableName = "shelves")
data class ShelfEntity(
    @PrimaryKey val id: String,
    val name: String,
    val position: Int,
    val createdAtMillis: Long,
)

@Entity(
    tableName = "shelf_books",
    primaryKeys = ["shelfId", "bookId"],
    foreignKeys = [
        ForeignKey(
            entity = ShelfEntity::class,
            parentColumns = ["id"],
            childColumns = ["shelfId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("shelfId"), Index("bookId")],
)
data class ShelfBookEntity(
    val shelfId: String,
    val bookId: String,
    val position: Int,
)
