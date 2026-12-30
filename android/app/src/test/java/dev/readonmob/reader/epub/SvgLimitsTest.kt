package dev.readonmob.reader.epub

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
internal class SvgLimitsTest : SvgFixture() {
    @Test
    fun aDrawingThatTakesTooLongIsGivenUp() {
        val tiles = svg(
            """<pattern id="p" width="0.001" height="0.001" patternUnits="userSpaceOnUse"><rect width="0.001" height="0.001"/></pattern>""" +
                """<rect width="400" height="300" fill="url(#p)"/>""",
        )
        val start = System.nanoTime()

        assertNull(decode(tiles, 400))
        assertTrue(System.nanoTime() - start < 15_000_000_000L)
    }

    /** The mark that a marker hands to its own lines is one the file check cannot see. */
    @Test
    fun aDrawingThatDrawsItselfForEverIsGivenUp() {
        val markers = svg(
            """<g marker-start="url(#m)"><marker id="m" markerWidth="9" markerHeight="9"><path d="M0 0L9 9"/></marker></g>""" +
                """<path d="M0 0L9 9" style="marker-start:url(#m)"/>""",
        )
        val start = System.nanoTime()

        // Drawn in part or not at all. It must only end.
        decode(markers, 400)
        assertTrue(System.nanoTime() - start < 15_000_000_000L)
    }
}
