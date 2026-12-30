package dev.readonmob.reader

import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class HardcoverSizeTest {
    @Test
    fun extremeBooksStillDraw() {
        for (words in listOf(0, 2_000_000)) for (ratio in listOf(0.3f, 4f)) for (width in listOf(8f, 44f, 900f)) {
            val small = Hardcover.fit(width, width * 1.3f, words, ratio)
            val drawing = HardcoverPainter(small, CoverLook(words, 0.4f), false, 2f, 1)
                .draw(null, ClothWords("A title far too long for a book this small ".repeat(4), "Someone", Typeface.SERIF, Typeface.SANS_SERIF))
            assertTrue(drawing.bitmap.width >= small.span.toInt())
        }
    }
}
