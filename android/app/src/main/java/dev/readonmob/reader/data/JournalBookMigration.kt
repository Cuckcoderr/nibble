package dev.readonmob.reader.data

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Gives each journal section a look in version 11. The first one receives the color and the words of the shared cover.
 * Version 13 takes the other columns away again, so they only get a value that version 11 allows.
 */
internal object JournalBookMigration {
    fun fill(db: SupportSQLiteDatabase) {
        val sections = db.query("SELECT id FROM journal_sections ORDER BY position, createdAtMillis, id").rows { it.getString(0) }
        val first = sections.firstOrNull() ?: return
        val looks = mutableListOf(
            db.query("SELECT leather, title FROM journal_appearance WHERE id = 1").rows { JournalLooks.fromCover(first, OldJournalCover(it.getString(0), it.getString(1))) }
                .firstOrNull() ?: JournalLooks.start(first, emptyList()).copy(cloth = JournalLooks.FIRST_CLOTH),
        )
        for (id in sections.drop(1)) looks += JournalLooks.start(id, looks)
        for (look in looks) {
            db.execSQL(
                "INSERT INTO journal_books (sectionId, cloth, stamp, edge, paper, font, coverTitle, updatedAtMillis) VALUES (?, ?, 'none', 'plain', 'plain', 'literata', ?, ?)",
                arrayOf<Any>(look.sectionId, look.cloth, look.coverTitle, look.updatedAtMillis),
            )
        }
    }

    private fun <T> Cursor.rows(read: (Cursor) -> T): List<T> = use { buildList { while (moveToNext()) add(read(this@rows)) } }
}
