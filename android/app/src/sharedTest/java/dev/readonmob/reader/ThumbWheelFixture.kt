package dev.readonmob.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Rule

internal abstract class ThumbWheelFixture {
    @get:Rule
    val composeRule = createComposeRule()

    protected var openId by mutableStateOf("size")
    protected var letters by mutableIntStateOf(23)
    protected var chosen by mutableStateOf("b")
    protected var ran = 0
    protected var applied = 0

    @Composable
    protected fun Wheel(left: Boolean, asList: Boolean = false, size: Modifier = Modifier.requiredSize(WIDTH.dp, HEIGHT.dp)) = MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
        val choices = WheelOuter.Choices(listOf(WheelChoice("a", "First"), WheelChoice("b", "Second"), WheelChoice("c", "Third")), chosen) { chosen = it }
        val settings = buildList {
            add(WheelSetting("color", "Color", chosen, choices))
            add(WheelSetting("size", "Size", letters.toString(), WheelOuter.Slider(letters, 16..36, 1, "A", "A") { letters = it }))
            for (n in 1..6) add(WheelSetting("more$n", "More $n", "", WheelOuter.Action("Do $n") { }))
            add(WheelSetting("last", "Last", "", WheelOuter.Action("Run") { ran++ }))
        }
        Box(size.testTag("wheel")) {
            ThumbWheel(settings, openId, { openId = it }, "Apply", { applied++ }, left, asList, Modifier.fillMaxSize())
        }
    }

    protected companion object {
        const val WIDTH = 390
        const val HEIGHT = 500
    }
}
