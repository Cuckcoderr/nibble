package dev.readonmob.reader.notes

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import dev.readonmob.reader.AppDestination
import dev.readonmob.reader.ApprovedPictures
import dev.readonmob.reader.JournalCoverFace
import dev.readonmob.reader.NotesFilterState
import dev.readonmob.reader.R
import dev.readonmob.reader.ReaderIcon
import dev.readonmob.reader.ReaderPanelHost
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.data.BookCategories
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.JournalSectionEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.text.FoundPassage
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

private const val LIGHTHOUSE = "to-the-lighthouse"

/** The six approved pictures of Notes and Search, with the content of the boards that drew them. See [ApprovedPictures]. */
class NotesApprovedPicturesTest {
    @get:Rule
    val ui = createAndroidComposeRule<ComponentActivity>()

    private val pictures by lazy { ApprovedPictures(ui) }
    private var theme by mutableStateOf(AppTheme.LIGHT)
    private var shown by mutableStateOf<@Composable () -> Unit>({})

    private val books = listOf(
        book(LIGHTHOUSE, "To the Lighthouse", "Virginia Woolf"), book("emma", "Emma", "Jane Austen"), book("moby-dick", "Moby Dick", "Herman Melville"),
        book("walden", "Walden", "Henry David Thoreau"), book("pride-and-prejudice", "Pride and Prejudice", "Jane Austen"),
    )
    private val names = listOf("Ideas", "Habits", "People", "Style", "Funny", "The sea", "Time")
    private val categories = names.zip(HighlightMarker.entries) { name, color -> BookCategory(name, name, color) }
    private val waited = note(LIGHTHOUSE, "which he had looked forward", "James has waited years for one day.", "People")
    private val settled = note(LIGHTHOUSE, "as if it were settled, the expedition were bound to take place", "", "Ideas")
    private val cutting = note(LIGHTHOUSE, "cutting out pictures from the illustrated catalogue", "Small hands, big hopes.", "Ideas")
    private val others = listOf(
        note("emma", "Emma Woodhouse, handsome, clever, and rich", "Austen tells us who she is before anything happens to her.", "Style").copy(starred = true),
        note("moby-dick", "It is a way I have of driving off the spleen", "My reason for long walks.", "Habits"),
        note("walden", "I went to the woods because I wished to live deliberately", "Read this again every January.", "Ideas").copy(starred = true),
        note("pride-and-prejudice", "It is a truth universally acknowledged", "Funny from the first line.", "Funny"),
    )
    private val art by lazy { BookArt(ApprovedPictures::cover, runBlocking { ApprovedPictures.ratios(books.map { it.id }) }) }

    private fun book(id: String, title: String, author: String) = BookEntity(id, title, author, ApprovedPictures.words(id), 1)

    private fun note(book: String, words: String, body: String, category: String) =
        NoteEntity("$book-${words.length}", book, 10, 20, words, body, 0, 0, categoryId = category)

    /** The first note is the newest. */
    private fun list(notes: List<NoteEntity>) = NotesListModel.build(
        books, notes.mapIndexed { i, note -> note.copy(createdAtMillis = 100L - i, updatedAtMillis = 100L - i) }, emptyList(), BookCategories(emptyMap(), categories),
    )

    @Test
    fun savePictures() {
        pictures.start()
        ui.setContent { pictures.Screen(theme) { shown() } }
        notes()
        search()
    }

    private fun notes() {
        val all = list(listOf(waited, settled) + others)
        show { Notes(all) }
        pictures.save("06-notes-light")
        theme = AppTheme.DARK
        pictures.save("06-notes-dark")
        theme = AppTheme.LIGHT
        val more = list(listOf(waited, settled, cutting) + others)
        show { Filter(more, NotesFilterState()) }
        pictures.save("07-notes-filter-1-book")
        val ideas = NotesFilterState(selectedBookId = LIGHTHOUSE, selectedCategoryId = "Ideas")
        show { Filter(more, ideas) }
        pictures.save("07-notes-filter-2-category")
        show { Notes(more, ideas) }
        pictures.save("07-notes-filter-3-applied")
    }

    private fun show(content: @Composable () -> Unit) = ui.runOnIdle { shown = content }

    @Composable
    private fun Notes(list: NotesList, filter: NotesFilterState = NotesFilterState(), panelOpen: Boolean = false) = pictures.Tab(AppDestination.NOTES) { padding ->
        NotesScreen(
            list, SlipWords({ File("/nonexistent") }), art, filter, padding, SlipActions({}, { _, _ -> }, {}, { _, _ -> emptyList() }), {}, {}, panelOpen,
        )
    }

    /** Built as in NotesPanels, which needs the whole app behind it. */
    @Composable
    private fun Filter(list: NotesList, choice: NotesFilterState) = Box {
        Notes(list, panelOpen = true)
        ReaderPanelHost(
            open = true, title = stringResource(R.string.notes_filter), onClose = {},
            corner = {
                val count = list.count(choice)
                if (choice.selectedBookId != null) PanelCorner(ReaderIcon.CHECK, stringResource(R.string.notes_filter_show, count), {}, enabled = count > 0)
            },
            panel = { NotesFilterPanel(list, choice, art, {}, {}) },
        ) {}
    }

    private fun search() {
        val slip = list(listOf(waited)).books.single().slips.single()
        val passages = mapOf(
            LIGHTHOUSE to "for years and years it seemed", "emma" to "had lived nearly twenty-one years in the world with very little to distress or vex her",
            "moby-dick" to "Call me Ishmael. Some years ago", "pride-and-prejudice" to "three-and-twenty years had been insufficient to make his wife understand his character",
        )
        val found = passages.map { (id, text) ->
            BookResults(books.single { it.id == id }, listOf(FoundPassage(0, 5, text)), if (id == LIGHTHOUSE) listOf(slip) else emptyList())
        }
        val entry = JournalEntryEntity("p", "days", reflection = "12 years since I first read Emma. She has not changed. I have.", position = 0, createdAtMillis = 1, updatedAtMillis = 1)
        val journal = JournalResults(JournalSectionEntity("days", "Days", 0, 1), listOf(JournalPage(entry, entry.reflection)))
        val state = SearchState("years", found, listOf(journal), stage = SearchStage.DONE)
        show { pictures.Tab(AppDestination.SEARCH) { padding: PaddingValues -> SearchScreen("years", state, art, padding, SearchActions(), mapOf("days" to JournalCoverFace())) } }
        pictures.save("12-search")
    }
}
