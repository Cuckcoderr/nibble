package dev.readonmob.reader.epub

import android.app.Application
import dev.readonmob.reader.AndroidHostTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Invented drawings, good and bad, and what of them reaches the library. The phone test draws them. */
@Category(AndroidHostTest::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class SvgDrawingRobolectricTest {
    @Test
    fun theShapeComesFromWidthAndHeightOrTheViewBox() {
        val box = """<rect width="10" height="10"/>"""

        assertEquals(400 to 300, size(svg(box, """width="400" height="300"""")))
        assertEquals(640 to 480, size(svg(box, """viewBox="0 0 640 480"""")))
        assertEquals(640 to 480, size(svg(box, """width="100%" height="100%" viewBox="0,0,640,480"""")))
        assertEquals(320 to 240, size(svg(box, """width="320" viewBox="0 0 640 480"""")))
        assertEquals(192 to 96, size(svg(box, """width="2in" height="1in"""")))
        assertEquals(0 to 0, size(svg(box, "")))
        assertTrue("""viewBox="0 0 400.0 300.0"""" in markup(svg(box, """width="400" height="300"""")))
    }

    @Test
    fun nothingThatReachesOutsideIsPassedOn() {
        val markup = markup(
            """<?xml version="1.0"?><?xml-stylesheet href="https://example.org/a.css"?>""" + svg(
                """<style>@import url(https://example.org/b.css);</style>""" +
                    """<style>@font-face { font-family: x; src: url(x.ttf) }</style>""" +
                    """<a href="https://example.org/"><rect width="9" height="9" onclick="run()"/></a>""" +
                    """<script>run()</script><foreignObject><p>page</p></foreignObject>""" +
                    """<image href="https://example.org/a.png"/><font id="f"/>""" +
                    """<use href="file:///sdcard/a.svg#x"/><use xlink:href="content://a/b"/>""" +
                    """<rect width="9" height="9" fill="url(https://example.org/p#a)" style="stroke:url( 'other.svg#p')"/>""" +
                    """<circle r="4"><animate attributeName="r" from="0" to="9"/></circle>""",
            ),
        )

        listOf("example.org", "@", "script", "onclick", "run()", "foreignObject", "<image", "<font", "file:", "content:", "other.svg", "animate")
            .forEach { assertFalse("$it in $markup", it in markup.substringAfter("xmlns:xlink=\"http://www.w3.org/1999/xlink\"")) }
        assertTrue("<g><rect" in markup)
    }

    @Test
    fun itsOwnGradientsStylesAndReferencesStay() {
        val markup = markup(
            svg(
                """<style>.a { fill: url(#shade); clip-path: url(#cut); fill-opacity: 0.5 }</style>""" +
                    """<defs><linearGradient id="shade"><stop offset="0" stop-color="red"/></linearGradient>""" +
                    """<path id="leaf" d="M0 0L9 9"/></defs><use xlink:href="#leaf"/><text x="1" y="9">North</text>""" +
                    """<rect class="a" width="9" height="9"/>""",
            ),
        )

        listOf("url(#shade)", "fill-opacity: 0.5", "linearGradient", "xlink:href=\"#leaf\"", ">North</text>")
            .forEach { assertTrue("$it not in $markup", it in markup) }
        assertFalse("clip-path" in markup)
    }

    @Test
    fun namesThatTheHtmlParserMadeSmallGetTheirCapitalsBack() {
        val markup = markup(svg("""<lineargradient id="g" gradientunits="userSpaceOnUse"/><rect width="9" height="9"/>""", """viewbox="0 0 200 100""""))

        assertTrue(markup, "<linearGradient" in markup && "gradientUnits=" in markup && "viewBox=\"0.0 0.0 200.0 100.0\"" in markup)
    }

    @Test
    fun entitiesAreRefused() {
        val bomb = """<!DOCTYPE svg [<!ENTITY a "aaaaaaaaaa"><!ENTITY b "&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;">]>""" +
            svg("<text>&b;</text>")

        assertRefused(bomb)
        // Declared and never used, so only the rule about entities can refuse it.
        assertRefused("""<!DOCTYPE svg [<!ENTITY a "a">]>""" + svg("""<rect width="9" height="9"/>"""))
        assertRefused("""<!DOCTYPE svg [<!ENTITY x SYSTEM "file:///etc/hosts">]>""" + svg("<text>&x;</text>"))
    }

    @Test
    fun aDamagedHugeDeepOrSelfReferringDrawingIsRefused() {
        assertRefused(svg("""<rect width="9" height="9"/>""").dropLast(12))
        assertRefused("""<svg xmlns="http://www.w3.org/2000/svg"><g><rect""")
        assertRefused(svg("<g>".repeat(5000) + """<rect width="9" height="9"/>""" + "</g>".repeat(5000)))
        assertRefused(svg("""<rect width="9" height="9"/>""".repeat(30_000)))
        assertRefused(svg("""<rect width="9" height="9"/><!--""" + "x".repeat(MAX_DRAWING_BYTES) + "-->"))
        assertRefused(svg("""<g id="a"><use href="#a"/></g>"""))
        assertRefused(svg("""<g id="a"><use href="#b"/></g><g id="b"><use href="#a"/></g>"""))
        assertRefused(svg("""<clipPath id="c" clip-path="url(#c)"><rect width="9" height="9"/></clipPath><rect width="9" height="9" clip-path="url(#c)"/>"""))
        // Ten of the one before at every step: a thousand million squares from a few lines.
        val doubling = (1..9).joinToString("") { at -> """<g id="g$at">""" + """<use href="#g${at - 1}"/>""".repeat(10) + "</g>" }
        assertRefused(svg("""<defs><rect id="g0" width="9" height="9"/>$doubling</defs><use href="#g9"/>"""))
        assertRefused(svg("""<g opacity="0.9">""".repeat(12) + """<rect width="9" height="9"/>""" + "</g>".repeat(12)))
    }

    @Test
    fun aFileThatIsNoDrawingAndADrawingWithNothingToDrawAreLeftOut() {
        assertNull(read("""<html xmlns="http://www.w3.org/1999/xhtml"><body><svg/></body></html>"""))
        assertNull(read("<package/>"))
        assertNull(read("not a drawing"))
        assertNull(read(svg("""<defs><path id="a" d="M0 0L1 1"/></defs><symbol id="b"><rect width="9" height="9"/></symbol>""")))
        assertNull(read(svg("""<rect width="9" height="9"/>""", """width="0" height="0"""")))
        assertNull(read(svg("""<rect width="9" height="9"/>""", """style="display: none"""")))
        // A drawing that is only a wrapper of a picture cannot show it, and says so.
        assertRefused(svg("""<image href="a.png" width="9" height="9"/>"""))
    }

    private fun svg(body: String, root: String = """viewBox="0 0 400 300"""") =
        """<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" $root>$body</svg>"""

    private fun read(text: String) = readDrawing(text.toByteArray())

    private fun size(text: String) = checkNotNull(read(text)).let { it.width to it.height }

    private fun markup(text: String) = checkNotNull(read(text)?.markup)

    private fun assertRefused(text: String) {
        val drawing = read(text)
        assertNotNull(text.take(200), drawing)
        assertNull(text.take(200), drawing?.markup)
    }
}
