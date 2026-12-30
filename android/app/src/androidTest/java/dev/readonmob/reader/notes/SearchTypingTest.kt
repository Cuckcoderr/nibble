package dev.readonmob.reader.notes

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.R
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.data.BookCategories
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.readerColorScheme
import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val WORDS = "James has waited years for one day."

/** Every letter the reader types in Search must stay in the field and reach the search. */
@RunWith(AndroidJUnit4::class)
class SearchTypingTest : RealKeysTest() {
    private val databaseName = "search-typing-${UUID.randomUUID()}.db"
    private val label = application.getString(R.string.search_hint)
    private lateinit var database: ReaderDatabase
    private lateinit var search: SearchViewModel

    @Before
    fun open() {
        database = ReaderDatabase.open(application, databaseName)
        val source = searchSource(database, { File("/nonexistent") }, { BookCategories(emptyMap(), emptyList()) })
        search = SearchViewModel(application, SavedStateHandle(), database, source)
    }

    @After
    fun close() {
        database.close()
        application.deleteDatabase(databaseName)
    }

    @Test
    fun everyLetterStaysInTheFieldAndReachesTheSearch() = searching {
        val typed = WORDS.repeat(3)
        type(label, typed)
        assertBoth(typed)

        tap(R.string.search_clear)
        assertBoth("")
        type(label, "years")
        assertBoth("years")
    }

    @Test
    fun aQueryFromOutsideAndATurnedPhoneKeepTheWordsAndTheCursor() = searching { scenario ->
        type(label, "lantern")
        assertBoth("lantern")
        scenario.onActivity { search.type("compass") }
        assertBoth("compass")
        type(label, " rose")
        assertBoth("compass rose")

        scenario.recreate()
        show(scenario)
        assertBoth("compass rose")
        type(label, " garden")
        assertBoth("compass rose garden")
    }

    private fun searching(steps: (ActivityScenario<ComponentActivity>) -> Unit) {
        ActivityScenario.launch(ComponentActivity::class.java).use { show(it); steps(it) }
    }

    private fun show(scenario: ActivityScenario<ComponentActivity>) {
        scenario.onActivity { activity ->
            activity.setContent {
                val query by search.query.collectAsStateWithLifecycle()
                val state by search.state.collectAsStateWithLifecycle()
                MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                    SearchScreen(query, state, BookArt({ File("/nonexistent") }, emptyMap()), PaddingValues(), remember { SearchActions(onType = search::type) })
                }
            }
        }
        eventually("Search did not open") { field(label) }
    }

    private fun assertBoth(expected: String) {
        assertField(label, expected)
        assertSoon(expected) { search.query.value }
    }
}
