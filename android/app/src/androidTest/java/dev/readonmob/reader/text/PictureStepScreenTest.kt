package dev.readonmob.reader.text

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.epub.BookPicture
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class PictureStepScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aZoomedPictureLeavesNoGapAfterThePhoneTurns() {
        val red = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) }
        val window = mutableStateOf(DpSize(300.dp, 600.dp))
        composeRule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(window.value)) {
                MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                    PictureZoomScreen(BookPicture("red.png", 0, 200, 100, "A boat"), red.drawn(), book = null, onClose = {})
                }
            }
        }
        picture().performTouchInput { doubleClick(center) }
        picture().performTouchInput { swipeRight(startX = 1f, endX = width - 1f) }
        picture().performTouchInput { swipeRight(startX = 1f, endX = width - 1f) }
        composeRule.runOnIdle { window.value = DpSize(600.dp, 300.dp) }

        // Two and a half times as large, this wide picture covers both sides of the turned window.
        val pixels = picture().captureToImage().toPixelMap()
        assertEquals(Color.Red, pixels[2, pixels.height / 2])
        assertEquals(Color.Red, pixels[pixels.width - 3, pixels.height / 2])
    }

    private fun picture() = composeRule.onNodeWithContentDescription("A boat")
}
