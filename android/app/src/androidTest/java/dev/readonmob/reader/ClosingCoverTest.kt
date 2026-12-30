package dev.readonmob.reader

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.text.TextReaderState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class ClosingCoverTest : ClosingCoverFixture() {
    private fun picture(name: String): Bitmap {
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "closing").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }

    @Test
    fun theCoverFollowsTheFingerAndShutsTheBookOnlyWhenItGoesFarEnough() {
        show()
        val built = pageBuilt
        finger { down(center); moveBy(Offset(width * 0.12f, 0f)); moveBy(Offset(width * 0.12f, 0f)) }
        assertTrue("The cover turns with the finger: ${open.turn}", open.turn > 0.1f)
        picture("1-cover-comes")
        finger { moveBy(Offset(-width * 0.2f, 0f), 400); up() }
        rule.waitForIdle()
        assertEquals("A short drag goes back", 0f, open.turn, 0f)
        assertEquals(0, closed)
        rule.onNodeWithText("The lantern lit the stone pier.").assertIsDisplayed()
        assertEquals("The page was built again under the finger", built, pageBuilt)

        finger { down(Offset(width * 0.2f, centerY)); repeat(6) { moveBy(Offset(width * 0.11f, 0f)) } }
        assertTrue(open.turn > 0.5f)
        picture("3-cover-far")
        finger { up() }
        rule.waitForIdle()
        assertEquals(1, closed)
        rule.onNodeWithText("The shelf").assertIsDisplayed()
        rule.onNodeWithTag("book").assertIsDisplayed()
    }

    /** It once stood only on whole pixels and changed its size by whole pixels, so it shook on its way. */
    @Test
    fun aCoverOnItsWayGlidesBetweenThePixels() {
        val bitmap = Bitmap.createBitmap(300, 450, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.WHITE)
            for (y in 0 until height) for (x in 140 until 160) setPixel(x, y, android.graphics.Color.BLACK)
        }
        val cover = CoverPicture("b1", DrawnBook(bitmap.asImageBitmap(), 0, 0, Hardcover.fit(300f, 450f, 60_000, 1.5f)))
        var step by mutableIntStateOf(0)
        fun room(n: Int) = Rect(Offset(20f + n * 0.3f, 10f), Size(200f - n * 0.4f, 300f - n * 0.6f))
        rule.setContent {
            Canvas(Modifier.size(200.dp).testTag("way")) {
                drawRect(Color.White)
                cover.draw(this, room(step), fill = true)
            }
        }
        /** Where the black line stands, from how dark each pixel is. */
        fun line(): Float {
            val row = rule.onNodeWithTag("way").captureToImage().toPixelMap()
            var dark = 0f
            var sum = 0f
            for (x in 60 until 180) {
                val ink = 1f - row[x, 100].red
                dark += ink
                sum += ink * (x + 0.5f)
            }
            return sum / dark
        }
        val places = (0..12).map { n -> rule.runOnIdle { step = n }; rule.waitForIdle(); line() }
        val steps = places.zipWithNext { a, b -> b - a }
        val fair = (places.last() - places.first()) / steps.size
        assertTrue("Every step is as long as the others, near $fair: $steps", steps.all { kotlin.math.abs(it - fair) < 0.12f })
    }

    @Test
    fun theCoverLandsOnItsBookWithoutAJump() {
        show()
        rule.mainClock.autoAdvance = false
        finger { down(Offset(width * 0.2f, centerY)); repeat(6) { moveBy(Offset(width * 0.12f, 0f)) }; up() }
        rule.mainClock.advanceTimeBy(300)
        for (n in 1..9) {
            rule.mainClock.advanceTimeBy(80)
            picture("4-way-$n")
        }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        picture("5-shelf")
        assertEquals(1, closed)
    }

    /** The shelf stays until the cover lies over it, and only then the page is built. Nothing says that the book loads. */
    @Test
    fun aBookOpensFromItsPlaceWithItsCoverAndCanCloseAgainAtOnce() {
        state = TextReaderState.Closed
        show()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { cover.openOver("b1"); state = TextReaderState.Loading }
        rule.mainClock.advanceTimeBy(120)
        assertTrue(cover.opening && !cover.covers)
        assertTrue("The shelf has given the cover", cover.picture != null)
        rule.runOnUiThread { state = ready }
        rule.mainClock.advanceTimeBy(48)
        assertEquals("The page is built while the cover still moves", 0, pageBuilt)
        for (n in 1..9) {
            picture("7-way-$n")
            assertEquals(0, rule.onAllNodesWithText("Opening book…").fetchSemanticsNodes().size)
            rule.mainClock.advanceTimeBy(80)
        }
        rule.mainClock.advanceTimeBy(300)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(false, cover.opening)
        assertEquals(0f, cover.turn, 0f)
        rule.onNodeWithText("The lantern lit the stone pier.").assertIsDisplayed()
        assertTrue("The cover is there for a quick close", cover.picture != null)
        swipe(right = true)
        assertEquals(1, closed)
    }

    @Test
    fun aSwipeDownDoesNothing() {
        show()
        val open = picture("6-open")
        finger { swipe(Offset(centerX, height * 0.2f), Offset(centerX, height * 0.9f), 200) }
        rule.waitForIdle()
        assertEquals(0, closed)
        assertEquals(open.getPixel(8, open.height / 2), picture("6-down").run { getPixel(8, height / 2) })
    }
}
