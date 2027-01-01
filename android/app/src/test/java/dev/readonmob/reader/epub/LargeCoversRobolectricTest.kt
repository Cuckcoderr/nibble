package dev.readonmob.reader.epub

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.readonmob.reader.AndroidHostTest
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class LargeCoversRobolectricTest {
    private val folder: File = Files.createTempDirectory("readonmob-large-cover").toFile()
    private val small = File(folder, "cover.png")
    private val large = File(folder, "cover-large.jpg")

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    @Test
    fun makesALargeCoverFromTheStoredBookAndLeavesTheSmallOneAlone() = runBlocking {
        small.writeBytes(picture(175, 263))
        val before = small.readBytes()
        book(picture(1400, 2100))

        assertEquals("The small cover shows until the large one is ready", small, LargeCovers.best(small, 800))
        assertTrue(LargeCovers.prepare(small, 800))

        assertEquals(720 to 1080, size(large))
        assertEquals(large, LargeCovers.best(small, 800))
        assertEquals("A small picture still uses the small file", small, LargeCovers.best(small, 120))
        assertArrayEquals(before, small.readBytes())
        assertFalse("Made once", LargeCovers.prepare(small, 800))
        assertEquals(setOf("book.epub", "cover.png", "cover-large.jpg"), folder.list()?.toSet())
    }

    @Test
    fun waitsUntilTheSmallCoverIsTooSmall() = runBlocking {
        small.writeBytes(picture(256, 384))
        book(picture(1400, 2100))
        assertFalse(LargeCovers.prepare(small, 384))
        assertFalse(large.exists())
    }

    @Test
    fun neverEnlargesASmallOriginalAndRemembersThat() = runBlocking {
        small.writeBytes(picture(200, 300))
        book(picture(200, 300))
        assertFalse(LargeCovers.prepare(small, 800))
        assertEquals(small, LargeCovers.best(small, 800))
        File(folder, "book.epub").delete()
        assertTrue("Checked once, then remembered", large.isFile && large.length() == 0L)
    }

    @Test
    fun keepsAnOriginalBetweenTheTwoSizesAtItsOwnSize() = runBlocking {
        small.writeBytes(picture(175, 263))
        book(picture(400, 600))
        assertTrue(LargeCovers.prepare(small, 800))
        assertEquals(400 to 600, size(large))
    }

    @Test
    fun bringsBackTheCoverOfABookRestoredWithoutOne() = runBlocking {
        book(picture(200, 300))
        assertNull(LargeCovers.best(small, 120))
        assertTrue(LargeCovers.prepare(small, 120))
        assertEquals(large, LargeCovers.best(small, 120))
        assertEquals(200 to 300, size(large))
    }

    @Test
    fun aBookRestoredEarlierHasTheShapeOfItsLargeCover() = runBlocking {
        book(picture(600, 600))
        assertTrue(LargeCovers.prepare(small, 120))
        assertEquals(1f, checkNotNull(CoverShapes { small }.of(listOf("one"))["one"]), 0.01f)

        large.writeBytes(ByteArray(0))
        assertEquals(emptyMap<String, Float>(), CoverShapes { small }.of(listOf("one")))
    }

    @Test
    fun keepsTheSmallCoverWhenTheBookOrPictureCannotBeUsed() = runBlocking {
        small.writeBytes(picture(175, 263))
        assertFalse("No stored book", LargeCovers.prepare(small, 800))
        assertFalse(large.exists())

        File(folder, "book.epub").writeText("not a book")
        assertFalse("Damaged book", LargeCovers.prepare(small, 800))
        assertEquals(small, LargeCovers.best(small, 800))
        large.delete()

        book("not a picture".toByteArray())
        assertFalse("Damaged picture", LargeCovers.prepare(small, 800))
        assertEquals(small, LargeCovers.best(small, 800))
    }

    @Test
    fun waitsForSpaceAndTriesAgainLater() = runBlocking {
        small.writeBytes(picture(175, 263))
        book(picture(1400, 2100))
        assertFalse(LargeCovers.prepare(small, 800) { 1024L })
        assertFalse(large.exists())
        assertTrue(LargeCovers.prepare(small, 800) { Long.MAX_VALUE })
    }

    @Test
    fun aCoverOverTheLimitsOfOtherPicturesIsLeftOut() = runBlocking {
        val covers = mapOf(
            "Too many pixels" to grayPng(8001, 8001),
            "Too many bytes" to grayPng(600, 900, extraBytes = 33 * 1024 * 1024),
        )
        covers.forEach { (why, cover) ->
            book(cover)
            large.delete()
            assertFalse(why, LargeCovers.prepare(small, 800))
            ZipFile(File(folder, "book.epub")).use { CoverThumbnail.write(it, "OPS/cover.png", small) }
            assertFalse(why, small.exists())
        }
        book(grayPng(8000, 8000))
        ZipFile(File(folder, "book.epub")).use { CoverThumbnail.write(it, "OPS/cover.png", small) }
        assertTrue("A cover at the limit still shows", small.exists())
    }

    /** A gray picture of one bit a pixel, with [extraBytes] of a note before the picture itself. */
    private fun grayPng(width: Int, height: Int, extraBytes: Int = 0): ByteArray {
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        fun chunk(name: String, bytes: ByteArray) {
            data.writeInt(bytes.size)
            val named = name.toByteArray() + bytes
            data.write(named)
            data.writeInt(CRC32().apply { update(named) }.value.toInt())
        }
        data.writeLong(-0x76afb1b8f2f5e5f6L)
        chunk("IHDR", ByteBuffer.allocate(13).putInt(width).putInt(height).put(1).array())
        if (extraBytes > 0) chunk("teXt", ByteArray(extraBytes))
        val pixels = ByteArrayOutputStream()
        DeflaterOutputStream(pixels).use { it.write(ByteArray((width + 7) / 8 * height + height)) }
        chunk("IDAT", pixels.toByteArray())
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun size(file: File): Pair<Int, Int> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        return bounds.outWidth to bounds.outHeight
    }

    private fun picture(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun book(cover: ByteArray) {
        ZipOutputStream(File(folder, "book.epub").outputStream()).use { zip ->
            val type = "application/epub+zip".toByteArray()
            zip.putNextEntry(
                ZipEntry("mimetype").apply {
                    method = ZipEntry.STORED
                    size = type.size.toLong()
                    crc = CRC32().apply { update(type) }.value
                },
            )
            zip.write(type)
            zip.closeEntry()
            mapOf(
                "META-INF/container.xml" to CONTAINER.toByteArray(),
                "OPS/package.opf" to PACKAGE.toByteArray(),
                "OPS/one.xhtml" to CHAPTER.toByteArray(),
                "OPS/cover.png" to cover,
            ).forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    private companion object {
        const val CONTAINER = """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OPS/package.opf" media-type="application/oebps-package+xml"/></rootfiles></container>"""
        const val PACKAGE = """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">one</dc:identifier><dc:title>One</dc:title><dc:language>en</dc:language></metadata><manifest><item id="cover" href="cover.png" media-type="image/png" properties="cover-image"/><item id="one" href="one.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="one"/></spine></package>"""
        const val CHAPTER = """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>One</title></head><body><p>Words to read.</p></body></html>"""
    }
}
