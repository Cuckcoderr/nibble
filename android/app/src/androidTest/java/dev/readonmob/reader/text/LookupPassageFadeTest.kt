package dev.readonmob.reader.text

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The fade over the passage above Look up, checked in the drawn pixels. */
@RunWith(AndroidJUnit4::class)
class LookupPassageFadeTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theLastLineOfAShortPassageIsAsDarkAsItsFirst() {
        val (first, fourth) = firstAndFourthLine(lines = 4)
        assertEquals(first, fourth, 0.02f)
    }

    @Test
    fun aPassageThatGoesOnIsStillPaleAtItsLowerEdge() {
        val (first, fourth) = firstAndFourthLine(lines = 12)
        assertTrue("The fourth line was $fourth and the first $first", fourth > first + 0.15f)
    }

    /** The darkest point of each line, as red from 0 to 1. The fourth line ends near the lower edge of the passage. */
    private fun firstAndFourthLine(lines: Int): Pair<Float, Float> {
        show(TextSlide(listOf(TextParagraph(List(lines) { "MMMM" }.joinToString("\n"))), null, null))
        val picture = compose.onNodeWithTag("passage").captureToImage().toPixelMap()
        val line = with(compose.density) { 44.sp.toPx() }
        fun darkest(index: Int) = ((index * line).toInt() until ((index + 1) * line).toInt()).minOf { y ->
            (0 until picture.width).minOf { x -> picture[x, y].red }
        }
        return darkest(0) to darkest(3)
    }

    private fun show(slide: TextSlide, marked: WordRange? = null) {
        val look = PassageLook(22, FontFamily.Default, 2f, TextAlign.Left, 20.dp, Color.Black)
        compose.setContent {
            MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                Box(Modifier.size(390.dp, 190.dp).background(Color.White).testTag("passage")) {
                    LookupPassage(slide, look, marked, mark = Color.Transparent, onWord = { _, _ -> }, modifier = Modifier.size(390.dp, 190.dp))
                }
            }
        }
    }
}
