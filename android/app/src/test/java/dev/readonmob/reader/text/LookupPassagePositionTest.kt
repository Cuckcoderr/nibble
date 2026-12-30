package dev.readonmob.reader.text

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@Category(AndroidHostTest::class)
@RunWith(AndroidJUnit4::class)
class LookupPassagePositionTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aPassageThatFitsStaysAtItsTop() {
        val text = "MMMM\nMMMM\nMMMM\nWORD"
        val source = TextParagraphSource(0, 0, 0, text.length, listOf(SourceWordSpan(0, text.length - 4, text.length)))
        // The marked word ends 176 dp down, in the lower part of a window that holds all four lines.
        show(TextSlide(listOf(TextParagraph(text, source = source)), 0, 1), marked = WordRange(0, 1))

        val window = compose.onNodeWithTag("passage").getUnclippedBoundsInRoot()
        val words = compose.onNodeWithText(text).getUnclippedBoundsInRoot()
        assertEquals(window.top.value, words.top.value, 0.6f)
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
