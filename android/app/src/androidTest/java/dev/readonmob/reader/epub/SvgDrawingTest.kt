package dev.readonmob.reader.epub

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A phone draws invented drawings, through the same function as every other picture. */
@RunWith(AndroidJUnit4::class)
internal class SvgDrawingTest : SvgFixture() {
    @Test
    fun aDrawingFillsTheRoomThatItIsGivenAndIsSeeThroughAroundItsShapes() {
        val small = checkNotNull(decode(halves(), 400))
        val large = checkNotNull(decode(halves(), 1600))

        assertEquals(400 to 300, small.width to small.height)
        assertEquals(1600 to 1200, large.width to large.height)
        assertEquals(Color.RED, large.getPixel(100, 100))
        assertEquals(0, Color.alpha(large.getPixel(100, 1100)))
    }

    @Test
    fun aDrawingInsideAChapterIsDrawn() {
        val page = """<html xmlns="http://www.w3.org/1999/xhtml"><body><p>Words.</p>${halves()}</body></html>"""
        write("one.xhtml", page)

        val drawn = decodePicture(book, InlineDrawing("one.xhtml", 0, "application/xhtml+xml").name, 400, 400, 4_000_000L)

        assertEquals(Color.RED, checkNotNull(drawn).getPixel(10, 10))
    }

    /** These go through the parts of the library that older Android calls have to serve. */
    @Test
    fun seeThroughGroupsMasksClipsPatternsAndTextAreDrawn() {
        val drawing = svg(
            """<defs><mask id="m"><rect width="400" height="300" fill="white"/></mask>""" +
                """<clipPath id="c"><rect width="200" height="300"/></clipPath>""" +
                """<pattern id="p" width="20" height="20" patternUnits="userSpaceOnUse"><rect width="10" height="10"/></pattern></defs>""" +
                """<g opacity="0.5"><rect width="400" height="150" fill="red" mask="url(#m)" clip-path="url(#c)"/></g>""" +
                """<rect y="150" width="400" height="150" fill="url(#p)"/><text x="20" y="100" font-size="40">North</text>""",
        )

        val drawn = checkNotNull(decode(drawing, 400))

        assertTrue(Color.alpha(drawn.getPixel(10, 10)) in 100..160)
        assertEquals(0, Color.alpha(drawn.getPixel(300, 10)))
        assertEquals(Color.BLACK, drawn.getPixel(5, 165))
    }

    /** Red above, nothing below. */
    private fun halves() = svg("""<rect width="400" height="150" fill="#ff0000"/>""")
}
