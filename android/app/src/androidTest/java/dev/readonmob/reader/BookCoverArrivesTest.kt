package dev.readonmob.reader

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.epub.AddedFiles
import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BookCoverArrivesTest {
    @get:Rule
    val ui = createComposeRule()

    private val id = "cover-arrives-${UUID.randomUUID()}"
    private val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, id)

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    @Test
    fun theCoverOfAnAddedFileShowsWithoutLeavingTheScreen() {
        folder.mkdirs()
        val cover = File(folder, "cover.png")
        ui.setContent {
            MaterialTheme {
                // A finished book shows its whole cover in color.
                CompositionLocalProvider(LocalCoverLooks provides mapOf(id to CoverLook(90_000, 1f))) {
                    BookCover(cover, "Invented", null, width = 120.dp, modifier = Modifier.testTag("book"))
                }
            }
        }
        val (width, height) = BookCoverSizing.targetPixelSize(120f, ui.density.density)
        ui.waitUntil(5_000) { BookCoverCache.peek(BookCoverRequest(null, id, "Invented", null, width, height)) != null }
        assertFalse("The plain drawing is not green", middleIsGreen())

        val green = Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        cover.outputStream().use { green.compress(Bitmap.CompressFormat.PNG, 100, it) }
        AddedFiles.added()

        ui.waitUntil(5_000) { middleIsGreen() }
    }

    private fun middleIsGreen(): Boolean {
        val drawn = ui.onNodeWithTag("book").captureToImage().asAndroidBitmap()
        val pixel = drawn.getPixel(drawn.width / 2, drawn.height / 2)
        return Color.green(pixel) > 150 && Color.red(pixel) < 90 && Color.blue(pixel) < 90
    }
}
