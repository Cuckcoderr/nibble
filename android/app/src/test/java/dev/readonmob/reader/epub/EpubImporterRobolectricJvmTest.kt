package dev.readonmob.reader.epub

import android.app.Application
import android.net.Uri
import androidx.room.Room
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.data.ReaderDao
import dev.readonmob.reader.data.ReaderDatabase
import dev.readonmob.reader.data.ReadingRunEntity
import dev.readonmob.reader.text.TextBookIndex
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class EpubImporterRobolectricJvmTest {
    private lateinit var application: Application
    private lateinit var database: ReaderDatabase
    private lateinit var dao: ReaderDao
    private lateinit var tempDir: File
    private lateinit var libraryDir: File

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(application, ReaderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = database.readerDao()
        tempDir = Files.createTempDirectory("readonmob-epub-import-test").toFile()
        libraryDir = File(tempDir, "library")
    }

    @After
    fun tearDown() {
        database.close()
        tempDir.deleteRecursively()
    }

    @Test
    fun returnsExactSha256BookIdAndFileNameForNewAndDuplicateImports() = runBlocking {
        val importer = EpubImporter(application, dao, libraryDir)
        val epub = createValidEpub("sample-story.epub", "Sample Story")
        val expectedBookId = sha256Hex(epub.readBytes())

        val updates = mutableListOf<EpubImportState>()
        val imported = importer.importBook(Uri.fromFile(epub), updates::add)

        assertEquals(expectedBookId, imported.bookId)
        assertEquals("Sample Story", imported.title)
        assertFalse(imported.alreadyInLibrary)
        assertEquals("sample-story.epub", imported.fileName)
        assertTrue(updates.first() is EpubImportState.Copying)
        assertEquals("sample-story.epub", updates.first().fileName)
        assertTrue(updates.any { it == EpubImportState.Indexing(1, 1, "sample-story.epub", "Sample Story") })
        assertEquals(EpubImportState.Saving("sample-story.epub", "Sample Story"), updates.last())

        val duplicateCopy = File(tempDir, "renamed-copy.epub").also { epub.copyTo(it) }
        val duplicate = importer.importBook(Uri.fromFile(duplicateCopy)) {}
        assertEquals(expectedBookId, duplicate.bookId)
        assertEquals("Sample Story", duplicate.title)
        assertTrue(duplicate.alreadyInLibrary)
        assertEquals("renamed-copy.epub", duplicate.fileName)
        assertEquals(1, dao.observeBooks().first().size)
    }

    @Test
    fun addingTheSameBookRepairsMissingChaptersAndAnUnreadableIndex() = runBlocking {
        val importer = EpubImporter(application, dao, libraryDir)
        val uri = Uri.fromFile(createValidEpub("repair.epub", "Repair"))
        val id = importer.importBook(uri) {}.bookId
        val original = dao.book(id)
        val run = ReadingRunEntity("283b20a0-4bc6-4a87-87a3-c83e33f821cd", id, startedAtMillis = 1L, resumeWord = 1)
        dao.addRun(run)
        val directory = importer.indexDirectory(id)
        val index = TextBookIndex(directory)
        val chapter = index.chapters().first()
        val slides = index.slides(chapter, 100)
        val before = AddedFiles.count.value

        assertTrue(File(directory, chapter.blocksFile).delete())
        importer.importBook(uri) {}
        assertEquals(slides, index.slides(index.chapters().first(), 100))

        File(directory, "index.json").writeText("{")
        importer.importBook(uri) {}
        assertEquals(slides, index.slides(index.chapters().first(), 100))
        assertEquals(original, dao.book(id))
        assertEquals(run, dao.readingRun(run.id))
        assertTrue(importer.importBook(uri) {}.alreadyInLibrary)
        assertEquals(before + 2, AddedFiles.count.value)
    }

    @Test
    fun failedRepairLeavesTheOriginalEpubAvailable() = runBlocking {
        val importer = EpubImporter(application, dao, libraryDir)
        val source = createValidEpub("repair.epub", "Repair")
        val uri = Uri.fromFile(source)
        val id = importer.importBook(uri) {}.bookId
        File(importer.indexDirectory(id), "index.json").writeText("{")
        val failure = runCatching {
            importer.importBook(uri) { state ->
                if (state is EpubImportState.Saving) assertTrue(File(libraryDir, "importing").deleteRecursively())
            }
        }.exceptionOrNull()
        assertTrue(failure is EpubImportException)
        val edition = File(libraryDir, "books/$id")
        assertEquals(id, sha256Hex(File(edition, "book.epub").readBytes()))

        // Recreate an interruption after the previous directory moved, before the new one arrived.
        assertTrue(edition.renameTo(File(libraryDir, "books/$id.previous")))
        importer.pruneOrphanedEditions()
        assertEquals(id, sha256Hex(File(edition, "book.epub").readBytes()))
    }

    @Test
    fun aFileAddedForABookInTheLibraryIsSaidOnceAndANewBookIsNot() = runBlocking {
        val importer = EpubImporter(application, dao, libraryDir)
        val epub = createValidEpub("again.epub", "Again")
        val before = AddedFiles.count.value
        val first = importer.importBook(Uri.fromFile(epub)) {}
        assertEquals(before, AddedFiles.count.value)

        // As after a restore without files: the book is in the library and its folder is not there.
        assertTrue(File(libraryDir, "books/${first.bookId}").deleteRecursively())
        importer.importBook(Uri.fromFile(epub)) {}
        importer.importBook(Uri.fromFile(epub)) {}
        assertEquals(before + 1, AddedFiles.count.value)
    }

    @Test
    fun reportsUnavailableDamagedUnsupportedAndLowStorageSeparately() = runBlocking {
        val importer = EpubImporter(application, dao, libraryDir)

        val missingFile = File(tempDir, "gone-book.epub")
        val unavailable = runCatching { importer.importBook(Uri.fromFile(missingFile)) {} }.exceptionOrNull()
        assertEquals(EpubImportFailure.SOURCE_UNAVAILABLE, (unavailable as EpubImportException).reason)
        assertEquals("gone-book.epub", unavailable.fileName)

        val damaged = File(tempDir, "corrupt.epub").apply { writeText("not a zip archive") }
        val invalid = runCatching { importer.importBook(Uri.fromFile(damaged)) {} }.exceptionOrNull()
        assertEquals(EpubImportFailure.INVALID_EPUB, (invalid as EpubImportException).reason)
        assertEquals("corrupt.epub", invalid.fileName)
        assertTrue(dao.observeBooks().first().isEmpty())
        assertFalse(File(libraryDir, "importing").exists())

        val fixedLayout = createFixedLayoutEpub("comic-fixed.epub")
        val unsupported = runCatching { importer.importBook(Uri.fromFile(fixedLayout)) {} }.exceptionOrNull()
        assertEquals(EpubImportFailure.FIXED_PAGES, (unsupported as EpubImportException).reason)
        assertEquals("comic-fixed.epub", unsupported.fileName)

        val lowSpaceImporter = EpubImporter(application, dao, libraryDir, usableSpaceProvider = { 16L })
        val valid = createValidEpub("large-book.epub", "Large Book")
        val lowSpace = runCatching { lowSpaceImporter.importBook(Uri.fromFile(valid)) {} }.exceptionOrNull()
        assertEquals(EpubImportFailure.NO_SPACE, (lowSpace as EpubImportException).reason)
        assertEquals("large-book.epub", lowSpace.fileName)

        assertTrue(dao.observeBooks().first().isEmpty())
        assertFalse(File(libraryDir, "importing").exists())
    }

    @Test
    fun cleansUpStagingOnCancelAndSupportsSubsequentImport() = runBlocking {
        val importer = EpubImporter(application, dao, libraryDir)
        val epub = createValidEpub("cancel-me.epub", "Retry Book")
        val expectedBookId = sha256Hex(epub.readBytes())

        val job = launch {
            importer.importBook(Uri.fromFile(epub)) { state ->
                if (state is EpubImportState.Indexing) cancel()
            }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(dao.observeBooks().first().isEmpty())
        assertFalse(File(libraryDir, "importing").exists())

        val retried = importer.importBook(Uri.fromFile(epub)) {}
        assertEquals(expectedBookId, retried.bookId)
        assertEquals(dao.observeBooks().first().single().id, retried.bookId)
        assertFalse(retried.alreadyInLibrary)
    }

    @Test
    fun aMissingFirstPackageDoesNotHideTheExistingPackage() {
        val epub = writeMinimalEpub(
            file = File(tempDir, "two-roots.epub"),
            earlierRoot = """<rootfile full-path="gone.opf" media-type="application/oebps-package+xml"/>""",
            packageXml = """
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                    <manifest><item id="one" href="text/ch1.xhtml" media-type="application/xhtml+xml"/></manifest>
                    <spine><itemref idref="one"/></spine>
                </package>
            """.trimIndent(),
            resources = chapterOne("<html><body>One</body></html>"),
        )
        assertEquals("OPS/text/ch1.xhtml", ZipFile(epub).use(EpubPackageParser::readPackage).spine.single().entry)
    }

    @Test
    fun aBookWithSpecialCharactersInItsFileNamesOpens() = runBlocking {
        val epub = writeMinimalEpub(
            file = File(tempDir, "odd-names.epub"),
            packageXml = """
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                    <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Odd Names</dc:title></metadata>
                    <manifest>
                        <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                        <item id="one" href="a[1].xhtml" media-type="application/xhtml+xml"/>
                        <item id="two" href="{two}.xhtml" media-type="application/xhtml+xml"/>
                        <item id="three" href="a%20b.xhtml" media-type="application/xhtml+xml"/>
                    </manifest>
                    <spine><itemref idref="one"/><itemref idref="two"/><itemref idref="three"/></spine>
                </package>
            """.trimIndent(),
            packagePath = "Book #1/package.opf",
            resources = mapOf(
                "Book #1/nav.xhtml" to """
                    <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body>
                        <nav epub:type="toc"><ol>
                            <li><a href="a[1].xhtml">The gate</a></li>
                            <li><a href="{two}.xhtml">The path</a></li>
                            <li><a href="a%20b.xhtml">The house</a></li>
                        </ol></nav>
                    </body></html>
                """.trimIndent(),
                "Book #1/a[1].xhtml" to page("<p>One two three.</p>"),
                "Book #1/{two}.xhtml" to page("<p>Four five.</p>"),
                "Book #1/a%20b.xhtml" to page("<p>Six seven eight nine.</p>"),
            ),
        )

        val imported = EpubImporter(application, dao, libraryDir).importBook(Uri.fromFile(epub)) {}

        assertEquals(9, dao.book(imported.bookId)?.wordCount)
        val index = libraryDir.walk().single { it.name == "index.json" }.readText()
        val sections = JSONObject(index).getJSONArray("sections")
        assertEquals(
            listOf("The gate", "The path", "The house"),
            List(sections.length()) { sections.getJSONObject(it).getString("title") },
        )
    }

    @Test
    fun aBookWithFileTypesInCapitalsOrWithAnAdditionOpens() = runBlocking {
        val epub = writeMinimalEpub(
            file = File(tempDir, "odd-types.epub"),
            packageXml = """
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                    <metadata/>
                    <manifest>
                        <item id="cover" href="cover.png" media-type="Image/PNG" properties="cover-image"/>
                        <item id="one" href="one.xhtml" media-type="Application/XHTML+XML"/>
                        <item id="two" href="two.xhtml" media-type="application/xhtml+xml; charset=utf-8"/>
                    </manifest>
                    <spine><itemref idref="one"/><itemref idref="two"/></spine>
                </package>
            """.trimIndent(),
            resources = mapOf(
                "OPS/cover.png" to "not a picture",
                "OPS/one.xhtml" to page("<p>One two three.</p>"),
                "OPS/two.xhtml" to page("<p>Four five.</p>"),
            ),
            packageType = "Application/OEBPS-Package+XML; charset=utf-8",
        )

        val imported = EpubImporter(application, dao, libraryDir).importBook(Uri.fromFile(epub)) {}

        assertEquals(5, dao.book(imported.bookId)?.wordCount)
        val publication = ZipFile(epub).use(EpubPackageParser::readPackage)
        assertEquals("OPS/cover.png", publication.coverEntry)
        assertEquals(List(2) { "application/xhtml+xml" }, publication.spine.map { it.mediaType })
    }

    @Test
    fun aBookKeepsTheFallbackItAlwaysUsed() = runBlocking {
        val epub = writeMinimalEpub(
            file = File(tempDir, "fallback.epub"),
            packageXml = """
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                    <metadata/>
                    <manifest>
                        <item id="one" href="one.xhtml" media-type="Application/XHTML+XML" fallback="two"/>
                        <item id="two" href="two.xhtml" media-type="application/xhtml+xml"/>
                    </manifest>
                    <spine><itemref idref="one"/></spine>
                </package>
            """.trimIndent(),
            resources = mapOf(
                "OPS/one.xhtml" to page("<p>One two.</p>"),
                "OPS/two.xhtml" to page("<p>Three four five six seven.</p>"),
            ),
        )

        val imported = EpubImporter(application, dao, libraryDir).importBook(Uri.fromFile(epub)) {}

        assertEquals(5, dao.book(imported.bookId)?.wordCount)
    }

    @Test
    fun pruneOrphanedEditionsClearsLeftoverImportingStagingFolder() = runBlocking {
        val importer = EpubImporter(application, dao, libraryDir)
        val stagingFile = File(libraryDir, "importing/book.epub").apply {
            parentFile?.mkdirs()
            writeText("partial epub bytes")
        }
        assertTrue(stagingFile.exists())

        // Works even when library/books/ does not exist yet.
        importer.pruneOrphanedEditions()
        assertFalse("Leftover importing staging folder must be removed on startup", File(libraryDir, "importing").exists())
    }

    @Test
    fun aBookWhoseChaptersUseAPrefixOpens() = runBlocking {
        val prefixed = """
            <xhtml:html xmlns:xhtml="http://www.w3.org/1999/xhtml">
                <xhtml:head><xhtml:title>Unused</xhtml:title></xhtml:head>
                <xhtml:body>
                    <xhtml:h1>The garden</xhtml:h1><xhtml:p>One two three.</xhtml:p><xhtml:p>Four five.</xhtml:p>
                    <xhtml:script>var never = 1;</xhtml:script><xhtml:p hidden="hidden">Never counted.</xhtml:p>
                </xhtml:body>
            </xhtml:html>
        """.trimIndent()
        val epub = writeMinimalEpub(
            file = File(tempDir, "prefixed.epub"),
            packageXml = """
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                    <metadata/>
                    <manifest>
                        <item id="one" href="one.xhtml" media-type="application/xhtml+xml"/>
                        <item id="two" href="two.xhtml" media-type="application/xhtml+xml"/>
                    </manifest>
                    <spine><itemref idref="one"/><itemref idref="two"/></spine>
                </package>
            """.trimIndent(),
            resources = mapOf(
                "OPS/one.xhtml" to prefixed,
                // The same chapter without the prefix.
                "OPS/two.xhtml" to prefixed.replace("<xhtml:", "<").replace("</xhtml:", "</").replace("xmlns:xhtml", "xmlns"),
            ),
        )

        val imported = EpubImporter(application, dao, libraryDir).importBook(Uri.fromFile(epub)) {}

        assertEquals(14, dao.book(imported.bookId)?.wordCount)
        val files = libraryDir.walk().filter { it.extension == "json" }.associateBy { it.name }
        val sections = JSONObject(files.getValue("index.json").readText()).getJSONArray("sections")
        assertEquals("The garden", sections.getJSONObject(0).getString("title"))
        fun blocks(section: Int): List<String> {
            val array = JSONArray(files.getValue("section-$section.json").readText())
            // Where a chapter starts in the book is the one thing that may differ.
            return List(array.length()) { array.getJSONObject(it).apply { remove("wordStart") }.toString() }
        }
        assertEquals(3, blocks(0).size)
        assertEquals(blocks(1), blocks(0))
    }

    @Test
    fun aListOfContentsWithNamedCharactersKeepsItsNames() = runBlocking {
        val importer = EpubImporter(application, dao, libraryDir)
        val nav = """
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body>
                <nav epub:type="toc"><ol>
                    <li><a href="one.xhtml">Part&nbsp;One</a></li>
                    <li><a href="two.xhtml">Two &mdash; the sea</a></li>
                </ol></nav>
            </body></html>
        """.trimIndent()
        // With this DOCTYPE the parser used to drop the names without a word: "PartOne".
        val ncx = """
            <!DOCTYPE ncx PUBLIC "-//NISO//DTD ncx 2005-1//EN" "http://www.daisy.org/z3986/2005/ncx-2005-1.dtd">
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><navMap>
                <navPoint><navLabel><text>Part&nbsp;One</text></navLabel><content src="one.xhtml"/></navPoint>
                <navPoint><navLabel><text>Two &mdash; the sea</text></navLabel><content src="two.xhtml"/></navPoint>
            </navMap></ncx>
        """.trimIndent()
        listOf("nav.xhtml" to nav, "toc.ncx" to ncx).forEach { (name, contents) ->
            val epub = writeMinimalEpub(
                file = File(tempDir, "$name.epub"),
                packageXml = """
                    <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                        <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Caf&eacute;</dc:title></metadata>
                        <manifest>
                            <item id="contents" href="$name" media-type="application/xhtml+xml" ${if (name == "nav.xhtml") "properties=\"nav\"" else ""}/>
                            <item id="one" href="one.xhtml" media-type="application/xhtml+xml"/>
                            <item id="two" href="two.xhtml" media-type="application/xhtml+xml"/>
                        </manifest>
                        <spine ${if (name == "toc.ncx") "toc=\"contents\"" else ""}><itemref idref="one"/><itemref idref="two"/></spine>
                    </package>
                """.trimIndent(),
                resources = mapOf(
                    "OPS/$name" to contents,
                    "OPS/one.xhtml" to page("<p>One two three.</p>"),
                    "OPS/two.xhtml" to page("<p>Four five.</p>"),
                ),
            )

            val imported = importer.importBook(Uri.fromFile(epub)) {}

            assertEquals("Caf\u00e9", imported.title)
            val index = File(libraryDir, "books/${imported.bookId}/index/index.json").readText()
            val sections = JSONObject(index).getJSONArray("sections")
            assertEquals(
                name,
                listOf("Part One", "Two \u2014 the sea"),
                List(sections.length()) { sections.getJSONObject(it).getString("title") },
            )
        }
    }

    @Test
    fun aBookThatNeedsTooMuchMemoryIsRefused() = runBlocking {
        val importer = EpubImporter(application, dao, libraryDir)
        val epub = createValidEpub("too-much.epub", "Too Much")

        val error = runCatching {
            importer.importBook(Uri.fromFile(epub)) { state ->
                if (state is EpubImportState.Indexing) throw OutOfMemoryError("Thrown by the test")
            }
        }.exceptionOrNull()

        assertTrue(error.toString(), error is EpubImportException)
        assertEquals(EpubImportFailure.UNSUPPORTED_EPUB, (error as EpubImportException).reason)
        assertTrue(dao.observeBooks().first().isEmpty())
        assertFalse(File(libraryDir, "importing").exists())
        assertFalse(importer.importBook(Uri.fromFile(epub)) {}.alreadyInLibrary)
    }

    @Test
    fun hugeMetadataIsRefused() = runBlocking {
        val importer = EpubImporter(application, dao, libraryDir)
        // It packs to almost nothing.
        val padding = "<!--" + " ".repeat(17 * 1024 * 1024) + "-->"
        fun book(name: String, packagePadding: String, navPadding: String) = writeMinimalEpub(
            file = File(tempDir, "$name.epub"),
            packageXml = """
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                    <metadata/>
                    <manifest>
                        <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                        <item id="one" href="one.xhtml" media-type="application/xhtml+xml"/>
                    </manifest>
                    <spine><itemref idref="one"/></spine>
            """.trimIndent() + packagePadding + "</package>",
            resources = mapOf(
                "OPS/nav.xhtml" to """
                    <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body>
                        <nav epub:type="toc"><ol><li><a href="one.xhtml">The gate</a></li></ol></nav>
                    </body>
                """.trimIndent() + navPadding + "</html>",
                "OPS/one.xhtml" to page("<p>One two three.</p>"),
            ),
        )

        val imported = importer.importBook(Uri.fromFile(book("huge-contents", "", padding))) {}
        val index = File(libraryDir, "books/${imported.bookId}/index/index.json").readText()
        assertTrue(JSONObject(index).getJSONArray("sections").getJSONObject(0).isNull("title"))

        val error = runCatching { importer.importBook(Uri.fromFile(book("huge-package", padding, ""))) {} }
            .exceptionOrNull()
        assertEquals(EpubImportFailure.UNSUPPORTED_EPUB, (error as? EpubImportException)?.reason)
    }

    private fun page(body: String) = """<html xmlns="http://www.w3.org/1999/xhtml"><body>$body</body></html>"""

    private fun createValidEpub(fileName: String, title: String): File = writeMinimalEpub(
        file = File(tempDir, fileName),
        packageXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
                <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:identifier id="id">urn:uuid:11111111-1111-1111-1111-111111111111</dc:identifier>
                    <dc:title>$title</dc:title>
                    <dc:creator>Test Author</dc:creator>
                    <dc:language>en</dc:language>
                </metadata>
                <manifest>
                    <item id="ch1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                </manifest>
                <spine>
                    <itemref idref="ch1"/>
                </spine>
            </package>
        """.trimIndent(),
        resources = chapterOne("""
            <?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml">
                <head><title>Chapter One</title></head>
                <body><h1>Chapter One</h1><p>A calm sentence for testing EPUB import.</p></body>
            </html>
        """.trimIndent()),
    )

    private fun createFixedLayoutEpub(fileName: String): File = writeMinimalEpub(
        file = File(tempDir, fileName),
        packageXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
                <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:identifier id="id">urn:uuid:22222222-2222-2222-2222-222222222222</dc:identifier>
                    <dc:title>Fixed Layout</dc:title>
                    <meta property="rendition:layout">pre-paginated</meta>
                </metadata>
                <manifest>
                    <item id="ch1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                </manifest>
                <spine>
                    <itemref idref="ch1"/>
                </spine>
            </package>
        """.trimIndent(),
        resources = chapterOne("""
            <?xml version="1.0" encoding="UTF-8"?>
            <html xmlns="http://www.w3.org/1999/xhtml">
                <head><title>Page 1</title></head>
                <body><p>Fixed page.</p></body>
            </html>
        """.trimIndent()),
    )

    private fun chapterOne(xhtml: String) = mapOf("OPS/text/ch1.xhtml" to xhtml)

    private fun writeMinimalEpub(
        file: File,
        packageXml: String,
        resources: Map<String, String>,
        packagePath: String = "OPS/package.opf",
        packageType: String = "application/oebps-package+xml",
        earlierRoot: String = "",
    ): File {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            val mime = "application/epub+zip".toByteArray()
            zip.putNextEntry(
                ZipEntry("mimetype").apply {
                    method = ZipEntry.STORED
                    size = mime.size.toLong()
                    compressedSize = mime.size.toLong()
                    crc = CRC32().apply { update(mime) }.value
                },
            )
            zip.write(mime)
            zip.closeEntry()

            val container = """
                <?xml version="1.0" encoding="UTF-8"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                    <rootfiles>$earlierRoot
                        <rootfile full-path="$packagePath" media-type="$packageType"/>
                    </rootfiles>
                </container>
            """.trimIndent().toByteArray()
            zip.putNextEntry(ZipEntry("META-INF/container.xml"))
            zip.write(container)
            zip.closeEntry()

            (mapOf(packagePath to packageXml) + resources).forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        file.writeBytes(bytes.toByteArray())
        return file
    }

    private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
