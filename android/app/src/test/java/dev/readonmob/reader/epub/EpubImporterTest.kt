package dev.readonmob.reader.epub

import android.content.Context
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.epubPackageXml
import dev.readonmob.reader.solidPng
import dev.readonmob.reader.writeEpub
import dev.readonmob.reader.xhtmlDoc
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class EpubImporterTest {
    private val testId = "epub-test-${UUID.randomUUID()}"
    private lateinit var context: Context
    private lateinit var directory: File
    private lateinit var library: File
    private lateinit var database: ReaderDatabase
    private lateinit var dao: ReaderDao
    private lateinit var importer: EpubImporter

    @Before
    fun prepareLibrary() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        directory = File(context.cacheDir, testId).apply { check(mkdirs()) }
        library = File(directory, "library")
        database = ReaderDatabase.open(context, "$testId.db")
        dao = database.readerDao()
        importer = EpubImporter(context, dao, library)
    }

    @After
    fun removeTestLibrary() {
        database.close()
        context.deleteDatabase("$testId.db")
        directory.deleteRecursively()
    }

    @Test
    fun importsSpineOrderCoverAndWordIndexAndReusesAnExactDuplicate() = runBlocking {
        val input = sampleTextEpub()
        val updates = mutableListOf<EpubImportState>()
        val imported = importer.importBook(Uri.fromFile(input), updates::add)
        val book = dao.observeBooks().first().single()

        assertEquals(book.id, imported.bookId)
        assertEquals("Two River Chapters", imported.title)
        assertFalse(imported.alreadyInLibrary)
        assertEquals("text.epub", imported.fileName)
        assertEquals("Fixture Author", book.author)
        assertEquals(10, book.wordCount)
        assertTrue(updates.first() is EpubImportState.Copying)
        assertEquals("text.epub", updates.first().fileName)
        assertTrue(updates.any { it == EpubImportState.Indexing(2, 2, "text.epub", "Two River Chapters") })
        assertEquals(EpubImportState.Saving("text.epub", "Two River Chapters"), updates.last())
        assertTrue(importer.coverFile(book.id).length() > 0)

        val edition = File(library, "books/${book.id}")
        assertArrayEquals(input.readBytes(), File(edition, "book.epub").readBytes())
        val indexDirectory = File(edition, "index")
        val index = JSONObject(File(indexDirectory, "index.json").readText())
        val sections = index.getJSONArray("sections")
        assertEquals(2, sections.length())
        val first = sections.getJSONObject(0)
        val second = sections.getJSONObject(1)
        assertEquals("OPS/text/first chapter.xhtml", first.getString("entry"))
        assertEquals("First in the spine", first.getString("title"))
        assertEquals("Departure", second.getString("title"))
        assertEquals(0, first.getInt("wordStart"))
        assertEquals(6, second.getInt("wordStart"))
        val firstBlocks = File(indexDirectory, first.getString("blocks")).readText()
        assertTrue(firstBlocks.contains("sentenceEnds"))
        assertTrue(firstBlocks.contains("pageBreak"))
        assertFalse(firstBlocks.contains("Invisible words"))

        val duplicate = File(directory, "duplicate.epub")
        input.copyTo(duplicate)
        val duplicateResult = importer.importBook(Uri.fromFile(duplicate)) {}
        assertTrue(duplicateResult.alreadyInLibrary)
        assertEquals(book.id, duplicateResult.bookId)
        assertEquals(book.title, duplicateResult.title)
        assertEquals("duplicate.epub", duplicateResult.fileName)
        assertEquals(listOf(book), dao.observeBooks().first())
        assertEquals(listOf(book.id), File(library, "books").list()?.toList())
    }

    @Test
    fun rejectsFixedLayoutAndImageOnlyEpubs() = runBlocking {
        val image = solidPng()
        val fixedLayout = writeEpub(
            directory,
            "fixed.epub",
            epubPackageXml(
                title = "Fixed Layout",
                metadata = """<meta property="rendition:layout">pre-paginated</meta>""",
                manifest = """<item id="p1" href="text/p1.xhtml" media-type="application/xhtml+xml"/>""",
                spine = """<itemref idref="p1"/>""",
            ),
            mapOf("OPS/text/p1.xhtml" to xhtmlDoc("<p>Page one.</p>")),
        )
        val fixedItemref = writeEpub(
            directory,
            "fixed-itemref.epub",
            epubPackageXml(
                title = "Fixed Spine Item",
                manifest = """<item id="p1" href="text/p1.xhtml" media-type="application/xhtml+xml"/>""",
                spine = """<itemref idref="p1" properties="rendition:layout-pre-paginated"/>""",
            ),
            mapOf("OPS/text/p1.xhtml" to xhtmlDoc("<p>Page one.</p>")),
        )
        val imageOnly = writeEpub(
            directory,
            "images.epub",
            epubPackageXml(
                title = "Image Only",
                manifest = """<item id="a" href="images/page-a.png" media-type="image/png"/>""",
                spine = """<itemref idref="a"/>""",
            ),
            mapOf("OPS/images/page-a.png" to image),
        )

        for ((file, reason) in listOf(
            fixedLayout to EpubImportFailure.FIXED_PAGES,
            fixedItemref to EpubImportFailure.FIXED_PAGES,
            imageOnly to EpubImportFailure.PICTURES_ONLY,
        )) {
            val failure = runCatching { importer.importBook(Uri.fromFile(file)) {} }.exceptionOrNull()
            assertEquals(reason, (failure as EpubImportException).reason)
        }
        assertTrue(dao.observeBooks().first().isEmpty())
        assertFalse(File(library, "importing").exists())
    }

    @Test
    fun prunesOrphanedBookDirectoriesWithoutTouchingKnownBooks() = runBlocking {
        assertEquals(0, importer.pruneOrphanedEditions())

        importer.importBook(Uri.fromFile(sampleTextEpub())) {}
        val book = dao.observeBooks().first().single()
        val orphan = File(library, "books/${"f".repeat(64)}").apply {
            check(mkdirs())
            File(this, "book.epub").writeText("stale comic")
        }

        assertEquals(1, importer.pruneOrphanedEditions())
        assertFalse(orphan.exists())
        assertTrue(File(library, "books/${book.id}/book.epub").isFile)
        assertEquals(0, importer.pruneOrphanedEditions())
    }

    @Test
    fun fallsBackToXmlHeadTitleWhenTocAndBodyHeadingAreMissing() = runBlocking {
        val noHeading = """
            <html xmlns="http://www.w3.org/1999/xhtml">
                <head><title>Prologue</title></head><body><p>A quiet opening paragraph.</p></body>
            </html>
        """.trimIndent().toByteArray()
        val epub = writeEpub(
            directory,
            "xml-title.epub",
            epubPackageXml(
                title = "Book Title",
                manifest = """<item id="p1" href="text/p1.xhtml" media-type="application/xhtml+xml"/>""",
                spine = """<itemref idref="p1"/>""",
            ),
            mapOf("OPS/text/p1.xhtml" to noHeading),
        )
        importer.importBook(Uri.fromFile(epub)) {}
        val book = dao.observeBooks().first().single()
        val index = JSONObject(File(importer.indexDirectory(book.id), "index.json").readText())
        assertEquals("Prologue", index.getJSONArray("sections").getJSONObject(0).getString("title"))
    }

    @Test
    fun aBookMayRepeatAChapterButNotWithoutEnd() = runBlocking {
        fun repeating(times: Int) = writeEpub(
            directory,
            "repeats-$times.epub",
            epubPackageXml(
                title = "Refrain",
                manifest = """<item id="one" href="one.xhtml" media-type="application/xhtml+xml"/>""",
                spine = """<itemref idref="one"/>""".repeat(times),
            ),
            mapOf("OPS/one.xhtml" to xhtmlDoc("<p>One two three.</p>")),
        )
        val chapterBytes = xhtmlDoc("<p>One two three.</p>").size
        suspend fun words(times: Int, mostText: Long): Int = ZipFile(repeating(times)).use { zip ->
            val index = File(directory, "index-$times").apply { mkdirs() }
            EpubIndexer.build(zip, EpubPackageParser.readPackage(zip), index, mostText) { _, _ -> }
        }
        assertEquals(9, words(3, mostText = 3L * chapterBytes))
        assertTrue(runCatching { words(4, mostText = 3L * chapterBytes) }.exceptionOrNull() is UnsupportedEpubException)

        val endless = runCatching { ZipFile(repeating(50_001)).use { EpubPackageParser.readPackage(it) } }
        assertTrue(endless.exceptionOrNull() is UnsupportedEpubException)
    }

    private fun sampleTextEpub(): File = writeEpub(
        directory,
        "text.epub",
        epubPackageXml(
            title = "Two River Chapters",
            identifier = "urn:uuid:8cbc6a3e-8d3d-4745-9732-4aa72ea857e8",
            manifest = """
                <item id="second" href="text/second.xhtml" media-type="application/xhtml+xml"/>
                <item id="first" href="text/first%20chapter.xhtml" media-type="application/xhtml+xml"/>
                <item id="extra" href="text/extra.xhtml" media-type="application/xhtml+xml"/>
                <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                <item id="cover" href="cover.png" media-type="image/png" properties="cover-image"/>
            """,
            spine = """<itemref idref="first"/><itemref idref="extra" linear="no"/><itemref idref="second"/>""",
        ),
        linkedMapOf(
            "OPS/text/second.xhtml" to xhtmlDoc("<h1>Departure</h1><p>Leave before noon.</p>"),
            "OPS/text/first chapter.xhtml" to xhtmlDoc(
                """<h1>Arrival</h1><p>Rain falls slowly. <span epub:type="pagebreak" title="12"/>Roads shine.</p>""" +
                    "<script>Invisible words</script>",
            ),
            "OPS/text/extra.xhtml" to xhtmlDoc("<p>Supplementary content is out of reading order.</p>"),
            "OPS/nav.xhtml" to xhtmlDoc(
                """<nav epub:type="toc"><ol><li><a href="text/first%20chapter.xhtml">First in the spine</a></li></ol></nav>""",
            ),
            "OPS/cover.png" to solidPng(),
        ),
    )
}
