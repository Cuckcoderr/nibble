package dev.readonmob.reader.notes

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AppDestination
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.NavigationState
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.readerColorScheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule

/** Search with its real view models and database. The word is in no other book of the emulator. */
internal abstract class SearchFlowFixture {
    companion object {
        const val WORD = "zqlantern"
        const val SECTION = "5ea00000-0000-4000-8000-000000000002"
        const val NOTE = "5ea00000-0000-4000-8000-000000000001"
    }

    @get:Rule
    val compose = createComposeRule()

    protected val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ReaderApplication
    protected val dao = app.database.readerDao()
    protected val sea = BookEntity("5ea".padEnd(64, '1'), "The sea wall", "Ada Moss", 90_000, 1)
    private var navigation by mutableStateOf(NavigationState(destination = AppDestination.SEARCH))
    protected val did = ArrayList<String>()
    protected lateinit var search: SearchViewModel

    @Before
    fun seed(): Unit = runBlocking {
        clear()
        dao.insertBookIgnore(sea)
        dao.addNote(NoteEntity(NOTE, sea.id, 10, 15, "a passage", "The $WORD is hope.", 1, 1))
        dao.insertJournalSectionIgnore(JournalSectionEntity(SECTION, "Days", 9, 1))
        dao.insertJournalEntryIgnore(JournalEntryEntity("zq-j1", SECTION, bookId = sea.id, startWord = 40, reflection = "My own $WORD.", position = 0, createdAtMillis = 1, updatedAtMillis = 1))
    }

    @After
    fun clear(): Unit = runBlocking {
        app.database.openHelper.writableDatabase.execSQL("DELETE FROM journal_sections WHERE id = '$SECTION'")
        app.database.openHelper.writableDatabase.execSQL("DELETE FROM books WHERE id = '${sea.id}'")
    }

    protected fun show(saved: SavedStateHandle = SavedStateHandle(), type: Boolean = true) {
        search = SearchViewModel(app as Application, saved)
        val notes = NotesViewModel(app)
        val annotations = AnnotationsViewModel(app as Application)
        val diary = JournalViewModel(app)
        val art = BookArt(app.epubImporter::coverFile, emptyMap())
        compose.setContent {
            MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                CompositionLocalProvider(LocalReaderMotionScale provides 0f) {
                    Box(Modifier.background(MaterialTheme.colorScheme.background)) {
                        Box(if (notes.covered) Modifier.clearAndSetSemantics {} else Modifier) {
                            SearchDestination(
                                search, notes, art, PaddingValues(), navigation, active = true,
                                SearchExits(
                                    passage = { id, _, _, _ -> did += id }, note = { id, _, _, word -> did += "$id at $word" },
                                    page = { id, _ -> did += id }, define = { did += "define $it" },
                                ),
                                onType = { navigation = navigation.onSearchQueryEdited() },
                                onAnchorChange = { navigation = navigation.updateSearchAnchor(it) },
                                onDismissMissing = {},
                            )
                        }
                        NotesPanels(
                            notes, annotations, diary, art, darkTheme = false, app.bookCategoryStore, search = search, onFilter = {},
                            onShowInNotes = { did += "notes ${it.id}" }, onOpenPage = { did += "source ${it.id}" },
                        )
                    }
                }
            }
        }
        if (type) compose.runOnIdle { search.type(WORD) }
        waitFor("is hope.")
    }

    protected fun waitFor(text: String, there: Boolean = true) = compose.waitUntil("$text: $there", 15_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() == there
    }
}
