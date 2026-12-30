package dev.readonmob.reader

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.content.res.ResourcesCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.notes.JournalBookAppearance
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class HardcoverPainterTest {
    private val fit = Hardcover.fit(400f, 560f, 80_000, 1.5f)
    private val cover = Bitmap.createBitmap(fit.width.toInt(), fit.height.toInt(), Bitmap.Config.ARGB_8888)
        .apply { eraseColor(Color.rgb(230, 120, 30)) }

    private fun draw(place: Float, dark: Boolean = false, picture: Bitmap? = cover) = HardcoverPainter(
        fit, CoverLook(80_000, place).drawn, dark, density = 2f, seed = 7,
    ).draw(picture, if (picture == null) ClothWords("", null, Typeface.SERIF, Typeface.SANS_SERIF) else null)

    private fun HardcoverDrawing.colorAt(x: Float, y: Float) = bitmap.getPixel(left + x.toInt(), top + y.toInt())
    private fun isColored(color: Int) = abs(Color.red(color) - Color.blue(color)) > 40

    /** The colored share of a grid of points right of the hinge and away from the page edge line. */
    private fun coloredShare(drawing: HardcoverDrawing): Float {
        var colored = 0
        var all = 0
        for (row in 1 until 60) for (column in 0 until 100) {
            all++
            if (isColored(drawing.colorAt(fit.width * (column + 0.5f) / 100, fit.height * row / 60))) colored++
        }
        return colored / all.toFloat()
    }

    /** Points on one slanted line get the same light. The line leans with the shape of the cover, as in the approved drawing. */
    @Test
    fun theLightLeansWithTheCover() {
        val grey = Bitmap.createBitmap(fit.width.toInt(), fit.height.toInt(), Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(128, 128, 128)) }
        val book = draw(1f, picture = grey)
        fun light(x: Float, y: Float) = Color.green(book.colorAt(fit.width * x, fit.height * y)).toFloat()
        assertEquals(light(0.5f, 0.415f), light(0.95f, 0.1f), 1f)
        assertTrue("Lighter at the top left", light(0.5f, 0.1f) > light(0.9f, 0.9f) + 10)
    }

    @Test
    fun colorCoversTheShareBeforeTheSavedPlace() {
        assertEquals(0f, coloredShare(draw(0f)), 0f)
        for (place in listOf(0.1f, 0.5f, 0.9f)) assertEquals("$place", place, coloredShare(draw(place)), 0.02f)
        assertEquals(1f, coloredShare(draw(1f)), 0f)
    }

    @Test
    fun aBookWithoutACoverIsGreenClothUpToTheSavedPlace() {
        val drawing = draw(0.5f, picture = null)
        val read = drawing.colorAt(fit.width * 0.3f, fit.height * 0.5f)
        val unread = drawing.colorAt(fit.width * 0.8f, fit.height * 0.5f)
        assertTrue(Color.green(read) > Color.red(read) + 20)
        assertEquals(Color.green(unread), Color.red(unread))
    }

    @Test
    fun aBookWithoutACoverShowsItsTitleAndAuthor() {
        fun whitePixels(title: String, author: String?): Int {
            val drawing = HardcoverPainter(fit, CoverLook(80_000, 0.5f), false, 2f, 7)
                .draw(null, ClothWords(title, author, Typeface.SERIF, Typeface.SANS_SERIF)).bitmap
            val pixels = IntArray(drawing.width * drawing.height)
            drawing.getPixels(pixels, 0, drawing.width, 0, 0, drawing.width, drawing.height)
            return pixels.count { Color.alpha(it) > 250 && minOf(Color.red(it), Color.green(it), Color.blue(it)) > 200 }
        }
        val plain = whitePixels("", null)
        val titled = whitePixels("Current Tale", null)
        assertTrue("The title is painted", titled > plain + 100)
        assertTrue("The author is painted", whitePixels("Current Tale", "Author One") > titled + 50)
    }

    @Test
    fun darkModeReplacesTheShadowWithALightEdge() {
        val below = fit.height + 2 * fit.unit
        assertTrue("Shadow in Light", Color.alpha(draw(1f).colorAt(fit.width / 2, below)) > 10)
        val dark = draw(1f, dark = true)
        val edge = dark.colorAt(-1f, fit.height / 2)
        assertTrue("Light edge in Dark: ${Integer.toHexString(edge)}", Color.alpha(edge) > 30 && Color.red(edge) > 200)
        assertEquals("Nothing further out", 0, Color.alpha(dark.bitmap.getPixel(0, 0)))
    }

    /** The approved cloth has a weave, so points beside each other differ. */
    @Test
    fun theClothOfTheJournalIsWoven() {
        val book = HardcoverPainter(fit, CoverLook(80_000, 1f), false, 2f, 7, journal = true).draw(null, null)
        val row = (0 until 200).map { Color.blue(book.colorAt(fit.width * 0.3f + it, fit.height * 0.6f)) }
        val change = row.zipWithNext { a, b -> abs(a - b) }.average()
        assertTrue("Neighbors differ by $change on average", change > 1.5)
        assertTrue("Still blue: $row", row.average() > 90)
    }

    @Test
    fun theTitleOfTheJournalIsInMediumLiterata() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val request = BookCoverRequest(null, "days", "Days", null, widthPx = 400, heightPx = 600, look = CoverLook(120_000, 1f), density = 2f, onShelf = true, journal = true)
        val shown = checkNotNull(BookCoverCache.load(context, request))
        val medium = checkNotNull(ResourcesCompat.getFont(context, R.font.rom_literata_medium))
        val drawn = HardcoverPainter(shown.fit, request.look, false, 2f, "days".hashCode(), journal = true)
            .draw(null, ClothWords("Days", null, medium, Typeface.SANS_SERIF))
        assertTrue("The same picture as with the medium font", drawn.bitmap.sameAs(shown.pixels()))
    }

    /** A cover on a shelf is only on the graphics chip. One that moves keeps its pixels, for its smaller copies. */
    @Test
    fun aCoverIsKeptOnce() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun request(id: String) = BookCoverRequest(null, id, "Days", null, 200, 300, CoverLook(120_000, 1f), density = 2f, onShelf = true)
        val still = checkNotNull(BookCoverCache.load(context, request("still")))
        val moving = checkNotNull(BookCoverCache.load(context, request("moving"), moves = true))
        val once = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        assertEquals(if (once) Bitmap.Config.HARDWARE else Bitmap.Config.ARGB_8888, still.image.asAndroidBitmap().config)
        assertEquals(Bitmap.Config.ARGB_8888, moving.image.asAndroidBitmap().config)
        val foot = still.foot
        assertEquals("Its color is known without its pixels", footOf(still.pixels(), still.left, still.top, still.fit), foot)
    }

    private fun DrawnBook.pixels() = image.asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)

    /** Two looks of one journal book, and an ordinary book, never share a drawing. */
    @Test
    fun aChangedLookOfAJournalBookIsAnotherDrawing() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun request(cloth: Int?) = BookCoverRequest(
            null, "looks", "Days", null, 200, 300, CoverLook(120_000, 1f), density = 2f, onShelf = true, journal = cloth != null,
            journalFace = cloth?.let { JournalCoverFace(it) },
        )
        val cloths = listOf(null, ReaderTokens.JournalCloth.OXBLOOD, ReaderTokens.JournalCloth.SAND)
        val drawn = cloths.map { cloth ->
            assertEquals("Not drawn yet", null, BookCoverCache.peek(request(cloth)))
            checkNotNull(BookCoverCache.load(context, request(cloth)))
        }
        cloths.forEachIndexed { i, cloth -> assertTrue("$cloth", BookCoverCache.peek(request(cloth)) === drawn[i]) }
        assertEquals(3, drawn.map { it.pixels().getPixel(it.left + 60, it.top + 200) }.distinct().size)
    }

    /** Rows of the cover, counted from its top in units of the drawing: the foot of the short line. */
    private class NamedCover(name: String, width: Float) {
        private val fit = Hardcover.standing(width, 120_000, 1.5f)
        private val font = checkNotNull(ResourcesCompat.getFont(InstrumentationRegistry.getInstrumentation().targetContext, R.font.rom_literata_medium))
        val lineFoot = rows(draw(null), draw(name)).last / fit.unit

        private fun draw(name: String?): HardcoverDrawing {
            val face = JournalBookAppearance.coverFace("navy")
            return HardcoverPainter(fit, CoverLook(120_000, 1f), false, 2f, 7, journal = true, journalFace = face)
                .draw(null, name?.let { ClothWords(it, null, font, Typeface.SANS_SERIF) })
        }

        private fun rows(a: HardcoverDrawing, b: HardcoverDrawing): IntRange {
            val wide = fit.width.toInt()
            val one = IntArray(wide)
            val two = IntArray(wide)
            val changed = (0 until fit.height.toInt()).filter { y ->
                a.bitmap.getPixels(one, 0, wide, a.left, a.top + y, wide, 1)
                b.bitmap.getPixels(two, 0, wide, b.left, b.top + y, wide, 1)
                one.indices.any { abs(Color.red(one[it]) - Color.red(two[it])) > 40 }
            }
            return changed.first()..changed.last()
        }
    }

    /** The approved places, in units of the drawing. */
    @Test
    fun namesOfOneAndTwoLinesStandAsApproved() {
        for ((name, foot) in listOf("Days" to 63.3f, "Lines I keep" to 80.7f, "Notes on my travels" to 74.9f)) {
            assertEquals(name, foot, NamedCover(name, 400f).lineFoot, 0.8f)
        }
    }
}
