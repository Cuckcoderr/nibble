package dev.readonmob.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.appearance.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FullScreenDialogTest {
    @get:Rule
    val compose = createComposeRule()

    /** Reading settings shows a theme before it is saved, and colors the phone's icons for it. */
    @Test
    fun theStripBehindThePhoneButtonsFollowsThePreviewedTheme() {
        var preview by mutableStateOf(AppTheme.LIGHT)
        compose.setContent {
            ReaderTheme(AppTheme.LIGHT) {
                FullScreenDialog(onDismiss = {}, phoneButtons = WindowInsets(bottom = 48.dp)) {
                    ReaderSystemBars(preview)
                    // A gray page tells the strip from what lies under it.
                    Box(Modifier.fillMaxSize().background(Color.Gray))
                }
            }
        }
        assertTrue("Light", brightness() > 0.7f)
        compose.runOnIdle { preview = AppTheme.DARK }
        assertTrue("Dark", brightness() < 0.1f)
        compose.runOnIdle { preview = AppTheme.CREAM }
        assertTrue("Cream", brightness() > 0.6f)
    }

    @Test
    fun wordsBehindThePhoneButtonsDoNotShineThrough() {
        compose.setContent {
            ReaderTheme(AppTheme.LIGHT) {
                FullScreenDialog(onDismiss = {}, phoneButtons = WindowInsets(bottom = 48.dp)) {
                    Box(Modifier.fillMaxSize().background(Color.Black))
                }
            }
        }
        assertEquals(AppTheme.LIGHT.tokens().background.luminance(), brightness(), 0.01f)
    }

    private fun brightness(): Float {
        val strip = compose.onNodeWithTag("phone_buttons").captureToImage()
        return strip.toPixelMap()[strip.width / 2, strip.height / 2].luminance()
    }
}
