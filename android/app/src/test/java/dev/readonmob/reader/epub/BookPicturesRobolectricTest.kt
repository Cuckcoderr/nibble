package dev.readonmob.reader.epub

import android.app.Application
import android.graphics.Bitmap
import dev.readonmob.reader.AndroidHostTest
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Invented books with drawn pictures. Each test indexes one as an import does and asks where its pictures stand. */
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
// The plain mode makes up a size for any file. This one decodes it.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BookPicturesRobolectricTest {
    private val folder: File = Files.createTempDirectory("readonmob-pictures").toFile()
    private val index = File(folder, "index")
    private val epub = File(folder, "book.epub")

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    @Test
    fun picturesStandAtTheStartMiddleAndEndOfAChapterAndSeveralCanFollow() {
        book(
            "one.xhtml" to page("""<img src="a.png"/><p>First words here.</p><img src="b.png"/><img src="c.png"/><p>Last words here.</p><img src="d.png"/>"""),
        )

        assertEquals(listOf("a.png" to 0, "b.png" to 1, "c.png" to 1, "d.png" to 2), places(0))
    }

    @Test
    fun aPictureInsideASentenceWaitsForTheEndOfItsParagraph() {
        book(
            "one.xhtml" to page(
                """<p>He opened the <img src="a.png"/> map and looked.</p><p>She said “Look.” <img src="b.png"/> Then she left.</p>""",
            ),
        )

        // Blocks: "He opened the", "map and looked.", "She said “Look.”", "Then she left."
        assertEquals(listOf("a.png" to 2, "b.png" to 3), places(0))
    }

    @Test
    fun picturesChangeNothingInTheTextIndex() {
        book("one.xhtml" to page("""<p>Alpha beta <img src="a.png" alt="A boat"/>gamma.</p>"""))
        val section = File(index, "section-0.json")
        val expected = """[{"kind":"paragraph","text":"Alpha beta","wordStart":0,"wordOffsets":[[0,5],[6,10]],"wordCount":2,""" +
            """"sentenceEnds":[10]},{"kind":"paragraph","text":"gamma.","wordStart":2,"wordOffsets":[[0,5]],"wordCount":1,""" +
            """"sentenceEnds":[6]}]"""
        assertEquals(expected, section.readText())

        places(0)

        assertEquals(expected, section.readText())
    }

    @Test
    fun aSectionWithOnlyAPictureGivesItToTheNextChapterOrTheLastOne() {
        book(
            "one.xhtml" to page("<p>One two three.</p>"),
            "plate.xhtml" to page("""<div><svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink"><title>A plate</title><image xlink:href="a.png"/></svg></div>"""),
            "two.xhtml" to page("<p>Four five six.</p>"),
            "end.xhtml" to page("""<img src="b.png"/>"""),
        )

        assertEquals(emptyList<Pair<String, Int>>(), places(0))
        assertEquals(listOf("a.png" to 0, "b.png" to BookPicture.AT_END), places(2, previous = 0, last = true))
        assertEquals("A plate", pictures(2, previous = 0, last = true).first().description)
    }

    @Test
    fun coversOrnamentsLettersAndUnusablePicturesAddNoStep() {
        book(
            "front.xhtml" to page("""<img src="front.png"/>"""),
            "one.xhtml" to page(
                """<p>Words.</p><img src="cover.png"/><img src="rule.png"/><img src="stamp.png"/><img src="a.png" alt="T"/>""" +
                    """<img src="missing.png"/><img src="broken.png"/><img src="https://example.org/a.png"/>""" +
                    """<img src="data:image/png;base64,AAAA"/><img src="b.png" alt="image001.jpg"/>""",
            ),
        )

        assertEquals(emptyList<BookPicture>(), pictures(0, last = false))
        assertEquals(listOf("b.png" to 1), places(1, previous = -1))
        assertEquals(null, pictures(1).single().description)
    }

    @Test
    fun aChapterWithOtherWordsThanTheIndexShowsNoPicture() {
        book("one.xhtml" to page("""<p>One two.</p><img src="a.png"/>"""))

        assertEquals(emptyList<BookPicture>(), pictures(0, words = 3))
    }

    @Test
    fun theBytesSayTheFormatAndNotTheNameOrTheManifest() {
        book(
            "one.xhtml" to page("""<p>Words.</p><img src="PHOTO.PNG"/><picture><source srcset="c.png"/><img src="noending"/></picture>"""),
            extra = listOf("PHOTO.PNG" to fixture("baseline.jpg"), "noending" to fixture("moving.gif")),
            manifest = """<item id="x" href="PHOTO.PNG" media-type="text/plain"/>""",
        )

        assertEquals(listOf("PHOTO.PNG" to 1, "noending" to 1), places(0))
    }

    @Test
    fun aNewerFormatThatCannotBeReadStaysAStepAndAFallbackTakesItsPlaceWhereOneIsNamed() {
        // The header of a HEIC file with nothing a phone could read after it.
        val heic = byteArrayOf(0, 0, 0, 24) + "ftypheic".toByteArray() + ByteArray(4) + "mif1heic".toByteArray()
        book(
            "one.xhtml" to page("""<p>Words.</p><img src="lone.heic" alt="A chart"/><img src="paired.heic"/>"""),
            extra = listOf("lone.heic" to heic, "paired.heic" to heic),
            manifest = """<item id="x" href="paired.heic" media-type="image/heic" fallback="y"/>""" +
                """<item id="y" href="a.png" media-type="image/png"/>""",
        )

        val found = pictures(0)

        assertEquals(listOf("lone.heic", "a.png"), found.map { it.entry })
        assertEquals(0 to 0, found.first().width to found.first().height)
        assertEquals("A chart", found.first().description)
    }

    @Test
    fun aCameraPictureIsMeasuredAsItIsShownAndACutOffOneAddsNoStep() {
        book(
            "one.xhtml" to page("""<p>Words.</p><img src="turned.jpg"/><img src="cut.jpg"/>"""),
            extra = listOf("turned.jpg" to fixture("turned.jpg"), "cut.jpg" to fixture("baseline.jpg").copyOf(20)),
        )

        assertEquals(listOf("turned.jpg" to (240 to 320)), pictures(0).map { it.entry to (it.width to it.height) })
    }

    @Test
    fun theListIsKeptAndReadWithoutTheBook() {
        book("one.xhtml" to page("""<p>One two.</p><img src="a.png" alt="A boat"/>"""))
        val first = pictures(0)
        epub.delete()

        assertEquals(first, pictures(0))
        assertFalse(index.list().orEmpty().any { it.endsWith(".part") })
    }

    @Test
    fun drawingsInTheTextAndAsFilesAreStepsAndTheirWordsAreNoWordsOfTheBook() {
        val map = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 400 300">""" +
            """<title>A map</title><rect width="9" height="9"/><text x="1" y="9">North shore</text></svg>"""
        book(
            "one.xhtml" to page("""<p>One two.</p>$map<p>Three.</p><img src="chart.svg"/><img src="icon.svg"/>""" + map.replace("400 300", "16 16")),
            extra = listOf(
                "chart.svg" to map.toByteArray(),
                "icon.svg" to map.replace("400 300", "24 24").toByteArray(),
            ),
        )
        val section = File(index, "section-0.json").readText()

        val found = pictures(0)

        assertEquals(listOf(1, 2), found.map { it.block })
        assertEquals(400 to 300, found.first().width to found.first().height)
        assertEquals("A map", found.first().description)
        assertEquals("chart.svg", found.last().entry.substringAfterLast('/'))
        assertFalse("North" in section)
        assertEquals(3, JSONObject(File(index, "index.json").readText()).getJSONArray("sections").getJSONObject(0).getInt("wordCount"))
        assertEquals(section, File(index, "section-0.json").readText())
    }

    @Test
    fun aRefusedDrawingStaysAStepAndItsFallbackTakesItsPlaceWhereOneIsNamed() {
        val bomb = """<!DOCTYPE svg [<!ENTITY a "a">]><svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 400 300"><text>&a;</text></svg>"""
        book(
            "one.xhtml" to page("""<p>Words.</p><img src="lone.svg"/><img src="paired.svg"/>"""),
            extra = listOf("lone.svg" to bomb.toByteArray(), "paired.svg" to bomb.toByteArray()),
            manifest = """<item id="x" href="paired.svg" media-type="image/svg+xml" fallback="y"/>""" +
                """<item id="y" href="a.png" media-type="image/png"/>""",
        )

        val found = pictures(0)

        assertEquals(listOf("lone.svg", "a.png"), found.map { it.entry })
        assertEquals(0 to 0, found.first().width to found.first().height)
    }

    private fun places(ordinal: Int, previous: Int = ordinal - 1, last: Boolean = false) =
        pictures(ordinal, previous, last).map { it.entry.substringAfterLast('/') to it.block }

    private fun pictures(ordinal: Int, previous: Int = ordinal - 1, last: Boolean = false, words: Int? = null): List<BookPicture> =
        runBlocking {
            val sections = JSONObject(File(index, "index.json").readText()).getJSONArray("sections")
            val wordCount = words ?: sections.getJSONObject(ordinal).getInt("wordCount")
            BookPictures(index).of(PictureChapter(ordinal, previous, last, wordCount))
        }

    private fun page(body: String) =
        """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Part</title></head><body>$body</body></html>"""

    private fun fixture(name: String) = File("src/androidTest/assets/pictures", name).readBytes()

    /** Writes the book and its text index. */
    private fun book(
        vararg pages: Pair<String, String>,
        extra: List<Pair<String, ByteArray>> = emptyList(),
        manifest: String = "",
    ) {
        val items = pages.indices.joinToString("") { """<item id="p$it" href="${pages[it].first}" media-type="application/xhtml+xml"/>""" }
        val spine = pages.indices.joinToString("") { """<itemref idref="p$it"/>""" }
        val files = mutableListOf(
            "mimetype" to "application/epub+zip".toByteArray(),
            "META-INF/container.xml" to (
                """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0"><rootfiles>""" +
                    """<rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>"""
                ).toByteArray(),
            "book.opf" to (
                """<package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata/><manifest>""" +
                    """<item id="c" href="cover.png" media-type="image/png" properties="cover-image"/>$items$manifest""" +
                    """</manifest><spine>$spine</spine></package>"""
                ).toByteArray(),
            "cover.png" to picture(600, 900),
            "front.png" to picture(610, 900),
            "rule.png" to picture(600, 40),
            "stamp.png" to picture(150, 150),
            "broken.png" to "not a picture".toByteArray(),
        )
        listOf("a.png", "b.png", "c.png", "d.png").forEach { files += it to picture(400, 300) }
        pages.forEach { (name, text) -> files += name to text.toByteArray() }
        files += extra
        ZipOutputStream(epub.outputStream()).use { zip ->
            files.forEach { (name, bytes) ->
                val entry = ZipEntry(name)
                if (name == "mimetype") {
                    entry.method = ZipEntry.STORED
                    entry.size = bytes.size.toLong()
                    entry.crc = CRC32().apply { update(bytes) }.value
                }
                zip.putNextEntry(entry)
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        index.mkdirs()
        ZipFile(epub).use { zip ->
            runBlocking { EpubIndexer.build(zip, EpubPackageParser.readPackage(zip), index) { _, _ -> } }
        }
    }

    private fun picture(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            bitmap.recycle()
            output.toByteArray()
        }
    }
}
