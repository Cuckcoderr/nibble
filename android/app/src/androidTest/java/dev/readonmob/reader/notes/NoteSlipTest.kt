package dev.readonmob.reader.notes

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.readonmob.reader.ReaderTokens
import dev.readonmob.reader.data.HighlightMarker
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class NoteSlipTest : NoteSlipFixture() {
    @Test
    fun aSlipHasTheDrawnSizeAndColors() {
        show { NoteSlip(HighlightMarker.SKY, "which he had looked forward", "James has waited years for one day.", null, null, Modifier.testTag("slip")) }
        // The picture: 13 above, two passage lines of 26, 8 between, two note lines of 22, 13 below and a line of 3.
        assertEquals(133f, compose.onNodeWithTag("slip").getUnclippedBoundsInRoot().height.value, 1f)
        val picture = compose.onNodeWithTag("page").captureToImage().toPixelMap()
        val dp = compose.density.density
        val sky = ReaderTokens.slip(HighlightMarker.SKY, dark = false)
        assertEquals("The large corner is cut", ReaderTokens.Light.background, picture[picture.width - 2, 1])
        assertEquals(sky.fill, picture[(100 * dp).toInt(), (6 * dp).toInt()])
        assertEquals(sky.line, picture[(100 * dp).toInt(), picture.height - (1.5f * dp).toInt()])
    }

    @Test
    fun aFoundWordHasABlueLineOnEveryRowItTouches() {
        val found = "expedition were bound to take place"
        show { FoundWords("as if it were settled, the $found", found, passageStyle(), MaterialTheme.colorScheme.onBackground) }
        val picture = compose.onNodeWithTag("page").captureToImage().toPixelMap()
        val blue = ReaderTokens.Light.blue
        val bands = (0 until picture.height).map { y -> (0 until picture.width).any { picture[it, y] == blue } }
        assertEquals("One line under each of its two rows", 2, bands.zipWithNext().count { (above, here) -> !above && here })
        compose.onNodeWithText(found, substring = true).assert(hasText("as if it were settled, the $found"))
    }
}
