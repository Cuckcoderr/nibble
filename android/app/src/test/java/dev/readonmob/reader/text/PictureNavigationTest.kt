package dev.readonmob.reader.text

import android.content.res.Configuration
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.readonmob.reader.AndroidHostTest
import dev.readonmob.reader.epub.BookPicture
import dev.readonmob.reader.readerColorScheme
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Category(AndroidHostTest::class)
internal class PictureNavigationTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val book = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "picture-step.epub")
    private var turns = 0
    private var density = 0f

    @Before
    fun setUp() {
        ZipOutputStream(book.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("boat.png"))
            File("src/androidTest/assets/pictures/plain.png").inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }

    @After
    fun tearDown() {
        book.delete()
    }

    @Test
    fun theTurningSideTurnsAndTheRestOfThePictureOpensItInTheRightHand() {
        show(leftHanded = false)

        picture().performTouchInput { click(Offset(width * 0.9f, height * 0.9f)) }
        composeRule.runOnIdle { assertEquals(1, turns) }

        picture().performTouchInput { click(Offset(width * 0.1f, height * 0.5f)) }
        composeRule.onNodeWithContentDescription("Close").assertIsDisplayed().performClick()
        picture().assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(1, turns) }
    }

    @Test
    fun theSidesChangePlaceInTheLeftHand() {
        show(leftHanded = true)

        picture().performTouchInput { click(Offset(width * 0.1f, height * 0.9f)) }
        composeRule.runOnIdle { assertEquals(1, turns) }

        picture().performTouchInput { click(Offset(width * 0.9f, height * 0.5f)) }
        composeRule.onNodeWithContentDescription("Close").assertIsDisplayed()
    }

    @Test
    fun twoSpreadingFingersOpenItWithoutTurning() {
        show(leftHanded = false)

        composeRule.onRoot().performTouchInput {
            pinch(center - Offset(20f, 0f), center - Offset(200f, 0f), center + Offset(20f, 0f), center + Offset(200f, 0f))
        }

        composeRule.onNodeWithContentDescription("Close").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, turns) }
    }

    @Test
    fun aLowWindowGivesThePictureTheHeightBetweenTheBars() {
        show(leftHanded = false, low = true)

        val page = picture().onParent().fetchSemanticsNode().size.height
        val size = picture().fetchSemanticsNode().size
        // The page's usual space, 26 dp, stands above and below it, and it keeps its shape.
        assertEquals(page - 2 * 26 * density, size.height.toFloat(), 2f)
        assertEquals(size.height * 320f / 240f, size.width.toFloat(), 2f)

        picture().performTouchInput { click(Offset(width * 0.9f, height * 0.9f)) }
        composeRule.runOnIdle { assertEquals(1, turns) }
        composeRule.onRoot().performTouchInput {
            pinch(center - Offset(20f, 0f), center - Offset(200f, 0f), center + Offset(20f, 0f), center + Offset(200f, 0f))
        }
        composeRule.onNodeWithContentDescription("Close").assertIsDisplayed()
    }

    private fun picture() = composeRule.onNodeWithContentDescription("A boat")

    private fun show(leftHanded: Boolean, low: Boolean = false) {
        val slide = TextSlide(emptyList(), startWord = null, endWordExclusive = null, picture = BookPicture("boat.png", 0, 320, 240, "A boat"))
        val state = TextReaderState.Ready(
            bookTitle = "Plates",
            chapters = listOf(TextChapter(0, "Chapter One", wordStart = 0, wordCount = 4, blocksFile = "section-0.json")),
            chapterIndex = 0,
            previous = null,
            current = slide,
            next = null,
            canGoBack = true,
            canGoForward = true,
            settings = ReaderSettings(leftHanded = leftHanded),
            isPreview = false,
            passageId = 1L,
            bookFile = book,
        )
        val page = @Composable {
            MaterialTheme(colorScheme = readerColorScheme(dark = false)) {
                TextReaderScreen(
                    state = state,
                    onClose = {},
                    onPrevious = { turns++ },
                    onNext = { turns++ },
                    onChapter = {},
                    onSettings = {},
                    onResumeHere = {},
                    onReturnToPlace = {},
                )
            }
        }
        composeRule.setContent {
            if (!low) {
                page()
            } else {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(844.dp, 390.dp))) {
                    density = LocalDensity.current.density
                    val real = LocalConfiguration.current
                    val sideways = remember(real) { Configuration(real).apply { screenHeightDp = 390 } }
                    CompositionLocalProvider(LocalConfiguration provides sideways) { page() }
                }
            }
        }
        // The picture can be opened once it has been read.
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithContentDescription("A boat").fetchSemanticsNodes()
                .singleOrNull()?.config?.contains(SemanticsActions.OnClick) == true
        }
    }
}
