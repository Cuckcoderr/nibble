package dev.readonmob.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.readonmob.reader.appearance.AppTheme
import org.junit.Rule

internal abstract class SharedControlsFixture {
    @get:Rule
    val rule = createComposeRule()

    protected val words = listOf("Books", "Notes", "Journal", "Search", "Profile")
    protected val navTabs = AppDestination.entries.map { it.navTab() }
    protected val noInsets = WindowInsets(0, 0, 0, 0)

    protected fun corner(left: Boolean): Alignment = if (left) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight

    @Composable
    protected fun Phone(
        width: Int = 360,
        textScale: Float = 1f,
        theme: AppTheme = AppTheme.LIGHT,
        content: @Composable BoxScope.() -> Unit,
    ) {
        CompositionLocalProvider(
            LocalDensity provides Density(LocalDensity.current.density, textScale),
            LocalReaderMotionScale provides 0f,
        ) {
            MaterialTheme(colorScheme = readerColorScheme(theme), typography = ReaderType.material) {
                Box(Modifier.width(width.dp).height(560.dp).background(MaterialTheme.colorScheme.background).testTag("phone")) {
                    content()
                }
            }
        }
    }
}
