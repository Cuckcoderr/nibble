package dev.readonmob.reader.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File
import org.json.JSONObject

internal fun uuid(number: Int): String = "00000000-0000-4000-8000-%012x".format(number)

internal fun highlight(number: Int, bookId: String, marker: String, noteId: String? = null, word: Int = number, at: Long = number.toLong()) =
    HighlightEntity(
        id = uuid(number), originalMarkId = uuid(number), bookId = bookId, startWord = word, endWordExclusive = word + 1,
        startChapterIndex = 0, startBlockIndex = 0, startCharOffset = word * 10, endChapterIndex = 0, endBlockIndex = 0,
        endCharOffset = word * 10 + 5, markerId = marker, noteId = noteId, createdAtMillis = at, updatedAtMillis = at,
    )

/** Builds a database exactly as an older version left it, from the schema that version exported. */
internal fun createOldDatabase(context: Context, name: String, version: Int, fill: (SQLiteDatabase) -> Unit) {
    val schemas = listOf(File("schemas"), File("app/schemas"), File("android/app/schemas")).first { it.isDirectory }
    val schema = JSONObject(File(schemas, "dev.readonmob.reader.data.ReaderDatabase/$version.json").readText()).getJSONObject("database")
    val file = context.getDatabasePath(name).apply { parentFile?.mkdirs() }
    SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
        val tables = schema.getJSONArray("entities")
        for (i in 0 until tables.length()) {
            val table = tables.getJSONObject(i)
            val create = { row: JSONObject -> db.execSQL(row.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName"))) }
            create(table)
            table.optJSONArray("indices")?.let { rows -> for (j in 0 until rows.length()) create(rows.getJSONObject(j)) }
        }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
        fill(db)
        db.version = version
    }
}

internal fun SQLiteDatabase.put(table: String, vararg values: Pair<String, Any?>) {
    val row = ContentValues()
    for ((key, value) in values) when (value) {
        null -> row.putNull(key)
        is String -> row.put(key, value)
        is Int -> row.put(key, value)
        is Long -> row.put(key, value)
        is Double -> row.put(key, value)
        else -> error("Unsupported value for $key")
    }
    insertOrThrow(table, null, row)
}

internal val version9Tables = listOf(
    "books", "reading_runs", "read_word_ranges", "notes", "highlights", "note_categories", "writing_drafts", "bookmarks",
    "journal_sections", "journal_entries", "journal_appearance", "journal_stickers", "shelves", "shelf_books", "vocabulary",
    "reading_activity_days", "earned_badges", "goal_revisions", "goal_periods",
)

/** Version 13 took badges, milestones and stickers away. */
internal val removedTables = setOf("journal_appearance", "journal_stickers", "journal_book_stickers", "earned_badges")

/** Every row as text, with the columns by name, so two versions of a table can be compared field by field. */
internal fun rowsOf(table: String, query: (String) -> Cursor): List<Map<String, String?>> = query("SELECT * FROM `$table`").use { cursor ->
    buildList {
        while (cursor.moveToNext()) add((0 until cursor.columnCount).associate { cursor.getColumnName(it) to cursor.getString(it) })
    }.sortedBy { it.toString() }
}

internal fun ReaderDatabase.rows(table: String): List<Map<String, String?>> = rowsOf(table) { openHelper.writableDatabase.query(it) }

/** The rows of an upgraded table with the columns it had before. Version 14 gave a book an empty place. */
internal fun ReaderDatabase.oldRows(table: String): List<Map<String, String?>> = rows(table).map { row ->
    if (table == "books") check("finishedPlace" in row && row["finishedPlace"] == null) { "A book got a place: $row" }
    row - if (table == "books") setOf("finishedPlace") else emptySet()
}
