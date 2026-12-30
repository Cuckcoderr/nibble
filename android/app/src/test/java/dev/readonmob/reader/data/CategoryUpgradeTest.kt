package dev.readonmob.reader.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class CategoryUpgradeTest {
    private lateinit var context: Context
    private val name = "reader.db"
    private val book = "a".repeat(64)
    private val category = "00000000-0000-4000-8000-000000000001"
    private val note = "00000000-0000-4000-8000-000000000002"
    private val mark = "00000000-0000-4000-8000-000000000003"

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
    }

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    @Test
    fun versionNineKeepsItsNotesAndMarksAndTheBookGetsItsCategory() = runBlocking {
        val before = HashMap<String, List<String?>>()
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name).apply { parentFile?.mkdirs() }, null).use { db ->
            createVersionNine(db)
            db.execSQL("INSERT INTO books (id, title, wordCount, importedAtMillis) VALUES ('$book', 'Book', 200, 1)")
            db.execSQL("INSERT INTO note_categories VALUES ('$category', 'Doubts', ${0xFFB85D3B}, 2)")
            db.execSQL("INSERT INTO notes VALUES ('$note', '$book', 1, 4, 'Words', 'Body', 3, 9, '$category', 1, 0, 'mint')")
            db.execSQL("INSERT INTO highlights VALUES ('$mark', '$mark', '$book', 1, 4, 0, 0, 0, 0, 0, 20, 'honey', '$note', 4, 5)")
            for (table in listOf("notes", "highlights", "note_categories")) before[table] = db.rawQuery("SELECT * FROM $table", null).firstRow()
            db.version = 9
        }
        val database = ReaderDatabase.open(context, name)
        try {
            assertEquals(listOf("Doubts", "Ideas", "Habits", "People", "Style", "Funny"), BookCategoryStore(database).forBook(book).map { it.name })
            assertEquals("Doubts", BookCategoryStore(database).lastUsed(book)?.name)
            for ((table, row) in before) {
                val after = database.openHelper.readableDatabase.query("SELECT * FROM $table").firstRow()
                assertEquals(table, row, after.take(row.size))
            }
        } finally {
            database.close()
        }
    }

    private fun createVersionNine(db: SQLiteDatabase) {
        val file = java.io.File("schemas/dev.readonmob.reader.data.ReaderDatabase/9.json")
        val tables = JSONObject(file.readText()).getJSONObject("database").getJSONArray("entities")
        for (i in 0 until tables.length()) {
            val table = tables.getJSONObject(i)
            val rows = listOf(table) + (table.optJSONArray("indices")?.let { list -> List(list.length()) { list.getJSONObject(it) } }.orEmpty())
            for (row in rows) db.execSQL(row.getString("createSql").replace("\${TABLE_NAME}", table.getString("tableName")))
        }
    }

    private fun Cursor.firstRow(): List<String?> = use {
        check(moveToFirst())
        (0 until columnCount).map(::getString)
    }
}
