package dev.readonmob.reader.notes

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AppDestination
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.NavigationState
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.CategoryRules
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.readerColorScheme
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule

/** The Notes screen with its real view model and database, on two books of its own. */
internal abstract class NotesFlowFixture {
    @get:Rule
    val compose = createComposeRule()

    protected val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ReaderApplication
    protected val dao = app.database.readerDao()
    protected val marks = app.database.highlightDao()
    protected val sea = BookEntity("5ea".padEnd(64, '0'), "The sea wall", "Ada Moss", 90_000, 1)
    protected val hill = BookEntity("411".padEnd(64, '0'), "The hill road", null, 60_000, 1)
    protected val now = System.currentTimeMillis()
    protected val ideas = CategoryRules.starting[0]
    private val people = CategoryRules.starting[2]
    protected var navigation by mutableStateOf(NavigationState(destination = AppDestination.NOTES))
    protected var opened: Pair<String, Int>? = null
    protected var returned = false
    protected var onScreen by mutableStateOf(true)
    protected var bars = 0
    protected open val felt: HapticFeedback? = null
    protected lateinit var diary: JournalViewModel
    protected var back: OnBackPressedDispatcher? = null
    protected lateinit var notes: NotesViewModel

    protected fun uuid(id: String) = UUID.nameUUIDFromBytes(id.toByteArray()).toString()

    protected fun note(id: String, book: BookEntity, age: Long, body: String, category: String? = null, starred: Boolean = false, quote: Boolean = false, word: Int = 10) =
        NoteEntity(uuid(id), book.id, word, word + 5, "passage of $id", body, now - age, now - age, category, starred, quote)

    @Before
    fun seed(): Unit = runBlocking {
        clear()
        dao.insertBookIgnore(sea)
        dao.insertBookIgnore(hill)
        // The books have their own categories, whatever the emulator's usual names are.
        listOf(sea, hill).forEach { app.database.bookCategoryDao().insertIgnore(CategoryRules.rowsFor(it.id, emptyList(), CategoryRules.starting)) }
        dao.addNote(note("n-old", hill, 30, "The road is steep.", ideas.id))
        dao.addNote(note("n-new", sea, 10, "The wall is wet.", people.id, starred = true))
        dao.addNote(note("n-quote", sea, 20, "A line to keep.", ideas.id, quote = true, word = 400))
        marks.upsertAll(listOf(HighlightEntity(uuid("h-new"), uuid("h-new"), sea.id, 10, 15, 0, 0, 0, 0, 0, 9, "sky", uuid("n-new"), now - 10, now - 10)))
    }

    @After
    fun clear(): Unit = runBlocking {
        app.database.openHelper.writableDatabase.execSQL("DELETE FROM books WHERE id IN ('${sea.id}', '${hill.id}')")
    }

    protected fun show(textSize: Float = 1f, leftHanded: Boolean = false, first: String = "The wall is wet.") {
        notes = NotesViewModel(app)
        val annotations = AnnotationsViewModel(app as Application)
        diary = JournalViewModel(app)
        val art = BookArt(app.epubImporter::coverFile, emptyMap())
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            WithBar(bars) { MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                CompositionLocalProvider(
                    LocalReaderMotionScale provides 0f,
                    LocalLeftHanded provides leftHanded,
                    LocalHapticFeedback provides (felt ?: LocalHapticFeedback.current),
                    LocalDensity provides Density(LocalDensity.current.density, textSize),
                ) {
                    Box(Modifier.background(MaterialTheme.colorScheme.background)) {
                        // The activity also hides the screen behind an open panel.
                        Box(if (notes.covered) Modifier.clearAndSetSemantics {} else Modifier) { if (onScreen) NotesDestination(
                            notes, art, PaddingValues(), navigation, active = true,
                            onOpenPassage = { book, word -> opened = book to word },
                            onFilterChange = { navigation = navigation.updateNotesFilters(it) },
                            onAnchorChange = { navigation = navigation.updateNotesAnchor(it) },
                            onDismissFocus = { navigation = navigation.dismissFocusedItem() },
                            returnBackLabel = "Search", onReturnBack = { returned = true },
                        ) }
                        NotesPanels(
                            notes, annotations, diary, art, darkTheme = false, app.bookCategoryStore,
                            onFilter = { navigation = navigation.updateNotesFilters(it) }, onShowInNotes = {}, onOpenPage = {},
                        )
                    }
                }
            } }
        }
        waitFor(first)
    }

    /** The bar at the bottom of the phone, in dp. Not every test phone has one. */
    @Composable
    private fun WithBar(height: Int, content: @Composable () -> Unit) {
        val bar = Insets.of(0, 0, 0, (height * LocalDensity.current.density).toInt())
        val insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.navigationBars(), bar).build()
        DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets), content)
    }

    protected fun waitFor(text: String, there: Boolean = true) = compose.waitUntil("$text: $there", 8_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() == there
    }

    protected fun pressBack() {
        compose.runOnUiThread { checkNotNull(back).onBackPressed() }
        compose.waitForIdle()
    }

    protected fun openPanelOf(text: String) {
        compose.onNodeWithText(text, substring = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    protected fun stored(id: String) = runBlocking { dao.note(uuid(id)) }

    protected fun named(text: String) =
        compose.onNodeWithText(text, substring = true).fetchSemanticsNode().config[SemanticsActions.CustomActions]
}
