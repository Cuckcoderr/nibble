package dev.readonmob.reader.text

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.LocalReaderMotionScale
import dev.readonmob.reader.ReaderPanelHost
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.readerColorScheme
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

/** A category gets its name above the keyboard. The test sends the keyboard's size itself, so every phone gives the same one. */
@OptIn(ExperimentalComposeUiApi::class)
@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class NameAboveKeyboardTest {
    @get:Rule
    val ui = createComposeRule()

    private var arrived = false

    @Test
    fun theNameAndItsButtonStandAboveTheKeyboard() {
        val keyboardTop = nameWithKeyboard(room = 300.dp)
        listOf("Name" to ui.onNodeWithContentDescription("Name"), "Add" to ui.onNodeWithText("Add")).forEach { (what, node) ->
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("$what ends at ${bounds.bottom} and the keyboard starts at $keyboardTop", bounds.bottom <= keyboardTop + 1.dp)
        }
    }

    /** Shows the panel with [room] left above a keyboard. Returns where the keyboard starts. */
    private fun nameWithKeyboard(room: Dp): Dp {
        val naming = CategoryNaming(null, HighlightMarker.SKY)
        ui.setContent {
            BoxWithConstraints {
                val size = Insets.of(0, 0, 0, with(LocalDensity.current) { (maxHeight - room).roundToPx() })
                val keyboard = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), size).setVisible(WindowInsetsCompat.Type.ime(), true).build()
                DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(keyboard)) {
                    CompositionLocalProvider(LocalReaderMotionScale provides 0f) {
                        MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                            arrived = WindowInsets.ime.getBottom(LocalDensity.current) == size.bottom
                            // The field asks for the real keyboard, and its opening would take the place of this one.
                            InterceptPlatformTextInput({ _, _ -> awaitCancellation() }) {
                                ReaderPanelHost(
                                    open = true, title = "New category", onClose = {},
                                    corner = { NameCorner("Add", {}, leftHanded = false, enabled = true) },
                                    panel = { NameBesideCorner(naming, dark = false, leftHanded = false, onDone = {}) },
                                ) { Box(Modifier.fillMaxSize()) }
                            }
                        }
                    }
                }
            }
        }
        ui.waitUntil("The keyboard arrives", 5_000) { arrived }
        ui.waitForIdle()
        return room
    }
}
