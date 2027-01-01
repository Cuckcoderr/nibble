package dev.readonmob.reader.library

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.MainActivity
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.booksTab
import dev.readonmob.reader.data.BookMove
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule

internal abstract class BooksByHandFixture {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    protected val app get() = rule.activity.application as ReaderApplication
    private val db get() = app.database.openHelper.writableDatabase
    protected val books = List(6) { "beef$it".padEnd(64, 'b') }
    protected val titles = List(6) { "Handbook $it" }
    protected var shelf = ""

    @Before
    fun seed() = runBlocking {
        val now = System.currentTimeMillis()
        books.forEachIndexed { i, id ->
            db.execSQL("INSERT OR REPLACE INTO books(id,title,author,wordCount,importedAtMillis) VALUES('$id','${titles[i]}','A. Writer',70000,$now)")
            db.execSQL("INSERT INTO reading_runs(id,bookId,startedAtMillis,finishedAtMillis,resumeWord,activeMillis) VALUES('${UUID.randomUUID()}','$id',$now,$now,0,0)")
        }
        shelf = app.database.readerDao().createShelf("By hand", createdAtMillis = now).id
        app.database.shelfPlacementDao().move(books.map { BookMove(it, null) }, shelf, null)
        app.database.invalidationTracker.refreshAsync()
        rule.booksTab("Library").performClick()
        rule.waitUntil("the shelf", 15_000) { rule.onAllNodes(hasContentDescription(titles[1], substring = true)).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    @After
    fun cleanUp() = runBlocking {
        app.database.readerDao().deleteShelf(shelf)
        books.forEach { db.execSQL("DELETE FROM reading_runs WHERE bookId = '$it'"); db.execSQL("DELETE FROM books WHERE id = '$it'") }
        app.database.invalidationTracker.refreshAsync()
    }

    protected fun place(book: Int) = rule.onAllNodes(hasContentDescription(titles[book], substring = true)).fetchSemanticsNodes().first().boundsInRoot
    /** The database has a new order before the screen does, so a test that touches a book next waits for this too. */
    protected fun standsBefore(first: Int, second: Int): Boolean {
        val (one, two) = listOf(first, second).map { rule.onAllNodes(hasContentDescription(titles[it], substring = true)).fetchSemanticsNodes().firstOrNull()?.boundsInRoot }
        return one != null && two != null && one.left < two.left
    }

    protected fun order() = runBlocking { app.database.readerDao().shelfBooks(shelf).map { row -> books.indexOf(row.bookId) } }

    /** Holds a book at [grip] of its width and carries it by [x] and [y] dp. */
    protected fun carry(book: Int, x: Float, y: Float, grip: Float = 0.5f, inHand: () -> Unit = {}) {
        val from = place(book).let { Offset(it.left + it.width * grip, it.center.y) }
        rule.onRoot().performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(20) { moveBy(Offset(x.dp.toPx() / 20, y.dp.toPx() / 20), 16) }
        }
        rule.waitForIdle()
        inHand()
        rule.onRoot().performTouchInput { up() }
        rule.waitForIdle()
    }
}
