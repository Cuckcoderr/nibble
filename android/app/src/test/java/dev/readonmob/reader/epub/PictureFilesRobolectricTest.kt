package dev.readonmob.reader.epub

import android.app.Application
import dev.readonmob.reader.AndroidHostTest
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** One invented file of each format. The phone test reads the same files with a real phone's decoders. */
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
// The plain mode makes up a size for any file. This one decodes it.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PictureFilesRobolectricTest {
    private val folder: File = Files.createTempDirectory("readonmob-picture-files").toFile()

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    @Test
    fun everyFormatIsKnownByItsBytes() {
        val expected = mapOf(
            "baseline.jpg" to PictureFormat.JPEG, "progressive.jpg" to PictureFormat.JPEG, "gray.jpg" to PictureFormat.JPEG,
            "cmyk.jpg" to PictureFormat.JPEG, "turned.jpg" to PictureFormat.JPEG, "plain.png" to PictureFormat.PNG,
            "see-through.png" to PictureFormat.PNG, "indexed.png" to PictureFormat.PNG, "moving.gif" to PictureFormat.GIF,
            "lossy.webp" to PictureFormat.WEBP, "lossless.webp" to PictureFormat.WEBP,
            "see-through.webp" to PictureFormat.WEBP, "plain.bmp" to PictureFormat.BMP, "plain.heic" to PictureFormat.HEIF,
            "plain.avif" to PictureFormat.AVIF,
        )

        assertEquals(expected, expected.mapValues { pictureFormat(fixture(it.key).take(64).toByteArray()) })
        assertEquals(PictureFormat.SVG, pictureFormat("<svg xmlns='http://www.w3.org/2000/svg'/>".toByteArray()))
        assertNull(pictureFormat("BMW and other cars".toByteArray()))
        assertNull(pictureFormat(ByteArray(0)))
    }

    @Test
    fun theFormatsThatEveryVersionReadsAreMeasured() {
        val sizes = mapOf(
            "baseline.jpg" to (320 to 240), "progressive.jpg" to (320 to 240), "gray.jpg" to (320 to 240),
            "cmyk.jpg" to (320 to 240), "turned.jpg" to (240 to 320), "plain.png" to (320 to 240),
            "see-through.png" to (320 to 240), "indexed.png" to (320 to 240), "moving.gif" to (320 to 240),
            "lossy.webp" to (320 to 240), "lossless.webp" to (320 to 240), "see-through.webp" to (320 to 240),
            "plain.bmp" to (240 to 120),
        )

        assertEquals(sizes, sizes.mapValues { (name, _) -> measure(name, fixture(name))?.let { it.width to it.height } })
    }

    @Test
    fun aDamagedCutOffOrMissingFileNeverStopsTheApp() {
        assertNull(measure("text", "not a picture".toByteArray()))
        assertNull(measure("empty", ByteArray(0)))
        assertNull(measure("short.jpg", fixture("baseline.jpg").copyOf(20)))
        // These may still be read in part. They must only not throw.
        listOf("plain.png", "baseline.jpg", "moving.gif", "lossy.webp", "plain.bmp", "plain.heic", "plain.avif").forEach {
            val half = fixture(it).let { bytes -> bytes.copyOf(bytes.size / 2) }
            measure(it, half)
            decodePicture(book(it, half), it, 1080, 2000, mostPixels = 4_000_000L)
        }
        assertNull(decodePicture(book("a", ByteArray(8)), "missing", 1080, 2000, mostPixels = 4_000_000L))
    }

    @Test
    fun aFileThatNamesAFalseSmallSizeIsStillReadOnlyUpToTheLimit() {
        val plain = fixture("plain.png")
        val afterHeader = 33
        // A piece of a picture that readers must skip, larger than a whole picture may be.
        val long = plain.copyOf(afterHeader) + skippedPiece(33 * 1024 * 1024) + plain.copyOfRange(afterHeader, plain.size)
        val book = book("plain.png", long)

        assertNull(decodePicture(book, "plain.png", 1080, 2000, mostPixels = 4_000_000L))
        nameSize(book, 1_000)
        assertEquals(1_000L, ZipFile(book).use { it.getEntry("plain.png").size })
        assertNull(decodePicture(book, "plain.png", 1080, 2000, mostPixels = 4_000_000L))
    }

    @Test
    fun oneHugeSkipStopsAtTheLimit() {
        var asked = 0L
        val endless = object : InputStream() {
            override fun read(): Int = 0
            override fun skip(count: Long): Long = count.also { asked += it }
        }

        assertThrows(IOException::class.java) { EpubIndexer.LimitedInputStream(endless, 100).skip(2_000_000_000) }
        assertEquals(101, asked)
    }

    private fun skippedPiece(length: Int): ByteArray {
        val named = "tEXt".toByteArray() + ByteArray(length)
        val check = CRC32().apply { update(named) }.value.toInt()
        return ByteBuffer.allocate(named.size + 8).putInt(length).put(named).putInt(check).array()
    }

    /** Changes the size that the list at the end of the zip names for its only file. */
    private fun nameSize(book: File, size: Int) {
        val bytes = book.readBytes()
        val entry = (bytes.size - 4 downTo 0).first { at -> (0..3).all { bytes[at + it] == LIST_ENTRY[it] } }
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(entry + 24, size)
        book.writeBytes(bytes)
    }

    private fun fixture(name: String) = File("src/androidTest/assets/pictures", name).readBytes()

    private fun book(name: String, bytes: ByteArray): File = File(folder, "book.epub").also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
    }

    private fun measure(name: String, bytes: ByteArray): MeasuredPicture? = ZipFile(book(name, bytes)).use { measurePicture(it, name) }

    private companion object {
        val LIST_ENTRY = byteArrayOf(0x50, 0x4B, 1, 2)
    }
}
