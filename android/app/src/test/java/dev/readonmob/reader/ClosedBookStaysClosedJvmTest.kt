package dev.readonmob.reader

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Parcel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SAVED_STATE_REGISTRY_OWNER_KEY
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.VIEW_MODEL_STORE_OWNER_KEY
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.enableSavedStateHandles
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.room.Room
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import dev.readonmob.reader.data.BookEntity
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.library.LibraryViewModel
import dev.readonmob.reader.text.TextReaderState
import dev.readonmob.reader.text.TextReaderViewModel
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** A turn of the phone, then Android ending the app. Uses the real saved state of the lifecycle library. */
@OptIn(ExperimentalCoroutinesApi::class)
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED) // It drives the main thread itself.
class ClosedBookStaysClosedJvmTest {
    private val prefsName = "closed-book-${UUID.randomUUID()}"
    private val stores = mutableListOf<ViewModelStore>()
    private var now = 1_000L
    private lateinit var application: Application
    private lateinit var database: ReaderDatabase
    private lateinit var dao: ReaderDao
    private lateinit var preferences: SharedPreferences
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Default)
        application = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(application, ReaderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = database.readerDao()
        preferences = application.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        preferences.edit().clear().putInt("word_limit", 40).commit()
        tempDir = Files.createTempDirectory("readonmob-closed-book").toFile()
    }

    @After
    fun tearDown() {
        stores.forEach { it.clear() }
        database.close()
        preferences.edit().clear().commit()
        tempDir.deleteRecursively()
        Dispatchers.resetMain()
    }

    @Test
    fun aBookClosedAfterATurnStaysClosedWhenTheAppStartsAgain() = runBlocking {
        val book = seedIndexedBook()
        val store = newStore()
        val first = Screen(store, saved = null)
        val reader = first.reader()
        reader.open(book.id)
        reader.awaitReady()
        val turned = Screen(store, first.save())
        assertSame(reader, turned.reader())

        now += 20_000L
        reader.close()
        reader.settle()
        val runs = dao.readingRuns(book.id)
        val days = dao.allReadingActivityDays()

        val again = Screen(newStore(), turned.save()).reader()

        assertEquals(TextReaderState.Closed, again.state.value)
        now += 20_000L
        again.close()
        again.settle()
        assertEquals(runs, dao.readingRuns(book.id))
        assertEquals(days, dao.allReadingActivityDays())
    }

    @Test
    fun aBookThatWasOpenComesBackWhenTheAppStartsAgain() = runBlocking {
        val book = seedIndexedBook()
        val store = newStore()
        val first = Screen(store, saved = null)
        first.reader().open(book.id)
        first.reader().awaitReady()
        val turned = Screen(store, first.save())

        val again = Screen(newStore(), turned.save()).reader()

        assertEquals(book.id, again.awaitReady().bookId)
    }

    @Test
    fun aBookPageClosedAfterATurnStaysClosedWhenTheAppStartsAgain() = runBlocking {
        val book = seedIndexedBook()
        val store = newStore()
        val first = Screen(store, saved = null)
        val library = first.library()
        library.openDetails(book.id)
        assertNotNull(withTimeout(5_000) { library.bookDetails.first { it != null } })
        val turned = Screen(store, first.save())
        assertSame(library, turned.library())

        library.closeDetails()
        val again = Screen(newStore(), turned.save()).library()

        // A page that came back is read from the database well within this time.
        assertNull(withTimeoutOrNull(2_000) { again.bookDetails.first { it != null } })
    }

    private fun newStore() = ViewModelStore().also { stores += it }

    /** What an activity does with its saved state. The same store means a turn, a new one means a new process. */
    private class Screen(override val viewModelStore: ViewModelStore, saved: Bundle?) : SavedStateRegistryOwner, ViewModelStoreOwner {
        private val registry = LifecycleRegistry(this)
        private val controller = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry

        init {
            controller.performAttach()
            enableSavedStateHandles()
            controller.performRestore(saved)
            registry.currentState = Lifecycle.State.CREATED
        }

        /** Through a parcel, as Android keeps it. */
        fun save(): Bundle {
            val parcel = Parcel.obtain()
            parcel.writeBundle(Bundle().also { controller.performSave(it) })
            parcel.setDataPosition(0)
            return requireNotNull(parcel.readBundle(Screen::class.java.classLoader)).also { parcel.recycle() }
        }

        inline fun <reified T : ViewModel> model(noinline create: (SavedStateHandle) -> T): T {
            val factory = object : ViewModelProvider.Factory {
                override fun <V : ViewModel> create(modelClass: Class<V>, extras: CreationExtras): V =
                    requireNotNull(modelClass.cast(create(extras.createSavedStateHandle())))
            }
            val extras = MutableCreationExtras()
            extras[SAVED_STATE_REGISTRY_OWNER_KEY] = this
            extras[VIEW_MODEL_STORE_OWNER_KEY] = this
            return ViewModelProvider(viewModelStore, factory, extras)[T::class.java]
        }
    }

    private fun Screen.reader(): TextReaderViewModel = model { saved ->
        TextReaderViewModel.createForTest(
            application = application,
            savedState = saved,
            dao = dao,
            indexDirectoryFor = { id -> File(tempDir, id) },
            preferences = preferences,
            clock = { now },
        )
    }

    private fun Screen.library(): LibraryViewModel = model { saved ->
        LibraryViewModel.createForTest(
            application = application,
            savedState = saved,
            dao = dao,
            placements = database.shelfPlacementDao(),
        )
    }

    private suspend fun TextReaderViewModel.awaitReady(): TextReaderState.Ready =
        withTimeout(5_000) { state.first { it is TextReaderState.Ready } as TextReaderState.Ready }

    /** Returns when the writes of a closed reader are done. */
    private suspend fun TextReaderViewModel.settle() =
        withTimeout(5_000) { viewModelScope.coroutineContext.job.children.toList().joinAll() }

    /** One chapter of three sentences with 20 words each. */
    private suspend fun seedIndexedBook(): BookEntity {
        val bookId = UUID.randomUUID().toString().replace("-", "").repeat(2)
        val bookDir = File(tempDir, bookId).apply { check(mkdirs()) }
        val text = StringBuilder()
        val wordOffsets = JSONArray()
        val sentenceEnds = JSONArray()
        repeat(3) {
            repeat(20) {
                if (text.isNotEmpty()) text.append(' ')
                val start = text.length
                text.append("word")
                wordOffsets.put(JSONArray().put(start).put(text.length))
            }
            text.append('.')
            sentenceEnds.put(text.length)
        }
        val block = JSONObject()
            .put("kind", "paragraph")
            .put("text", text.toString())
            .put("wordStart", 0)
            .put("wordOffsets", wordOffsets)
            .put("sentenceEnds", sentenceEnds)
        File(bookDir, "section-0.json").writeText(JSONArray().put(block).toString())
        val section = JSONObject().put("title", "Chapter 1").put("wordStart", 0).put("wordCount", 60).put("blocks", "section-0.json")
        File(bookDir, "index.json").writeText(JSONObject().put("version", 1).put("sections", JSONArray().put(section)).toString())
        val book = BookEntity(id = bookId, title = "Fixture", author = "Fixture Author", wordCount = 60, importedAtMillis = 1_000L)
        dao.addBook(book)
        return book
    }
}
