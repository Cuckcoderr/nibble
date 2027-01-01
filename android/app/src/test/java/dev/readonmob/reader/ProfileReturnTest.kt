package dev.readonmob.reader

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/** What Profile keeps and forgets when a page closes or the reader leaves it. Runs the whole app with its own invented records. */
@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class ProfileReturnTest {
    // Wrap the Compose rule so the factory is reset before MainActivity starts.
    @get:Rule(order = -2) val freshApplication: org.junit.rules.TestRule = FreshApplicationRule()
    @get:Rule val rule = createEmptyComposeRule()
    private lateinit var scenario: ActivityScenario<MainActivity>

    private val now = System.currentTimeMillis()
    private val room get() = ApplicationProvider.getApplicationContext<ReaderApplication>().database
    private val db: SupportSQLiteDatabase get() = room.openHelper.writableDatabase

    /** The app's own rows of the tables that a test empties. They come back at the end. */
    private val kept = HashMap<String, List<ContentValues>>()

    @Before
    fun emptyTheDays() {
        for (table in TABLES) {
            kept[table] = db.query("SELECT * FROM $table").use { rows -> generateSequence { if (rows.moveToNext()) rows.values() else null }.toList() }
            db.execSQL("DELETE FROM $table")
        }
        val today = LocalDate.now(ZoneId.systemDefault()).toEpochDay()
        for (day in 0L..20L) db.execSQL("INSERT INTO reading_activity_days(dayEpoch,activeMillis,creditedWords) VALUES(${today - day},1320000,5000)")
        room.invalidationTracker.refreshAsync()
    }

    @After
    fun putTheRecordsBack() {
        if (::scenario.isInitialized) scenario.close()
        db.execSQL("DELETE FROM vocabulary WHERE word = '$WORD' OR bookId LIKE '$MINE%'")
        db.execSQL("DELETE FROM reading_runs WHERE bookId LIKE '$MINE%'")
        db.execSQL("DELETE FROM books WHERE id LIKE '$MINE%'")
        for (table in TABLES) {
            db.execSQL("DELETE FROM $table")
            kept.getValue(table).forEach { db.insert(table, SQLiteDatabase.CONFLICT_REPLACE, it) }
        }
        room.invalidationTracker.refreshAsync()
    }

    private fun Cursor.values() = ContentValues().also { row ->
        for (i in 0 until columnCount) when (getType(i)) {
            Cursor.FIELD_TYPE_NULL -> row.putNull(getColumnName(i))
            Cursor.FIELD_TYPE_INTEGER -> row.put(getColumnName(i), getLong(i))
            Cursor.FIELD_TYPE_FLOAT -> row.put(getColumnName(i), getDouble(i))
            else -> row.put(getColumnName(i), getString(i))
        }
    }

    private fun id(book: Int) = MINE + book.toString().repeat(64 - MINE.length)

    /** Finished books, the newest first, each with [words] saved words. */
    private fun books(count: Int, words: Int) {
        for (b in 0 until count) {
            db.execSQL("INSERT INTO books(id,title,author,wordCount,importedAtMillis) VALUES('${id(b)}','Volume $b','Writer $b',90000,1)")
            db.execSQL("INSERT INTO reading_runs(id,bookId,startedAtMillis,finishedAtMillis,resumeWord,activeMillis) VALUES('${UUID.randomUUID()}','${id(b)}',${now - 900_000_000L},${now - 1_000L * (b + 1)},0,5400000)")
            for (w in 0 until words) db.execSQL("INSERT INTO vocabulary(id,word,language,definition,bookId,startWord,createdAtMillis) VALUES('${UUID.randomUUID()}','term${('a' + w)}$b','xx','Meaning $w','${id(b)}',${w * 10},$w)")
        }
        room.invalidationTracker.refreshAsync()
    }

    private fun wait(what: String, matcher: SemanticsMatcher, there: Boolean = true) =
        rule.waitUntil(what, 15_000) { rule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() == there }

    private fun tap(text: String) = tap(hasText(text) and hasClickAction(), text)
    private fun tap(matcher: SemanticsMatcher, what: String) {
        wait(what, matcher)
        rule.onAllNodes(matcher)[0].performClick()
        rule.waitForIdle()
    }

    private fun arrow() = tap(hasContentDescription("Back"), "arrow")
    private fun scrollTo(matcher: SemanticsMatcher) {
        // The list of the page before can still be there, or its books have not come yet.
        rule.waitUntil("a list with it", 15_000) { runCatching { rule.onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(matcher) }.isSuccess }
    }

    private fun kept(row: String) {
        scrollTo(hasText(row))
        tap(row)
    }

    // Start the activity after seeding Room so its first queries see the entire fixture.
    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    private fun openKept() {
        launch()
        tap("Profile")
        tap("Kept")
        wait("Kept", hasText("Goals"))
    }

    @Test
    fun aGoalThatWasNotSavedIsGoneAfterTheArrow() {
        openKept()
        kept("Goals")
        wait("goals", hasText("No daily goal"))
        rule.onNodeWithContentDescription("Raise to 5 minutes a day").performClick()
        tap(hasContentDescription("Close"), "close goals")
        kept("Goals")
        wait("goals again", hasText("No daily goal"))
        // Back closes the page in the same way.
        rule.onNodeWithContentDescription("Raise to 5 minutes a day").performClick()
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        kept("Goals")
        wait("goals after Back", hasText("No daily goal"))
        // Another tab does not close it.
        rule.onNodeWithContentDescription("Raise to 5 minutes a day").performClick()
        scenario.recreate()
        wait("goals after a rotation", hasText("5 minutes a day"))
    }

    @Test
    fun anotherFinishedBookOpensAtItsTop() {
        books(2, 24)
        openKept()
        val first = hasContentDescription("Volume 0, Writer 0")
        scrollTo(first)
        tap(first, "first book")
        wait("page", hasText("Saved words"))
        scrollTo(hasText("Read it again"))
        arrow()
        tap(hasContentDescription("Volume 1, Writer 1"), "second book")
        wait("second page", hasText("Volume 1"))
        rule.onNodeWithText("Volume 1").assertIsDisplayed()
    }

    @Test
    fun aDeletedWordComesBackAfterAnotherTabAndARotation() {
        db.execSQL("INSERT INTO vocabulary(id,word,language,definition,createdAtMillis) VALUES('${UUID.randomUUID()}','$WORD','en','Calm',5)")
        room.invalidationTracker.refreshAsync()
        openKept()
        kept("Saved words")
        tap(hasContentDescription(WORD, substring = true) or hasText(WORD), WORD)
        tap("Saved from Search")
        scrollTo(hasText("Delete word"))
        tap("Delete word")
        wait("Undo", hasText("Undo"))
        tab("Books")
        tab("Profile")
        wait("Undo after another tab", hasText("Undo"))
        scenario.recreate()
        wait("Undo after a rotation", hasText("Undo"))
        tap("Undo")
        wait("the word", hasText("Delete word"))
        tap("Delete word")
        wait("Undo again", hasText("Undo"))
        arrow()
        wait("the page under it", hasText("Delete word"), there = false)
        wait("Undo is over", hasText("Undo"), there = false)
    }

    @Test
    fun theListByMonthAndTheWholeShelfStayOpenWhenTheHalfChanges() {
        books(9, 0)
        launch()
        tap("Profile")
        tap("Today, 22 min")
        val month = hasText(LocalDate.now().year.toString(), substring = true) and hasClickAction()
        wait("month", month)
        tap("Kept")
        wait("Kept", hasText("Goals") or hasText("Books you finished"))
        val all = hasText("All ", substring = true) and hasText(" books", substring = true) and hasClickAction()
        scrollTo(all)
        tap(all, "the whole shelf")
        val last = hasContentDescription("Volume 8, Writer 8")
        scrollTo(last)
        tap("Activity")
        wait("month still open", month)
        tap("Kept")
        wait("shelf still open", last)
    }

    @Test
    fun theLastBookThatIsGoneClosesItsPage() {
        books(1, 0)
        openKept()
        tap(hasContentDescription("Volume 0, Writer 0"), "book")
        wait("page", hasText("Read it again"))
        db.execSQL("DELETE FROM reading_runs WHERE bookId = '${id(0)}'")
        room.invalidationTracker.refreshAsync()
        wait("Kept again", hasText("Kept"))
        rule.onNodeWithText("Kept").assertIsDisplayed()
    }

    @Test
    fun seeSavedWordsOpensThem() {
        launch()
        tab("Search")
        val field = hasSetTextAction()
        wait("field", field)
        rule.onAllNodes(field)[0].performTextInput(WORD)
        tap("Define “$WORD”")
        val meaning = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        rule.waitUntil("a meaning", 60_000) { rule.onAllNodes(meaning).fetchSemanticsNodes().isNotEmpty() }
        tap(meaning, "meaning")
        tap("Save")
        tap("See saved words")
        wait("the page of words", hasText("Find"))
        arrow()
        wait("Profile", hasText("Activity"))
    }

    private fun tab(name: String) = tap(hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab), name)

    private companion object {
        const val WORD = "serene"
        const val MINE = "feedface"
        val TABLES = listOf("reading_activity_days", "goal_revisions", "goal_periods")
    }
}
