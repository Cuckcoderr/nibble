package dev.readonmob.reader

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class SharedControlsTest : SharedControlsFixture() {
    @Test
    fun eachIconStandsInTheMiddleAboveItsWord() {
        var selected by mutableStateOf(AppDestination.LIBRARY)
        rule.setContent { Phone(width = 390) { ReaderBottomNav(navTabs, selected, { }) } }
        val dp = rule.density.density
        for (screen in AppDestination.entries) {
            selected = screen
            rule.waitForIdle()
            val picture = rule.onNodeWithTag("phone").captureToImage().toPixelMap()
            val paper = picture[1, 1].luminance()
            fun middle(tab: Int, rows: IntRange): Float {
                val room = (tab * 78 * dp).toInt() until ((tab + 1) * 78 * dp).toInt()
                val ink = room.filter { x -> rows.any { y -> picture[x, y].luminance() < paper - 0.25f } }
                return (ink.first() + ink.last() + 1) / 2f / dp
            }
            for (tab in words.indices) {
                val center = tab * 78 + 39f
                assertEquals("Icon of ${words[tab]} on $screen", center, middle(tab, (4 * dp).toInt()..(24 * dp).toInt()), 1.5f)
                assertEquals("Word ${words[tab]} on $screen", center, middle(tab, (28 * dp).toInt()..(46 * dp).toInt()), 1.5f)
            }
        }
    }
}
