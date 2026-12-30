package dev.readonmob.reader.text

import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReaderDatabase
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

/** Where the saved place stays while pictures come and go. The lists of pictures are written as the app keeps them. */
@OptIn(ExperimentalCoroutinesApi::class)
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class PicturePlaceJvmTest {
    private lateinit var application: Application
    private lateinit var database: ReaderDatabase
    private lateinit var dao: ReaderDao
    private lateinit var folder: File
    private val bookId = "a".repeat(64)

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Default)
        application = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(application, ReaderDatabase::class.java).allowMainThreadQueries().build()
        dao = database.readerDao()
        folder = Files.createTempDirectory("readonmob-picture-place").toFile()
    }

    @After
    fun tearDown() {
        database.close()
        folder.deleteRecursively()
        Dispatchers.resetMain()
    }

    @Test
    fun aPictureSavesNoPlaceAndANewBookOpensOnIt() = runBlocking {
        addBook()
        val reader = reader()

        reader.open(bookId)
        reader.await { it.current.picture?.entry == "a.png" }

        reader.next()
        reader.await { it.current.startWord == 0 }
        assertEquals(0, savedWord())

        reader.next()
        reader.await { it.current.picture?.entry == "b.png" }
        assertEquals("Coming forward, the place stays before the picture", 0, savedWord())

        reader.next()
        reader.await { it.current.startWord == 2 }
        assertEquals(2, savedWord())

        reader.previous()
        reader.await { it.current.picture?.entry == "b.png" }
        assertEquals("Coming backward, the place stays after the picture", 2, savedWord())
    }

    @Test
    fun aChapterFromChaptersOpensOnItsPictureAndANewPassageLengthKeepsIt() = runBlocking {
        addBook()
        val reader = reader()
        reader.open(bookId)
        reader.await()

        reader.openChapter(1)
        val opened = reader.await { it.current.picture?.entry == "c.png" }
        assertEquals("Five six.", opened.textPage.paragraphs.single().text)

        reader.applySettings(opened.settings.copy(wordLimit = 30))
        val changed = reader.await { it.settings.wordLimit == 30 }
        assertEquals("c.png", changed.current.picture?.entry)
    }

    private suspend fun savedWord() = dao.readingRuns(bookId).single().resumeWord

    private suspend fun addBook() {
        val index = File(folder, "$bookId/index").apply { mkdirs() }
        File(index, "index.json").writeText(
            """{"version":1,"wordCount":6,"sections":[""" +
                """{"wordStart":0,"wordCount":4,"blocks":"section-0.json"},""" +
                """{"wordStart":4,"wordCount":2,"blocks":"section-1.json"}]}""",
        )
        File(index, "section-0.json").writeText("[" + block("One two.", 0) + "," + block("Three four.", 2) + "]")
        File(index, "section-1.json").writeText("[" + block("Five six.", 4) + "]")
        File(index, "pictures-v1-0.json").writeText("[" + picture("a.png", 0) + "," + picture("b.png", 1) + "]")
        File(index, "pictures-v1-1.json").writeText("[" + picture("c.png", 0) + "]")
        dao.addBook(BookEntity(id = bookId, title = "Plates", author = "Invented", wordCount = 6, importedAtMillis = 1L))
    }

    private fun picture(entry: String, block: Int) = """{"entry":"$entry","block":$block,"width":400,"height":300}"""

    private fun block(text: String, wordStart: Int): String {
        val space = text.indexOf(' ')
        return """{"kind":"paragraph","text":"$text","wordStart":$wordStart,"wordOffsets":[[0,$space],[${space + 1},${text.length - 1}]],""" +
            """"wordCount":2,"sentenceEnds":[${text.length}]}"""
    }

    private fun reader(): TextReaderViewModel {
        val preferences = application.getSharedPreferences("pictures-${UUID.randomUUID()}", Context.MODE_PRIVATE)
        return TextReaderViewModel.createForTest(
            application = application,
            savedState = SavedStateHandle(),
            dao = dao,
            indexDirectoryFor = { File(folder, "$it/index") },
            preferences = preferences,
        )
    }

    private suspend fun TextReaderViewModel.await(
        predicate: (TextReaderState.Ready) -> Boolean = { true },
    ): TextReaderState.Ready = withTimeout(5_000) {
        state.first { it is TextReaderState.Ready && predicate(it) } as TextReaderState.Ready
    }
}
