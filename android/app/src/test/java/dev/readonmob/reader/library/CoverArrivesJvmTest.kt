package dev.readonmob.reader.library

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.Hardcover
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epub.AddedFiles
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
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
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverArrivesJvmTest {
    private lateinit var database: ReaderDatabase
    private val folder = Files.createTempDirectory("readonmob-cover-arrives").toFile()

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), ReaderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
        folder.deleteRecursively()
        Dispatchers.resetMain()
    }

    @Test
    fun aCoverAddedLaterGivesLibraryAndTheBookPageItsShape() = runBlocking {
        val book = BookEntity("a".repeat(64), "Invented", null, wordCount = 100, importedAtMillis = 1L)
        database.readerDao().addBook(book)
        val cover = File(folder, "cover.png")
        val vm = LibraryViewModel.createForTest(
            application = RuntimeEnvironment.getApplication(),
            dao = database.readerDao(),
            placements = database.shelfPlacementDao(),
            coverFileFor = { cover },
        )
        vm.openDetails(book.id)
        val ready = vm.libraryState.filterIsInstance<LibraryUiState.Ready>()
        val page = vm.bookDetails.filterNotNull()
        assertEquals(emptyMap<String, Float>(), withTimeout(5_000) { ready.first() }.coverRatios)
        assertEquals(Hardcover.ORDINARY_RATIO, withTimeout(5_000) { page.first() }.coverRatio, 0f)

        cover.outputStream().use { Bitmap.createBitmap(10, 20, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        AddedFiles.added()

        withTimeout(5_000) { ready.first { it.coverRatios[book.id] == 2f } }
        withTimeout(5_000) { page.first { it.coverRatio == 2f } }
        vm.viewModelScope.cancel()
    }
}
