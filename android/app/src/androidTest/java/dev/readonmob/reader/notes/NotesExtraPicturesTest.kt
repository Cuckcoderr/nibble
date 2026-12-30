package dev.readonmob.reader.notes

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AppDestination
import dev.readonmob.reader.ApprovedPictures
import dev.readonmob.reader.LocalCoverLooks
import dev.readonmob.reader.NavigationState
import dev.readonmob.reader.NotesFilterMode
import dev.readonmob.reader.NotesFilterState
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.data.BookCategories
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.CategoryRules
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.NoteEntity
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test

/**
 * Saves the parts of Notes and Search that no approved picture shows, so the owner can judge them. Run with -e extras true.
 * The menu and the categories use the real view model and database, on three books that this test adds and removes.
 */
class NotesExtraPicturesTest {
    @get:Rule
    val ui = createAndroidComposeRule<ComponentActivity>()

    private val pictures by lazy { ApprovedPictures(ui, "extras") }
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ReaderApplication
    private val dao = app.database.readerDao()
    private val drawn = listOf("to-the-lighthouse", "emma", "moby-dick").associateBy { UUID.nameUUIDFromBytes(it.toByteArray()).toString().replace("-", "").padEnd(64, 'e') }
    private val books = drawn.entries.zip(listOf("To the Lighthouse" to "Virginia Woolf", "Emma" to "Jane Austen", "Moby Dick" to "Herman Melville")) { (id, cover), (title, author) ->
        BookEntity(id, title, author, ApprovedPictures.words(cover), 1)
    }
    private val now = System.currentTimeMillis()
    private val art by lazy {
        val ratios = runBlocking { ApprovedPictures.ratios(drawn.values.toList()) }
        BookArt({ id -> ApprovedPictures.cover(drawn[id] ?: id) }, drawn.mapNotNull { (id, cover) -> ratios[cover]?.let { id to it } }.toMap())
    }
    private var navigation by mutableStateOf(NavigationState(destination = AppDestination.NOTES))
    private var shown by mutableStateOf<@Composable () -> Unit>({})
    private var added = false

    private fun word(id: Int, vararg values: Any) = app.getString(id, *values)

    private fun note(book: Int, age: Long, words: String, body: String, category: Int) = NoteEntity(
        UUID.nameUUIDFromBytes(body.toByteArray()).toString(), books[book].id, 1_000 - age.toInt(), 1_010 - age.toInt(), words, body,
        now - age, now - age, CategoryRules.starting[category].id,
    )

    private val notes = listOf(
        // The words where the invented book has this passage. Its highlight stays when the note is deleted.
        note(0, 1, "which he had looked forward", "James has waited years for one day.", 2).copy(startWord = 48, endWordExclusive = 53),
        note(0, 2, "as if it were settled, the expedition were bound to take place", "Nothing is settled yet.", 0),
        note(1, 3, "Emma Woodhouse, handsome, clever, and rich", "Austen tells us who she is before anything happens to her.", 3),
        note(2, 4, "It is a way I have of driving off the spleen", "My reason for long walks.", 1),
    )

    /** The menu names the chapter, so each book gets the index of the invented book with its title. */
    private fun addBooks() = runBlocking {
        added = true
        val library = dao.observeBooks().first()
        for (book in books) {
            dao.insertBookIgnore(book)
            app.database.bookCategoryDao().insertIgnore(CategoryRules.rowsFor(book.id, emptyList(), CategoryRules.starting))
            library.firstOrNull { it.title.equals(book.title, ignoreCase = true) && it.id != book.id }
                ?.let { app.epubImporter.indexDirectory(it.id).copyRecursively(app.epubImporter.indexDirectory(book.id), overwrite = true) }
        }
        notes.forEach { dao.addNote(it) }
        val marked = notes.first()
        val mark = UUID.randomUUID().toString()
        app.database.highlightDao().upsertAll(
            listOf(HighlightEntity(mark, mark, marked.bookId, marked.startWord, marked.endWordExclusive, 0, 2, 136, 0, 2, 163, "sky", marked.id, now, now)),
        )
    }

    @After
    fun removeBooks() {
        if (!added) return
        app.database.openHelper.writableDatabase.execSQL("DELETE FROM books WHERE id IN (${books.joinToString { "'${it.id}'" }})")
        books.forEach { app.epubImporter.indexDirectory(it.id).parentFile?.deleteRecursively() }
    }

    @Test
    fun savePictures() {
        pictures.start()
        ui.setContent {
            pictures.Screen {
                CompositionLocalProvider(LocalCoverLooks provides drawn.mapValues { (_, cover) -> ApprovedPictures.LOOKS.getValue(cover) }) { shown() }
            }
        }
        nothingInNotes()
        search()
        oneNoteAndCategories()
    }

    private fun show(content: @Composable () -> Unit) = ui.runOnIdle { shown = content }

