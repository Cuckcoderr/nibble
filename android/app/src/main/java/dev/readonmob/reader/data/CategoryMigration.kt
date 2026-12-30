package dev.readonmob.reader.data

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase

/** Fills the two category tables of version 10. It only reads the older tables. */
internal object CategoryMigration {
    fun fill(db: SupportSQLiteDatabase) {
        val old = db.query("SELECT id, name, colorArgb, createdAtMillis FROM note_categories").rows {
            NoteCategoryEntity(it.getString(0), it.getString(1), it.getLong(2), it.getLong(3))
        }
        if (old.isEmpty()) return
        val usual = CategoryRules.usualFrom(old)
        for (row in usual) {
            db.execSQL(
                "INSERT INTO usual_categories (id, name, colorId, position, updatedAtMillis) VALUES (?, ?, ?, ?, ?)",
                arrayOf<Any>(row.id, row.name, row.colorId, row.position, row.updatedAtMillis),
            )
        }
        val byId = old.associateBy { it.id }
        val used = (notes(db) + drafts(db)).distinct().groupBy({ it.first }, { byId[it.second] })
        for ((bookId, categories) in used) {
            val known = categories.filterNotNull()
            if (known.isEmpty()) continue
            for (row in CategoryRules.rowsFor(bookId, known, usual)) {
                db.execSQL(
                    "INSERT INTO book_categories (bookId, id, name, colorId, position, createdAtMillis, updatedAtMillis) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    arrayOf<Any>(row.bookId, row.id, row.name, row.colorId, row.position, row.createdAtMillis, row.updatedAtMillis),
                )
            }
        }
    }

    private fun notes(db: SupportSQLiteDatabase): List<Pair<String, String>> =
        db.query("SELECT DISTINCT bookId, categoryId FROM notes WHERE categoryId IS NOT NULL").rows { it.getString(0) to it.getString(1) }

    /** An unfinished note can name a category that no saved note in its book uses yet. */
    private fun drafts(db: SupportSQLiteDatabase): List<Pair<String, String>> =
        db.query("SELECT bookId, payloadVersion, payloadJson FROM writing_drafts WHERE kind = 'note' AND bookId IS NOT NULL").rows {
            val draft = WritingDraftCodec.decode(WritingDraftKind.NOTE, it.getInt(1), it.getString(2)) as? WritingDraftPayload.NoteDraft
            draft?.categoryId?.let { category -> it.getString(0) to category }
        }.filterNotNull()

    private fun <T> Cursor.rows(read: (Cursor) -> T): List<T> = use { buildList { while (moveToNext()) add(read(this@rows)) } }
}
