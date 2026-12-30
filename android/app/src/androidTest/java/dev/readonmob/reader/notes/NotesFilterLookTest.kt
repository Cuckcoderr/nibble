package dev.readonmob.reader.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.appearance.AppTheme
import dev.readonmob.reader.data.BookCategory
import dev.readonmob.reader.data.HighlightMarker
import dev.readonmob.reader.readerColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Two details of the approved filter panel, checked in the drawn pixels. */
@RunWith(AndroidJUnit4::class)
class NotesFilterLookTest {
    @get:Rule
    val compose = createComposeRule()

    private fun picture(content: @Composable () -> Unit): PixelMap {
        compose.setContent {
            MaterialTheme(colorScheme = readerColorScheme(AppTheme.LIGHT)) {
                Box(Modifier.testTag("page").background(MaterialTheme.colorScheme.background).padding(30.dp)) { content() }
            }
        }
        return compose.onNodeWithTag("page").captureToImage().toPixelMap()
    }

    /** The ring follows its label, so its upper corners are 12 dp and its lower corners 7 dp. It once had 9 dp all around. */
    @Test
    fun theRingAroundAChosenCategoryFollowsTheCornersOfItsLabel() {
        val picture = picture { CategoryLabel(BookCategory("1", "Ideas", HighlightMarker.HONEY), chosen = true, onChoose = {}) }
        val blue = ReaderTokens.Light.blue
        val rows = (0 until picture.height).filter { y -> (0 until picture.width).any { picture[it, y] == blue } }
        val columns = (0 until picture.width).filter { x -> (0 until picture.height).any { picture[x, it] == blue } }
        val inside = (3 * compose.density.density).toInt()
        for (x in listOf(columns.first() + inside, columns.last() - inside)) {
            assertNotEquals("The upper corner is round enough to miss this point", blue, picture[x, rows.first() + inside])
            assertEquals("The lower corner is tight enough to cover this point", blue, picture[x, rows.last() - inside])
        }
    }

    /** The shadow falls outside the book's own space. It was cut off when the book was faded. */
    @Test
    fun aFadedBookKeepsItsShadow() {
        val picture = picture {
            Box(NotChosen.size(40.dp).drawBehind { drawRect(ReaderTokens.Light.ink, Offset(0f, size.height), size.copy(height = 6.dp.toPx())) })
        }
        val dp = compose.density.density
        val shadow = picture[(50 * dp).toInt(), (73 * dp).toInt()].luminance()
        val paper = ReaderTokens.Light.background.luminance()
        assertTrue("A faded shadow is lighter than ink and darker than the page, but it was $shadow", shadow in 0.1f..paper - 0.1f)
    }
}
