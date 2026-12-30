package dev.readonmob.reader.notes

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class SearchScreenTest : SearchScreenFixture() {
    /** The passage once took its room and drew nothing. */
    @Test
    fun aPassageIsDrawnAndItsWordIsUnderlinedInBlue() {
        state = everything
        show()
        val picture = compose.onNodeWithText("a lantern glowed over the harbour").captureToImage().toPixelMap()
        val colors = buildSet { for (x in 0 until picture.width) for (y in 0 until picture.height) add(picture[x, y]) }
        assertTrue("ink", readerColorScheme(AppTheme.LIGHT).onSurface in colors)
        assertTrue("blue line", readerColorScheme(AppTheme.LIGHT).primary in colors)
    }
}
