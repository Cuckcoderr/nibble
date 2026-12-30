package dev.readonmob.reader.epub

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The phone's own decoders read one invented file of each format: red above and blue below. */
@RunWith(AndroidJUnit4::class)
class PictureFormatsTest {
    private val book = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "picture-formats.epub")

    @After
    fun tearDown() {
        book.delete()
    }

    @Test
    fun everyFormatOfAllVersionsIsDecoded() {
        listOf(
            "baseline.jpg", "progressive.jpg", "cmyk.jpg", "plain.png", "indexed.png", "moving.gif", "lossy.webp",
            "lossless.webp", "plain.bmp",
        ).forEach { redAboveBlue(it, checkNotNull(decode(it)) { "$it was not read" }) }
        val gray = checkNotNull(decode("gray.jpg"))
        assertTrue(Color.red(gray.getPixel(gray.width / 2, 2)) > Color.red(gray.getPixel(gray.width / 2, gray.height - 3)))
    }

    @Test
    fun seeThroughPartsStaySeeThrough() {
        listOf("see-through.png", "see-through.webp").forEach { name ->
            val picture = checkNotNull(decode(name)) { "$name was not read" }
            assertTrue(name, picture.hasAlpha())
            assertEquals(name, 0, Color.alpha(picture.getPixel(picture.width / 2, picture.height - 3)))
        }
    }

    @Test
    fun aCameraPictureStandsUpright() {
        val picture = checkNotNull(decode("turned.jpg"))
        assertEquals(240 to 320, picture.width to picture.height)
        // Turned a quarter clockwise, what was above is now on the right.
        assertTrue(Color.red(picture.getPixel(200, 160)) > 150)
        assertTrue(Color.blue(picture.getPixel(40, 160)) > 150)
    }

    @Test
    fun aPictureIsKeptNoLargerThanItsRoom() {
        val wide = checkNotNull(decode("plain.png", 100, 100))
        val turned = checkNotNull(decode("turned.jpg", 100, 100))

        assertEquals(100 to 75, wide.width to wide.height)
        assertEquals(75 to 100, turned.width to turned.height)
    }

    @Test
    fun heicIsDecodedWhereThePhoneCan() {
        assumeTrue("HEIC needs Android 9", Build.VERSION.SDK_INT >= 28)
        val picture = decode("plain.heic")
        assumeTrue("This phone has no HEIC decoder", picture != null)
        redAboveBlue("plain.heic", checkNotNull(picture))
    }

    @Test
    fun avifIsDecodedFromAndroid12() {
        assumeTrue("AVIF needs Android 12", Build.VERSION.SDK_INT >= 31)
        val picture = decode("plain.avif")
        assertNotNull("plain.avif was not read", picture)
        redAboveBlue("plain.avif", checkNotNull(picture))
    }

    private fun decode(name: String, width: Int = 1080, height: Int = 2000): Bitmap? {
        ZipOutputStream(book.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry(name))
            InstrumentationRegistry.getInstrumentation().context.assets.open("pictures/$name").use { it.copyTo(zip) }
            zip.closeEntry()
        }
        return decodePicture(book, name, width, height, mostPixels = 4_000_000L)
    }

    private fun redAboveBlue(name: String, picture: Bitmap) {
        val above = picture.getPixel(picture.width / 2, 2)
        val below = picture.getPixel(picture.width / 2, picture.height - 3)
        assertTrue("$name above", Color.red(above) > 150 && Color.blue(above) < 100)
        assertTrue("$name below", Color.blue(below) > 150 && Color.red(below) < 100)
    }
}
