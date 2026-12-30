package dev.readonmob.reader.epub

import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After

internal abstract class SvgFixture {
    protected val book = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "drawings.epub")

    @After
    fun tearDown() {
        book.delete()
    }

    protected fun svg(body: String) = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 400 300">$body</svg>"""

    protected fun write(name: String, text: String) {
        ZipOutputStream(book.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(text.toByteArray())
            zip.closeEntry()
        }
    }

    protected fun decode(drawing: String, side: Int): Bitmap? {
        write("drawing.svg", drawing)
        return decodePicture(book, "drawing.svg", side, side, mostPixels = 4_000_000L)
    }
}
