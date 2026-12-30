package dev.readonmob.reader.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.data.ReadingActivityDayEntity
import dev.readonmob.reader.readerColorScheme
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HeatMapRingTest {
    @get:Rule val rule = createComposeRule()

    /** Saturday 2 January 2027 stands in the first week, at the left end of the drawing. */
    @Test
    fun theRingOfTheFirstWeekIsWholeAndATapFindsTheDay() {
        val today = LocalDate.of(2027, 1, 2).toEpochDay()
        var chosen by mutableLongStateOf(today)
        val facts = ActivityFacts.year(2027, ActivityRecords(today, ZoneOffset.UTC, (0L..30L).map { ReadingActivityDayEntity(today - it, 1_320_000, 100) }, emptyList(), emptyList(), 1, null))
        rule.setContent {
            MaterialTheme(readerColorScheme(dark = false)) {
                Box(Modifier.width(390.dp).background(MaterialTheme.colorScheme.background).testTag("map")) {
                    HeatMap(facts, chosen, { chosen = it }, rememberProfileWords(), "map", "list", {})
                }
            }
        }
        val map = rule.onNodeWithTag("map")
        val picture = map.captureToImage().asAndroidBitmap()
        val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        fun y(row: Int) = (24 + 17.6f * row + 7.3f) * density
        fun darkest(from: Float, to: Float) = ((from * density).toInt()..(to * density).toInt()).minOf { x ->
            val c = picture.getPixel(x, y(5).toInt())
            (c shr 16 and 255) + (c shr 8 and 255) + (c and 255)
        }
        assertEquals("left side of the ring", darkest(62f, 64.2f).toFloat(), darkest(43.4f, 45.6f).toFloat(), 60f)
        map.performTouchInput { click(Offset(47.5f * density, y(4))) }
        rule.runOnIdle { assertEquals(today - 1, chosen) }
    }
}
