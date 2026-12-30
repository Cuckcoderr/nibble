package dev.readonmob.reader

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat

/** The edge where the phone's three buttons stand. */
internal enum class Bar { NONE, LEFT, RIGHT }

/**
 * A phone on its side: a window tagged "window" with a navigation bar of 48 dp at the edge that [bar] names, a status bar of
 * [status] and a keyboard of [keyboard] at the bottom. [onDensity] gives the pixels of one dp of this window.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun SideBarWindow(
    bar: Bar,
    size: DpSize = DpSize(832.dp, 384.dp),
    status: Dp = 0.dp,
    keyboard: Dp = 0.dp,
    onDensity: (Float) -> Unit = {},
    content: @Composable () -> Unit,
) = DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
    val density = LocalDensity.current
    onDensity(density.density)
    fun Dp.pixels() = with(density) { roundToPx() }
    val wide = 48.dp.pixels()
    val insets = WindowInsetsCompat.Builder()
        .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(if (bar == Bar.LEFT) wide else 0, 0, if (bar == Bar.RIGHT) wide else 0, 0))
        .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, status.pixels(), 0, 0))
        .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard.pixels()))
        .build()
    DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) {
        val window = Configuration(LocalConfiguration.current).apply {
            screenWidthDp = size.width.value.toInt()
            screenHeightDp = size.height.value.toInt()
        }
        CompositionLocalProvider(LocalReaderMotionScale provides 0f, LocalConfiguration provides window) {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                WaitForInsets(insets)
                Box(Modifier.fillMaxSize().testTag("window")) { content() }
            }
        }
    }
}

/** The bars reach the page a little after they change. Until then this asks for frames, and the test rule waits while it does. */
@Composable
private fun WaitForInsets(wanted: WindowInsetsCompat) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val bars = WindowInsets.navigationBars
    val keyboard = WindowInsets.ime
    val status = WindowInsets.statusBars
    LaunchedEffect(wanted) {
        val side = wanted.getInsets(WindowInsetsCompat.Type.navigationBars())
        val under = wanted.getInsets(WindowInsetsCompat.Type.ime()).bottom
        val above = wanted.getInsets(WindowInsetsCompat.Type.statusBars()).top
        while (
            bars.getLeft(density, direction) != side.left || bars.getRight(density, direction) != side.right ||
            keyboard.getBottom(density) != under || status.getTop(density) != above
        ) withFrameNanos { }
    }
}
