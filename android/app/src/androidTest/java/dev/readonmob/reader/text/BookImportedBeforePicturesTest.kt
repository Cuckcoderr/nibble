package dev.readonmob.reader.text

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.data.BookmarkEntity
import dev.readonmob.reader.data.HighlightEntity
import dev.readonmob.reader.data.NoteEntity
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.epub.EpubImporter
import dev.readonmob.reader.epub.decodePicture
import dev.readonmob.reader.epubPackageXml
import dev.readonmob.reader.numberedSentence
import dev.readonmob.reader.solidPng
import dev.readonmob.reader.writeEpub
import dev.readonmob.reader.xhtmlDoc
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A book that was in the library before pictures: its text index has no list of pictures, and the reader has a place,
 * a mark, a note, a bookmark and words that count as read. Showing its picture changes none of them.
 */
@RunWith(AndroidJUnit4::class)
class BookImportedBeforePicturesTest {
    private val testId = "before-pictures-${UUID.randomUUID()}"
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.cacheDir, testId).apply { check(mkdirs()) }
    private val database = ReaderDatabase.open(context, "$testId.db")
    private val dao = database.readerDao()
    private val importer = EpubImporter(context, dao, File(directory, "library"))
    private val preferences = context.getSharedPreferences(testId, Context.MODE_PRIVATE)

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase("$testId.db")
        context.deleteSharedPreferences(testId)
        directory.deleteRecursively()
    }

    @Test
    fun thePictureIsShownAndTurnedAcrossAndEverythingSavedStaysAsItWas() = runBlocking {
        // Each paragraph is one passage of 42 words.
        val before = (1..3).joinToString(" ") { numberedSentence("first$it", 14) }
        val after = (1..3).joinToString(" ") { numberedSentence("second$it", 14) }
        importer.importBook(Uri.fromFile(book(before, after))) {}
        val bookId = dao.observeBooks().first().single().id
        val index = importer.indexDirectory(bookId)
        index.listFiles().orEmpty().filter { it.name.startsWith("pictures-") }.forEach { check(it.delete()) }
        val sections = sectionFiles(index)

        val runId = UUID.randomUUID().toString()
        dao.addRun(ReadingRunEntity(runId, bookId, startedAtMillis = 1_000L, resumeWord = 0))
        dao.addWordCredit(runId, 0, 20)
        dao.addNote(NoteEntity(UUID.randomUUID().toString(), bookId, 0, 2, "First1 word2", "A thought", 2_000L, 2_000L))
        dao.addBookmark(BookmarkEntity(UUID.randomUUID().toString(), bookId, 44, "After the boat", 3_000L))
        val markId = UUID.randomUUID().toString()
        database.highlightDao().upsert(
            HighlightEntity(
                id = markId, originalMarkId = markId, bookId = bookId, startWord = 0, endWordExclusive = 1,
                startChapterIndex = 0, startBlockIndex = 0, startCharOffset = 0,
                endChapterIndex = 0, endBlockIndex = 0, endCharOffset = 6,
                markerId = "yellow", createdAtMillis = 4_000L, updatedAtMillis = 4_000L,
            ),
        )
        val saved = records(bookId)

        val reader = newViewModel()
        reader.open(bookId)
        val start = reader.awaitReady()
        assertEquals(0, start.current.startWord)

        reader.next()
        val picture = reader.awaitReady { it.current.picture != null }
        assertEquals("A boat", picture.current.picture?.description)
        val file = checkNotNull(picture.bookFile)
        assertNotNull(decodePicture(file, checkNotNull(picture.current.picture).entry, 1080, 1488, 6_000_000L))
        assertEquals(saved, records(bookId))

        reader.next()
        reader.awaitReady { it.current.startWord == 42 }
        reader.previous()
        reader.awaitReady { it.current.picture != null }
        reader.previous()
        reader.awaitReady { it.current.startWord == 0 }
        assertEquals(saved, records(bookId))

        // Left while the picture is on the page.
        reader.next()
        reader.awaitReady { it.current.picture != null }
        reader.close()
        val again = newViewModel()
        again.open(bookId)
        assertEquals(0, again.awaitReady().current.startWord)
        again.next()
        again.awaitReady { it.current.picture != null }
        again.close()

        assertEquals(saved, records(bookId))
        assertEquals(sections, sectionFiles(index))
    }

    private fun book(before: String, after: String): File = writeEpub(
        directory,
        "plates.epub",
        epubPackageXml(
            "Plates",
            """<item id="c0" href="text/ch0.xhtml" media-type="application/xhtml+xml"/>""" +
                """<item id="boat" href="boat.png" media-type="image/png"/>""",
            """<itemref idref="c0"/>""",
        ),
        mapOf(
            "OPS/text/ch0.xhtml" to xhtmlDoc("""<p>$before</p><img src="../boat.png" alt="A boat"/><p>$after</p>"""),
            "OPS/boat.png" to solidPng(320, 240),
        ),
    )

    /** Everything in the text index but the lists of pictures. */
    private fun sectionFiles(index: File): Map<String, List<Byte>> = index.listFiles().orEmpty()
        .filterNot { it.name.startsWith("pictures-") }
        .associate { it.name to it.readBytes().toList() }

    private suspend fun records(bookId: String): List<Any> {
        val runs = dao.readingRuns(bookId)
        return listOf(
            runs,
            runs.map { dao.wordCredit(it.id) },
            dao.notes(bookId),
            dao.bookmarks(bookId),
            database.highlightDao().forBook(bookId),
        )
    }

    // The clock stands still, so no turn is long enough to count as reading.
    private fun newViewModel() = TextReaderViewModel.createForTest(
        application = context.applicationContext as Application,
        savedState = SavedStateHandle(),
        dao = dao,
        indexDirectoryFor = importer::indexDirectory,
        preferences = preferences,
        clock = { 10_000L },
    )

    private suspend fun TextReaderViewModel.awaitReady(
        predicate: (TextReaderState.Ready) -> Boolean = { true },
    ): TextReaderState.Ready = withTimeout(5_000) {
        state.first { it is TextReaderState.Ready && predicate(it) } as TextReaderState.Ready
    }
}