    private fun nothingInNotes() {
        val categories = BookCategories(emptyMap(), CategoryRules.starting.map { BookCategory(it.id, it.name, HighlightMarker.entries.first { marker -> marker.id == it.colorId }) })
        val some = NotesListModel.build(books, notes, emptyList(), categories)
        fun list(list: NotesList, filter: NotesFilterState) = show {
            pictures.Tab(AppDestination.NOTES) { padding ->
                NotesScreen(list, SlipWords(app.epubImporter::indexDirectory), art, filter, padding, SlipActions({}, { _, _ -> }, {}, { _, _ -> emptyList() }), {}, {})
            }
        }
        val none = NotesListModel.build(books, emptyList(), emptyList(), categories)
        list(none, NotesFilterState())
        pictures.save("notes-01-no-notes-yet")
        list(none, NotesFilterState(NotesFilterMode.STARRED))
        pictures.save("notes-02-no-starred-notes")
        list(none, NotesFilterState(NotesFilterMode.HIGHLIGHTS))
        pictures.save("notes-03-no-highlights")
        list(some, NotesFilterState(selectedBookId = books[1].id, selectedCategoryId = CategoryRules.starting[4].id))
        pictures.save("notes-04-nothing-in-this-category")
        list(some, NotesFilterState(NotesFilterMode.STARRED, selectedBookId = books[1].id))
        pictures.save("notes-05-nothing-matches-the-filter")
    }

    private fun search() {
        fun state(state: SearchState, missing: String? = null) = show {
            pictures.Tab(AppDestination.SEARCH) { padding -> SearchScreen(state.query, state, art, padding, SearchActions(onDefine = {}), missing = missing) }
        }
        state(SearchState())
        pictures.save("search-1-empty-start")
        state(SearchState("lighthose", stage = SearchStage.DONE))
        pictures.save("search-2-nothing-found")
        state(SearchState("lighthouse", stage = SearchStage.FAILED))
        pictures.save("search-3-error")
        state(SearchState("lighthose", unreadable = listOf(books[2].title), stage = SearchStage.DONE))
        pictures.save("search-4-error-one-book-unreadable")
        state(SearchState("lighthose", stage = SearchStage.DONE), word(R.string.search_missing_note_result))
        pictures.save("search-5-the-opened-note-is-gone")
    }

    private fun oneNoteAndCategories() {
        addBooks()
        val model = NotesViewModel(app)
        val annotations = AnnotationsViewModel(app as Application)
        val diary = JournalViewModel(app)
        show {
            Box {
                pictures.Tab(AppDestination.NOTES) { padding ->
                    NotesDestination(
                        model, art, padding, navigation, active = true, onOpenPassage = { _, _ -> },
                        onFilterChange = { navigation = navigation.updateNotesFilters(it) }, onAnchorChange = {}, onDismissFocus = {}, returnBackLabel = null, onReturnBack = null,
                    )
                }
                NotesPanels(
                    model, annotations, diary, art, darkTheme = false, app.bookCategoryStore,
                    onFilter = { navigation = navigation.updateNotesFilters(it) }, onShowInNotes = {}, onOpenPage = {},
                )
            }
        }
        val body = notes.first().body
        ui.waitUntil(15_000) { ui.onAllNodesWithText(body, substring = true).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(body, substring = true).performSemanticsAction(SemanticsActions.OnLongClick)
        pictures.save("notes-06-menu-of-one-note")
        press(R.string.slip_delete_note)
        pictures.save("notes-07-question-before-delete-note")
        press(R.string.slip_delete_note)
        ui.waitUntil(8_000) { model.notice != null }
        pictures.save("notes-08-undo-after-deleting")
        ui.runOnIdle { model.dismissNotice() }
        categories(model)
    }

    private fun categories(model: NotesViewModel) {
        val (ideas, habits) = CategoryRules.starting
        ui.runOnIdle { model.panel = NotesPanel.Categories(books[0], NotesFilterState(selectedBookId = books[0].id)) }
        pictures.save("notes-09-categories-of-a-book")
        press(R.string.category_add)
        ui.onNodeWithContentDescription(word(R.string.notes_category_name_hint)).performTextInput("The sea")
        pictures.save("notes-10-make-a-category")
        press(R.string.reader_cancel)
        pressNamed(R.string.category_rename_named, habits.name)
        pictures.save("notes-11-rename-a-category")
        press(R.string.reader_cancel)
        pressNamed(R.string.category_delete_named, ideas.name)
        pictures.save("notes-12-delete-a-category-with-notes")
        press(R.string.reader_cancel)
        pressNamed(R.string.category_delete_named, habits.name)
        ui.waitUntil(8_000) { model.notice != null }
        ui.runOnIdle { model.panel = null }
        pictures.save("notes-13-undo-after-deleting-a-category")
    }

    private fun press(id: Int) = ui.onNodeWithText(word(id)).performClick()

    private fun pressNamed(id: Int, name: String) {
        ui.waitUntil(8_000) { ui.onAllNodesWithContentDescription(word(id, name)).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription(word(id, name)).performClick()
    }
}
