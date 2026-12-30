package dev.readonmob.reader.library

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AppDestination
import dev.readonmob.reader.ApprovedPictures
import dev.readonmob.reader.LocalCoverLooks
import dev.readonmob.reader.LocalLeftHanded
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.ReaderBottomNav
import dev.readonmob.reader.ReaderSystemBars
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.coverLooks
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.JournalEntryEntity
import dev.readonmob.reader.data.LibraryBookItem
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ShelfEntity
import dev.readonmob.reader.data.ShelfPlacement
import dev.readonmob.reader.data.VocabularyEntity
import dev.readonmob.reader.epub.CoverShapes
import dev.readonmob.reader.epub.EpubImportFailure
import dev.readonmob.reader.epub.EpubImportState
import dev.readonmob.reader.navTab
import dev.readonmob.reader.readerColorScheme
import dev.readonmob.reader.text.SavedPlaceSnippet
import dev.readonmob.reader.waitForShownFrame
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/**
 * Run with -e booksPictures true on an emulator that holds invented books. It saves each Books screen as a picture, to
 * compare with docs/design/identity/approved. It only reads the library.
 */
class BooksPicturesTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun savePictures() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("booksPictures") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ReaderApplication
        val dao = app.database.readerDao()
        val library = runBlocking {
            val books = dao.observeLibraryBooks().first()
            val ratios = CoverShapes(app.epubImporter::coverFile).of(books.map { it.book.id })
            buildLibraryState(books, dao.observeShelves().first(), dao.observeShelfBooks().first(), coverRatios = ratios).withDrawnFavorites()
        }
        fun cover(id: String): File = drawnFavorites[id]?.let { ApprovedPictures.cover(id) } ?: app.epubImporter.coverFile(id)
        val empty = LibraryUiState.Ready(emptyList(), emptyList(), emptyList(), emptyList())
        var state by mutableStateOf(library)
        var adding by mutableStateOf<EpubImportState>(EpubImportState.Idle)
        var theme by mutableStateOf(AppTheme.LIGHT)
        var leftHanded by mutableStateOf(false)
        ui.activity.runOnUiThread { ui.activity.enableEdgeToEdge() }
        val emma = library.allBooks.first { it.book.title == "Emma" }
        var page by mutableStateOf(false)
        var placingBook by mutableStateOf<LibraryBookItem?>(null)
        var placed by mutableStateOf(Placing())
        var arranging by mutableStateOf(false)
        ui.setContent {
            MaterialTheme(colorScheme = readerColorScheme(theme)) {
                ReaderSystemBars(theme)
                CompositionLocalProvider(LocalCoverLooks provides state.coverLooks(), LocalLeftHanded provides leftHanded) {
                    val carried = placingBook
                    if (carried != null) {
                        val actions = PlacingActions(::cover, {}, {}, {}, {})
                        PlaceBookScreen(state, carried.book.id, placingTabs, placed, actions)
                    } else if (arranging) {
                        AllShelves(state, AllShelvesActions(::cover, {}, { _, _ -> }, {}, {}, {}, {}))
                    } else if (page) BookPage(emma, app.epubImporter.coverFile(emma.book.id))
                    else Scaffold(
                        containerColor = MaterialTheme.colorScheme.background,
                        bottomBar = {
                            ReaderBottomNav(
                                AppDestination.entries.map { it.navTab() }, AppDestination.LIBRARY, {},
                                background = bottomBarColor(AppDestination.LIBRARY, adding),
                            )
                        },
                    ) { padding ->
                        LibraryScreen(
                            state, adding, ::cover,
                            onImport = {}, onCancelImport = {}, onDismissImport = {}, onOpenBook = {}, onOpenDetails = {}, onRereadBook = {},
                            onCreateShelf = {}, onRenameShelf = { _, _ -> }, onDeleteShelf = {}, onMoveShelf = { _, _ -> },
                            onSetBookShelves = { _, _ -> }, onMoveBookOnShelf = { _, _, _ -> }, outerPadding = padding,
                            chapterPlace = ChapterPlace("The Window", 1, 12),
                        )
                    }
                }
            }
        }
        val chapters = EpubImportState.Indexing(completed = 11, total = 34, bookTitle = "Wuthering Heights")
        for ((tab, name) in listOf("Reading" to "reading", "Library" to "library")) {
            ui.onNodeWithText(tab).performClick()
            save(name)
            for (mode in listOf(AppTheme.DARK, AppTheme.CREAM)) { theme = mode; save("$name-${mode.name.lowercase()}") }
            theme = AppTheme.LIGHT
        }
        ui.onNodeWithText("Reading").performClick()
        for ((name, now) in listOf("add-book" to chapters, "add-book-failed" to EpubImportState.Failed(EpubImportFailure.PICTURES_ONLY))) {
            adding = now
            for (mode in AppTheme.entries) { theme = mode; save("$name-${mode.name.lowercase()}") }
            theme = AppTheme.LIGHT
        }
        leftHanded = true
        save("add-book-failed-left")
        adding = EpubImportState.Idle
        state = empty
        save("first-time-left")
        leftHanded = false
        for (mode in AppTheme.entries) { theme = mode; save("first-time-${mode.name.lowercase()}") }
        state = library
        val (carried, shelves) = placingLibrary(library)
        state = shelves
        placingBook = carried
        for (mode in AppTheme.entries) { theme = mode; save("choose-place-${mode.name.lowercase()}") }
        placed = Placing(ShelfPlacement(shelves.shelves[1].shelf.id, carried.book.id, null, null))
        state = shelves.copy(shelves = shelves.shelves.mapIndexed { i, shelf -> if (i == 1) shelf.copy(books = shelf.books + carried) else shelf })
        for (mode in AppTheme.entries) { theme = mode; save("landed-${mode.name.lowercase()}") }
        theme = AppTheme.LIGHT
        leftHanded = true
        save("landed-left")
        placed = Placing()
        state = shelves
        save("choose-place-left")
        leftHanded = false
        placingBook = null
        state = library
        arranging = true
        for (mode in AppTheme.entries) { theme = mode; save("arrange-${mode.name.lowercase()}") }
        theme = AppTheme.LIGHT
        arranging = false
        page = true
        for (mode in AppTheme.entries) { theme = mode; save("book-page-${mode.name.lowercase()}") }
        theme = AppTheme.LIGHT
        leftHanded = true
        save("book-page-left")
        leftHanded = false
        ui.onNodeWithText("Notes and highlights").performClick()
        save("book-page-marks")
        ui.onNodeWithText("Notes and highlights").performClick()
        ui.onNodeWithText("More").performClick()
        save("book-page-more")
    }

    /** Run once for each screen size and text size. -e booksShape names the pictures. */
    @Test
    fun saveOtherShapes() {
        val shape = InstrumentationRegistry.getArguments().getString("booksShape")
        assumeTrue(shape != null)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ReaderApplication
        val dao = app.database.readerDao()
        val library = runBlocking {
            val books = dao.observeLibraryBooks().first()
            buildLibraryState(books, dao.observeShelves().first(), dao.observeShelfBooks().first(), coverRatios = CoverShapes(app.epubImporter::coverFile).of(books.map { it.book.id }))
        }
        val (carried, shelves) = placingLibrary(library)
        val landed = shelves.copy(shelves = shelves.shelves.mapIndexed { i, shelf -> if (i == 1) shelf.copy(books = shelf.books + carried) else shelf })
        val emma = library.allBooks.first { it.book.title == "Emma" }
        var screen by mutableStateOf(0)
        ui.activity.runOnUiThread { ui.activity.enableEdgeToEdge() }
        ui.setContent {
            MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                val actions = PlacingActions(app.epubImporter::coverFile, {}, {}, {}, {})
                when (screen) {
                    0 -> PlaceBookScreen(shelves, carried.book.id, placingTabs, Placing(), actions)
                    1 -> PlaceBookScreen(landed, carried.book.id, placingTabs, Placing(ShelfPlacement("s1", carried.book.id, null, null)), actions)
                    2 -> AllShelves(shelves, AllShelvesActions(app.epubImporter::coverFile, {}, { _, _ -> }, {}, {}, {}, {}))
                    3 -> BookPage(emma, app.epubImporter.coverFile(emma.book.id))
                    else -> PlaceBookScreen(shelves.copy(shelves = emptyList()), carried.book.id, placingTabs, Placing(), actions)
                }
            }
        }
        for ((i, name) in listOf("choose", "landed", "arrange", "page", "no-shelves").withIndex()) { screen = i; save("$shape-$name") }
    }

    private val placingTabs = listOf(.02f to "sky", .09f to "honey", .31f to "lilac", .62f to "sage", .97f to "rose").map { (at, color) -> PaperTab(at, color) }

    /** The shelves and the finished book of the approved picture. */
    /** The words of the three drawn favorites. The invented library does not have these books. */
    private val drawnFavorites = mapOf("mrs-dalloway" to 64_000, "walden" to 114_000, "my-antonia" to 81_000)

    private suspend fun LibraryUiState.Ready.withDrawnFavorites(): LibraryUiState.Ready {
        if (drawnFavorites.keys.any { !ApprovedPictures.cover(it).isFile }) return this
        val books = drawnFavorites.map { (id, words) -> LibraryBookItem(BookEntity(id, id, null, words, 1L), finishedRunCount = 1, hasActiveRun = false, firstFinishedAtMillis = 1L) }
        return copy(
            allBooks = allBooks + books, coverRatios = coverRatios + ApprovedPictures.ratios(drawnFavorites.keys.toList()),
            shelves = shelves.map { if (it.shelf.name == "Favorites") it.copy(books = books) else it },
        )
    }

    private fun placingLibrary(library: LibraryUiState.Ready): Pair<LibraryBookItem, LibraryUiState.Ready> {
        fun book(title: String) = library.allBooks.first { it.book.title.startsWith(title, ignoreCase = true) }.copy(finishedRunCount = 1, hasActiveRun = false)
        val shelves = listOf(
            "Changed my mind" to listOf("Anna Karenina", "The Great Gatsby", "The Age of Innocence"),
            "For rainy days" to listOf("Alice", "Persuasion", "Pride and Prejudice"),
            "Read on trains" to listOf("Treasure Island", "The Call of the Wild", "The Adventures of Sherlock"),
        ).mapIndexed { i, (name, titles) -> NamedShelf(ShelfEntity("s$i", name, i, 1L), titles.map(::book)) }
        val carried = book("To the Lighthouse")
        return carried to library.copy(allBooks = library.allBooks.map { if (it.book.id == carried.book.id) carried else it }, shelves = shelves)
    }

    /** The marks, counts and dates of the approved picture. */
    @Composable
    private fun BookPage(emma: LibraryBookItem, cover: File) {
        val marks = listOf(.004 to "honey", .13 to "sky", .29 to "rose", .44 to "lilac", .52 to "honey", .69 to "sage").mapIndexed { i, (at, color) ->
            val word = (at * emma.book.wordCount).toInt()
            HighlightEntity("h$i", "h$i", emma.book.id, word, word + 9, 0, 0, 0, 0, 0, 9, color, "n$i", 1L, 1L)
        }
        val notes = marks.mapIndexed { i, mark ->
            NoteEntity("n$i", emma.book.id, mark.startWord, mark.endWordExclusive, "Emma Woodhouse, handsome, clever, and rich", if (i == 1) "The whole book in one line." else "", 1L, 1L)
        }
        val words = List(3) { VocabularyEntity("w$it", "word", "en", null, "meaning", emma.book.id, 1, 1L) }
        val pages = listOf(JournalEntryEntity("j", "s", null, emma.book.id, null, null, "A page", 0, 1L, 1L))
        val shelf = ShelfEntity("s", "For rainy days", 0, 1L)
        BookDetailsScreen(
            BookDetailsState(
                emma.copy(finishedRunCount = 1, firstFinishedAtMillis = 1_718_000_000_000L), listOf(shelf), setOf("s"), null,
                BookRecords(notes, marks, words, pages),
            ),
            cover, onBack = {}, onOpenBook = {}, onMarkFinished = {}, onReread = {}, onCreateShelf = {}, onSetBookShelves = {},
            onDismissCompletionFeedback = {}, place = BookPlace(41, 55, 195),
            savedPlace = { SavedPlaceSnippet(emma.book.id, 41, null, "In this state of schemes, and hopes, and connivance, June opened upon Hartfield.", it) },
        )
    }

    private fun save(name: String) {
        ui.waitForShownFrame()
        // Covers load off the main thread. Wait for the screen to stop changing.
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        var picture = checkNotNull(automation.takeScreenshot())
        var stableSince = SystemClock.elapsedRealtime()
        ui.waitUntil("Books picture $name settles", 10_000) {
            val next = checkNotNull(automation.takeScreenshot())
            if (!picture.sameAs(next)) stableSince = SystemClock.elapsedRealtime()
            picture.recycle()
            picture = next
            SystemClock.elapsedRealtime() - stableSince >= 400
        }
        val folder = File(checkNotNull(ui.activity.getExternalFilesDir(null)), "books-pictures").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        picture.recycle()
    }
}
