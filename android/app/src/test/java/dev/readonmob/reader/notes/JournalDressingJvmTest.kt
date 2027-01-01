package dev.readonmob.reader.notes

import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.ReaderApplication
import dev.readonmob.reader.data.JournalBook
import dev.readonmob.reader.data.JournalLook
import dev.readonmob.reader.data.JournalLooks
import dev.readonmob.reader.data.changeJournalLook
import dev.readonmob.reader.data.createJournalBook
import dev.readonmob.reader.data.observeJournalBooks
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** The page stores each change when the reader makes it, in order, and lose none. */
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED) // It drives the main thread itself.
class JournalDressingJvmTest {
    private val app get() = RuntimeEnvironment.getApplication() as ReaderApplication

    private val models = ViewModelStore()

    @After
    fun tearDown() = app.database.close()

    private fun books(): List<JournalBook> = runBlocking { app.database.observeJournalBooks().first() }
    private fun book(id: String) = books().single { it.section.id == id }
    private fun create(name: String) = runBlocking { app.database.createJournalBook(name) }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!done() && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue(what, done())
    }

    private fun model() = ViewModelProvider.create(models, ViewModelProvider.AndroidViewModelFactory(app))[JournalViewModel::class.java]
        .also { model -> until("loaded") { model.coverLoaded } }

    private fun JournalViewModel.choose(change: (JournalLook) -> JournalLook) {
        checkNotNull(dressing).run { look = change(look) }
        storeDressing()
    }

    private fun JournalViewModel.rename(to: String) {
        checkNotNull(dressing).name = to
        storeDressing()
    }

    /** While [work] runs, the database takes no change of a look. */
    private fun broken(work: () -> Unit) {
        val database = app.database.openHelper.writableDatabase
        database.execSQL("CREATE TRIGGER broken BEFORE INSERT ON journal_books BEGIN SELECT RAISE(ABORT, 'broken'); END")
        work()
        database.execSQL("DROP TRIGGER broken")
    }

    @Test
    fun everyChoiceIsStoredAtOnceAndOnlyForItsBook() {
        val days = create("Days")
        val trips = create("Trips")
        // The words of the old cover stay, although no control shows them now.
        runBlocking { app.database.changeJournalLook(days.id) { it.copy(coverTitle = "Old words") } }
        val other = books().single { it.section.id == trips.id }
        val model = model()
        until("seen") { model.bookLooks[days.id]?.coverTitle == "Old words" }
        model.dressCover(days.id)
        model.choose { it.copy(cloth = "forest") }
        until("cloth") { book(days.id).look.cloth == "forest" }
        model.rename("Long days")
        until("name") { book(days.id).section.title == "Long days" }
        with(book(days.id).look) { assertEquals(listOf("forest", "Old words"), listOf(cloth, coverTitle)) }
        assertNotNull("The page stays open", model.dressing)
        assertEquals(other, book(trips.id))
    }

    @Test
    fun aChangeIsStoredWhenThePageOrTheScreenClosesRightAfterIt() {
        val days = create("Days")
        val model = model()
        model.dressCover(days.id)
        checkNotNull(model.dressing).run { look = look.copy(cloth = "sand") }
        model.leaveDressing()
        assertNull(model.dressing)
        until("left") { book(days.id).look.cloth == "sand" }

        model.dressCover(days.id)
        until("open") { model.dressing != null }
        model.choose { it.copy(cloth = "forest") }
        models.clear()
        until("cleared") { book(days.id).look.cloth == "forest" }
    }

    @Test
    fun fastChangesAreStoredInTheReadersOrder() {
        val days = create("Days")
        val model = model()
        val busy = CountDownLatch(1); val free = CountDownLatch(1)
        val other = thread { app.database.runInTransaction { busy.countDown(); free.await() } }
        busy.await()
        model.dressCover(days.id)
        val start = checkNotNull(model.dressing).look.cloth
        model.choose { it.copy(cloth = "forest") }
        model.choose { it.copy(cloth = "oxblood") }
        model.choose { it.copy(cloth = start) }
        model.leaveDressing()
        // The next page waits for them and starts from the newest look.
        model.dressCover(days.id)
        assertNull(model.dressing)
        free.countDown(); other.join()
        until("open again") { model.dressing != null }
        assertEquals(start, model.dressing?.look?.cloth)
        assertEquals(start, book(days.id).look.cloth)
    }

    @Test
    fun onlyWhatTheReaderTouchedIsWrittenOverTheNewestLook() {
        val days = create("Days")
        val model = model()
        model.dressCover(days.id)
        runBlocking { app.database.changeJournalLook(days.id) { it.copy(coverTitle = "Restored words") } }
        model.choose { it.copy(cloth = "sand") }
        until("cloth") { book(days.id).look.cloth == "sand" }
        assertEquals("Restored words", book(days.id).look.coverTitle)
    }

    @Test
    fun aNewNameDoesNotCountAsANewLook() {
        val days = create("Days")
        val model = model()
        model.dressCover(days.id)
        model.rename("Long days")
        until("name") { book(days.id).section.title == "Long days" }
        assertEquals(JournalLooks.UNTOUCHED, book(days.id).look.updatedAtMillis)
    }

    @Test
    fun aNewBookIsDressedFirstAndMadeByDone() {
        val model = model()
        model.newBook("Journal", thenWrite = true)
        until("cover") { model.dressing != null }
        model.choose { it.copy(cloth = "forest") }
        model.rename("Days")
        assertTrue("Nothing is made before Done", books().isEmpty())
        model.finishDressing()
        until("made") { model.editor != null }
        val made = books().single()
        assertEquals(listOf("Days", "forest"), listOf(made.section.title, made.look.cloth))
        assertEquals(JournalLocation(made.section.id, open = true), model.location)
        assertNull("The page closes", model.dressing)
        assertEquals(made.section.id, model.editor?.section)
    }

    @Test
    fun doneAloneMakesTheBookAndAnotherBookOpensItsOwnPage() {
        val days = create("Days")
        val model = model()
        model.newBook("Trips", thenWrite = false)
        until("cover") { model.dressing != null }
        val shown = checkNotNull(model.dressing).look
        model.finishDressing()
        until("made") { model.dressing == null }
        val trips = books().single { it.section.id != days.id }
        assertEquals("Trips", trips.section.title)
        assertEquals("The book is the one on the page", shown.cloth, trips.look.cloth)
        assertNull(model.editor)
        assertEquals(trips.section.id, model.location.section)
    }

    @Test
    fun theCrossMakesNoNewBook() {
        val model = model()
        model.newBook("Journal", thenWrite = true)
        until("cover") { model.dressing != null }
        model.choose { it.copy(cloth = "sand") }
        model.leaveDressing()
        until("closed") { model.dressing == null }
        assertTrue(books().isEmpty())
    }

    @Test
    fun aNewBookThatCannotBeMadeStaysOnThePage() {
        val model = model()
        model.newBook("Journal", thenWrite = true)
        until("cover") { model.dressing != null }
        broken {
            model.finishDressing()
            until("failed") { model.dressing?.failed == true }
        }
        assertTrue(books().isEmpty())
        model.finishDressing()
        until("made") { model.dressing == null }
        assertEquals(1, books().size)
    }

    @Test
    fun aFailedChangeStaysOnThePageAndIsStoredWithTheNextOneOrOnClosing() {
        val days = create("Days")
        val model = model()
        model.dressCover(days.id)
        broken {
            model.choose { it.copy(cloth = "sand") }
            until("failed") { model.dressing?.failed == true }
        }
        assertEquals("sand", model.dressing?.look?.cloth)
        model.rename("Long days")
        until("stored") { model.dressing?.failed == false }
        with(book(days.id)) { assertEquals(listOf("sand", "Long days"), listOf(look.cloth, section.title)) }

        broken {
            model.choose { it.copy(cloth = "forest") }
            until("failed again") { model.dressing?.failed == true }
        }
        model.leaveDressing()
        until("closed") { book(days.id).look.cloth == "forest" }
        assertNull(model.problem)

        model.dressCover(days.id)
        until("open") { model.dressing != null }
        broken {
            model.choose { it.copy(cloth = "navy") }
            model.leaveDressing()
            until("said on the Journal") { model.problem != null }
            assertEquals("The book is still there, so only the change was not saved", JournalProblem.NOT_SAVED, model.problem)
        }
    }

    /** A new book exists only on its page until Done, so its name and color once went away with the app. */
    @Test
    fun aNewBookComesBackAfterAndroidEndsTheApp() {
        val saved = SavedStateHandle()
        fun start() = JournalViewModel(app, saved).also { model -> until("loaded") { model.coverLoaded } }
        val first = start()
        first.newBook("Journal", thenWrite = true)
        until("open") { first.dressing != null }
        first.choose { it.copy(cloth = "sand") }
        first.rename("Long days")

        val again = start()
        val session = checkNotNull(again.dressing)
        assertEquals(listOf("Long days", "sand", true), listOf(session.name, session.look.cloth, session.thenWrite))
        again.finishDressing()
        until("made") { books().isNotEmpty() && again.dressing == null }
        with(books().single()) { assertEquals(listOf("Long days", "sand"), listOf(section.title, look.cloth)) }
        assertNull("A made book is not on the page again", start().dressing)

        again.newBook("Trips", thenWrite = false)
        until("open again") { again.dressing != null }
        again.leaveDressing()
        assertNull("The cross makes no book", start().dressing)
    }

    @Test
    fun aDeletedBookDoesNotComeBack() {
        val days = create("Days")
        val model = model()
        model.dressCover(days.id)
        runBlocking { app.database.readerDao().deleteJournalSection(days.id) }
        model.choose { it.copy(cloth = "sand") }
        until("failed") { model.dressing?.failed == true }
        assertEquals("sand", model.dressing?.look?.cloth)
        model.rename("Long days")
        model.leaveDressing()
        until("said on the Journal") { model.problem != null }
        assertEquals(JournalProblem.BOOK_CHANGED, model.problem)
        assertTrue(books().isEmpty())
    }
}
