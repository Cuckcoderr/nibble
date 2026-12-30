package dev.readonmob.reader.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        BookEntity::class,
        ReadingRunEntity::class,
        NoteEntity::class,
        ReadWordRangeEntity::class,
        ShelfEntity::class,
        ShelfBookEntity::class,
        NoteCategoryEntity::class,
        BookmarkEntity::class,
        JournalSectionEntity::class,
        JournalEntryEntity::class,
        VocabularyEntity::class,
        ReadingActivityDayEntity::class,
        HighlightEntity::class,
        WritingDraftEntity::class,
        GoalRevisionEntity::class,
        GoalPeriodEntity::class,
        BookCategoryEntity::class,
        UsualCategoryEntity::class,
        JournalBookEntity::class,
    ],
    version = 14,
    exportSchema = true,
)
abstract class ReaderDatabase : RoomDatabase() {
    abstract fun readerDao(): ReaderDao
    abstract fun highlightDao(): HighlightDao
    abstract fun writingDraftDao(): WritingDraftDao
    abstract fun progressDao(): ProgressDao
    abstract fun shelfPlacementDao(): ShelfPlacementDao
    abstract fun bookCategoryDao(): BookCategoryDao
    abstract fun journalBookDao(): JournalBookDao

    companion object {
        const val DEFAULT_DATABASE_NAME = "reader.db"

        fun open(context: Context, databaseName: String = DEFAULT_DATABASE_NAME): ReaderDatabase =
            Room.databaseBuilder(context.applicationContext, ReaderDatabase::class.java, databaseName)
                .addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    MIGRATION_5_6,
                    MIGRATION_6_7,
                    MIGRATION_7_8,
                    MIGRATION_8_9,
                    MIGRATION_9_10,
                    MIGRATION_10_11,
                    MIGRATION_11_12,
                    MIGRATION_12_13,
                    MIGRATION_13_14,
                )
                .build()

