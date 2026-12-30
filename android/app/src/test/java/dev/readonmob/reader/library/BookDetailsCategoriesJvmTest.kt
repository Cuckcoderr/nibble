package dev.readonmob.reader.library

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.AnnotationStore
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.BookCategoryEntity
import dev.readonmob.reader.data.BookCategoryStore
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.notes.AnnotationsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BookDetailsCategoriesJvmTest {
    private lateinit var database: ReaderDatabase
    private lateinit var categories: BookCategoryStore

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), ReaderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        categories = BookCategoryStore(database)
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun bookDetailsLoadsCategoriesAndUpdatesWhenRecolored() = runBlocking {
        val book = BookEntity("a".repeat(64), "Invented", null, wordCount = 100, importedAtMillis = 1L)
        database.readerDao().addBook(book)
        database.bookCategoryDao().insertIgnore(
            listOf(BookCategoryEntity(book.id, "ideas", "Ideas", HighlightMarker.HONEY.id, 0, 1L, 1L)),
        )
        val vm = LibraryViewModel.createForTest(
            application = RuntimeEnvironment.getApplication(),
            dao = database.readerDao(),
            placements = database.shelfPlacementDao(),
            categoriesForBook = categories::observe,
        )
        vm.openDetails(book.id)
        val initial = withTimeout(5_000) { vm.bookDetails.filterNotNull().first() }
        assertEquals(listOf(BookCategory("ideas", "Ideas", HighlightMarker.HONEY)), initial.categories)

        database.bookCategoryDao().update(book.id, "ideas", "Thoughts", HighlightMarker.ROSE.id, 2L)
        val updated = withTimeout(5_000) {
            vm.bookDetails.filterNotNull().first { it.categories.firstOrNull()?.color == HighlightMarker.ROSE }
        }
        assertEquals(listOf(BookCategory("ideas", "Thoughts", HighlightMarker.ROSE)), updated.categories)
        vm.viewModelScope.cancel()
    }

    @Test
    fun notesStateLoadsBookCategoriesAndUpdatesWhenRecolored() = runBlocking {
        val book = BookEntity("b".repeat(64), "Another", null, wordCount = 100, importedAtMillis = 1L)
        database.readerDao().addBook(book)
        database.bookCategoryDao().insertIgnore(
            listOf(BookCategoryEntity(book.id, "ideas", "Ideas", HighlightMarker.HONEY.id, 0, 1L, 1L)),
        )
        val vm = AnnotationsViewModel.createForTest(
            application = RuntimeEnvironment.getApplication(),
            dao = database.readerDao(),
            annotationStore = AnnotationStore(database),
            bookCategoriesFlow = categories.observeAll(),
        )
        val initial = withTimeout(5_000) { vm.notesState.first { it.isLoaded } }
        assertEquals(listOf(BookCategory("ideas", "Ideas", HighlightMarker.HONEY)), initial.bookCategories.forBook(book.id))

        database.bookCategoryDao().update(book.id, "ideas", "Thoughts", HighlightMarker.ROSE.id, 2L)
        val updated = withTimeout(5_000) {
            vm.notesState.first { it.isLoaded && it.bookCategories.forBook(book.id).firstOrNull()?.color == HighlightMarker.ROSE }
        }
        assertEquals(listOf(BookCategory("ideas", "Thoughts", HighlightMarker.ROSE)), updated.bookCategories.forBook(book.id))
        vm.viewModelScope.cancel()
    }
}