        /** Drops comic-only data. Text books, runs, word credit, and text notes are copied unchanged. */
        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // SQLite before 3.35 (API < 34) has no DROP COLUMN, so each table is rebuilt and copied.
                db.recreate(
                    "books",
                    "`id` TEXT NOT NULL, `title` TEXT NOT NULL, `author` TEXT, `wordCount` INTEGER NOT NULL, " +
                        "`importedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`)",
                    "id, title, author, wordCount, importedAtMillis",
                    "wordCount > 0",
                )
                db.recreate(
                    "reading_runs",
                    "`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `startedAtMillis` INTEGER NOT NULL, " +
                        "`finishedAtMillis` INTEGER, `resumeWord` INTEGER, PRIMARY KEY(`id`), " +
                        "FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE",
                    "id, bookId, startedAtMillis, finishedAtMillis, resumeWord",
                    "bookId IN (SELECT id FROM books)",
                )
                db.recreate(
                    "notes",
                    "`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `startWord` INTEGER NOT NULL, " +
                        "`endWordExclusive` INTEGER NOT NULL, `excerpt` TEXT, `body` TEXT NOT NULL, " +
                        "`createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
                        "FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE",
                    "id, bookId, startWord, endWordExclusive, excerpt, body, createdAtMillis, updatedAtMillis",
                    "startWord IS NOT NULL AND endWordExclusive IS NOT NULL AND bookId IN (SELECT id FROM books)",
                )
                db.execSQL("DELETE FROM read_word_ranges WHERE runId NOT IN (SELECT id FROM reading_runs)")
                db.execSQL("DROP TABLE read_comic_pages")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_reading_runs_bookId` ON `reading_runs` (`bookId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_bookId` ON `notes` (`bookId`)")
            }
        }

        /** Adds persisted active reading duration to each reading run for finish-time estimates. */
        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `reading_runs` ADD COLUMN `activeMillis` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Adds user-named shelves and manual per-shelf book ordering for finished books. */
        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `shelves` (" +
                        "`id` TEXT NOT NULL, `name` TEXT NOT NULL, `position` INTEGER NOT NULL, " +
                        "`createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `shelf_books` (" +
                        "`shelfId` TEXT NOT NULL, `bookId` TEXT NOT NULL, `position` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`shelfId`, `bookId`), " +
                        "FOREIGN KEY(`shelfId`) REFERENCES `shelves`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
                        "FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_shelf_books_shelfId` ON `shelf_books` (`shelfId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_shelf_books_bookId` ON `shelf_books` (`bookId`)")
            }
        }

        /** Adds note categories, starring, quotes, bookmarks, and undated journal sections/entries. */
        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `categoryId` TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `starred` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `isQuote` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `note_categories` (" +
                        "`id` TEXT NOT NULL, `name` TEXT NOT NULL, `colorArgb` INTEGER NOT NULL, " +
                        "`createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bookmarks` (" +
                        "`id` TEXT NOT NULL, `bookId` TEXT NOT NULL, `wordOffset` INTEGER NOT NULL, " +
                        "`label` TEXT, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
                        "FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_bookId` ON `bookmarks` (`bookId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `journal_sections` (" +
                        "`id` TEXT NOT NULL, `title` TEXT NOT NULL, `position` INTEGER NOT NULL, " +
                        "`createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `journal_entries` (" +
                        "`id` TEXT NOT NULL, `sectionId` TEXT NOT NULL, `noteId` TEXT, `bookId` TEXT, " +
                        "`startWord` INTEGER, `excerpt` TEXT, `reflection` TEXT NOT NULL, `position` INTEGER NOT NULL, " +
                        "`createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
                        "FOREIGN KEY(`sectionId`) REFERENCES `journal_sections`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
                        "FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL, " +
                        "FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_journal_entries_sectionId` ON `journal_entries` (`sectionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_journal_entries_noteId` ON `journal_entries` (`noteId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_journal_entries_bookId` ON `journal_entries` (`bookId`)")
            }
        }

        /** Adds book cosmetics, saved vocabulary, daily qualifying reading activity, and earned badges. */
        internal val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `books` ADD COLUMN `bookplateId` TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE `books` ADD COLUMN `bookmarkDesignId` TEXT DEFAULT NULL")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `vocabulary` (" +
                        "`id` TEXT NOT NULL, `word` TEXT NOT NULL, `language` TEXT NOT NULL, " +
                        "`pronunciation` TEXT, `definition` TEXT NOT NULL, `bookId` TEXT, `startWord` INTEGER, " +
                        "`createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
                        "FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_vocabulary_bookId` ON `vocabulary` (`bookId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `reading_activity_days` (" +
                        "`dayEpoch` INTEGER NOT NULL, `activeMillis` INTEGER NOT NULL, " +
                        "`creditedWords` INTEGER NOT NULL, PRIMARY KEY(`dayEpoch`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `earned_badges` (" +
                        "`badgeId` TEXT NOT NULL, `earnedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`badgeId`))",
                )
            }
        }

        /** Adds nullable note paperTone, exact highlight fragments, and local private writing drafts. */
        internal val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `paperTone` TEXT DEFAULT NULL")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `highlights` (" +
                        "`id` TEXT NOT NULL, `originalMarkId` TEXT NOT NULL, `bookId` TEXT NOT NULL, " +
                        "`startWord` INTEGER NOT NULL, `endWordExclusive` INTEGER NOT NULL, " +
                        "`startChapterIndex` INTEGER NOT NULL, `startBlockIndex` INTEGER NOT NULL, `startCharOffset` INTEGER NOT NULL, " +
                        "`endChapterIndex` INTEGER NOT NULL, `endBlockIndex` INTEGER NOT NULL, `endCharOffset` INTEGER NOT NULL, " +
                        "`markerId` TEXT NOT NULL, `noteId` TEXT DEFAULT NULL, " +
                        "`createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`), " +
                        "FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
                        "FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_highlights_bookId` ON `highlights` (`bookId`)")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_highlights_bookId_startWord_endWordExclusive` " +
                        "ON `highlights` (`bookId`, `startWord`, `endWordExclusive`)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_highlights_noteId` ON `highlights` (`noteId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_highlights_originalMarkId` ON `highlights` (`originalMarkId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `writing_drafts` (" +
                        "`id` TEXT NOT NULL, `kind` TEXT NOT NULL, `targetId` TEXT DEFAULT NULL, " +
                        "`bookId` TEXT DEFAULT NULL, `startWord` INTEGER DEFAULT NULL, `endWordExclusive` INTEGER DEFAULT NULL, " +
                        "`sectionId` TEXT DEFAULT NULL, `payloadVersion` INTEGER NOT NULL DEFAULT 1, " +
                        "`payloadJson` TEXT NOT NULL, `updatedAtMillis` INTEGER NOT NULL, `baseRevisionMillis` INTEGER DEFAULT NULL, " +
                        "PRIMARY KEY(`id`), " +
                        "FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
                        "FOREIGN KEY(`sectionId`) REFERENCES `journal_sections`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_writing_drafts_kind` ON `writing_drafts` (`kind`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_writing_drafts_targetId` ON `writing_drafts` (`targetId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_writing_drafts_bookId` ON `writing_drafts` (`bookId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_writing_drafts_sectionId` ON `writing_drafts` (`sectionId`)")
            }
        }

        /**
         * Adds award provenance and a local seen flag, immutable goal revisions and completed goal periods.
         * Existing awards keep their IDs and dates, are marked legacy and are never re-celebrated.
         */
        internal val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `earned_badges` ADD COLUMN `grantKind` TEXT NOT NULL DEFAULT 'legacy'")
                db.execSQL("ALTER TABLE `earned_badges` ADD COLUMN `seen` INTEGER NOT NULL DEFAULT 1")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `goal_revisions` (" +
                        "`id` TEXT NOT NULL, `familyId` TEXT NOT NULL, `goalType` TEXT NOT NULL, `target` INTEGER NOT NULL, " +
                        "`startEpochDay` INTEGER NOT NULL, `endEpochDayExclusive` INTEGER DEFAULT NULL, `zoneId` TEXT NOT NULL, " +
                        "`includeRereads` INTEGER NOT NULL DEFAULT 0, `createdAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_goal_revisions_familyId` ON `goal_revisions` (`familyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_goal_revisions_goalType` ON `goal_revisions` (`goalType`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `goal_periods` (" +
                        "`familyId` TEXT NOT NULL, `periodKey` TEXT NOT NULL, `revisionId` TEXT NOT NULL, `goalType` TEXT NOT NULL, " +
                        "`startEpochDay` INTEGER NOT NULL, `endEpochDayExclusive` INTEGER NOT NULL, `target` INTEGER NOT NULL, " +
                        "`actual` INTEGER NOT NULL, `state` TEXT NOT NULL, `completedAtMillis` INTEGER DEFAULT NULL, " +
                        "`updatedAtMillis` INTEGER NOT NULL, `seen` INTEGER NOT NULL DEFAULT 1, PRIMARY KEY(`familyId`, `periodKey`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_goal_periods_revisionId` ON `goal_periods` (`revisionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_goal_periods_goalType` ON `goal_periods` (`goalType`)")
            }
        }

        internal val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE journal_appearance (
                    id INTEGER NOT NULL PRIMARY KEY, leather TEXT NOT NULL, title TEXT NOT NULL,
                    paper TEXT NOT NULL, font TEXT NOT NULL, trimId TEXT NOT NULL)""")
                db.execSQL("""CREATE TABLE journal_stickers (
                    id TEXT NOT NULL PRIMARY KEY, coverId INTEGER NOT NULL, asset TEXT NOT NULL,
                    x REAL NOT NULL, y REAL NOT NULL, width REAL NOT NULL, rotation REAL NOT NULL,
                    layer INTEGER NOT NULL, FOREIGN KEY(coverId) REFERENCES journal_appearance(id) ON DELETE CASCADE)""")
                db.execSQL("CREATE INDEX index_journal_stickers_coverId ON journal_stickers(coverId)")
                db.execSQL("UPDATE writing_drafts SET sectionId = NULL, bookId = NULL WHERE kind = 'journal_entry'")
            }
        }

        /** Gives each book its own categories. No note, draft or old category is rewritten. */
        internal val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `book_categories` (`bookId` TEXT NOT NULL, `id` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, `colorId` TEXT NOT NULL, `position` INTEGER NOT NULL, " +
                        "`createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`bookId`, `id`), " +
                        "FOREIGN KEY(`bookId`) REFERENCES `books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `usual_categories` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`colorId` TEXT NOT NULL, `position` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL("ALTER TABLE `highlights` ADD COLUMN `categoryId` TEXT DEFAULT NULL")
                CategoryMigration.fill(db)
            }
        }

        /** Gives each journal section its own look. No entry, section or draft is rewritten, and the old cover stays as it was. */
        internal val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `journal_books` (`sectionId` TEXT NOT NULL, `cloth` TEXT NOT NULL, " +
                        "`stamp` TEXT NOT NULL, `edge` TEXT NOT NULL, `paper` TEXT NOT NULL, `font` TEXT NOT NULL, " +
                        "`coverTitle` TEXT NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`sectionId`), " +
                        "FOREIGN KEY(`sectionId`) REFERENCES `journal_sections`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `journal_book_stickers` (`sectionId` TEXT NOT NULL, `id` TEXT NOT NULL, " +
                        "`asset` TEXT NOT NULL, `x` REAL NOT NULL, `y` REAL NOT NULL, `width` REAL NOT NULL, " +
                        "`rotation` REAL NOT NULL, `layer` INTEGER NOT NULL, PRIMARY KEY(`sectionId`, `id`), " +
                        "FOREIGN KEY(`sectionId`) REFERENCES `journal_books`(`sectionId`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("ALTER TABLE `journal_appearance` ADD COLUMN `sectionId` TEXT DEFAULT NULL")
                JournalBookMigration.fill(db)
            }
        }

        /** Lets the reader place and size the journals on their shelf. Every journal starts where the app puts it. */
        internal val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (column in listOf("placeX", "placeY", "placeWidth")) db.execSQL("ALTER TABLE `journal_books` ADD COLUMN `$column` REAL DEFAULT NULL")
                db.execSQL("ALTER TABLE `journal_books` ADD COLUMN `placeLayer` INTEGER DEFAULT NULL")
            }
        }

        /** Takes away badges, stickers and every part of a journal's look but its color. The books, their pages and their places stay. */
        internal val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (table in listOf("journal_book_stickers", "journal_stickers", "journal_appearance", "earned_badges")) db.execSQL("DROP TABLE `$table`")
                db.recreate(
                    "journal_books",
                    "`sectionId` TEXT NOT NULL, `cloth` TEXT NOT NULL, `coverTitle` TEXT NOT NULL, `updatedAtMillis` INTEGER NOT NULL, " +
                        "`placeX` REAL DEFAULT NULL, `placeY` REAL DEFAULT NULL, `placeWidth` REAL DEFAULT NULL, `placeLayer` INTEGER DEFAULT NULL, " +
                        "PRIMARY KEY(`sectionId`), " +
                        "FOREIGN KEY(`sectionId`) REFERENCES `journal_sections`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE",
                    "sectionId, cloth, coverTitle, updatedAtMillis, placeX, placeY, placeWidth, placeLayer",
                    "1",
                )
            }
        }

        /** Lets the reader arrange the finished books on no shelf. They keep the order they had until one is moved. */
        internal val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) = db.execSQL("ALTER TABLE `books` ADD COLUMN `finishedPlace` INTEGER DEFAULT NULL")
        }

        private fun SupportSQLiteDatabase.recreate(table: String, columns: String, copied: String, where: String) {
            execSQL("CREATE TABLE `${table}_new` ($columns)")
            execSQL("INSERT INTO `${table}_new` ($copied) SELECT $copied FROM `$table` WHERE $where")
            execSQL("DROP TABLE `$table`")
            execSQL("ALTER TABLE `${table}_new` RENAME TO `$table`")
        }
    }
}
